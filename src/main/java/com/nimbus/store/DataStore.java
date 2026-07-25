package com.nimbus.store;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * In-memory keyspace supporting Redis's core value types: string, list,
 * hash, and set. A key holds exactly one type; using a key as the wrong
 * type raises WrongTypeException (Redis's WRONGTYPE error).
 *
 * Expiry is lazy (checked on access) plus an active background reaper,
 * the same two-pronged strategy Redis itself uses.
 *
 * Threading: command execution happens on the single reactor thread, so
 * the inner collections need no locking; the reaper thread only removes
 * whole entries from the (concurrent) map, never mutates collections.
 */
public final class DataStore {

    public enum ValueType { STRING, LIST, HASH, SET }

    public static final class WrongTypeException extends RuntimeException {
        public WrongTypeException() {
            super("WRONGTYPE Operation against a key holding the wrong kind of value");
        }
    }

    private static final class Entry {
        final ValueType type;
        final Object value;
        volatile long expiresAtMillis;

        Entry(ValueType type, Object value, long expiresAtMillis) {
            this.type = type;
            this.value = value;
            this.expiresAtMillis = expiresAtMillis;
        }

        boolean isExpired(long now) {
            return expiresAtMillis != 0 && now >= expiresAtMillis;
        }
    }

    private final ConcurrentHashMap<String, Entry> map = new ConcurrentHashMap<>();
    private final ServerStats stats = new ServerStats();

    public ServerStats stats() {
        return stats;
    }

    /** Returns the entry if present and unexpired, physically removing expired ones. */
    private Entry live(String key) {
        Entry entry = map.get(key);
        if (entry == null) return null;
        if (entry.isExpired(System.currentTimeMillis())) {
            map.remove(key, entry);
            return null;
        }
        return entry;
    }

    private Entry typed(String key, ValueType required) {
        Entry entry = live(key);
        if (entry != null && entry.type != required) {
            throw new WrongTypeException();
        }
        return entry;
    }

    // ---- strings ----

    public void set(String key, String value) {
        set(key, value, 0);
    }

    /** expiresAtMillis == 0 means "no expiry". */
    public void set(String key, String value, long expiresAtMillis) {
        map.put(key, new Entry(ValueType.STRING, value, expiresAtMillis));
    }

    public Optional<String> get(String key) {
        Entry entry = typed(key, ValueType.STRING);
        return entry == null ? Optional.empty() : Optional.of((String) entry.value);
    }

    /** INCR/DECR: parses the stored string as a long. Preserves any TTL, like Redis. */
    public long increment(String key, long delta) {
        Entry entry = typed(key, ValueType.STRING);
        long current = 0;
        long expiry = 0;
        if (entry != null) {
            try {
                current = Long.parseLong((String) entry.value);
            } catch (NumberFormatException e) {
                throw new NumberFormatException("value is not an integer or out of range");
            }
            expiry = entry.expiresAtMillis;
        }
        long next = current + delta;
        map.put(key, new Entry(ValueType.STRING, Long.toString(next), expiry));
        return next;
    }

    // ---- lists ----

    @SuppressWarnings("unchecked")
    public LinkedList<String> list(String key, boolean createIfMissing) {
        Entry entry = typed(key, ValueType.LIST);
        if (entry == null) {
            if (!createIfMissing) return null;
            LinkedList<String> fresh = new LinkedList<>();
            map.put(key, new Entry(ValueType.LIST, fresh, 0));
            return fresh;
        }
        return (LinkedList<String>) entry.value;
    }

    // ---- hashes ----

    @SuppressWarnings("unchecked")
    public Map<String, String> hash(String key, boolean createIfMissing) {
        Entry entry = typed(key, ValueType.HASH);
        if (entry == null) {
            if (!createIfMissing) return null;
            Map<String, String> fresh = new LinkedHashMap<>();
            map.put(key, new Entry(ValueType.HASH, fresh, 0));
            return fresh;
        }
        return (Map<String, String>) entry.value;
    }

    // ---- sets ----

    @SuppressWarnings("unchecked")
    public Set<String> setValue(String key, boolean createIfMissing) {
        Entry entry = typed(key, ValueType.SET);
        if (entry == null) {
            if (!createIfMissing) return null;
            Set<String> fresh = new LinkedHashSet<>();
            map.put(key, new Entry(ValueType.SET, fresh, 0));
            return fresh;
        }
        return (Set<String>) entry.value;
    }

    /** Redis removes a collection key entirely once it becomes empty. */
    public void removeIfEmpty(String key) {
        Entry entry = live(key);
        if (entry == null) return;
        boolean empty = switch (entry.type) {
            case LIST -> ((LinkedList<?>) entry.value).isEmpty();
            case HASH -> ((Map<?, ?>) entry.value).isEmpty();
            case SET -> ((Set<?>) entry.value).isEmpty();
            case STRING -> false;
        };
        if (empty) map.remove(key);
    }

    // ---- keyspace ----

    public String typeOf(String key) {
        Entry entry = live(key);
        return entry == null ? "none" : entry.type.name().toLowerCase();
    }

    public boolean delete(String key) {
        return map.remove(key) != null;
    }

    public boolean exists(String key) {
        return live(key) != null;
    }

    public boolean expire(String key, long ttlSeconds) {
        Entry entry = live(key);
        if (entry == null) return false;
        entry.expiresAtMillis = System.currentTimeMillis() + ttlSeconds * 1000;
        return true;
    }

    /** Redis TTL semantics: -2 = key missing, -1 = key exists with no expiry, else seconds left. */
    public long ttl(String key) {
        Entry entry = live(key);
        if (entry == null) return -2;
        if (entry.expiresAtMillis == 0) return -1;
        return Math.max(0, (entry.expiresAtMillis - System.currentTimeMillis()) / 1000);
    }

    public List<String> keys(String pattern) {
        Pattern regex = globToRegex(pattern);
        long now = System.currentTimeMillis();
        List<String> result = new ArrayList<>();
        for (Map.Entry<String, Entry> entry : map.entrySet()) {
            if (entry.getValue().isExpired(now)) continue;
            if (regex.matcher(entry.getKey()).matches()) {
                result.add(entry.getKey());
            }
        }
        return result;
    }

    public void flushAll() {
        map.clear();
    }

    /**
     * Serializes the entire live keyspace as a list of write commands that
     * rebuild it from scratch (starting with FLUSHALL). This is the payload
     * a leader streams to a replica on SYNC — state transfer expressed in
     * the same language as the AOF and the wire protocol. Runs on the
     * reactor thread, so the snapshot is a consistent point-in-time view.
     */
    @SuppressWarnings("unchecked")
    public List<List<String>> snapshot() {
        List<List<String>> commands = new ArrayList<>();
        commands.add(List.of("FLUSHALL"));
        long now = System.currentTimeMillis();
        for (Map.Entry<String, Entry> mapEntry : map.entrySet()) {
            Entry entry = mapEntry.getValue();
            if (entry.isExpired(now)) continue;
            String key = mapEntry.getKey();
            switch (entry.type) {
                case STRING -> {
                    if (entry.expiresAtMillis != 0) {
                        commands.add(List.of("SET", key, (String) entry.value,
                                "PX", String.valueOf(entry.expiresAtMillis - now)));
                    } else {
                        commands.add(List.of("SET", key, (String) entry.value));
                    }
                }
                case LIST -> {
                    List<String> cmd = new ArrayList<>();
                    cmd.add("RPUSH");
                    cmd.add(key);
                    cmd.addAll((LinkedList<String>) entry.value);
                    commands.add(cmd);
                    addExpireIfAny(commands, key, entry, now);
                }
                case HASH -> {
                    List<String> cmd = new ArrayList<>();
                    cmd.add("HSET");
                    cmd.add(key);
                    for (Map.Entry<String, String> field
                            : ((Map<String, String>) entry.value).entrySet()) {
                        cmd.add(field.getKey());
                        cmd.add(field.getValue());
                    }
                    commands.add(cmd);
                    addExpireIfAny(commands, key, entry, now);
                }
                case SET -> {
                    List<String> cmd = new ArrayList<>();
                    cmd.add("SADD");
                    cmd.add(key);
                    cmd.addAll((Set<String>) entry.value);
                    commands.add(cmd);
                    addExpireIfAny(commands, key, entry, now);
                }
            }
        }
        return commands;
    }

    private static void addExpireIfAny(List<List<String>> commands, String key,
                                       Entry entry, long now) {
        if (entry.expiresAtMillis != 0) {
            long seconds = Math.max(1, (entry.expiresAtMillis - now + 999) / 1000);
            commands.add(List.of("EXPIRE", key, String.valueOf(seconds)));
        }
    }

    public int size() {
        return map.size();
    }

    public void reapExpired() {
        long now = System.currentTimeMillis();
        for (Map.Entry<String, Entry> entry : map.entrySet()) {
            if (entry.getValue().isExpired(now)) {
                map.remove(entry.getKey(), entry.getValue());
            }
        }
    }

    private static Pattern globToRegex(String glob) {
        StringBuilder sb = new StringBuilder();
        for (char c : glob.toCharArray()) {
            switch (c) {
                case '*' -> sb.append(".*");
                case '?' -> sb.append('.');
                case '.' -> sb.append("\\.");
                default -> sb.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return Pattern.compile(sb.toString());
    }
}
