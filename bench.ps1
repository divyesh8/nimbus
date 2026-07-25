# Benchmarks a running Nimbus server.
# Usage: .\bench.ps1 [-Port 6380] [-Ops 50000] [-Threads 4] [-ValueSize 64] [-Pipeline 25]
# NOTE: run against a dedicated server — the benchmark issues FLUSHALL first.
param(
    [int]$Port = 6380,
    [int]$Ops = 50000,
    [int]$Threads = 4,
    [int]$ValueSize = 64,
    [int]$Pipeline = 25
)
$root = $PSScriptRoot
java -cp "$root\out\main" com.nimbus.bench.NimbusBench 127.0.0.1 $Port $Ops $Threads $ValueSize $Pipeline
