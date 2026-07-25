package com.nimbus.bench;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;

/**
 * Load generator for Nimbus: N worker threads, each with its own TCP
 * connection, firing SET then GET workloads with configurable pipelining
 * (send a batch of commands, then read the batch of replies — the same
 * technique redis-benchmark's -P flag uses). Reports throughput and
 * latency percentiles.
 *
 * Usage: java com.nimbus.bench.NimbusBench [host] [port] [ops] [threads] [valueSize] [pipeline]
 */
public final class NimbusBench {

    public static void main(String[] args) throws Exception {
        String host = arg(args, 0, "127.0.0.1");
        int port = Integer.parseInt(arg(args, 1, "6380"));
        int totalOps = Integer.parseInt(arg(args, 2, "50000"));
        int threads = Integer.parseInt(arg(args, 3, "4"));
        int valueSize = Integer.parseInt(arg(args, 4, "64"));
        int pipeline = Integer.parseInt(arg(args, 5, "25"));

        System.out.printf("nimbus-bench: %d ops, %d connections, %d-byte values, pipeline %d%n",
                totalOps, threads, valueSize, pipeline);

        // Dedicated-server assumption: clear the keyspace so runs are comparable.
        try (Worker admin = new Worker(host, port, 0, 0, valueSize, 1, false)) {
            admin.flushAll();
        }

        runPhase("SET", host, port, totalOps, threads, valueSize, pipeline, true);
        runPhase("GET", host, port, totalOps, threads, valueSize, pipeline, false);
    }

    private static void runPhase(String name, String host, int port, int totalOps,
                                 int threads, int valueSize, int pipeline, boolean isSet)
            throws Exception {
        List<Worker> workers = new ArrayList<>();
        int perThread = totalOps / threads;
        for (int i = 0; i < threads; i++) {
            workers.add(new Worker(host, port, i, perThread, valueSize, pipeline, isSet));
        }
        CountDownLatch done = new CountDownLatch(threads);
        long t0 = System.nanoTime();
        for (Worker worker : workers) {
            Thread thread = new Thread(() -> {
                try {
                    worker.run();
                } catch (IOException e) {
                    System.err.println("worker failed: " + e.getMessage());
                } finally {
                    done.countDown();
                }
            }, "bench-" + name + "-" + workers.indexOf(worker));
            thread.start();
        }
        done.await();
        long elapsedNanos = System.nanoTime() - t0;

        long[] latencies = mergeLatencies(workers);
        Arrays.sort(latencies);
        double seconds = elapsedNanos / 1e9;
        long opsDone = (long) perThread * threads;
        System.out.printf("%-4s  %,9d ops in %6.2fs  ->  %,10.0f ops/sec   "
                        + "lat(us): p50=%d p95=%d p99=%d%n",
                name, opsDone, seconds, opsDone / seconds,
                percentile(latencies, 50), percentile(latencies, 95), percentile(latencies, 99));
        for (Worker worker : workers) {
            worker.close();
        }
    }

    private static long[] mergeLatencies(List<Worker> workers) {
        int total = 0;
        for (Worker worker : workers) total += worker.latencyCount;
        long[] merged = new long[total];
        int at = 0;
        for (Worker worker : workers) {
            System.arraycopy(worker.latenciesMicros, 0, merged, at, worker.latencyCount);
            at += worker.latencyCount;
        }
        return merged;
    }

    /** Per-op latency in microseconds; with pipelining, batch time divided by batch size. */
    private static long percentile(long[] sorted, int p) {
        if (sorted.length == 0) return 0;
        return sorted[Math.min(sorted.length - 1, sorted.length * p / 100)];
    }

    private static String arg(String[] args, int i, String fallback) {
        return args.length > i ? args[i] : fallback;
    }

    private static final class Worker implements AutoCloseable {
        final Socket socket;
        final InputStream in;
        final OutputStream out;
        final int id;
        final int count;
        final int pipeline;
        final boolean isSet;
        final byte[] value;
        final long[] latenciesMicros;
        int latencyCount = 0;

        Worker(String host, int port, int id, int count, int valueSize,
               int pipeline, boolean isSet) throws IOException {
            this.socket = new Socket(host, port);
            this.socket.setTcpNoDelay(true);
            this.in = new BufferedInputStream(socket.getInputStream(), 1 << 16);
            this.out = new BufferedOutputStream(socket.getOutputStream(), 1 << 16);
            this.id = id;
            this.count = count;
            this.pipeline = pipeline;
            this.isSet = isSet;
            byte[] v = new byte[valueSize];
            Arrays.fill(v, (byte) 'x');
            this.value = v;
            this.latenciesMicros = new long[count];
        }

        void run() throws IOException {
            int sent = 0;
            while (sent < count) {
                int batch = Math.min(pipeline, count - sent);
                ByteArrayOutputStream buf = new ByteArrayOutputStream(batch * 64);
                for (int i = 0; i < batch; i++) {
                    String key = "bench:" + id + ":" + (sent + i);
                    if (isSet) {
                        writeCommand(buf, "SET", key, new String(value, StandardCharsets.US_ASCII));
                    } else {
                        writeCommand(buf, "GET", key);
                    }
                }
                long t0 = System.nanoTime();
                out.write(buf.toByteArray());
                out.flush();
                for (int i = 0; i < batch; i++) {
                    skipReply();
                }
                long perOpMicros = (System.nanoTime() - t0) / 1000 / batch;
                for (int i = 0; i < batch; i++) {
                    latenciesMicros[latencyCount++] = perOpMicros;
                }
                sent += batch;
            }
        }

        void flushAll() throws IOException {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            writeCommand(buf, "FLUSHALL");
            out.write(buf.toByteArray());
            out.flush();
            skipReply();
        }

        static void writeCommand(ByteArrayOutputStream buf, String... parts) {
            buf.writeBytes(("*" + parts.length + "\r\n").getBytes(StandardCharsets.US_ASCII));
            for (String part : parts) {
                byte[] bytes = part.getBytes(StandardCharsets.UTF_8);
                buf.writeBytes(("$" + bytes.length + "\r\n").getBytes(StandardCharsets.US_ASCII));
                buf.writeBytes(bytes);
                buf.writeBytes(new byte[]{'\r', '\n'});
            }
        }

        /** Reads and discards one RESP reply of any type. */
        void skipReply() throws IOException {
            int type = in.read();
            if (type < 0) throw new IOException("connection closed mid-benchmark");
            switch (type) {
                case '+', '-', ':' -> skipLine();
                case '$' -> {
                    int len = Integer.parseInt(readLine());
                    if (len >= 0) {
                        in.skipNBytes(len + 2);
                    }
                }
                case '*' -> {
                    int n = Integer.parseInt(readLine());
                    for (int i = 0; i < n; i++) {
                        skipReply();
                    }
                }
                default -> throw new IOException("bad reply type: " + (char) type);
            }
        }

        void skipLine() throws IOException {
            int b;
            while ((b = in.read()) != -1 && b != '\n') {
                // consume
            }
        }

        String readLine() throws IOException {
            StringBuilder sb = new StringBuilder(16);
            int b;
            while ((b = in.read()) != -1) {
                if (b == '\r') {
                    in.read();
                    break;
                }
                sb.append((char) b);
            }
            return sb.toString();
        }

        @Override
        public void close() {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }
}
