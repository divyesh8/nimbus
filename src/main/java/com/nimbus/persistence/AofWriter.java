package com.nimbus.persistence;

import com.nimbus.protocol.RespWriter;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

/**
 * Append-only file writer: every successful write command is logged as its
 * RESP encoding, so the log format IS the wire format (same trick Redis uses).
 * Flush policy is "always" (fsync per append) — slowest but zero-loss, and the
 * right default for a correctness-first academic build.
 */
public final class AofWriter implements AutoCloseable {

    private final FileChannel channel;

    public AofWriter(Path aofPath) {
        try {
            this.channel = FileChannel.open(aofPath,
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot open AOF: " + aofPath, e);
        }
    }

    public synchronized void append(List<String> commandArgs) {
        try {
            ByteBuffer buf = ByteBuffer.wrap(RespWriter.encodeCommand(commandArgs));
            while (buf.hasRemaining()) {
                channel.write(buf);
            }
            channel.force(false);
        } catch (IOException e) {
            throw new UncheckedIOException("AOF append failed", e);
        }
    }

    @Override
    public synchronized void close() {
        try {
            channel.close();
        } catch (IOException ignored) {
        }
    }
}
