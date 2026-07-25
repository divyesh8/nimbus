package com.nimbus.commands;

import com.nimbus.protocol.RespWriter;
import com.nimbus.store.DataStore;

import java.util.List;

/** INFO — server statistics as a bulk string of name:value lines, like Redis. */
public final class InfoCommand implements Command {

    @Override
    public byte[] execute(DataStore store, List<String> args) {
        String info = "# Server\r\n"
                + "nimbus_version:1.0\r\n"
                + "uptime_seconds:" + store.stats().uptimeSeconds() + "\r\n"
                + "# Replication\r\n"
                + "role:" + store.stats().role() + "\r\n"
                + "connected_replicas:" + store.stats().replicaCount() + "\r\n"
                + "# Stats\r\n"
                + "total_commands_processed:" + store.stats().totalCommands() + "\r\n"
                + "keys:" + store.size() + "\r\n";
        return RespWriter.bulkString(info);
    }

    @Override
    public boolean isWrite() {
        return false;
    }
}
