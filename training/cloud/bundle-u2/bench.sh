#!/usr/bin/env bash
# One JPML iteration from v760-jpml. Usage: bench.sh NAME GAMES [ACTIVE_GAMES]
set -euo pipefail
cd /root/work && source env.sh
NAME=$1; GAMES=$2; ACTIVE=${3:-8192}
RUN=runs/$NAME
rm -rf "$RUN"
cat > "$NAME.toml" <<TOML
[run]
variant = "JPML_4P"
seed = 1

[phi]
source = "SCORE_SMOOTH"

[schedule]
iterations = 1
cohorts = [{from = 1, games = $GAMES}]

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
mkdir -p "$RUN/snapshots/00001"
cp -r v760-jpml/m0 "$RUN/snapshots/00001/"
echo '{"version": 1}' > "$RUN/snapshots/00001/policy.json"
start=$(date +%s)
java -jar prism4p-linux.jar train --run "$RUN" --stop-after 1 >> "$NAME.log" 2>&1 || echo "TRAIN FAILED"
echo "wall=$(( $(date +%s) - start ))s"
grep -E "CollectStep - t=1 collect|LearnStep - t=1 fit|Command finished: prism train|ERROR" "$NAME.log" | cut -c1-260
