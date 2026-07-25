package com.nimbus.protocol;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

public final class RespWriter {

    private RespWriter() {
    }

    public static byte[] simpleString(String s) {
        return ("+" + s + "\r\n").getBytes(StandardCharsets.UTF_8);
    }

    public static byte[] error(String s) {
        return ("-" + s + "\r\n").getBytes(StandardCharsets.UTF_8);
    }

    public static byte[] integer(long n) {
        return (":" + n + "\r\n").getBytes(StandardCharsets.UTF_8);
    }

    public static byte[] bulkString(String s) {
        if (s == null) {
            return "$-1\r\n".getBytes(StandardCharsets.UTF_8);
        }
        byte[] body = s.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream(body.length + 16);
        out.writeBytes(("$" + body.length + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.writeBytes(body);
        out.writeBytes(new byte[]{'\r', '\n'});
        return out.toByteArray();
    }

    public static byte[] array(List<byte[]> elements) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(("*" + elements.size() + "\r\n").getBytes(StandardCharsets.UTF_8));
        for (byte[] element : elements) {
            out.writeBytes(element);
        }
        return out.toByteArray();
    }

    /** Encodes a command as a RESP array of bulk strings — reused by the AOF writer/replayer. */
    public static byte[] encodeCommand(List<String> args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(("*" + args.size() + "\r\n").getBytes(StandardCharsets.UTF_8));
        for (String arg : args) {
            out.writeBytes(bulkString(arg));
        }
        return out.toByteArray();
    }
}
