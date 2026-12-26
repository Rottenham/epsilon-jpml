param([string]$Run, [int]$Calls, [string]$Log)
# One process per iteration: Epsilon never frees the learner's CUDA cache, which on an 8GB WDDM GPU spills the next collect into shared memory.
for ($call = 1; $call -le $Calls; $call++) {
    & "$PSScriptRoot\prism.ps1" train --run $Run --stop-after 1 *>> $Log
    "call=$call exit=$LASTEXITCODE $(Get-Date -Format HH:mm:ss)" | Out-File -Append -Encoding utf8 $Log
    if ($LASTEXITCODE -ne 0) { break }
}
