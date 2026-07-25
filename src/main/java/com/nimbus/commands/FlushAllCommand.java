package com.nimbus.commands;

import com.nimbus.protocol.RespWriter;
import com.nimbus.store.DataStore;

import java.util.List;

public final class FlushAllCommand implements Command {
    @Override
    public byte[] execute(DataStore store, List<String> args) {
        store.flushAll();
        return RespWriter.simpleString("OK");
    }

    @Override
    public boolean isWrite() {
        return true;
    }
}
