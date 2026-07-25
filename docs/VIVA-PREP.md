# Nimbus — Viva / Interview Preparation

Everything here maps to real code in this repository. Read Part 1 until you can
draw the diagram from memory, then Part 3 until the answers sound like yours.

---

## Part 1 — The 60-second explanation

> Nimbus is an in-memory key-value data store written in pure Java. It speaks
> the same network protocol as Redis, so real Redis clients can talk to it. It
> keeps data in RAM for speed but writes every change to a log on disk, so
> nothing is lost when the process dies. It supports replication: a second node
> can attach, receive a full copy of the data, and then stay up to date with
> every subsequent write, so it keeps serving reads even if the leader crashes.

If you only remember three phrases, remember these:

| Phrase | What it means |
|---|---|
| **Single-threaded reactor** | One thread handles every client, so there are no locks anywhere in the data path |
| **Append-only file (AOF)** | Every write is logged to disk and replayed at startup — that's crash recovery |
| **Commands as the universal language** | The wire protocol, the disk log, and the replication stream are all the same RESP commands |

---

## Part 2 — Architecture

```
   clients (redis-cli / NimbusCli / dashboard / benchmark)
        │  RESP over TCP
        ▼
┌──────────────────────────────────────────────────────────┐
│  NimbusServer          ← the reactor: one Selector,      │
│   │                      one thread, all sockets         │
│   ├── ClientConnection   per-socket read/write buffers   │
│   ├── RespDecoder / RespWriter    protocol codec         │
│   ├── CommandDispatcher  → CommandRegistry → 32 commands │
│   ├── DataStore          keyspace: strings/lists/        │
│   │                      hashes/sets + TTL               │
│   ├── AofWriter          appends every successful write  │
│   └── ReplicationHub     fans writes out to replicas     │
└──────────────────────────────────────────────────────────┘
        │                              │
        ▼                              ▼
  data/nimbus.aof              replica nodes (SYNC)
  (replayed on startup)        (full snapshot, then live stream)
```

### The path of one command

Trace `SET name divyesh` end to end — this is the single most likely viva question:

1. **Bytes arrive.** `Selector.select()` reports the socket is readable.
   `ClientConnection.onReadable()` reads up to 4 KB into a growable buffer.
2. **Decode.** `RespDecoder.tryDecode()` parses `*3\r\n$3\r\nSET\r\n...` into
   `["SET","name","divyesh"]`. If the packet is incomplete it returns `null`
   and the bytes stay buffered until the rest arrives.
3. **Dispatch.** `CommandDispatcher` looks up `SET` in the registry, rejects it
   if this node is a read-only replica, and executes it.
4. **Mutate.** `SetCommand` calls `DataStore.set()` — a `ConcurrentHashMap.put`.
5. **Persist.** Because the command succeeded and is a write, `AofWriter.append()`
   writes its RESP encoding to disk.
6. **Replicate.** `ReplicationHub.propagate()` queues the same bytes to every
   attached replica.
7. **Reply.** `+OK\r\n` is queued; the reactor writes it when the socket is ready.

### Files worth knowing by name

| File | Responsibility |
|---|---|
| `net/NimbusServer.java` | The event loop, startup, AOF replay, replica wiring |
| `net/ClientConnection.java` | Per-client buffers, pipelining, `SYNC` handling |
| `protocol/RespDecoder.java` | Incremental RESP parsing (handles split packets) |
| `store/DataStore.java` | The keyspace, TTL logic, `snapshot()` for replication |
| `commands/CommandDispatcher.java` | Routing + the write-path side effects |
| `persistence/AofWriter.java` | Append + the three fsync policies |
| `replication/ReplicationHub.java` | Leader-side replica registry and fan-out |
| `replication/ReplicaLink.java` | Replica-side connect / SYNC / reconnect loop |

---

## Part 3 — Questions your examiner will ask

### Architecture and concurrency

