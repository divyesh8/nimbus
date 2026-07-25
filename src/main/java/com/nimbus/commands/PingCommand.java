package com.nimbus.commands;

import com.nimbus.protocol.RespWriter;
import com.nimbus.store.DataStore;

import java.util.List;

public final class PingCommand implements Command {
    @Override
    public byte[] execute(DataStore store, List<String> args) {
        if (args.size() > 1) {
            return RespWriter.bulkString(args.get(1));
        }
        return RespWriter.simpleString("PONG");
    }

    @Override
    public boolean isWrite() {
        return false;
    }
}
