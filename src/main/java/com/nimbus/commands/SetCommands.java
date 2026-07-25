package com.nimbus.commands;

import com.nimbus.protocol.RespWriter;
import com.nimbus.store.DataStore;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** SADD / SREM / SMEMBERS / SISMEMBER / SCARD — Redis set semantics. */
public final class SetCommands {

    private SetCommands() {
    }

    public static final class SAdd implements Command {
        @Override
        public byte[] execute(DataStore store, List<String> args) {
            if (args.size() < 3) {
                return RespWriter.error("ERR wrong number of arguments for 'sadd' command");
            }
            Set<String> set = store.setValue(args.get(1), true);
            int added = 0;
            for (int i = 2; i < args.size(); i++) {
                if (set.add(args.get(i))) {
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

    public static final class SRem implements Command {
        @Override
        public byte[] execute(DataStore store, List<String> args) {
            if (args.size() < 3) {
                return RespWriter.error("ERR wrong number of arguments for 'srem' command");
            }
            Set<String> set = store.setValue(args.get(1), false);
            if (set == null) {
                return RespWriter.integer(0);
            }
            int removed = 0;
            for (int i = 2; i < args.size(); i++) {
                if (set.remove(args.get(i))) {
                    removed++;
                }
            }
            store.removeIfEmpty(args.get(1));
            return RespWriter.integer(removed);
        }

        @Override
        public boolean isWrite() {
            return true;
        }
    }

    public static final class SMembers implements Command {
        @Override
        public byte[] execute(DataStore store, List<String> args) {
            if (args.size() != 2) {
                return RespWriter.error("ERR wrong number of arguments for 'smembers' command");
            }
            Set<String> set = store.setValue(args.get(1), false);
            if (set == null) {
                return RespWriter.array(List.of());
            }
            List<byte[]> elements = new ArrayList<>();
            for (String member : set) {
                elements.add(RespWriter.bulkString(member));
            }
            return RespWriter.array(elements);
        }

        @Override
        public boolean isWrite() {
            return false;
        }
    }

    public static final class SIsMember implements Command {
        @Override
        public byte[] execute(DataStore store, List<String> args) {
            if (args.size() != 3) {
                return RespWriter.error("ERR wrong number of arguments for 'sismember' command");
            }
            Set<String> set = store.setValue(args.get(1), false);
            boolean member = set != null && set.contains(args.get(2));
            return RespWriter.integer(member ? 1 : 0);
        }

        @Override
        public boolean isWrite() {
            return false;
        }
    }

    public static final class SCard implements Command {
        @Override
        public byte[] execute(DataStore store, List<String> args) {
            if (args.size() != 2) {
                return RespWriter.error("ERR wrong number of arguments for 'scard' command");
            }
            Set<String> set = store.setValue(args.get(1), false);
            return RespWriter.integer(set == null ? 0 : set.size());
        }

        @Override
        public boolean isWrite() {
            return false;
        }
    }
}
