package com.nimbus.commands;

import com.nimbus.protocol.RespWriter;
import com.nimbus.store.DataStore;

import java.util.List;

public final class EchoCommand implements Command {
    @Override
    public byte[] execute(DataStore store, List<String> args) {
        if (args.size() != 2) {
            return RespWriter.error("ERR wrong number of arguments for 'echo' command");
        }
        return RespWriter.bulkString(args.get(1));
    }

    @Override
    public boolean isWrite() {
        return false;
    }
}
