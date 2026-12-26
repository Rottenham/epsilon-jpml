#!/usr/bin/env bash
# After finetune.sh: duel the newest versions of the arms in CROSS (pairs NAME:NAME, comma separated) on the vs760
# walls. A name is an arm (its newest version) or a checkpoint directory under /root/work, waited for up to an hour
# so another box can upload it. Progress goes to cross.out.
set -uo pipefail
cd /root/work && source env.sh
say() { echo "$(date +%H:%M:%S) $*" >> cross.out; }
newest() { [ -d "runs/$1" ] && echo "/root/work/runs/$1/snapshots/$(ls "runs/$1/snapshots" | sort | tail -1)" || echo "/root/work/$1"; }
for name in ${CROSS//[,:]/ }; do
  for wait in $(seq 120); do [ -d "runs/$name" ] || [ -f "$name/policy.json" ] && break; sleep 30; done
done
for pair in ${CROSS//,/ }; do
  candidate=$(newest "${pair%%:*}"); opponent=$(newest "${pair#*:}")
  sed '/^\[evaluation/,$d' "$(ls [A-Z].toml | head -1)" > "cross-$pair.toml"
  cat >> "cross-$pair.toml" <<TOML
[evaluation.tables.cross]
opponent = "prism:$opponent"
seating = {kind = "EVERY_PLACEMENT", splits = ["1v3", "3v1"]}
draws = "SEAT_STREAMS"
wallSet = "FIXED"
walls = 8192
stop = "FIXED"
score = "UTILITY"
every = 1
from = 1
TOML
  java -jar prism4p-linux.jar evaluate --settings "cross-$pair.toml" --model "$candidate" --table cross \
    --out "cross/${pair/:/-vs-}" >> cross.log 2>&1 || { say "$pair FAILED"; continue; }
  say "$pair $(grep -h 'Command finished: prism evaluate' cross.log | tail -1 | sed 's/.*candidate=/candidate=/' | cut -c1-260)"
done
