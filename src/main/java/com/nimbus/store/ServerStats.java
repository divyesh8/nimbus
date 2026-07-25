package com.nimbus.store;

import java.util.concurrent.atomic.AtomicLong;

/** Live server counters surfaced by the INFO command and the dashboard. */
public final class ServerStats {

    private final AtomicLong commandsProcessed = new AtomicLong();
    private final long startMillis = System.currentTimeMillis();

    public void recordCommand() {
        commandsProcessed.incrementAndGet();
    }

    public long totalCommands() {
        return commandsProcessed.get();
    }

    public long uptimeSeconds() {
        return (System.currentTimeMillis() - startMillis) / 1000;
    }
}
