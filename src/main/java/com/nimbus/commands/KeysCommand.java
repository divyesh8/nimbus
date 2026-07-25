package com.nimbus.commands;

import com.nimbus.protocol.RespWriter;
import com.nimbus.store.DataStore;

import java.util.ArrayList;
import java.util.List;

public final class KeysCommand implements Command {
    @Override
    public byte[] execute(DataStore store, List<String> args) {
        String pattern = args.size() >= 2 ? args.get(1) : "*";
        List<byte[]> elements = new ArrayList<>();
        for (String key : store.keys(pattern)) {
            elements.add(RespWriter.bulkString(key));
        }
        return RespWriter.array(elements);
    }

    @Override
    public boolean isWrite() {
        return false;
    }
}
