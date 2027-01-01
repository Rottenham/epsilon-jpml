#!/usr/bin/env bash
# evaluate.sh MODEL LABEL OPPONENT TABLE：一家对三家和三家对一家各打 WALLS 副牌山（默认 8192，共 65536 个半庄）。
# 报告 u4 曲线用的同一个 pt：换算成一家对三家时，每个半庄的连盟得点。
set -euo pipefail
source "$(dirname "$0")/env.sh"
model=$1 label=$2 opponent=$3 table=$4 walls=${WALLS:-8192} first=0
devices=(); for device in ${DEVICES//,/ }; do devices+=(--inference.devices "$device"); done
if [[ $DEVICES == cpu ]]; then speed=(--inference.kernels EAGER --inference.max-batch 64)
else speed=(--inference.kernels NATIVE --inference.precision BFLOAT16 --inference.max-batch 1024); fi
mkdir -p evals
log=evals/$label-$table.log
: > "$log"
for split in 1v3 3v1; do
  # 两种分法用不同的牌山，误差才能当作独立的来合并。
  prism evaluate --model "$model" --opponent "$opponent" --split $split --walls "$walls" --first-wall $first \
    "${devices[@]}" "${speed[@]}" ${TABLE_OPTIONS:-} >> "$log" 2>&1 || { say "$label $table FAILED"; exit 1; }
  first=$walls
done
say "$label $table $(awk 'match($0, / points=[-+0-9.]+ pointsError=[0-9.]+/) {
  split(substr($0, RSTART + 1, RLENGTH - 1), field, /[= ]/); sum += field[2]; square += field[4] ^ 2; n++ }
  END { if (n != 2) exit 1; printf "pt=%+.2f±%.2f", .75 * sum / 2, .75 * sqrt(square) / 2 }' "$log")"
