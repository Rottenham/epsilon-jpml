#!/usr/bin/env bash
# Continue a fine-tune arm moved from another box. Waits for runs/$ARM.ready (written once runs/$ARM, $ARM.toml and
# evals/$ARM have arrived), switches the run to both GPUs, then trains the comma-separated STEPS (iterations per
# segment) and plays the evaluation TABLES after each segment, like finetune.sh. With KEEP set, every version and the
# game records go to keep/ at the end. Progress goes to finetune.out.
set -uo pipefail
cd /root/work && source env.sh
prism() { java -jar prism4p-linux.jar "$@"; }
say() { echo "$(date +%H:%M:%S) $*" >> finetune.out; }
name=$ARM run=runs/$ARM tables=${TABLES:-vs760}
until [ -e "$run.ready" ]; do sleep 10; done
prism settings change --run "$run" --reason "moved to a two-GPU box" \
  --change 'inference.devices=["gpu0", "gpu1"]' --change 'learner.devices=["gpu1", "gpu0"]' \
  --change "table.activeGames=${ACTIVE_GAMES:-16384}" >> "$name.log" 2>&1 || { say "$name SETTINGS CHANGE FAILED"; exit 1; }
say "$name resumed on two GPUs"
for step in ${STEPS//,/ }; do
  prism consolidate --run "$run" >> "$name.log" 2>&1 || { say "$name CONSOLIDATE FAILED"; break; }
  prism train --run "$run" --stop-after "$step" >> "$name.log" 2>&1 || { say "$name TRAIN FAILED"; break; }
  version=$(( 10#$(ls "$run/snapshots" | sort | tail -1) ))
  say "$name trained to v$version ($(( (version - 1) * 65536 )) games)"
  for table in ${tables//,/ }; do
    prism evaluate --settings "$name.toml" --snapshots "$run" --versions "$version..$version" --table "$table" \
      --out "evals/$name" >> "$name-eval.log" 2>&1 || { say "$name $table v$version FAILED"; continue; }
    say "$name $table v$version $(grep -h 'Command finished: prism evaluate' "$name-eval.log" | tail -1 | cut -c1-300)"
  done
done
[ -n "${KEEP:-}" ] && mkdir -p keep && cp -r "$run/snapshots" "keep/$name-snapshots" && cp -r "$run/grp" "keep/$name-grp"
