package com.nimbus.net;

import com.nimbus.commands.CommandDispatcher;
import com.nimbus.protocol.ProtocolException;
import com.nimbus.protocol.RespDecoder;
import com.nimbus.protocol.RespWriter;
import com.nimbus.replication.ReplicationContext;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.SocketChannel;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;

/**
 * Per-client state for the reactor: an accumulating read buffer (RESP commands
 * may arrive fragmented across TCP reads) and a queue of pending reply bytes
 * (the socket may not accept a full reply in one non-blocking write).
 *
 * A connection that issues SYNC is promoted to a replica link: it stops being
 * a request/response client and becomes a one-way stream carrying the state
 * snapshot followed by every subsequent write.
 */
public final class ClientConnection {

    private static final int READ_CHUNK = 4096;
    private static final int MAX_BUFFER = 64 * 1024 * 1024;

    private final SocketChannel channel;
    private final CommandDispatcher dispatcher;
    private final ReplicationContext replication;
    private final Deque<ByteBuffer> writeQueue = new ArrayDeque<>();

    private byte[] readBuffer = new byte[READ_CHUNK];
    private int readEnd = 0;
    private SelectionKey key;
    private boolean isReplica = false;

    public ClientConnection(SocketChannel channel, CommandDispatcher dispatcher) {
        this(channel, dispatcher, null);
    }

    public ClientConnection(SocketChannel channel, CommandDispatcher dispatcher,
                            ReplicationContext replication) {
        this.channel = channel;
        this.dispatcher = dispatcher;
        this.replication = replication;
    }

    public boolean isReplica() {
        return isReplica;
    }

    /** Returns false when the peer closed the connection or a fatal error occurred. */
    public boolean onReadable(SelectionKey key) {
        this.key = key;
        try {
            ByteBuffer chunk = ByteBuffer.allocate(READ_CHUNK);
            int n = channel.read(chunk);
            if (n < 0) return false;
            if (n > 0) {
                ensureCapacity(n);
                chunk.flip();
                chunk.get(readBuffer, readEnd, n);
                readEnd += n;
                drainCommands(key);
            }
            return true;
        } catch (IOException e) {
            return false;
        } catch (ProtocolException e) {
            enqueue(RespWriter.error("ERR Protocol error: " + e.getMessage()), key);
            return false;
        }
    }

    private void drainCommands(SelectionKey key) {
        int offset = 0;
        while (true) {
            RespDecoder.DecodeResult result = RespDecoder.tryDecode(readBuffer, offset, readEnd);
            if (result == null) break;
            offset += result.bytesConsumed;
            if (result.args.isEmpty()) continue;

            if (!isReplica && result.args.get(0).equalsIgnoreCase("SYNC")) {
                beginSync(key);
                continue;
            }
            if (isReplica) {
                continue; // replicas never send further requests
            }
            enqueue(dispatcher.dispatch(result.args), key);
        }
        if (offset > 0) {
            System.arraycopy(readBuffer, offset, readBuffer, 0, readEnd - offset);
            readEnd -= offset;
        }
    }

    /**
     * Serves a SYNC: streams the point-in-time snapshot as commands, then
     * registers for the live write stream. Snapshot and registration both
     * happen on the reactor thread with no interleaved command execution,
     * so no write can slip between the two and be lost.
     */
    private void beginSync(SelectionKey key) {
        if (replication == null) {
            enqueue(RespWriter.error("ERR replication not enabled on this server"), key);
            return;
        }
        isReplica = true;
        for (List<String> command : replication.store().snapshot()) {
            enqueue(RespWriter.encodeCommand(command), key);
        }
        replication.hub().register(this);
        System.out.println("[nimbus] replica attached, full sync sent");
    }

    /** Called from the reactor thread by ReplicationHub for each propagated write. */
    public void enqueueReplication(byte[] encodedCommand) {
        if (key == null || !key.isValid()) return;
        enqueue(encodedCommand, key);
    }

    private void enqueue(byte[] reply, SelectionKey key) {
        writeQueue.add(ByteBuffer.wrap(reply));
        key.interestOps(key.interestOps() | SelectionKey.OP_WRITE);
    }

    /** Returns false on write failure. */
    public boolean onWritable(SelectionKey key) {
        this.key = key;
        try {
            while (!writeQueue.isEmpty()) {
                ByteBuffer head = writeQueue.peek();
                channel.write(head);
                if (head.hasRemaining()) {
                    return true; // socket full; stay interested in OP_WRITE
                }
                writeQueue.poll();
            }
            key.interestOps(key.interestOps() & ~SelectionKey.OP_WRITE);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private void ensureCapacity(int incoming) {
        if (readEnd + incoming > MAX_BUFFER) {
            throw new ProtocolException("request too large");
        }
        if (readEnd + incoming > readBuffer.length) {
            int newSize = Math.max(readBuffer.length * 2, readEnd + incoming);
            readBuffer = Arrays.copyOf(readBuffer, Math.min(newSize, MAX_BUFFER));
        }
    }

    public void close() {
        if (isReplica && replication != null) {
            replication.hub().unregister(this);
        }
        try {
            channel.close();
        } catch (IOException ignored) {
        }
    }
}
