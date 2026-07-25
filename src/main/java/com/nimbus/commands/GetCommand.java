package com.nimbus.commands;

import com.nimbus.protocol.RespWriter;
import com.nimbus.store.DataStore;

import java.util.List;

public final class GetCommand implements Command {
    @Override
    public byte[] execute(DataStore store, List<String> args) {
        if (args.size() != 2) {
            return RespWriter.error("ERR wrong number of arguments for 'get' command");
        }
        return store.get(args.get(1))
                .map(RespWriter::bulkString)
                .orElseGet(() -> RespWriter.bulkString(null));
    }

    @Override
    public boolean isWrite() {
        return false;
    }
}
