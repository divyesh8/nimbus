package com.nimbus.commands;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class CommandRegistry {

    private final Map<String, Command> commands = new ConcurrentHashMap<>();

    public CommandRegistry() {
        commands.put("PING", new PingCommand());
        commands.put("ECHO", new EchoCommand());
        commands.put("SET", new SetCommand());
        commands.put("GET", new GetCommand());
        commands.put("DEL", new DelCommand());
        commands.put("EXISTS", new ExistsCommand());
        commands.put("EXPIRE", new ExpireCommand());
        commands.put("TTL", new TtlCommand());
        commands.put("KEYS", new KeysCommand());
        commands.put("FLUSHALL", new FlushAllCommand());
    }

    public Command lookup(String name) {
        return commands.get(name.toUpperCase());
    }
}
