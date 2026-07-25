package com.nimbus;

import com.nimbus.commands.CommandDispatcher;
import com.nimbus.persistence.AofReplayer;
import com.nimbus.persistence.AofWriter;
import com.nimbus.store.DataStore;
import com.nimbus.testing.TestKit;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static com.nimbus.testing.TestKit.assertEquals;
import static com.nimbus.testing.TestKit.assertTrue;

public final class TypedCommandsTest {

    private static String send(CommandDispatcher d, String... args) {
        return new String(d.dispatch(List.of(args)), StandardCharsets.UTF_8);
    }

    public static boolean run() {
        TestKit t = new TestKit();

        t.test("LPUSH prepends in argument order, LRANGE reads back", () -> {
            CommandDispatcher d = new CommandDispatcher(new DataStore(), null);
            assertEquals(":3\r\n", send(d, "LPUSH", "q", "a", "b", "c"));
            // LPUSH a b c => head is c, then b, then a (Redis semantics)
            assertEquals("*3\r\n$1\r\nc\r\n$1\r\nb\r\n$1\r\na\r\n", send(d, "LRANGE", "q", "0", "-1"));
        });

        t.test("RPUSH + LPOP/RPOP work both ends, empty list key disappears", () -> {
            CommandDispatcher d = new CommandDispatcher(new DataStore(), null);
            send(d, "RPUSH", "q", "1", "2", "3");
            assertEquals("$1\r\n1\r\n", send(d, "LPOP", "q"));
            assertEquals("$1\r\n3\r\n", send(d, "RPOP", "q"));
            assertEquals("$1\r\n2\r\n", send(d, "LPOP", "q"));
            assertEquals(":0\r\n", send(d, "EXISTS", "q"));
            assertEquals("$-1\r\n", send(d, "LPOP", "q"));
        });

        t.test("LRANGE negative indexes clamp like Redis", () -> {
            CommandDispatcher d = new CommandDispatcher(new DataStore(), null);
            send(d, "RPUSH", "q", "a", "b", "c", "d");
            assertEquals("*2\r\n$1\r\nc\r\n$1\r\nd\r\n", send(d, "LRANGE", "q", "-2", "-1"));
            assertEquals("*0\r\n", send(d, "LRANGE", "q", "5", "9"));
        });

        t.test("HSET counts new fields, HGET/HGETALL/HLEN agree", () -> {
            CommandDispatcher d = new CommandDispatcher(new DataStore(), null);
            assertEquals(":2\r\n", send(d, "HSET", "user", "name", "divyesh", "city", "guntur"));
            assertEquals(":0\r\n", send(d, "HSET", "user", "name", "kolli"));
            assertEquals("$5\r\nkolli\r\n", send(d, "HGET", "user", "name"));
            assertEquals(":2\r\n", send(d, "HLEN", "user"));
            assertTrue(send(d, "HGETALL", "user").startsWith("*4\r\n"), "flat field/value array");
        });

        t.test("HDEL removes fields; empty hash key disappears", () -> {
            CommandDispatcher d = new CommandDispatcher(new DataStore(), null);
            send(d, "HSET", "h", "a", "1", "b", "2");
            assertEquals(":2\r\n", send(d, "HDEL", "h", "a", "b", "ghost"));
            assertEquals(":0\r\n", send(d, "EXISTS", "h"));
        });

        t.test("SADD dedupes, SISMEMBER/SCARD/SREM behave", () -> {
            CommandDispatcher d = new CommandDispatcher(new DataStore(), null);
            assertEquals(":2\r\n", send(d, "SADD", "tags", "java", "nio", "java"));
            assertEquals(":1\r\n", send(d, "SISMEMBER", "tags", "java"));
            assertEquals(":0\r\n", send(d, "SISMEMBER", "tags", "python"));
            assertEquals(":2\r\n", send(d, "SCARD", "tags"));
            send(d, "SREM", "tags", "java", "nio");
            assertEquals(":0\r\n", send(d, "EXISTS", "tags"));
        });

        t.test("INCR from nothing, INCRBY, DECR; TTL preserved", () -> {
            DataStore store = new DataStore();
            CommandDispatcher d = new CommandDispatcher(store, null);
            assertEquals(":1\r\n", send(d, "INCR", "hits"));
            assertEquals(":11\r\n", send(d, "INCRBY", "hits", "10"));
            assertEquals(":10\r\n", send(d, "DECR", "hits"));
            send(d, "SET", "counted", "5", "EX", "100");
            send(d, "INCR", "counted");
            assertTrue(store.ttl("counted") > 0, "INCR must preserve TTL");
        });

        t.test("INCR on non-numeric value errors without crashing", () -> {
            CommandDispatcher d = new CommandDispatcher(new DataStore(), null);
            send(d, "SET", "word", "hello");
            assertTrue(send(d, "INCR", "word").startsWith("-ERR"), "should reply -ERR");
        });

        t.test("WRONGTYPE error when list op hits a string key", () -> {
            CommandDispatcher d = new CommandDispatcher(new DataStore(), null);
            send(d, "SET", "s", "plain");
            assertTrue(send(d, "LPUSH", "s", "x").startsWith("-WRONGTYPE"), "expects -WRONGTYPE");
            assertTrue(send(d, "HSET", "s", "f", "v").startsWith("-WRONGTYPE"), "expects -WRONGTYPE");
            assertTrue(send(d, "SADD", "s", "m").startsWith("-WRONGTYPE"), "expects -WRONGTYPE");
        });

        t.test("TYPE reports each kind", () -> {
            CommandDispatcher d = new CommandDispatcher(new DataStore(), null);
            send(d, "SET", "s", "v");
            send(d, "LPUSH", "l", "v");
            send(d, "HSET", "h", "f", "v");
            send(d, "SADD", "z", "v");
            assertEquals("+string\r\n", send(d, "TYPE", "s"));
            assertEquals("+list\r\n", send(d, "TYPE", "l"));
            assertEquals("+hash\r\n", send(d, "TYPE", "h"));
            assertEquals("+set\r\n", send(d, "TYPE", "z"));
            assertEquals("+none\r\n", send(d, "TYPE", "missing"));
        });

        t.test("INFO reports uptime, command count, and key count", () -> {
            CommandDispatcher d = new CommandDispatcher(new DataStore(), null);
            send(d, "SET", "k", "v");
            String info = send(d, "INFO");
            assertTrue(info.contains("total_commands_processed:"), "has command counter");
            assertTrue(info.contains("uptime_seconds:"), "has uptime");
            assertTrue(info.contains("keys:1"), "counts the one key");
        });

        t.test("typed writes survive AOF replay", () -> {
            Path aof = tempAof();
            DataStore original = new DataStore();
            try (AofWriter writer = new AofWriter(aof)) {
                CommandDispatcher d = new CommandDispatcher(original, writer);
                send(d, "RPUSH", "queue", "job1", "job2");
                send(d, "HSET", "user", "name", "divyesh");
                send(d, "SADD", "tags", "java");
                send(d, "INCR", "hits");
                send(d, "LPOP", "queue");
            }
            DataStore recovered = new DataStore();
            CommandDispatcher r = new CommandDispatcher(recovered, null);
            AofReplayer.replay(aof, r);
            assertEquals("*1\r\n$4\r\njob2\r\n", send(r, "LRANGE", "queue", "0", "-1"));
            assertEquals("$7\r\ndivyesh\r\n", send(r, "HGET", "user", "name"));
            assertEquals(":1\r\n", send(r, "SISMEMBER", "tags", "java"));
            assertEquals("$1\r\n1\r\n", send(r, "GET", "hits"));
        });

        return t.report("TypedCommandsTest");
    }

    private static Path tempAof() {
        try {
            Path dir = Path.of("out", "test-data");
            Files.createDirectories(dir);
            return Files.createTempFile(dir, "typed", ".aof");
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }
}
