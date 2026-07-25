package com.nimbus.net;

import com.nimbus.commands.CommandDispatcher;
import com.nimbus.protocol.ProtocolException;
import com.nimbus.protocol.RespDecoder;
import com.nimbus.protocol.RespWriter;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SelectionKey;
import java.nio.channels.SocketChannel;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;

/**
 * Per-client state for the reactor: an accumulating read buffer (RESP commands
 * may arrive fragmented across TCP reads) and a queue of pending reply bytes
 * (the socket may not accept a full reply in one non-blocking write).
 */
public final class ClientConnection {

    private static final int READ_CHUNK = 4096;
    private static final int MAX_BUFFER = 64 * 1024 * 1024;

    private final SocketChannel channel;
    private final CommandDispatcher dispatcher;
    private final Deque<ByteBuffer> writeQueue = new ArrayDeque<>();

    private byte[] readBuffer = new byte[READ_CHUNK];
    private int readEnd = 0;

    public ClientConnection(SocketChannel channel, CommandDispatcher dispatcher) {
        this.channel = channel;
        this.dispatcher = dispatcher;
    }

    /** Returns false when the peer closed the connection or a fatal error occurred. */
    public boolean onReadable(SelectionKey key) {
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
            if (!result.args.isEmpty()) {
                enqueue(dispatcher.dispatch(result.args), key);
            }
        }
        if (offset > 0) {
            System.arraycopy(readBuffer, offset, readBuffer, 0, readEnd - offset);
            readEnd -= offset;
        }
    }

    private void enqueue(byte[] reply, SelectionKey key) {
        writeQueue.add(ByteBuffer.wrap(reply));
        key.interestOps(key.interestOps() | SelectionKey.OP_WRITE);
    }

    /** Returns false on write failure. */
    public boolean onWritable(SelectionKey key) {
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
        try {
            channel.close();
        } catch (IOException ignored) {
        }
    }
}
