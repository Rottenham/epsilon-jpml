#!/usr/bin/env bash
# train.sh RUN：训练一段、评测最新版本，直到出现 STOP 文件。再次运行会从保存的状态继续。
# SEGMENT：每段的分钟数。START：只继承权重的策略目录，不设就从白纸开始。TABLES：对手，"名字=策略目录"，用逗号分开。
# 开局版本隔得密，只评测每段结束时最新的版本；u4 对照见 yardsticks.tsv，按半庄数比，不按版本号比。
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd)
source "$here/env.sh"
run=$1 segment=${SEGMENT:-120} tables=${TABLES:-v760=/root/work/v760-jpml,s273=/root/work/s273-jpml}
name=$(basename "$run")
if [ ! -d "$run" ]; then
  prism settings create --run "$run" --settings "$here/train.toml" --set "machine.gpus=[${DEVICES//gpu/}]" \
    ${START:+--set "start='$START'"} > "$name.log" 2>&1 || { say "$name SETTINGS FAILED"; exit 1; }
fi
while [ ! -e STOP ]; do
  prism train --run "$run" --minutes "$segment" >> "$name.log" 2>&1 || { say "$name TRAIN FAILED ($?)"; exit 1; }
  version=$(ls "$run/snapshots" | grep -xE '[0-9]+' | sort -n | tail -1)
  games=$(bash "$here/games.sh" "$run" | tail -1 | cut -f2)
  say "$name at v$version after $games games"
  for table in ${tables//,/ }; do
    grep -q " $name-$version ${table%%=*} pt=" finetune.out 2> /dev/null && continue
    bash "$here/evaluate.sh" "$run/snapshots/$version" "$name-$version" "${table#*=}" "${table%%=*}"
  done
done
say "$name stopped (STOP)"
