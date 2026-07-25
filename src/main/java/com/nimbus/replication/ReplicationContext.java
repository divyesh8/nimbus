package com.nimbus.replication;

import com.nimbus.store.DataStore;

/** What a leader-side connection needs to serve a SYNC request. */
public record ReplicationContext(DataStore store, ReplicationHub hub) {
}
