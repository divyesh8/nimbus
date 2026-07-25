package com.nimbus.client;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Small blocking RESP client used by the dashboard (and reusable by any
 * Java program that wants to talk to Nimbus). Replies map to Java types:
 * simple/bulk string -> String, integer -> Long, array -> List<Object>,
 * nil -> null. Server error replies raise RespError.
 */
public final class RespClient implements AutoCloseable {

    public static final class RespError extends IOException {
        public RespError(String message) {
            super(message);
        }
    }

    private final Socket socket;
    private final InputStream in;
    private final OutputStream out;

    public RespClient(String host, int port) throws IOException {
        this.socket = new Socket(host, port);
        this.socket.setTcpNoDelay(true);
        this.in = socket.getInputStream();
        this.out = socket.getOutputStream();
    }

    public synchronized Object command(String... args) throws IOException {
        StringBuilder sb = new StringBuilder("*").append(args.length).append("\r\n");
        for (String arg : args) {
            byte[] bytes = arg.getBytes(StandardCharsets.UTF_8);
            sb.append('$').append(bytes.length).append("\r\n").append(arg).append("\r\n");
        }
        out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        out.flush();
        return readReply();
    }

    private Object readReply() throws IOException {
        int type = in.read();
        if (type < 0) throw new IOException("server closed connection");
        return switch (type) {
            case '+' -> readLine();
            case '-' -> throw new RespError(readLine());
            case ':' -> Long.parseLong(readLine());
            case '$' -> readBulk();
            case '*' -> readArray();
            default -> throw new IOException("unknown reply type: " + (char) type);
        };
    }

    private String readBulk() throws IOException {
        int len = Integer.parseInt(readLine());
        if (len < 0) return null;
        byte[] body = in.readNBytes(len);
        in.readNBytes(2);
        return new String(body, StandardCharsets.UTF_8);
    }

    private List<Object> readArray() throws IOException {
        int count = Integer.parseInt(readLine());
        List<Object> elements = new ArrayList<>(Math.max(0, count));
        for (int i = 0; i < count; i++) {
            elements.add(readReply());
        }
        return elements;
    }

    private String readLine() throws IOException {
        StringBuilder sb = new StringBuilder();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\r') {
                in.read();
                return sb.toString();
            }
            sb.append((char) b);
        }
        throw new IOException("server closed connection");
    }

    @Override
    public void close() {
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }
}