**Q1. Why single-threaded? Isn't multi-threading faster?**
Not for this workload. Every operation is an in-memory hash-map access taking
well under a microsecond — the bottleneck is network I/O, not CPU. With one
thread I get atomicity for free: no locks, no race conditions, no deadlocks. A
multi-threaded design would need locking around the keyspace, and the lock
contention would likely cost more than it gained. This is exactly why real
Redis is single-threaded too. If I needed more cores, the correct scaling move
is running several instances and sharding keys across them, not adding threads
inside one instance.

**Q2. So your server can only handle one client at a time?**
No — one *thread*, but many clients concurrently. That's the reactor pattern.
The `Selector` monitors hundreds of sockets at once and tells me which ones
have data ready. I service each in turn without ever blocking on a slow client.
Blocking I/O would need one thread per connection; this needs one thread total.

**Q3. Then why does your project have other threads?**
Three, and none of them touch the keyspace directly:
- the **expiry reaper**, which removes expired keys once a second;
- the **AOF flusher** under the `everysec` policy;
- the **replica link**, which receives the leader's stream.

The replica link is the interesting one: it does *not* apply commands itself.
It puts them on a `ConcurrentLinkedQueue` and calls `selector.wakeup()`. The
reactor drains that queue at the top of its loop (`applyReplicatedCommands()`).
So the store still has exactly one mutator thread — the invariant survives.

**Q4. What is `Selector.wakeup()` for?**
The reactor may be parked inside `select()` waiting for network events. If a
replicated command arrives with no other traffic happening, nothing would wake
the loop and the command would sit in the queue. `wakeup()` forces `select()`
to return immediately so the command is applied without delay.

**Q5. How do you handle a command split across two TCP packets?**
TCP is a byte stream, not a message stream — a single `read()` can return half
a command or two-and-a-half commands. `RespDecoder.tryDecode()` returns `null`
when the buffer doesn't yet hold a complete command, and the connection keeps
the partial bytes until more arrive. There's a test for exactly this
(`returns null on partial command (split TCP packet)`).

**Q6. What if a client sends 10 commands at once without waiting?**
That's pipelining, and it's supported. `drainCommands()` loops, decoding as
many complete commands as the buffer holds, queueing a reply for each. The
benchmark uses pipelining (batches of 25) and it's the main reason throughput
reaches ~30,000 ops/sec.

**Q7. What if a client is slow to read your replies?**
Replies go into a per-connection queue of `ByteBuffer`s. If a non-blocking
write only partially drains, the connection stays registered for `OP_WRITE`
and finishes later. The reactor is never blocked by one slow consumer.

### Protocol

**Q8. What is RESP and why implement it instead of inventing your own?**
RESP is the REdis Serialization Protocol — a simple text framing where `+` is a
status, `-` an error, `:` an integer, `$` a length-prefixed string, and `*` an
array. I implemented it so real Redis tooling works against my server
unmodified. That's the strongest possible proof of correctness: the protocol
either matches the spec or `redis-cli` breaks.

**Q9. Why length-prefixed strings instead of a delimiter?**
Because values can contain any bytes, including `\r\n`. A length prefix means
the parser never has to scan for a terminator or escape anything, and it knows
in advance how much to allocate.

### Persistence

**Q10. Explain crash recovery.**
Every successful write command is appended to `nimbus.aof` in its RESP form. On
startup, `AofReplayer` reads the file and re-executes each command through the
dispatcher, rebuilding the exact state that existed before the crash. I
demonstrated it live: killed the process mid-session, restarted, and it logged
`recovered N commands from AOF`, with all data intact.

**Q11. Why log the commands rather than dump the data?**
Three reasons. Appending is sequential I/O, which is far faster than rewriting
a data file on every change. The log format is identical to the wire format, so
I reuse the same decoder — less code, fewer bugs. And the replayer reuses the
same dispatcher, so persistence can never disagree with live execution.

**Q12. What if the machine loses power midway through writing to the log?**
The last record is left truncated. `AofReplayer` stops at the last *complete*
command and discards the torn tail, so the store starts in a consistent state
rather than crashing or loading garbage. Real Redis behaves the same way
(`aof-load-truncated`), and there's a test that deliberately corrupts the tail.

