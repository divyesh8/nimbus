package com.nimbus;

import com.nimbus.protocol.RespDecoder;
import com.nimbus.protocol.RespWriter;
import com.nimbus.testing.TestKit;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static com.nimbus.testing.TestKit.assertEquals;
import static com.nimbus.testing.TestKit.assertTrue;

public final class RespCodecTest {

    public static boolean run() {
        TestKit t = new TestKit();

        t.test("decodes a complete RESP array", () -> {
            byte[] data = "*3\r\n$3\r\nSET\r\n$4\r\nname\r\n$7\r\ndivyesh\r\n".getBytes(StandardCharsets.UTF_8);
            RespDecoder.DecodeResult r = RespDecoder.tryDecode(data, 0, data.length);
            assertTrue(r != null, "should decode");
            assertEquals(List.of("SET", "name", "divyesh"), r.args);
            assertEquals(data.length, r.bytesConsumed);
        });

        t.test("returns null on partial command (split TCP packet)", () -> {
            byte[] data = "*3\r\n$3\r\nSET\r\n$4\r\nna".getBytes(StandardCharsets.UTF_8);
            assertTrue(RespDecoder.tryDecode(data, 0, data.length) == null, "partial must yield null");
        });

        t.test("decodes two pipelined commands sequentially", () -> {
            byte[] data = "*1\r\n$4\r\nPING\r\n*2\r\n$3\r\nGET\r\n$1\r\nx\r\n".getBytes(StandardCharsets.UTF_8);
            RespDecoder.DecodeResult first = RespDecoder.tryDecode(data, 0, data.length);
            assertEquals(List.of("PING"), first.args);
            RespDecoder.DecodeResult second = RespDecoder.tryDecode(data, first.bytesConsumed, data.length);
            assertEquals(List.of("GET", "x"), second.args);
        });

        t.test("decodes inline command (telnet style)", () -> {
            byte[] data = "SET greeting hello\r\n".getBytes(StandardCharsets.UTF_8);
            RespDecoder.DecodeResult r = RespDecoder.tryDecode(data, 0, data.length);
            assertEquals(List.of("SET", "greeting", "hello"), r.args);
        });

        t.test("bulk string round-trips through encode/decode", () -> {
            byte[] encoded = RespWriter.encodeCommand(List.of("SET", "k", "value with spaces"));
            RespDecoder.DecodeResult r = RespDecoder.tryDecode(encoded, 0, encoded.length);
            assertEquals(List.of("SET", "k", "value with spaces"), r.args);
        });

        t.test("null bulk string encodes as $-1", () -> {
            assertEquals("$-1\r\n", new String(RespWriter.bulkString(null), StandardCharsets.UTF_8));
        });

        return t.report("RespCodecTest");
    }
}
