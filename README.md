# Nimbus

A Redis-compatible, crash-recoverable, in-memory key-value data store written in **100% pure Java** — no frameworks, no libraries, no build-tool downloads. Just the JDK.

```
client (redis-cli / telnet / any RESP client)
        │  RESP protocol over TCP
        ▼
┌─────────────────────────────────────────────┐
│ NimbusServer     single-threaded NIO reactor │
│   ├── ClientConnection   per-socket buffers  │
│   ├── RespDecoder / RespWriter   wire codec  │
│   ├── CommandDispatcher → CommandRegistry    │
│   ├── DataStore   in-memory keyspace + TTL   │
│   └── AofWriter / AofReplayer   persistence  │
└─────────────────────────────────────────────┘
        │ append-only file (fsync per write)
        ▼
   data/nimbus.aof   ← replayed on startup
```

## Why it's interesting

- **Single-threaded NIO reactor** — one `Selector` multiplexes every client socket, the same core architecture as Redis and Nginx. Commands execute on the event-loop thread, giving per-command atomicity with zero locks.
- **Real wire protocol** — implements RESP (REdis Serialization Protocol) incrementally, handling fragmented TCP reads and pipelined commands. Inline commands work too, so `telnet` sessions just work.
- **Crash recovery** — every write is appended to an AOF (append-only file) and fsynced. On startup the log is replayed; a torn tail from a crash mid-append is tolerated, matching Redis's `aof-load-truncated` behavior.
- **Two-pronged expiry** — lazy expiry on read plus an active background reaper thread, the same strategy Redis uses.
- **Zero dependencies** — even the test harness is hand-rolled. `javac` and `java` are the entire toolchain.

## Quick start

```powershell
.\build.ps1       # compile everything
.\run.ps1         # start server on port 6380  (terminal 1)
.\cli.ps1         # interactive client         (terminal 2)
.\dashboard.ps1   # live monitoring UI         (terminal 3, optional)
.\test.ps1        # run the 29-test suite
```

> If the server reports "Address already in use", an old copy is still
> running — close its window first.

A session looks like:

```
127.0.0.1:6380> SET name divyesh
OK
127.0.0.1:6380> GET name
"divyesh"
127.0.0.1:6380> KEYS *
1) "name"
```

`redis-cli -p 6380` also works if you have Redis installed — the wire
protocol is the real RESP. The bundled `NimbusCli` is a pure-Java client,
so nothing outside the JDK is ever required.

## Supported commands (32)

| Type | Commands |
|---|---|
| Strings | `SET` (with `EX`/`PX`) `GET` `INCR` `DECR` `INCRBY` `DECRBY` |
| Lists | `LPUSH` `RPUSH` `LPOP` `RPOP` `LLEN` `LRANGE` (negative indexes) |
| Hashes | `HSET` `HGET` `HDEL` `HGETALL` `HLEN` |
| Sets | `SADD` `SREM` `SMEMBERS` `SISMEMBER` `SCARD` |
| Keyspace | `DEL` `EXISTS` `EXPIRE` `TTL` `TYPE` `KEYS` (glob) `FLUSHALL` |
| Connection | `PING` `ECHO` `INFO` |

Plus `SYNC`, handled at the connection layer — it promotes a client into a
replica link rather than returning a reply.

**Preparing for a viva or interview on this project?** See
[docs/VIVA-PREP.md](docs/VIVA-PREP.md) — architecture walkthrough, 30 likely
questions with answers, and a rehearsed demo script.
| Server | `INFO` (uptime, command count, key count) |

Type safety matches Redis: using a key as the wrong type returns the real
`WRONGTYPE` error, collection keys vanish when they empty out, and `INCR`
preserves any TTL on the key.

## Performance

Measured with the bundled benchmark (`.\bench.ps1` — 4 connections,
64-byte values, pipeline 25) on a Windows 11 laptop, JDK 26:

| fsync policy | SET | GET | p50 latency |
|---|---|---|---|
| `everysec` (Redis default) | ~30,000 ops/sec | ~28,000 ops/sec | 43 µs |
| `always` (zero-loss) | ~2,900 ops/sec | ~65,000 ops/sec | 1.2 ms |

The 10× SET gap is the cost of an fsync on every write — the classic
durability/throughput trade-off, selectable at startup:

```powershell
.\run.ps1                          # fsync=always (zero-loss default)
java -cp out\main com.nimbus.net.NimbusServer 6380 data\nimbus.aof everysec
```

## Replication (leader → follower)

Start a leader, then point a replica at it:

```powershell
.\run.ps1                              # leader on 6380
.\replica.ps1 -Port 6381 -LeaderPort 6380
```

The replica sends `SYNC`; the leader streams a point-in-time snapshot of the
whole keyspace **expressed as commands** (`FLUSHALL`, then one rebuild command
per key, TTLs included), then keeps streaming every subsequent write live.
Because state transfer and the live stream share one language — RESP commands —
the replication stream, the AOF, and the wire protocol are all the same format.

- Writes sent to a replica are refused with Redis's real `READONLY` error.
- Replicated commands are applied on the reactor thread, preserving the
  single-mutator invariant (no locks anywhere in the data path).
- If the leader dies, replicas keep serving reads and reconnect every 2s,
  performing a fresh full sync when the leader returns.
- `INFO` reports `role:master`/`role:replica` and `connected_replicas`.

## The crash-recovery demo

1. Start the server, `SET` a few keys.
2. Kill the process hard (Ctrl+C or `Stop-Process`).
3. Restart — the log line `recovered N commands from AOF` appears and every key is back.

## Layout

```
src/main/java/com/nimbus/
  protocol/      RESP decoder/writer + protocol errors
  store/         DataStore: keyspace, TTL, glob KEYS, reaper
  commands/      Command interface, 10 commands, registry, dispatcher
  persistence/   AofWriter (fsync appends), AofReplayer (startup recovery)
  net/           NimbusServer (reactor), ClientConnection (per-socket state)
  cli/           NimbusCli — interactive pure-Java client (telnet replacement)
  client/        RespClient — reusable blocking client library
  dashboard/     NimbusDashboard — live Swing monitoring UI (keys, ops/sec)
src/test/java/   dependency-free TestKit + 29 tests
```
