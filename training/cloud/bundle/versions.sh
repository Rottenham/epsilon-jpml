#!/usr/bin/env bash
# Evaluates the comma-separated VERSIONS of run RUN (its snapshots uploaded to runs/RUN) on one box at the comma-separated
# TABLES (default v760,rx3): those of lineage.toml (ref, ladder8, ladder32, v760) and rx3 (heuristic bot, one seat
# against three, 16384 walls), all scored by JPML utility (logged also as pt: JPML points per game). Results go to
# evals/RUN, progress to versions.out.
set -uo pipefail
cd /root/work && source env.sh
say() { echo "$(date +%H:%M:%S) $*" >> versions.out; }
run=runs/${RUN:-S} gpus=$(nvidia-smi -L | wc -l)
cat > versions.toml <<TOML
[run]
variant = "JPML_4P"
utility = "JPML"
seed = 1

[phi]
source = "SCORE_SMOOTH"

[table]
activeGames = $(( 8192 * gpus ))

[inference]
devices = [$(seq -s ', ' -f '"gpu%g"' 0 $(( gpus - 1 )))]
precision = "BFLOAT16"
kernels = "NATIVE"
maxBatch = 2048
encoders = $(( ${CORES:-$(nproc)} > 48 ? 32 : 16 ))

[learner]
devices = ["gpu0"]
precision = "BFLOAT16"

$(cat lineage.toml)

[evaluation.tables.rx3]
opponent = "heuristic"
seating = {kind = "EVERY_PLACEMENT", splits = ["1v3"]}
draws = "SEAT_STREAMS"
wallSet = "FIXED"
walls = 16384
stop = "FIXED"
score = "UTILITY"
every = 0
from = 1
TOML
tables=${TABLES:-v760,rx3}
for version in ${VERSIONS//,/ }; do
  for table in ${tables//,/ }; do
    java -jar prism4p-linux.jar evaluate --settings versions.toml --snapshots "$run" --versions "$version..$version" \
      --table "$table" --out "evals/${RUN:-S}" >> versions.log 2>&1 || { say "v$version $table FAILED"; continue; }
    say "v$version $table $(grep -h 'Command finished: prism evaluate' versions.log | tail -1 | pt | cut -c1-400)"
  done
done
