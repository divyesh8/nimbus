package com.nimbus.protocol;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Incremental decoder for RESP (REdis Serialization Protocol).
 * Every method takes an absolute offset into a shared byte array and a limit
 * (the total number of valid bytes currently available), so callers can feed
 * partially-received TCP data without ever copying the buffer.
 */
public final class RespDecoder {

    public static final class DecodeResult {
        public final List<String> args;
        public final int bytesConsumed;

        DecodeResult(List<String> args, int bytesConsumed) {
            this.args = args;
            this.bytesConsumed = bytesConsumed;
        }
    }

    private RespDecoder() {
    }

    /** Returns null when [offset, limit) does not yet contain a full command. */
    public static DecodeResult tryDecode(byte[] data, int offset, int limit) {
        if (offset >= limit) return null;
        if (data[offset] == '*') {
            return decodeArray(data, offset, limit);
        }
        return decodeInline(data, offset, limit);
    }

    private static DecodeResult decodeArray(byte[] data, int offset, int limit) {
        int crlf = findCrlf(data, offset, limit);
        if (crlf < 0) return null;
        int count = parseInt(data, offset + 1, crlf, "invalid multibulk length");
        int pos = crlf + 2;
        if (count <= 0) return new DecodeResult(List.of(), pos - offset);

        List<String> args = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            if (pos >= limit) return null;
            if (data[pos] != '$') {
                throw new ProtocolException("expected '$', got '" + (char) data[pos] + "'");
            }
            int lenCrlf = findCrlf(data, pos, limit);
            if (lenCrlf < 0) return null;
            int strLen = parseInt(data, pos + 1, lenCrlf, "invalid bulk length");
            int strStart = lenCrlf + 2;
            int strEnd = strStart + strLen;
            if (strEnd + 2 > limit) return null;
            args.add(new String(data, strStart, strLen, StandardCharsets.UTF_8));
            pos = strEnd + 2;
        }
        return new DecodeResult(args, pos - offset);
    }

    /** Supports plain "SET foo bar\r\n" style input so telnet/manual testing works too. */
    private static DecodeResult decodeInline(byte[] data, int offset, int limit) {
        int crlf = findCrlf(data, offset, limit);
        int lineEnd;
        int consumedEnd;
        if (crlf >= 0) {
            lineEnd = crlf;
            consumedEnd = crlf + 2;
        } else {
            int nl = indexOf(data, (byte) '\n', offset, limit);
            if (nl < 0) return null;
            lineEnd = nl;
            consumedEnd = nl + 1;
        }
        String line = new String(data, offset, lineEnd - offset, StandardCharsets.UTF_8).trim();
        if (line.isEmpty()) {
            return new DecodeResult(List.of(), consumedEnd - offset);
        }
        List<String> args = new ArrayList<>();
        for (String token : line.split("\\s+")) {
            args.add(token);
        }
        return new DecodeResult(args, consumedEnd - offset);
    }

    private static int parseInt(byte[] data, int from, int to, String errorMessage) {
        try {
            return Integer.parseInt(new String(data, from, to - from, StandardCharsets.US_ASCII));
        } catch (NumberFormatException e) {
            throw new ProtocolException(errorMessage);
        }
    }

    private static int findCrlf(byte[] data, int from, int limit) {
        for (int i = from; i < limit - 1; i++) {
            if (data[i] == '\r' && data[i + 1] == '\n') return i;
        }
        return -1;
    }

    private static int indexOf(byte[] data, byte target, int from, int limit) {
        for (int i = from; i < limit; i++) {
            if (data[i] == target) return i;
        }
        return -1;
    }
}