**Q13. What are your fsync policies and why does it matter?**
Writing to a file only reaches the OS cache; `fsync` forces it onto the
physical disk. Three options, matching Redis:
- `always` — fsync every write. Zero loss, but ~2,900 ops/sec.
- `everysec` — a background thread fsyncs once a second. At most ~1s of writes
  lost on a power cut, ~30,000 ops/sec.
- `no` — leave it to the OS. Fastest, largest loss window.

That **10× gap is the durability/throughput trade-off**, measured on my own
laptop. There is no "correct" setting — the engineering is exposing the dial.

**Q14. Doesn't the log grow forever?**
Yes, and that's the known limitation. The standard fix is log rewriting:
periodically replace the log with the minimal set of commands that reproduces
current state — which is exactly what `DataStore.snapshot()` already generates
for replication. Wiring `snapshot()` into a background rewrite is the natural
next feature.

### Data model

**Q15. How do you store four different value types in one map?**
Each map entry holds a `ValueType` tag plus an `Object` — a `String`,
`LinkedList`, `LinkedHashMap`, or `LinkedHashSet`. Accessors like `list(key)`
check the tag first and throw `WrongTypeException` on mismatch, which the
dispatcher turns into Redis's real `WRONGTYPE` error. One key holds exactly one
type, enforced at the store boundary.

**Q16. How does key expiry work?**
Two mechanisms, as in Redis. **Lazy**: any read checks the timestamp and treats
an expired key as absent, deleting it in passing. **Active**: a reaper thread
sweeps once a second. Lazy alone would leak memory for keys nobody reads again;
active alone would waste CPU scanning. Together they're cheap and bounded.

**Q17. Why `LinkedList` for lists rather than `ArrayList`?**
List operations are dominated by push/pop at both ends — `LPUSH`, `RPUSH`,
`LPOP`, `RPOP` — which are O(1) on a doubly-linked list but O(n) at the head of
an `ArrayList`. The trade-off is slower indexed access, which `LRANGE` pays by
walking; acceptable, since range reads are rarer than queue operations.

**Q18. Why does `INCR` preserve the TTL?**
Because a counter with an expiry — a rate limiter, say — must not become
immortal just because it was incremented. `DataStore.increment()` reads the old
entry's expiry and carries it onto the new value. It's a small detail that
shows the semantics were copied deliberately, not guessed.

### Replication

**Q19. Walk me through what happens when a replica connects.**
The replica opens a socket and sends `SYNC`. The leader stops treating that
connection as a normal client and instead: (1) serializes its whole keyspace
via `DataStore.snapshot()` — `FLUSHALL` followed by one rebuild command per key
with TTLs preserved — and queues it; (2) registers the connection in the
`ReplicationHub`. From then on every successful write is encoded once and
queued to each replica. The replica reads that endless stream and applies it.

**Q20. Why send commands instead of a binary snapshot?**
Because it unifies everything. State transfer, the disk log, and the live
stream become one language, so the replica applies a snapshot command and a
live write through the identical code path — no separate "loader". It's also
debuggable: you can read the stream with your eyes.

**Q21. Could a write be lost between the snapshot and the live stream?**
No, and that's the subtle part. Both the snapshot and the hub registration
happen inside `beginSync()`, on the reactor thread, with no command execution
interleaved. Since the same thread executes all writes, there is no instant at
which a write could occur after the snapshot but before registration.

**Q22. What happens if the leader dies?**
Replicas keep serving reads from their own copy — I demonstrated that live.
`ReplicaLink` catches the dropped connection and retries every two seconds. When
the leader returns, the replica sends `SYNC` again and takes a fresh full
snapshot, so it can't drift from missed writes.

**Q23. Why do replicas refuse writes?**
Because a write accepted only on a replica would never reach the leader, and
the next full sync would silently erase it — data loss disguised as success.
Refusing with `READONLY` makes the failure loud and immediate. Real Redis does
the same.

