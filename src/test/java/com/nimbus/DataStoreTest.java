package com.nimbus;

import com.nimbus.store.DataStore;
import com.nimbus.testing.TestKit;

import java.util.Optional;

import static com.nimbus.testing.TestKit.assertEquals;
import static com.nimbus.testing.TestKit.assertTrue;

public final class DataStoreTest {

    public static boolean run() {
        TestKit t = new TestKit();

        t.test("set then get returns value", () -> {
            DataStore store = new DataStore();
            store.set("a", "1");
            assertEquals(Optional.of("1"), store.get("a"));
        });

        t.test("get of missing key is empty", () -> {
            DataStore store = new DataStore();
            assertEquals(Optional.empty(), store.get("nope"));
        });

        t.test("expired key is invisible to get", () -> {
            DataStore store = new DataStore();
            store.set("temp", "x", System.currentTimeMillis() - 10);
            assertEquals(Optional.empty(), store.get("temp"));
        });

        t.test("ttl semantics: -2 missing, -1 no expiry, else remaining", () -> {
            DataStore store = new DataStore();
            assertEquals(-2L, store.ttl("missing"));
            store.set("forever", "v");
            assertEquals(-1L, store.ttl("forever"));
            store.set("timed", "v", System.currentTimeMillis() + 60_000);
            assertTrue(store.ttl("timed") >= 58, "remaining ttl should be near 60s");
        });

        t.test("delete removes and reports", () -> {
            DataStore store = new DataStore();
            store.set("gone", "v");
            assertTrue(store.delete("gone"), "delete existing returns true");
            assertTrue(!store.delete("gone"), "second delete returns false");
        });

        t.test("keys glob matching", () -> {
            DataStore store = new DataStore();
            store.set("user:1", "a");
            store.set("user:2", "b");
            store.set("order:1", "c");
            assertEquals(2, store.keys("user:*").size());
            assertEquals(3, store.keys("*").size());
        });

        t.test("reaper removes expired entries physically", () -> {
            DataStore store = new DataStore();
            store.set("dead", "v", System.currentTimeMillis() - 10);
            store.set("live", "v");
            store.reapExpired();
            assertEquals(1, store.size());
        });

        return t.report("DataStoreTest");
    }
}
