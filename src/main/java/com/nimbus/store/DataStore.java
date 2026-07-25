package com.nimbus.store;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * In-memory keyspace. Thread-safe for concurrent access; expiry is lazy
 * (checked on read) plus an active background reaper (see reapExpired()),
 * the same two-pronged strategy Redis itself uses.
 */
public final class DataStore {

    private static final class Entry {
        final String value;
        volatile long expiresAtMillis;

        Entry(String value, long expiresAtMillis) {
            this.value = value;
            this.expiresAtMillis = expiresAtMillis;
        }

        boolean isExpired(long now) {
            return expiresAtMillis != 0 && now >= expiresAtMillis;
        }
    }

    private final ConcurrentHashMap<String, Entry> map = new ConcurrentHashMap<>();

    public void set(String key, String value) {
        set(key, value, 0);
    }

    /** expiresAtMillis == 0 means "no expiry". */
    public void set(String key, String value, long expiresAtMillis) {
        map.put(key, new Entry(value, expiresAtMillis));
    }

    public Optional<String> get(String key) {
        Entry entry = map.get(key);
        if (entry == null) return Optional.empty();
        if (entry.isExpired(System.currentTimeMillis())) {
            map.remove(key, entry);
            return Optional.empty();
        }
        return Optional.of(entry.value);
    }

    public boolean delete(String key) {
        return map.remove(key) != null;
    }

    public boolean exists(String key) {
        return get(key).isPresent();
    }

    public boolean expire(String key, long ttlSeconds) {
        Entry entry = map.get(key);
        if (entry == null || entry.isExpired(System.currentTimeMillis())) return false;
        entry.expiresAtMillis = System.currentTimeMillis() + ttlSeconds * 1000;
        return true;
    }

    /** Redis TTL semantics: -2 = key missing, -1 = key exists with no expiry, else seconds left. */
    public long ttl(String key) {
        Entry entry = map.get(key);
        long now = System.currentTimeMillis();
        if (entry == null || entry.isExpired(now)) return -2;
        if (entry.expiresAtMillis == 0) return -1;
        return Math.max(0, (entry.expiresAtMillis - now) / 1000);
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
