# Runs the prism command line of the jar built in this repository. Needs JAVA_HOME (JDK 21).
# On an NVIDIA GPU, set $env:PYTORCH_FLAVOR = 'cu128' first.
$repository = Resolve-Path "$PSScriptRoot\..\.."
$jar = if ($env:PRISM_JAR) { $env:PRISM_JAR } else { "$repository\epsilon-prism-4p\target\epsilon-prism-4p-1.0-SNAPSHOT-all.jar" }
if ($env:PYTORCH_FLAVOR) { $env:PATH = "$HOME\.djl.ai\pytorch\2.11.0-$env:PYTORCH_FLAVOR-win-x86_64;$env:PATH" }
& "$env:JAVA_HOME\bin\java.exe" -jar $jar @args
exit $LASTEXITCODE
