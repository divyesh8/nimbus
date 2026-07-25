# Opens the live Nimbus dashboard. Usage: .\dashboard.ps1 [port]  (default 6380)
param([int]$Port = 6380)
$root = $PSScriptRoot
java -cp "$root\out\main" com.nimbus.dashboard.NimbusDashboard 127.0.0.1 $Port
