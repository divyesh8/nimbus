package com.nimbus.commands;

import com.nimbus.persistence.AofWriter;
import com.nimbus.protocol.RespWriter;
import com.nimbus.store.DataStore;

import java.util.List;

public final class CommandDispatcher {

    private final DataStore store;
    private final CommandRegistry registry;
    private final AofWriter aofWriter;

    public CommandDispatcher(DataStore store, AofWriter aofWriter) {
        this.store = store;
        this.aofWriter = aofWriter;
        this.registry = new CommandRegistry();
    }

    public byte[] dispatch(List<String> args) {
        return dispatch(args, true);
    }

    /** appendToAof=false is used during AOF replay, so replaying a log doesn't grow it. */
    public byte[] dispatch(List<String> args, boolean appendToAof) {
        if (args.isEmpty()) {
            return RespWriter.error("ERR empty command");
        }
        Command command = registry.lookup(args.get(0));
        if (command == null) {
            return RespWriter.error("ERR unknown command '" + args.get(0) + "'");
        }
        if (appendToAof) {
            // Live traffic only: AOF replay at startup must not inflate the counters.
            store.stats().recordCommand();
        }
        byte[] reply;
        try {
            reply = command.execute(store, args);
        } catch (DataStore.WrongTypeException e) {
            return RespWriter.error(e.getMessage());
        } catch (Exception e) {
            return RespWriter.error("ERR " + e.getMessage());
        }
        if (appendToAof && command.isWrite() && aofWriter != null) {
            aofWriter.append(args);
        }
        return reply;
    }
}
