package com.nimbus.persistence;

import com.nimbus.protocol.RespWriter;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

/**
 * Append-only file writer: every successful write command is logged as its
 * RESP encoding, so the log format IS the wire format (same trick Redis uses).
 *
 * Durability is governed by the fsync policy, mirroring Redis's appendfsync:
 *  - ALWAYS   fsync after every append. Zero loss on crash; slowest.
 *  - EVERYSEC background thread fsyncs once per second. At most ~1s of
 *             writes lost on an OS/power crash; near NO-policy speed.
 *  - NO       let the OS decide when to flush. Fastest; loss window is
 *             whatever the OS was buffering.
 */
public final class AofWriter implements AutoCloseable {

    public enum FsyncPolicy { ALWAYS, EVERYSEC, NO }

    private final FileChannel channel;
    private final FsyncPolicy policy;
    private volatile boolean dirty = false;
    private volatile boolean closed = false;

    public AofWriter(Path aofPath) {
        this(aofPath, FsyncPolicy.ALWAYS);
    }

    public AofWriter(Path aofPath, FsyncPolicy policy) {
        this.policy = policy;
        try {
            this.channel = FileChannel.open(aofPath,
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot open AOF: " + aofPath, e);
        }
        if (policy == FsyncPolicy.EVERYSEC) {
            Thread flusher = new Thread(this::flushLoop, "nimbus-aof-flusher");
            flusher.setDaemon(true);
            flusher.start();
        }
    }

    public synchronized void append(List<String> commandArgs) {
        try {
            ByteBuffer buf = ByteBuffer.wrap(RespWriter.encodeCommand(commandArgs));
            while (buf.hasRemaining()) {
                channel.write(buf);
            }
            if (policy == FsyncPolicy.ALWAYS) {
                channel.force(false);
            } else {
                dirty = true;
            }
        } catch (IOException e) {
            throw new UncheckedIOException("AOF append failed", e);
        }
    }

    private void flushLoop() {
        while (!closed) {
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                return;
            }
            if (dirty && !closed) {
                try {
                    synchronized (this) {
                        channel.force(false);
                        dirty = false;
                    }
                } catch (IOException ignored) {
                    // channel may be closing; the close() path forces a final flush
                }
            }
        }
    }

    @Override
    public synchronized void close() {
        closed = true;
        try {
            channel.force(false);
        } catch (IOException ignored) {
        }
        try {
            channel.close();
        } catch (IOException ignored) {
        }
    }
}
