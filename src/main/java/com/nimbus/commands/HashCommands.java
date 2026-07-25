package com.nimbus.commands;

import com.nimbus.protocol.RespWriter;
import com.nimbus.store.DataStore;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** HSET / HGET / HDEL / HGETALL / HLEN — Redis hash semantics. */
public final class HashCommands {

    private HashCommands() {
    }

    /** HSET key field value [field value ...] — returns the number of NEW fields. */
    public static final class HSet implements Command {
        @Override
        public byte[] execute(DataStore store, List<String> args) {
            if (args.size() < 4 || args.size() % 2 != 0) {
                return RespWriter.error("ERR wrong number of arguments for 'hset' command");
            }
            Map<String, String> hash = store.hash(args.get(1), true);
            int added = 0;
            for (int i = 2; i < args.size(); i += 2) {
                if (hash.put(args.get(i), args.get(i + 1)) == null) {
                    added++;
                }
            }
            return RespWriter.integer(added);
        }

        @Override
        public boolean isWrite() {
            return true;
        }
    }

    public static final class HGet implements Command {
        @Override
        public byte[] execute(DataStore store, List<String> args) {
            if (args.size() != 3) {
                return RespWriter.error("ERR wrong number of arguments for 'hget' command");
            }
            Map<String, String> hash = store.hash(args.get(1), false);
            return RespWriter.bulkString(hash == null ? null : hash.get(args.get(2)));
        }

        @Override
        public boolean isWrite() {
            return false;
        }
    }

    public static final class HDel implements Command {
        @Override
        public byte[] execute(DataStore store, List<String> args) {
            if (args.size() < 3) {
                return RespWriter.error("ERR wrong number of arguments for 'hdel' command");
            }
            Map<String, String> hash = store.hash(args.get(1), false);
            if (hash == null) {
                return RespWriter.integer(0);
            }
            int deleted = 0;
            for (int i = 2; i < args.size(); i++) {
                if (hash.remove(args.get(i)) != null) {
                    deleted++;
                }
            }
            store.removeIfEmpty(args.get(1));
            return RespWriter.integer(deleted);
        }

        @Override
        public boolean isWrite() {
            return true;
        }
    }

    /** HGETALL key — flat array: field1, value1, field2, value2, ... */
    public static final class HGetAll implements Command {
        @Override
        public byte[] execute(DataStore store, List<String> args) {
            if (args.size() != 2) {
                return RespWriter.error("ERR wrong number of arguments for 'hgetall' command");
            }
            Map<String, String> hash = store.hash(args.get(1), false);
            if (hash == null) {
                return RespWriter.array(List.of());
            }
            List<byte[]> elements = new ArrayList<>();
            for (Map.Entry<String, String> entry : hash.entrySet()) {
                elements.add(RespWriter.bulkString(entry.getKey()));
                elements.add(RespWriter.bulkString(entry.getValue()));
            }
            return RespWriter.array(elements);
        }

        @Override
        public boolean isWrite() {
            return false;
        }
    }

    public static final class HLen implements Command {
        @Override
        public byte[] execute(DataStore store, List<String> args) {
            if (args.size() != 2) {
                return RespWriter.error("ERR wrong number of arguments for 'hlen' command");
            }
            Map<String, String> hash = store.hash(args.get(1), false);
            return RespWriter.integer(hash == null ? 0 : hash.size());
        }

        @Override
        public boolean isWrite() {
            return false;
        }
    }
}
