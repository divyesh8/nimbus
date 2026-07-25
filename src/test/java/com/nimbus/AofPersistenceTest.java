package com.nimbus;

import com.nimbus.commands.CommandDispatcher;
import com.nimbus.persistence.AofReplayer;
import com.nimbus.persistence.AofWriter;
import com.nimbus.store.DataStore;
import com.nimbus.testing.TestKit;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static com.nimbus.testing.TestKit.assertEquals;
import static com.nimbus.testing.TestKit.assertTrue;

public final class AofPersistenceTest {

    public static boolean run() {
        TestKit t = new TestKit();

        t.test("writes are replayed into a fresh store", () -> {
            Path aof = tempAof();
            DataStore original = new DataStore();
            try (AofWriter writer = new AofWriter(aof)) {
                CommandDispatcher dispatcher = new CommandDispatcher(original, writer);
                dispatcher.dispatch(List.of("SET", "name", "divyesh"));
                dispatcher.dispatch(List.of("SET", "city", "guntur"));
                dispatcher.dispatch(List.of("DEL", "city"));
            }
            DataStore recovered = new DataStore();
            int replayed = AofReplayer.replay(aof, new CommandDispatcher(recovered, null));
            assertEquals(3, replayed);
            assertEquals(Optional.of("divyesh"), recovered.get("name"));
            assertEquals(Optional.empty(), recovered.get("city"));
        });

        t.test("reads are NOT logged to the AOF", () -> {
            Path aof = tempAof();
            DataStore store = new DataStore();
            try (AofWriter writer = new AofWriter(aof)) {
                CommandDispatcher dispatcher = new CommandDispatcher(store, writer);
                dispatcher.dispatch(List.of("SET", "k", "v"));
                dispatcher.dispatch(List.of("GET", "k"));
                dispatcher.dispatch(List.of("KEYS", "*"));
            }
            DataStore recovered = new DataStore();
            assertEquals(1, AofReplayer.replay(aof, new CommandDispatcher(recovered, null)));
        });

        t.test("truncated tail (crash mid-append) is tolerated", () -> {
            Path aof = tempAof();
            DataStore store = new DataStore();
            try (AofWriter writer = new AofWriter(aof)) {
                CommandDispatcher dispatcher = new CommandDispatcher(store, writer);
                dispatcher.dispatch(List.of("SET", "safe", "yes"));
            }
            try {
                byte[] full = Files.readAllBytes(aof);
                byte[] torn = new byte[full.length + 10];
                System.arraycopy(full, 0, torn, 0, full.length);
                System.arraycopy("*3\r\n$3\r\nSET\r\n".getBytes(), 0, torn, full.length, 10);
                Files.write(aof, torn);
            } catch (IOException e) {
                throw new AssertionError(e);
            }
            DataStore recovered = new DataStore();
            int replayed = AofReplayer.replay(aof, new CommandDispatcher(recovered, null));
            assertEquals(1, replayed);
            assertEquals(Optional.of("yes"), recovered.get("safe"));
        });

        t.test("EVERYSEC policy still persists everything by close()", () -> {
            Path aof = tempAof();
            DataStore store = new DataStore();
            try (AofWriter writer = new AofWriter(aof, AofWriter.FsyncPolicy.EVERYSEC)) {
                CommandDispatcher dispatcher = new CommandDispatcher(store, writer);
                dispatcher.dispatch(List.of("SET", "fast", "path"));
            }
            DataStore recovered = new DataStore();
            assertEquals(1, AofReplayer.replay(aof, new CommandDispatcher(recovered, null)));
            assertEquals(Optional.of("path"), recovered.get("fast"));
        });

        t.test("missing AOF file replays zero commands", () -> {
            DataStore store = new DataStore();
            int replayed = AofReplayer.replay(Path.of("out/test-data/does-not-exist.aof"),
                    new CommandDispatcher(store, null));
            assertEquals(0, replayed);
            assertTrue(store.size() == 0, "store stays empty");
        });

        return t.report("AofPersistenceTest");
    }

    private static Path tempAof() {
        try {
            Path dir = Path.of("out", "test-data");
            Files.createDirectories(dir);
            return Files.createTempFile(dir, "test", ".aof");
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }
}
