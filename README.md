# Nimbus

A distributed, crash-recoverable, in-memory key-value data store — written in **100% pure Java**, with no frameworks, no libraries, and nothing to download. `javac` and `java` are the entire toolchain.

It speaks the real Redis wire protocol, so `redis-cli` and existing Redis client libraries can talk to it unmodified.

---

## What is this, in plain English?

**A shared memory box that programs talk to over a network.**

A traditional database stores data on disk — durable, but slow (milliseconds per query). Nimbus keeps data in RAM, which is thousands of times faster (microseconds) — but RAM is erased when the power goes out. So Nimbus also writes every change to a log file, giving you speed *and* safety.

That combination is why this category of software sits in front of almost every large website:

- **You open a social app and your profile loads instantly.** Without a cache, every page view would ask the database the same questions — "who is this user, how many followers" — millions of times. With a cache, the first request asks the database and stores the answer in RAM; the next million requests are served in microseconds. The database goes from being hammered to being nearly idle.

Real-world jobs this handles, all supported here:

| Use case | Commands involved |
|---|---|
| **Caching** expensive database results | `SET` / `GET` |
| **Login sessions** that expire on their own | `SET key val EX 3600`, `TTL` |
| **Rate limiting** ("100 requests per minute") | `INCR`, `EXPIRE` |
| **Job queues** between servers | `RPUSH` / `LPOP` |
| **Live counters** — views, likes | `INCR` |

Redis — the software this is modelled on — is used by GitHub, Stack Overflow, Twitter, and most of the modern web. Nimbus is a from-scratch implementation of the same ideas: same protocol, same event-loop architecture, same durability strategy, same replication model.

---

## What makes it worth reading

