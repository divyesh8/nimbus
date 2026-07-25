package com.nimbus.commands;

import com.nimbus.protocol.RespWriter;
import com.nimbus.store.DataStore;

import java.util.List;

public final class ExpireCommand implements Command {
    @Override
    public byte[] execute(DataStore store, List<String> args) {
        if (args.size() != 3) {
            return RespWriter.error("ERR wrong number of arguments for 'expire' command");
        }
        long seconds;
        try {
            seconds = Long.parseLong(args.get(2));
        } catch (NumberFormatException e) {
            return RespWriter.error("ERR value is not an integer or out of range");
        }
        boolean ok = store.expire(args.get(1), seconds);
        return RespWriter.integer(ok ? 1 : 0);
    }

    @Override
    public boolean isWrite() {
        return true;
    }
}
