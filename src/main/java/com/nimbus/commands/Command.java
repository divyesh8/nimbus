package com.nimbus.commands;

import com.nimbus.store.DataStore;

import java.util.List;

public interface Command {
    byte[] execute(DataStore store, List<String> args);

    boolean isWrite();
}
