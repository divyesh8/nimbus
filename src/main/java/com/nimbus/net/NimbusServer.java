package com.nimbus.net;

import com.nimbus.commands.CommandDispatcher;
import com.nimbus.persistence.AofReplayer;
import com.nimbus.persistence.AofWriter;
import com.nimbus.replication.ReplicaLink;
import com.nimbus.replication.ReplicationContext;
import com.nimbus.replication.ReplicationHub;
import com.nimbus.store.DataStore;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Nimbus — a Redis-compatible in-memory data store in pure Java.
 *
 * Single-threaded reactor: one Selector multiplexes all client sockets, the
 * same architectural core as Redis itself. Commands execute on the event-loop
 * thread, which gives per-command atomicity without locks.
 *
 * Replication: a leader accepts SYNC from replicas and streams writes to them;
 * a replica runs a ReplicaLink thread that receives the stream and hands each
 * command to the reactor thread through an inbox, so the store still has
 * exactly one mutator thread.
 */
public final class NimbusServer {

    public static final int DEFAULT_PORT = 6380;

    private final int port;
    private final DataStore store = new DataStore();
    private final AofWriter aofWriter;
    private final CommandDispatcher dispatcher;
    private final ReplicationHub replicationHub;
    private final ReplicationContext replicationContext;
    private final String leaderHost;
    private final int leaderPort;
    private final Queue<List<String>> replicatedInbox = new ConcurrentLinkedQueue<>();
    private volatile Selector selector;
    private volatile boolean running = true;

    public NimbusServer(int port, Path aofPath, AofWriter.FsyncPolicy fsyncPolicy) {
        this(port, aofPath, fsyncPolicy, null, 0);
    }

    public NimbusServer(int port, Path aofPath, AofWriter.FsyncPolicy fsyncPolicy,
                        String leaderHost, int leaderPort) {
        this.port = port;
        this.leaderHost = leaderHost;
        this.leaderPort = leaderPort;
        boolean isReplica = leaderHost != null;

        int replayed;
        {
            // Replay BEFORE opening the writer so recovery never appends to the log it reads.
            CommandDispatcher replayDispatcher = new CommandDispatcher(store, null);
            replayed = AofReplayer.replay(aofPath, replayDispatcher);
        }
        this.aofWriter = new AofWriter(aofPath, fsyncPolicy);
        this.replicationHub = new ReplicationHub(store.stats());
        this.replicationContext = new ReplicationContext(store, replicationHub);
        this.dispatcher = new CommandDispatcher(store, aofWriter, replicationHub, isReplica);
        store.stats().setRole(isReplica ? "replica" : "master");

        System.out.println("[nimbus] recovered " + replayed + " commands from AOF, "
                + store.size() + " keys live (fsync=" + fsyncPolicy.name().toLowerCase()
                + ", role=" + store.stats().role() + ")");
    }

    public void run() throws IOException {
        selector = Selector.open();
        ServerSocketChannel serverChannel = ServerSocketChannel.open();
        serverChannel.bind(new InetSocketAddress(port));
        serverChannel.configureBlocking(false);
        serverChannel.register(selector, SelectionKey.OP_ACCEPT);

        startExpiryReaper();
        if (leaderHost != null) {
            startReplicaLink();
        }
        System.out.println("[nimbus] listening on port " + port);

        while (running) {
            selector.select(500);
            applyReplicatedCommands();
            Iterator<SelectionKey> it = selector.selectedKeys().iterator();
            while (it.hasNext()) {
                SelectionKey key = it.next();
                it.remove();
                if (!key.isValid()) continue;

                if (key.isAcceptable()) {
                    accept(selector, serverChannel);
                } else {
                    ClientConnection conn = (ClientConnection) key.attachment();
                    boolean alive = true;
                    if (key.isReadable()) {
                        alive = conn.onReadable(key);
                    }
                    if (alive && key.isValid() && key.isWritable()) {
                        alive = conn.onWritable(key);
                    }
                    if (!alive) {
                        key.cancel();
                        conn.close();
                    }
                }
            }
        }
        aofWriter.close();
    }

    /** Drains commands received from the leader; runs on the reactor thread. */
    private void applyReplicatedCommands() {
        List<String> command;
        while ((command = replicatedInbox.poll()) != null) {
            dispatcher.dispatch(command, true);
        }
    }

    private void accept(Selector selector, ServerSocketChannel serverChannel) throws IOException {
        SocketChannel client = serverChannel.accept();
        if (client == null) return;
        client.configureBlocking(false);
        SelectionKey clientKey = client.register(selector, SelectionKey.OP_READ);
        clientKey.attach(new ClientConnection(client, dispatcher, replicationContext));
    }

    private void startReplicaLink() {
        ReplicaLink link = new ReplicaLink(leaderHost, leaderPort, command -> {
            replicatedInbox.add(command);
            Selector current = selector;
            if (current != null) {
                current.wakeup();
            }
        });
        Thread thread = new Thread(link, "nimbus-replica-link");
        thread.setDaemon(true);
        thread.start();
    }

    private void startExpiryReaper() {
        Thread reaper = new Thread(() -> {
            while (running) {
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException e) {
                    return;
                }
                store.reapExpired();
            }
        }, "nimbus-expiry-reaper");
        reaper.setDaemon(true);
        reaper.start();
    }

    public void stop() {
        running = false;
    }

    /**
     * Usage: NimbusServer [port] [aofPath] [fsyncPolicy] [replicaof host:port]
     */
    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : DEFAULT_PORT;
        Path aofPath = Path.of(args.length > 1 ? args[1] : "data/nimbus.aof");
        AofWriter.FsyncPolicy policy = args.length > 2
                ? AofWriter.FsyncPolicy.valueOf(args[2].toUpperCase())
                : AofWriter.FsyncPolicy.ALWAYS;
        if (args.length > 3 && !args[3].isBlank() && !args[3].equalsIgnoreCase("none")) {
            String[] leader = args[3].split(":");
            new NimbusServer(port, aofPath, policy, leader[0], Integer.parseInt(leader[1])).run();
        } else {
            new NimbusServer(port, aofPath, policy).run();
        }
    }
}
