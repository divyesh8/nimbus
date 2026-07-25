# Starts the Nimbus server. Usage: .\run.ps1 [port]  (default 6380)
param([int]$Port = 6380)
$root = $PSScriptRoot
New-Item -ItemType Directory -Force -Path "$root\data" | Out-Null
java -cp "$root\out\main" com.nimbus.net.NimbusServer $Port "$root\data\nimbus.aof"
