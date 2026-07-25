package com.nimbus.commands;

import com.nimbus.protocol.RespWriter;
import com.nimbus.store.DataStore;

import java.util.List;

/** SET key value [EX seconds | PX millis] */
public final class SetCommand implements Command {
    @Override
    public byte[] execute(DataStore store, List<String> args) {
        if (args.size() < 3) {
            return RespWriter.error("ERR wrong number of arguments for 'set' command");
        }
        String key = args.get(1);
        String value = args.get(2);
        long expiresAt = 0;

        for (int i = 3; i < args.size() - 1; i++) {
            String opt = args.get(i).toUpperCase();
            String rawValue = args.get(i + 1);
            try {
                if (opt.equals("EX")) {
                    expiresAt = System.currentTimeMillis() + Long.parseLong(rawValue) * 1000;
                    i++;
                } else if (opt.equals("PX")) {
                    expiresAt = System.currentTimeMillis() + Long.parseLong(rawValue);
                    i++;
                }
            } catch (NumberFormatException e) {
                return RespWriter.error("ERR value is not an integer or out of range");
            }
        }

        store.set(key, value, expiresAt);
        return RespWriter.simpleString("OK");
    }

    @Override
    public boolean isWrite() {
        return true;
    }
}
