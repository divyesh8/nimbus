package com.nimbus.commands;

import com.nimbus.persistence.AofWriter;
import com.nimbus.protocol.RespWriter;
import com.nimbus.replication.ReplicationHub;
import com.nimbus.store.DataStore;

import java.util.List;

/**
 * Routes commands to their implementations and owns the write-path side
 * effects: AOF append and replication fan-out happen here, and only for
 * commands that actually succeeded (an error reply is never logged or
 * propagated).
 */
public final class CommandDispatcher {

    private final DataStore store;
    private final CommandRegistry registry;
    private final AofWriter aofWriter;
    private final ReplicationHub replicationHub;
    private final boolean readOnlyReplica;

    public CommandDispatcher(DataStore store, AofWriter aofWriter) {
        this(store, aofWriter, null, false);
    }

    public CommandDispatcher(DataStore store, AofWriter aofWriter,
                             ReplicationHub replicationHub, boolean readOnlyReplica) {
        this.store = store;
        this.aofWriter = aofWriter;
        this.replicationHub = replicationHub;
        this.readOnlyReplica = readOnlyReplica;
        this.registry = new CommandRegistry();
    }

    /** Live client traffic: enforces replica read-only mode and propagates writes. */
    public byte[] dispatch(List<String> args) {
        return execute(args, true, false);
    }

    /**
     * Internal traffic — AOF replay (appendToAof=false) and the replication
     * stream on a replica (appendToAof=true). Bypasses the read-only check
     * and never re-propagates.
     */
    public byte[] dispatch(List<String> args, boolean appendToAof) {
        return execute(args, appendToAof, true);
    }

    private byte[] execute(List<String> args, boolean appendToAof, boolean internal) {
        if (args.isEmpty()) {
            return RespWriter.error("ERR empty command");
        }
        Command command = registry.lookup(args.get(0));
        if (command == null) {
            return RespWriter.error("ERR unknown command '" + args.get(0) + "'");
        }
        if (!internal && readOnlyReplica && command.isWrite()) {
            return RespWriter.error("READONLY You can't write against a read only replica.");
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
        boolean succeeded = reply.length == 0 || reply[0] != '-';
        if (succeeded && command.isWrite()) {
            if (appendToAof && aofWriter != null) {
                aofWriter.append(args);
            }
            if (!internal && replicationHub != null) {
                replicationHub.propagate(args);
            }
        }
        return reply;
    }
}
