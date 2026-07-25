package com.nimbus.replication;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Replica-side connector. Connects to the leader, sends SYNC, then reads
 * the endless stream of RESP command arrays (snapshot first, then live
 * writes) and hands each to the applier. On any failure it reconnects
 * after a short delay and performs a fresh full sync.
 *
 * The applier must be thread-safe hand-off only (this thread never touches
 * the DataStore directly) — NimbusServer queues commands onto the reactor
 * thread, preserving the single-mutator invariant.
 */
public final class ReplicaLink implements Runnable {

    private final String leaderHost;
    private final int leaderPort;
    private final Consumer<List<String>> applier;

    public ReplicaLink(String leaderHost, int leaderPort, Consumer<List<String>> applier) {
        this.leaderHost = leaderHost;
        this.leaderPort = leaderPort;
        this.applier = applier;
    }

    @Override
    public void run() {
        while (true) {
            try (Socket socket = new Socket(leaderHost, leaderPort)) {
                socket.setTcpNoDelay(true);
                OutputStream out = socket.getOutputStream();
                out.write("*1\r\n$4\r\nSYNC\r\n".getBytes(StandardCharsets.US_ASCII));
                out.flush();
                System.out.println("[nimbus] replica synced to " + leaderHost + ":" + leaderPort);
                InputStream in = new BufferedInputStream(socket.getInputStream(), 1 << 16);
                while (true) {
                    applier.accept(readCommand(in));
                }
            } catch (IOException e) {
                System.out.println("[nimbus] replication link lost (" + e.getMessage()
                        + "), retrying in 2s");
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException ie) {
                    return;
                }
            }
        }
    }

    /** Blocking read of one RESP array-of-bulk-strings command. */
    private static List<String> readCommand(InputStream in) throws IOException {
        expect(in, '*');
        int count = (int) readLong(in);
        List<String> args = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            expect(in, '$');
            int len = (int) readLong(in);
            byte[] body = in.readNBytes(len);
            if (body.length != len) throw new IOException("truncated stream");
            in.readNBytes(2);
            args.add(new String(body, StandardCharsets.UTF_8));
        }
        return args;
    }

    private static void expect(InputStream in, char marker) throws IOException {
        int b = in.read();
        if (b < 0) throw new IOException("leader closed connection");
        if (b != marker) throw new IOException("expected '" + marker + "', got '" + (char) b + "'");
    }

    private static long readLong(InputStream in) throws IOException {
        long value = 0;
        int b;
        while ((b = in.read()) != -1 && b != '\r') {
            value = value * 10 + (b - '0');
        }
        in.read(); // \n
        return value;
    }
}
