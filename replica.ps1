# Starts a Nimbus replica that follows a leader.
# Usage: .\replica.ps1 [-Port 6381] [-LeaderPort 6380]
param(
    [int]$Port = 6381,
    [int]$LeaderPort = 6380
)
$root = $PSScriptRoot
New-Item -ItemType Directory -Force -Path "$root\data" | Out-Null
java -cp "$root\out\main" com.nimbus.net.NimbusServer $Port "$root\data\replica-$Port.aof" everysec "127.0.0.1:$LeaderPort"
