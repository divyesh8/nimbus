package com.nimbus.commands;

import com.nimbus.protocol.RespWriter;
import com.nimbus.store.DataStore;

import java.util.List;

/** INCR / DECR / INCRBY / DECRBY / TYPE — counters and key introspection. */
public final class StringCommands {

    private StringCommands() {
    }

    public static final class Incr implements Command {
        @Override
        public byte[] execute(DataStore store, List<String> args) {
            if (args.size() != 2) {
                return RespWriter.error("ERR wrong number of arguments for 'incr' command");
            }
            return RespWriter.integer(store.increment(args.get(1), 1));
        }

        @Override
        public boolean isWrite() {
            return true;
        }
    }

    public static final class Decr implements Command {
        @Override
        public byte[] execute(DataStore store, List<String> args) {
            if (args.size() != 2) {
                return RespWriter.error("ERR wrong number of arguments for 'decr' command");
            }
            return RespWriter.integer(store.increment(args.get(1), -1));
        }

        @Override
        public boolean isWrite() {
            return true;
        }
    }

    public static final class IncrBy implements Command {
        @Override
        public byte[] execute(DataStore store, List<String> args) {
            if (args.size() != 3) {
                return RespWriter.error("ERR wrong number of arguments for 'incrby' command");
            }
            long delta;
            try {
                delta = Long.parseLong(args.get(2));
            } catch (NumberFormatException e) {
                return RespWriter.error("ERR value is not an integer or out of range");
            }
            return RespWriter.integer(store.increment(args.get(1), delta));
        }

        @Override
        public boolean isWrite() {
            return true;
        }
    }

    public static final class DecrBy implements Command {
        @Override
        public byte[] execute(DataStore store, List<String> args) {
            if (args.size() != 3) {
                return RespWriter.error("ERR wrong number of arguments for 'decrby' command");
            }
            long delta;
            try {
                delta = Long.parseLong(args.get(2));
            } catch (NumberFormatException e) {
                return RespWriter.error("ERR value is not an integer or out of range");
            }
            return RespWriter.integer(store.increment(args.get(1), -delta));
        }

        @Override
        public boolean isWrite() {
            return true;
        }
    }

    public static final class Type implements Command {
        @Override
        public byte[] execute(DataStore store, List<String> args) {
            if (args.size() != 2) {
                return RespWriter.error("ERR wrong number of arguments for 'type' command");
            }
            return RespWriter.simpleString(store.typeOf(args.get(1)));
        }

        @Override
        public boolean isWrite() {
            return false;
        }
    }
}
