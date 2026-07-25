# Runs the full Nimbus test suite. Exits nonzero on failure.
$root = $PSScriptRoot
java -cp "$root\out\main;$root\out\test" com.nimbus.TestMain
exit $LASTEXITCODE
