package com.nimbus.persistence;

import com.nimbus.commands.CommandDispatcher;
import com.nimbus.protocol.RespDecoder;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Replays the append-only file through the dispatcher at startup,
 * rebuilding the in-memory state exactly as it was before shutdown/crash.
 * A truncated tail (e.g. crash mid-append) is tolerated: replay stops at the
 * last complete command, which matches Redis's aof-load-truncated behavior.
 */
public final class AofReplayer {

    private AofReplayer() {
    }

    /** Returns the number of commands replayed. */
    public static int replay(Path aofPath, CommandDispatcher dispatcher) {
        if (!Files.exists(aofPath)) return 0;
        byte[] data;
        try {
            data = Files.readAllBytes(aofPath);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read AOF: " + aofPath, e);
        }
        int offset = 0;
        int replayed = 0;
        while (offset < data.length) {
            RespDecoder.DecodeResult result = RespDecoder.tryDecode(data, offset, data.length);
            if (result == null) break;
            if (!result.args.isEmpty()) {
                dispatcher.dispatch(result.args, false);
                replayed++;
            }
            offset += result.bytesConsumed;
        }
        return replayed;
    }
}
