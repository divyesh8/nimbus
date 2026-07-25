package com.nimbus.commands;

import com.nimbus.protocol.RespWriter;
import com.nimbus.store.DataStore;

import java.util.List;

public final class DelCommand implements Command {
    @Override
    public byte[] execute(DataStore store, List<String> args) {
        if (args.size() < 2) {
            return RespWriter.error("ERR wrong number of arguments for 'del' command");
        }
        int deleted = 0;
        for (int i = 1; i < args.size(); i++) {
            if (store.delete(args.get(i))) deleted++;
        }
        return RespWriter.integer(deleted);
    }

    @Override
    public boolean isWrite() {
        return true;
    }
}