**Q24. Is this strongly consistent?**
No — it's **asynchronous replication**, so the system is eventually consistent.
The leader replies `OK` without waiting for replicas, meaning a read on a
replica can be a few milliseconds stale, and writes acknowledged just before a
leader crash may not have reached anyone. That's the deliberate trade: latency
over strict consistency, the same choice Redis makes by default. Strong
consistency needs a consensus protocol like Raft, where a write is acknowledged
only after a majority of nodes have durably stored it — that's the honest
answer for "what would you build next."

**Q25. What about automatic failover — promoting a replica when the leader dies?**
Not implemented, and I wouldn't claim it. Automatic failover needs a majority
of nodes to *agree* the leader is dead, otherwise a network partition produces
two leaders ("split brain") and diverging data. That agreement is precisely
what Raft or Redis Sentinel provides. Today promotion would be manual.

### Testing and engineering practice

**Q26. How do you know it works?**
38 automated tests across five suites — protocol codec, data store, AOF
persistence, typed commands, replication — run with `.\test.ps1`. They cover
the awkward cases, not just happy paths: split packets, torn log tails, expired
keys excluded from snapshots, `WRONGTYPE` errors, TTL preservation. On top of
that I ran live end-to-end verification with real processes over real TCP,
including killing the leader mid-session.

**Q27. Why is there no JUnit?**
Deliberate. Adding JUnit means adding jars, which means a dependency manager,
which breaks the guarantee that this project builds anywhere with nothing but a
JDK. `TestKit` is about 40 lines and gives me named tests, assertions, and a
pass/fail summary — everything this project needs.

**Q28. Why Swing for the dashboard rather than JavaFX?**
JavaFX was removed from the JDK after Java 10; using it would force an external
SDK download. Swing ships inside every JDK. Same visual result, zero setup risk
on a machine I don't control — like an examiner's.

**Q29. Tell me about a bug you found and fixed.**
While building replication I realised failed commands were still being logged
and propagated. A `WRONGTYPE` error against the wrong key type was appended to
the AOF, so replaying the log would re-execute a command that never succeeded,
and replicas would receive it too. The fix was to inspect the reply — RESP
errors begin with `-` — and only persist and propagate when the command
actually succeeded. It's in `CommandDispatcher.execute()`, and there's a
regression test.

**Q30. What are the limitations, honestly?**
Named plainly: the AOF grows without bound (no rewrite yet); replication is
asynchronous, so it's eventually consistent with no automatic failover; there's
no sharding, so capacity is one machine's RAM; no authentication or TLS, so
it's a trusted-network service; and `KEYS` scans the whole keyspace, which is
O(n) and would need `SCAN`-style cursors in production. Each one has a known
solution — I'd rather state them than have you find them.

---

## Part 4 — Demo script (5 minutes)

Rehearse this until the terminal commands are muscle memory.

**1. Start the leader** — `.\run.ps1`. Point out the recovery line.

**2. Open the dashboard** — `.\dashboard.ps1`. Role `master`, live key count.

**3. Open a client** — `.\cli.ps1`, then show each type:
```
SET name divyesh
RPUSH jobs a b c
HSET user city guntur
SADD tags java nio
INCR visits
TYPE user
```
Watch the dashboard update live.

**4. Crash recovery** — kill the server window, restart with `.\run.ps1`.
Read the `recovered N commands from AOF` line aloud, then `GET name` — the
data survived a hard kill.

**5. Replication** — `.\replica.ps1`, then `.\cli.ps1 6381`.
Show the replica already has everything. Write on the leader, read it on the
replica. Then try `SET x y` on the replica → `READONLY` refusal.

**6. The finale** — kill the leader. The replica still answers `GET name`.
Restart the leader; the replica logs `replica synced` and catches up.

**7. Numbers** — `.\bench.ps1` for ~30,000 ops/sec, and mention the 10×
durability trade-off.

---

## Part 5 — If you are asked something you don't know

Say so, then reason. "I haven't implemented that — here's how I'd approach it"
scores far better than a confident wrong answer, and examiners are testing
whether you understand the *system*, not whether you memorised it. The three
most likely gaps are log rewriting, automatic failover, and sharding: for each,
Q14, Q25, and Q30 above give you an honest answer and a direction.
