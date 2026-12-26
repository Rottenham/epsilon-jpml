#!/usr/bin/env bash
# One JPML iteration from a blank V4 policy and the U4 GRP checkpoints. Usage: bench.sh NAME GAMES [ACTIVE_GAMES]
set -euo pipefail
cd /root/work && source env.sh
NAME=$1; GAMES=$2; ACTIVE=${3:-8192}
RUN=runs/$NAME
rm -rf "$RUN"
cat > "$NAME.toml" <<TOML
[run]
variant = "JPML_4P"
utility = "JPML"
seed = 1

[network]
shape = "V4"

[phi]
source = "SELF_GRP"

[phi.start]
kind = "GRP_CHECKPOINT"
grp = "/root/work/grp-jpml-scores"
outcomes = "/root/work/q-jpml-S264-272"

[phi.grp]
init = "WARM"
schedule = "LINEAR"

[phi.late]
from = 1
mode = "LATE_MERGED"

[schedule]
iterations = 1
cohorts = [{from = 1, games = $GAMES}]

[fit.consolidate]
enabled = true
period = 16
window = 16
lrMode = "FULL"
lrScale = 1.0

[fit.mainRowWeight]
DISCARD_EARLY = 0.5
DISCARD_MID = 0.7
DISCARD_LATE = 0.7

[noise.allocation]
mode = "APPLY"

[noise.allocation.table]
DISCARD_EARLY = {top = 3, rest = 0.25}
DISCARD_MID = {top = 3, rest = 0.5}
DISCARD_LATE = {top = 3, rest = 0.5}

[table]
activeGames = $ACTIVE

[inference]
devices = ["gpu0"]
precision = "BFLOAT16"
kernels = "NATIVE"
maxBatch = 2048

[learner]
devices = ["gpu0"]
precision = "BFLOAT16"
decodeThreads = 16
TOML
java -jar prism4p-linux.jar settings create --run "$RUN" --settings "$NAME.toml" > "$NAME.log" 2>&1
start=$(date +%s)
java -jar prism4p-linux.jar train --run "$RUN" --stop-after 1 >> "$NAME.log" 2>&1 || { tail -20 "$NAME.log"; exit 1; }
echo "wall=$(( $(date +%s) - start ))s"
grep -E "CollectStep - t=1 collect|LearnStep - t=1 fit|Command finished: prism train|ERROR" "$NAME.log" | cut -c1-260
