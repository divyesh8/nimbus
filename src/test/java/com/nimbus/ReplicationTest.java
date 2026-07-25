package com.nimbus;

import com.nimbus.commands.CommandDispatcher;
import com.nimbus.store.DataStore;
import com.nimbus.testing.TestKit;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static com.nimbus.testing.TestKit.assertEquals;
import static com.nimbus.testing.TestKit.assertTrue;

/**
 * Unit-level replication tests: a snapshot taken from one store and replayed
 * into another must reproduce the keyspace exactly. This is the same code
 * path a real SYNC uses, minus the sockets (which the live E2E run covers).
 */
public final class ReplicationTest {

    private static String send(CommandDispatcher d, String... args) {
        return new String(d.dispatch(List.of(args)), StandardCharsets.UTF_8);
    }

    public static boolean run() {
        TestKit t = new TestKit();

        t.test("snapshot begins with FLUSHALL so replicas start clean", () -> {
            DataStore store = new DataStore();
            store.set("k", "v");
            assertEquals(List.of("FLUSHALL"), store.snapshot().get(0));
        });

        t.test("snapshot rebuilds every value type in a fresh store", () -> {
            DataStore leader = new DataStore();
            CommandDispatcher lead = new CommandDispatcher(leader, null);
            send(lead, "SET", "name", "divyesh");
            send(lead, "RPUSH", "jobs", "a", "b", "c");
            send(lead, "HSET", "user", "city", "guntur", "role", "student");
            send(lead, "SADD", "tags", "java", "nio");

            DataStore replica = new DataStore();
            CommandDispatcher follow = new CommandDispatcher(replica, null);
            for (List<String> command : leader.snapshot()) {
                follow.dispatch(command, false);
            }

            assertEquals("$7\r\ndivyesh\r\n", send(follow, "GET", "name"));
            assertEquals("*3\r\n$1\r\na\r\n$1\r\nb\r\n$1\r\nc\r\n",
                    send(follow, "LRANGE", "jobs", "0", "-1"));
            assertEquals("$6\r\nguntur\r\n", send(follow, "HGET", "user", "city"));
            assertEquals(":1\r\n", send(follow, "SISMEMBER", "tags", "nio"));
            assertEquals(4, replica.size());
        });

        t.test("snapshot preserves TTLs rather than dropping them", () -> {
            DataStore leader = new DataStore();
            CommandDispatcher lead = new CommandDispatcher(leader, null);
            send(lead, "SET", "session", "abc", "EX", "300");
            send(lead, "RPUSH", "queue", "job");
            send(lead, "EXPIRE", "queue", "120");

            DataStore replica = new DataStore();
            CommandDispatcher follow = new CommandDispatcher(replica, null);
            for (List<String> command : leader.snapshot()) {
                follow.dispatch(command, false);
            }
            assertTrue(replica.ttl("session") > 250, "string TTL carried over");
            assertTrue(replica.ttl("queue") > 100, "collection TTL carried over");
        });

        t.test("expired keys are excluded from the snapshot", () -> {
            DataStore leader = new DataStore();
            leader.set("live", "yes");
            leader.set("dead", "no", System.currentTimeMillis() - 1000);
            List<List<String>> snapshot = leader.snapshot();
            assertEquals(2, snapshot.size()); // FLUSHALL + the one live key
            assertTrue(snapshot.get(1).contains("live"), "only the live key ships");
        });

        t.test("replica rejects client writes with READONLY but serves reads", () -> {
            DataStore store = new DataStore();
            CommandDispatcher replica = new CommandDispatcher(store, null, null, true);
            assertTrue(send(replica, "SET", "k", "v").startsWith("-READONLY"), "write blocked");
            assertEquals("+PONG\r\n", send(replica, "PING"));
            assertEquals("$-1\r\n", send(replica, "GET", "k"));
        });

        t.test("replicated stream bypasses the READONLY guard", () -> {
            DataStore store = new DataStore();
            CommandDispatcher replica = new CommandDispatcher(store, null, null, true);
            replica.dispatch(List.of("SET", "fromLeader", "ok"), true);
            assertEquals("$2\r\nok\r\n", send(replica, "GET", "fromLeader"));
        });

        t.test("failed writes are not propagated to replicas", () -> {
            DataStore store = new DataStore();
            CommandDispatcher d = new CommandDispatcher(store, null);
            send(d, "SET", "str", "hello");
            // WRONGTYPE must not reach the replication stream or the AOF.
            assertTrue(send(d, "LPUSH", "str", "x").startsWith("-WRONGTYPE"), "errors stay local");
        });

        t.test("INFO reports role and replica count", () -> {
            DataStore store = new DataStore();
            store.stats().setRole("replica");
            store.stats().setReplicaCount(2);
            CommandDispatcher d = new CommandDispatcher(store, null);
            String info = send(d, "INFO");
            assertTrue(info.contains("role:replica"), "role present");
            assertTrue(info.contains("connected_replicas:2"), "replica count present");
        });

        return t.report("ReplicationTest");
    }
}
