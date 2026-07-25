package com.nimbus.cli;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Scanner;

/**
 * Interactive command-line client for Nimbus (replaces telnet, which Windows
 * doesn't ship by default). Encodes typed commands as RESP arrays, decodes
 * replies, and prints them redis-cli style.
 *
 * Usage: java com.nimbus.cli.NimbusCli [host] [port]
 */
public final class NimbusCli {

    public static void main(String[] args) throws IOException {
        String host = args.length > 0 ? args[0] : "127.0.0.1";
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 6380;

        try (Socket socket = new Socket(host, port);
             Scanner stdin = new Scanner(System.in)) {
            socket.setTcpNoDelay(true);
            OutputStream out = socket.getOutputStream();
            InputStream in = socket.getInputStream();
            System.out.println("connected to nimbus at " + host + ":" + port
                    + "  (type commands, 'exit' to quit)");

            while (true) {
                System.out.print(host + ":" + port + "> ");
                if (!stdin.hasNextLine()) break;
                String line = stdin.nextLine().trim();
                if (line.isEmpty()) continue;
                if (line.equalsIgnoreCase("exit") || line.equalsIgnoreCase("quit")) break;

                out.write(encode(tokenize(line)));
                out.flush();
                System.out.println(readReply(in));
            }
        } catch (IOException e) {
            System.err.println("connection failed: " + e.getMessage());
            System.exit(1);
        }
    }

    /** Splits on spaces but keeps "quoted strings" together, so values can contain spaces. */
    private static List<String> tokenize(String line) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (char c : line.toCharArray()) {
            if (c == '"') {
                inQuotes = !inQuotes;
            } else if (c == ' ' && !inQuotes) {
                if (current.length() > 0) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
            } else {
                current.append(c);
            }
        }
        if (current.length() > 0) tokens.add(current.toString());
        return tokens;
    }

    private static byte[] encode(List<String> args) {
        StringBuilder sb = new StringBuilder("*").append(args.size()).append("\r\n");
        for (String arg : args) {
            byte[] bytes = arg.getBytes(StandardCharsets.UTF_8);
            sb.append('$').append(bytes.length).append("\r\n").append(arg).append("\r\n");
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String readReply(InputStream in) throws IOException {
        int type = in.read();
        if (type < 0) throw new IOException("server closed connection");
        return switch (type) {
            case '+' -> readLine(in);
            case '-' -> "(error) " + readLine(in);
            case ':' -> "(integer) " + readLine(in);
            case '$' -> readBulk(in);
            case '*' -> readArray(in);
            default -> throw new IOException("unknown reply type: " + (char) type);
        };
    }

    private static String readBulk(InputStream in) throws IOException {
        int len = Integer.parseInt(readLine(in));
        if (len < 0) return "(nil)";
        byte[] body = in.readNBytes(len);
        in.readNBytes(2); // trailing \r\n
        return "\"" + new String(body, StandardCharsets.UTF_8) + "\"";
    }

    private static String readArray(InputStream in) throws IOException {
        int count = Integer.parseInt(readLine(in));
        if (count <= 0) return "(empty list)";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < count; i++) {
            if (i > 0) sb.append('\n');
            sb.append(i + 1).append(") ").append(readReply(in));
        }
        return sb.toString();
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\r') {
                in.read(); // consume \n
                return sb.toString();
            }
            sb.append((char) b);
        }
        throw new IOException("server closed connection");
    }
}
