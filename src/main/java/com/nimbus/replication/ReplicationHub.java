package com.nimbus.replication;

import com.nimbus.net.ClientConnection;
import com.nimbus.protocol.RespWriter;
import com.nimbus.store.ServerStats;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Leader-side registry of connected replicas. Every successful write
 * command is fanned out to each replica as its RESP encoding — the
 * replication stream IS the wire format, just like the AOF.
 *
 * All calls happen on the reactor thread (SYNC handling and command
 * propagation both run there), so no locking is needed beyond the
 * copy-on-write list that guards against iteration during register.
 */
public final class ReplicationHub {

    private final CopyOnWriteArrayList<ClientConnection> replicas = new CopyOnWriteArrayList<>();
    private final ServerStats stats;

    public ReplicationHub(ServerStats stats) {
        this.stats = stats;
    }

    public void register(ClientConnection connection) {
        replicas.addIfAbsent(connection);
        stats.setReplicaCount(replicas.size());
    }

    public void unregister(ClientConnection connection) {
        replicas.remove(connection);
        stats.setReplicaCount(replicas.size());
    }

    public void propagate(List<String> commandArgs) {
        if (replicas.isEmpty()) return;
        byte[] encoded = RespWriter.encodeCommand(commandArgs);
        for (ClientConnection replica : replicas) {
            replica.enqueueReplication(encoded);
        }
    }
}
