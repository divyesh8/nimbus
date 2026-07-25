package com.nimbus.commands;

import com.nimbus.protocol.RespWriter;
import com.nimbus.store.DataStore;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;

/** LPUSH / RPUSH / LPOP / RPOP / LLEN / LRANGE — Redis list semantics. */
public final class ListCommands {

    private ListCommands() {
    }

    public static final class LPush implements Command {
        @Override
        public byte[] execute(DataStore store, List<String> args) {
            if (args.size() < 3) {
                return RespWriter.error("ERR wrong number of arguments for 'lpush' command");
            }
            LinkedList<String> list = store.list(args.get(1), true);
            for (int i = 2; i < args.size(); i++) {
                list.addFirst(args.get(i));
            }
            return RespWriter.integer(list.size());
        }

        @Override
        public boolean isWrite() {
            return true;
        }
    }

    public static final class RPush implements Command {
        @Override
        public byte[] execute(DataStore store, List<String> args) {
            if (args.size() < 3) {
                return RespWriter.error("ERR wrong number of arguments for 'rpush' command");
            }
            LinkedList<String> list = store.list(args.get(1), true);
            for (int i = 2; i < args.size(); i++) {
                list.addLast(args.get(i));
            }
            return RespWriter.integer(list.size());
        }

        @Override
        public boolean isWrite() {
            return true;
        }
    }

    public static final class LPop implements Command {
        @Override
        public byte[] execute(DataStore store, List<String> args) {
            if (args.size() != 2) {
                return RespWriter.error("ERR wrong number of arguments for 'lpop' command");
            }
            LinkedList<String> list = store.list(args.get(1), false);
            if (list == null || list.isEmpty()) {
                return RespWriter.bulkString(null);
            }
            String value = list.pollFirst();
            store.removeIfEmpty(args.get(1));
            return RespWriter.bulkString(value);
        }

        @Override
        public boolean isWrite() {
            return true;
        }
    }

    public static final class RPop implements Command {
        @Override
        public byte[] execute(DataStore store, List<String> args) {
            if (args.size() != 2) {
                return RespWriter.error("ERR wrong number of arguments for 'rpop' command");
            }
            LinkedList<String> list = store.list(args.get(1), false);
            if (list == null || list.isEmpty()) {
                return RespWriter.bulkString(null);
            }
            String value = list.pollLast();
            store.removeIfEmpty(args.get(1));
            return RespWriter.bulkString(value);
        }

        @Override
        public boolean isWrite() {
            return true;
        }
    }

    public static final class LLen implements Command {
        @Override
        public byte[] execute(DataStore store, List<String> args) {
            if (args.size() != 2) {
                return RespWriter.error("ERR wrong number of arguments for 'llen' command");
            }
            LinkedList<String> list = store.list(args.get(1), false);
            return RespWriter.integer(list == null ? 0 : list.size());
        }

        @Override
        public boolean isWrite() {
            return false;
        }
    }

    /** LRANGE key start stop — inclusive, supports negative indexes from the tail. */
    public static final class LRange implements Command {
        @Override
        public byte[] execute(DataStore store, List<String> args) {
            if (args.size() != 4) {
                return RespWriter.error("ERR wrong number of arguments for 'lrange' command");
            }
            int start;
            int stop;
            try {
                start = Integer.parseInt(args.get(2));
                stop = Integer.parseInt(args.get(3));
            } catch (NumberFormatException e) {
                return RespWriter.error("ERR value is not an integer or out of range");
            }
            LinkedList<String> list = store.list(args.get(1), false);
            if (list == null) {
                return RespWriter.array(List.of());
            }
            int n = list.size();
            if (start < 0) start = Math.max(0, n + start);
            if (stop < 0) stop = n + stop;
            stop = Math.min(stop, n - 1);
            if (start > stop) {
                return RespWriter.array(List.of());
            }
            List<byte[]> elements = new ArrayList<>();
            int index = 0;
            for (String value : list) {
                if (index > stop) break;
                if (index >= start) {
                    elements.add(RespWriter.bulkString(value));
                }
                index++;
            }
            return RespWriter.array(elements);
        }

        @Override
        public boolean isWrite() {
            return false;
        }
    }
}
