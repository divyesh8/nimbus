package com.nimbus.commands;

import com.nimbus.protocol.RespWriter;
import com.nimbus.store.DataStore;

import java.util.List;

public final class ExistsCommand implements Command {
    @Override
    public byte[] execute(DataStore store, List<String> args) {
        if (args.size() < 2) {
            return RespWriter.error("ERR wrong number of arguments for 'exists' command");
        }
        int count = 0;
        for (int i = 1; i < args.size(); i++) {
            if (store.exists(args.get(i))) count++;
        }
        return RespWriter.integer(count);
    }

    @Override
    public boolean isWrite() {
        return false;
    }
}
