# Compiles Nimbus (main + tests) into out\. Requires only a JDK on PATH.
$ErrorActionPreference = "Stop"
$root = $PSScriptRoot

New-Item -ItemType Directory -Force -Path "$root\out\main" | Out-Null
New-Item -ItemType Directory -Force -Path "$root\out\test" | Out-Null

$mainSources = Get-ChildItem -Recurse "$root\src\main\java" -Filter *.java | ForEach-Object { $_.FullName }
javac -d "$root\out\main" $mainSources
if ($LASTEXITCODE -ne 0) { throw "main compilation failed" }

$testSources = Get-ChildItem -Recurse "$root\src\test\java" -Filter *.java | ForEach-Object { $_.FullName }
javac -cp "$root\out\main" -d "$root\out\test" $testSources
if ($LASTEXITCODE -ne 0) { throw "test compilation failed" }

Write-Host "Build OK -> out\main, out\test"
