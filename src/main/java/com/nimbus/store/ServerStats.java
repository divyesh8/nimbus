package com.nimbus.store;

import java.util.concurrent.atomic.AtomicLong;

/** Live server counters surfaced by the INFO command and the dashboard. */
public final class ServerStats {

    private final AtomicLong commandsProcessed = new AtomicLong();
    private final long startMillis = System.currentTimeMillis();
    private volatile String role = "master";
    private volatile int replicaCount = 0;

    public void recordCommand() {
        commandsProcessed.incrementAndGet();
    }

    public long totalCommands() {
        return commandsProcessed.get();
    }

    public long uptimeSeconds() {
        return (System.currentTimeMillis() - startMillis) / 1000;
    }

    public String role() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public int replicaCount() {
        return replicaCount;
    }

    public void setReplicaCount(int replicaCount) {
        this.replicaCount = replicaCount;
    }
}
