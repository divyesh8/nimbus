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
        commands.put("INFO", new InfoCommand());

        commands.put("INCR", new StringCommands.Incr());
        commands.put("DECR", new StringCommands.Decr());
        commands.put("INCRBY", new StringCommands.IncrBy());
        commands.put("DECRBY", new StringCommands.DecrBy());
        commands.put("TYPE", new StringCommands.Type());

        commands.put("LPUSH", new ListCommands.LPush());
        commands.put("RPUSH", new ListCommands.RPush());
        commands.put("LPOP", new ListCommands.LPop());
        commands.put("RPOP", new ListCommands.RPop());
        commands.put("LLEN", new ListCommands.LLen());
        commands.put("LRANGE", new ListCommands.LRange());

        commands.put("HSET", new HashCommands.HSet());
        commands.put("HGET", new HashCommands.HGet());
        commands.put("HDEL", new HashCommands.HDel());
        commands.put("HGETALL", new HashCommands.HGetAll());
        commands.put("HLEN", new HashCommands.HLen());

        commands.put("SADD", new SetCommands.SAdd());
        commands.put("SREM", new SetCommands.SRem());
        commands.put("SMEMBERS", new SetCommands.SMembers());
        commands.put("SISMEMBER", new SetCommands.SIsMember());
        commands.put("SCARD", new SetCommands.SCard());
    }

    public Command lookup(String name) {
        return commands.get(name.toUpperCase());
    }
}