- **Single-threaded reactor.** One `Selector` multiplexes every client socket — the same core architecture as Redis and Nginx. All commands execute on one thread, so operations are atomic **with zero locks anywhere in the data path**. It serves many clients concurrently without a thread per connection.
- **A real wire protocol, parsed incrementally.** RESP is decoded from a growable buffer that tolerates commands split across TCP packets and multiple commands arriving in one packet (pipelining).
- **Crash recovery that's actually tested.** Every successful write is appended to a log and fsynced. On startup the log replays. A *torn* final record — from a crash mid-write — is detected and discarded rather than crashing the server, matching Redis's `aof-load-truncated` behaviour.
- **Durability is a dial, not a default.** Three fsync policies with a measured 10× throughput difference (see [Performance](#performance)).
- **Leader–follower replication.** State transfer is expressed *as commands*, so the wire protocol, the disk log, and the replication stream are all the same format — one decoder, one dispatcher, three uses.
- **Zero dependencies, including the tests.** No JUnit, no Maven, no Gradle. The 38-test suite runs on a bare JDK, so this builds on any machine that has Java.

---

## Quick start

Requires **JDK 17 or newer**. Nothing else.

```powershell
.\build.ps1       # compile everything
.\run.ps1         # start the server on port 6380   (terminal 1)
.\cli.ps1         # interactive client              (terminal 2)
.\dashboard.ps1   # live monitoring UI              (terminal 3, optional)
.\test.ps1        # run the 38-test suite
.\bench.ps1       # throughput + latency benchmark
```

The server runs until you close its window. A session looks like:

```
127.0.0.1:6380> SET name divyesh
OK
127.0.0.1:6380> GET name
"divyesh"
127.0.0.1:6380> RPUSH jobs a b c
(integer) 3
127.0.0.1:6380> LRANGE jobs 0 -1
1) "a"
2) "b"
3) "c"
```

`redis-cli -p 6380` works too, if you have Redis installed — the protocol is genuine RESP. The bundled `NimbusCli` is a pure-Java client, so nothing beyond the JDK is ever required.

> **"Address already in use"** means an old server is still running. Close its window, or:
> `Get-Process java | Stop-Process -Force`

---

## See it survive a crash

1. Start the server and `SET` a few keys.
2. Kill the process hard — close the window, or `Stop-Process -Force`. No graceful shutdown.
3. Start it again.

```
[nimbus] recovered 7 commands from AOF, 5 keys live (fsync=everysec, role=master)
```

Every key is back. Nothing was lost.

---

## Commands (32)

| Type | Commands |
|---|---|
| **Strings** | `SET` (with `EX`/`PX` expiry) `GET` `INCR` `DECR` `INCRBY` `DECRBY` |
| **Lists** | `LPUSH` `RPUSH` `LPOP` `RPOP` `LLEN` `LRANGE` (negative indexes) |
| **Hashes** | `HSET` `HGET` `HDEL` `HGETALL` `HLEN` |
| **Sets** | `SADD` `SREM` `SMEMBERS` `SISMEMBER` `SCARD` |
| **Keyspace** | `DEL` `EXISTS` `EXPIRE` `TTL` `TYPE` `KEYS` (glob) `FLUSHALL` |
| **Server** | `PING` `ECHO` `INFO` (uptime, ops, keys, role, replicas) |

Plus `SYNC`, handled at the connection layer — it promotes a client into a replica link rather than returning a reply.

Semantics match Redis, including the details that are easy to get wrong: using a key as the wrong type returns the real `WRONGTYPE` error, collection keys are deleted once they become empty, and `INCR` preserves an existing TTL rather than making the key immortal.

---

## Performance

Measured with the bundled benchmark (`.\bench.ps1` — 4 connections, 64-byte values, pipeline depth 25) on a Windows 11 laptop, JDK 26:

| fsync policy | SET | GET | p50 latency |
|---|---|---|---|
| `everysec` (Redis's default) | **~30,000 ops/sec** | ~28,000 ops/sec | 43 µs |
| `always` (zero data loss) | ~2,900 ops/sec | ~65,000 ops/sec | 1.2 ms |

The 10× gap on writes is the price of forcing data onto the physical disk on *every* write. This is the classic durability-versus-throughput trade-off, and it's selectable at startup:

```powershell
java -cp out\main com.nimbus.net.NimbusServer 6380 data\nimbus.aof everysec
```

`GET` is unaffected by the policy — reads never touch the disk.

---

## Replication

```powershell
.\run.ps1                                   # leader on 6380
.\replica.ps1 -Port 6381 -LeaderPort 6380   # follower on 6381
```

The replica connects and sends `SYNC`. The leader serialises its entire keyspace **as a list of commands** — `FLUSHALL`, then one rebuild command per key with TTLs preserved — streams it, then keeps streaming every subsequent write live.

- Writes sent directly to a replica are refused with Redis's real `READONLY` error, so a write can never succeed somewhere it would later be erased.
- Snapshot and registration happen in the same reactor-thread step, so no write can slip between them and be lost.
- Replicated commands are queued onto the reactor thread rather than applied from the network thread — the single-mutator invariant holds, so there are still no locks.
- **If the leader dies, replicas keep serving reads** and retry every 2 seconds, taking a fresh full sync when it returns.
- `INFO` reports `role:master` / `role:replica` and `connected_replicas`.

Replication is **asynchronous**, so the system is eventually consistent: a read on a replica may be milliseconds stale. That's the same default Redis makes — strong consistency would require a consensus protocol such as Raft.

---

## Architecture

```
   clients  (redis-cli / NimbusCli / dashboard / benchmark)
        │  RESP over TCP
        ▼
┌──────────────────────────────────────────────────────────┐
│  NimbusServer        ← the reactor: one Selector,        │
│   │                    one thread, all sockets           │
│   ├── ClientConnection   per-socket buffers, pipelining  │
│   ├── RespDecoder / RespWriter    wire protocol codec    │
│   ├── CommandDispatcher  → CommandRegistry → 32 commands │
│   ├── DataStore          strings / lists / hashes /      │
│   │                      sets, with TTL                  │
│   ├── AofWriter          appends every successful write  │
│   └── ReplicationHub     fans writes out to replicas     │
└──────────────────────────────────────────────────────────┘
        │                              │
        ▼                              ▼
   data/nimbus.aof              replica nodes
   (replayed on startup)        (snapshot, then live stream)
```

### Source layout

```
src/main/java/com/nimbus/
  protocol/      RESP decoder/writer, protocol errors
  store/         DataStore (keyspace, TTL, snapshot), ServerStats
  commands/      Command interface, 32 commands, registry, dispatcher
  persistence/   AofWriter (3 fsync policies), AofReplayer (recovery)
  net/           NimbusServer (reactor), ClientConnection (socket state)
  replication/   ReplicationHub (leader), ReplicaLink (follower)
  cli/           NimbusCli — interactive client
  client/        RespClient — reusable client library
  dashboard/     NimbusDashboard — live Swing monitoring UI
  bench/         NimbusBench — load generator
src/test/java/   TestKit + 38 tests across 5 suites
```

Swing is used for the dashboard rather than JavaFX because Swing ships inside every JDK — JavaFX would require an external download and break the zero-dependency guarantee.

---

## Known limitations

Stated plainly, because every one of them is a deliberate scope decision rather than an oversight:

- **The log grows without bound.** There is no background rewrite yet. The fix already exists in embryo: `DataStore.snapshot()` generates exactly the minimal command set a rewrite needs.
- **No automatic failover.** Promoting a replica when the leader dies requires majority agreement to avoid split-brain — that's what Raft or Redis Sentinel provides. Promotion here would be manual.
- **No sharding.** Capacity is one machine's RAM.
- **No authentication or TLS.** This is a trusted-network service.
- **`KEYS` is O(n).** It scans the whole keyspace; production would need cursor-based `SCAN`.

---

## Documentation

- **[docs/VIVA-PREP.md](docs/VIVA-PREP.md)** — architecture walkthrough, the path of a single command through all seven layers, 30 likely examiner questions with answers, and a rehearsed demo script.

---

Built by [divyesh kolli](https://github.com/divyesh8).
