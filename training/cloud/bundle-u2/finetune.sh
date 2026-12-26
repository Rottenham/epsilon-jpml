#!/usr/bin/env bash
# JPML fine-tune comparison from the weights in the bundle directory START (default v760-jpml). Each arm trains in
# segments; after each segment the newest version plays the comma-separated evaluation TABLES (FIRST, default vs760: a
# duel with the start, version 1; rx3: one seat against three rule bots; prev: a duel with the version before it; back5,
# where an arm defines it: a duel with the version five before; ref, ladder8, ladder32 for arm S: lineage.toml), all on fixed walls (WALLS per duel seating, default
# 8192; rx3 twice that); TABLES set empty plays none. ARMS picks the comma-separated arms (default A,C,B). GPUS=N trains
# and evaluates on N GPUs (master learner on the last; more game workers past two). Input encoders (collect) take the
# box's CORES (the driver passes Vast's vCPUs; else nproc) that game workers, row writers and the JVM leave, up to
# 24 per GPU (at least 96);
# decode threads (learn, which never overlaps collect) take three quarters of them. With KEEP set,
# every version and the game records (grp/) go to keep/ for download, also after a failed segment. An arm with an empty
# start (Z, S) begins from Prism's blank network; an arm with no games per iteration (S) keeps Epsilon's default
# cohort schedule. A resumed run moves to this box's GPUs and its arm's iteration count (Z, S: ITERATIONS
# in all, default 1).
# A file NAME.target (the supervisor's job target, hot-reloaded before each segment) overrides that count: the arm then
# trains to the first evaluated version at or past it.
# A file STOP (the supervisor's budget stop) ends every arm at its newest version. Progress goes to finetune.out.
set -uo pipefail
cd /root/work && source env.sh
prism() { java -jar prism4p-linux.jar "$@"; }
say() { echo "$(date +%H:%M:%S) $*" >> finetune.out; }
tables=${TABLES-vs760} start=${START:-v760-jpml} first=${FIRST:-vs760} walls=${WALLS:-8192}
gpus=${GPUS:-1}
infer=$(seq -s ', ' -f '"gpu%g"' 0 $(( gpus - 1 ))) learn=$(seq -s ', ' -f '"gpu%g"' $(( gpus - 1 )) -1 0) active=$(( 8192 * gpus ))
workers=$(( gpus > 2 ? 14 * gpus : 28 )) cores=${CORES:-$(nproc)}
encoders=$(( cores - workers - 8 )) decode=$(( cores * 3 / 4 ))
cap=$(( gpus * 24 > 96 ? gpus * 24 : 96 ))
encoders=$(( encoders > cap ? cap : encoders < 16 ? 16 : encoders )) decode=$(( decode > 16 ? decode : 16 ))
latest() { local last; last=$(ls "$1/snapshots" 2>/dev/null | sort | tail -1); echo $(( 10#${last:-1} )); }

# A run uploaded from a mirror has no rows/ or work/, so it redoes its open iteration. A snapshot or GRP cohort past the
# last closed iteration (a mirror caught mid-publish) moves to orphans/ so the iteration can write it again. Its pending
# control requests are stale (the mirror keeps the copies the old box has since moved to control/done), so they go.
resume() {  # RUN
  local next item iteration
  rm -f "$1"/control/*.json
  next=$(grep -o '"next":[0-9]*' "$1/state.json" | cut -d: -f2)
  for item in "$1"/snapshots/* "$1"/grp/records/c*.bin "$1"/grp/counts/c*.bin; do
    [ -e "$item" ] || continue
    iteration=${item##*/}; iteration=${iteration#c}; iteration=$(( 10#${iteration%.bin} ))
    [[ $item == */snapshots/* ]] && iteration=$(( iteration - 1 ))  # iteration t publishes version t + 1
    if (( iteration >= next )); then
      mkdir -p "$1/orphans/$(dirname "${item#$1/}")" && mv "$item" "$1/orphans/${item#$1/}"
    fi
  done
}

# Plays each evaluation table at VERSION that finetune.out does not already report.
evaluate() {  # NAME RUN VERSION
  local table
  for table in ${tables//,/ }; do
    grep -q "^[0-9:]* $1 $table v$3 .*Command finished" finetune.out 2>/dev/null && continue
    prism evaluate --settings "$1.toml" --snapshots "$2" --versions "$3..$3" --table "$table" \
      --out "evals/$1" >> "$1-eval.log" 2>&1 || { say "$1 $table v$3 FAILED"; continue; }
    say "$1 $table v$3 $(grep -h 'Command finished: prism evaluate' "$1-eval.log" | tail -1 | pt | cut -c1-300)"
  done
}

arm() {  # NAME GAMES_PER_ITERATION ITERATIONS_PER_SEGMENT SEGMENTS EXTRA_TOML [PHI_TOML]
  local name=$1 games=$2 step=$3 segments=$4 extra=$5 run=runs/$1
  local phi=${6:-$'source = "SCORE_SMOOTH"\nrecords = true'}
  cat > "$name.toml" <<TOML
[run]
variant = "JPML_4P"
seed = 1${util:+
utility = \"$util\"}

[phi]
$phi

[schedule]
iterations = $(( step * segments ))
${games:+cohorts = [{from = 1, games = $games\}]}

[table]
activeGames = $active
workers = $workers

[inference]
devices = [$infer]
precision = "BFLOAT16"
kernels = "NATIVE"
maxBatch = 2048
encoders = $encoders

[learner]
devices = [$learn]
precision = "BFLOAT16"
decodeThreads = $decode

[evaluation.tables.$first]
opponent = "version:1"
seating = {kind = "EVERY_PLACEMENT", splits = ["1v3", "3v1"]}
draws = "SEAT_STREAMS"
wallSet = "FIXED"
walls = $walls
stop = "FIXED"
score = "UTILITY"
onPromotion = false
every = 0
from = 2

[evaluation.tables.rx3]
opponent = "heuristic"
seating = {kind = "EVERY_PLACEMENT", splits = ["1v3"]}
draws = "SEAT_STREAMS"
wallSet = "FIXED"
walls = $(( walls * 2 ))
stop = "FIXED"
score = "UTILITY"
every = 0
from = 2

[evaluation.tables.prev]
opponent = "version:-1"
seating = {kind = "EVERY_PLACEMENT", splits = ["1v3", "3v1"]}
draws = "SEAT_STREAMS"
wallSet = "FIXED"
walls = $walls
stop = "FIXED"
score = "UTILITY"
every = 0
from = 2
$extra
TOML
  if ls "$run/snapshots" 2>/dev/null | grep -qv '^00001$'; then
    resume "$run"
    prism settings change --run "$run" --reason "resumed on $gpus GPUs" --change "schedule.iterations=$(( step * segments ))" \
      --change "inference.devices=[$infer]" --change "learner.devices=[$learn]" --change "learner.decodeThreads=$decode" \
      --change "inference.encoders=$encoders" --change "table.activeGames=$active" --change "table.workers=$workers" \
      >> "$name.log" 2>&1 || { say "$name SETTINGS CHANGE FAILED"; return; }
    say "$name resumes at v$(latest "$run")"
  else
    rm -rf "$run" "evals/$name"
    prism settings create --run "$run" --settings "$name.toml" > "$name.log" 2>&1 || { say "$name SETTINGS FAILED"; return; }
    if [ -n "$start" ]; then
      mkdir -p "$run/snapshots/00001"
      cp -r "$start/m0" "$run/snapshots/00001/"
      echo '{"version": 1}' > "$run/snapshots/00001/policy.json"
    fi
  fi
  local version target schedule=$(( step * segments ))
  while :; do
    version=$(latest "$run")
    target=$(cat "$name.target" 2> /dev/null)
    [[ $target =~ ^[0-9]+$ ]] || target=$(( schedule + 1 ))
    target=$(( (target + step - 2) / step * step + 1 ))
    (( version > 1 && (version - 1) % step == 0 )) && evaluate "$name" "$run" "$version"
    (( version >= target )) && break
    [ -e STOP ] && { say "$name stopped at v$version (STOP)"; break; }
    if (( target - 1 != schedule )); then
      prism settings change --run "$run" --reason "target v$target" --change "schedule.iterations=$(( target - 1 ))" \
        >> "$name.log" 2>&1 || { say "$name SETTINGS CHANGE FAILED"; break; }
      schedule=$(( target - 1 )); say "$name target v$target"
    fi
    prism train --run "$run" --stop-after $(( step - (version - 1) % step )) >> "$name.log" 2>&1 || { say "$name TRAIN FAILED"; break; }
    version=$(latest "$run")
    say "$name trained to v$version${games:+ ($(( (version - 1) * games )) games)}"
  done
  [ -n "${KEEP:-}" ] && rm -rf "keep/$name-snapshots" "keep/$name-grp" && mkdir -p keep && cp -r "$run/snapshots" "keep/$name-snapshots" && cp -r "$run/grp" "keep/$name-grp"
}

mfit=$'[fit]\nlrPeak = 0.0004\nlrFloor = 0.00002'
selfgrp=$'source = "SELF_GRP"\n\n[phi.start]\nkind = "GRP_CHECKPOINT"\ngrp = "/root/work/grp-jpml-scores"'
back5=$'[evaluation.tables.back5]\nopponent = "version:-5"\nseating = {kind = "EVERY_PLACEMENT", splits = ["1v3", "3v1"]}\ndraws = "SEAT_STREAMS"\nwallSet = "FIXED"\nwalls = 8192\nstop = "FIXED"\nscore = "UTILITY"\nevery = 0\nfrom = 6'
arms=${ARMS:-A,C,B}
for name in ${arms//,/ }; do
  util=
  case $name in
    A) arm A 8192 8 3 "" ;;
    C) arm C 32768 2 3 "" ;;
    B) arm B 8192 8 3 "$mfit" ;;
    E) arm E 65536 1 6 "" ;;
    G) arm G 65536 1 2 "" $'source = "FIXED_GRP"\ngrp = "/root/work/grp-jpml"' ;;
    S) start="" arm S "" 8 $(( (${ITERATIONS:-1} + 7) / 8 )) "$(cat lineage.toml)" "$selfgrp" ;;
    D) arm D 65536 1 2 $'[labels.rollin]\nDISCARD_EARLY = 0.01' $'source = "FIXED_GRP"\ngrp = "/root/work/grp-jpml"' ;;
    X) arm X 65536 1 4 "" $'source = "SELF_GRP"\n\n[phi.start]\nkind = "GRP_CHECKPOINT"\ngrp = "/root/work/grp-jpml-scores"' ;;
    L) arm L 65536 5 6 "$back5" "$selfgrp" ;;
    M) arm M 65536 5 6 "$mfit"$'\n\n'"$back5" "$selfgrp" ;;
    READ) arm READ 32768 2 4 "$mfit"$'\nauxOracle = 0.1' "$selfgrp" ;;
    CAND) arm CAND 32768 2 4 "$mfit"$'\n\n[labels]\nmaxCandidates = 10\nuniformCandidate = 0.25' "$selfgrp" ;;
    LOWLR) arm LOWLR 32768 2 4 $'[fit]\nlrPeak = 0.0002\nlrFloor = 0.00001' "$selfgrp" ;;
    EXPLORE) arm EXPLORE 32768 2 4 "$mfit"$'\n\n[behaviour]\nuniformFloor = 0.02' "$selfgrp" ;;
    BENCH) arm BENCH 65536 "${ITERATIONS:-2}" 1 "$mfit"$'\n\n'"$back5" "$selfgrp" ;;
    Z) start="" arm Z 65536 1 "${ITERATIONS:-1}" "" "$selfgrp" ;;
  esac
done
say ALL_DONE
