#!/usr/bin/env bash
# speed.sh [MINUTES]：从白纸训练几分钟，报告每小时半庄数。租机正式训练前只跑这个。
set -euo pipefail
source "$(dirname "$0")/env.sh"
minutes=${1:-20} run=runs/speed
rm -rf "$run"
prism settings create --run "$run" --settings "$(dirname "$0")/train.toml" --set "machine.gpus=[${DEVICES//gpu/}]" > speed.log 2>&1
prism train --run "$run" --minutes "$minutes" >> speed.log 2>&1 || { tail -20 speed.log; say "speed FAILED"; exit 1; }
cat "$run"/logs/* | grep -h "Collected policy\|Published policy\|Rank models" > speed-steps.log
bash "$(dirname "$0")/games.sh" "$run" | tail -1 | while read -r version games; do
  say "speed v$version games=$games minutes=$minutes perHour=$(( games * 60 / minutes ))"
done
