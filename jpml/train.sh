#!/usr/bin/env bash
# train.sh RUN：一直训练到出现 STOP 文件。每发布一个大版本（编号不小于 FIRST）就暂停，依次打 TABLES 里的对手，再继续。
# 再次运行会从保存的状态继续，并补上没评测的最新版本。START：只继承权重的策略目录，不设就从白纸开始。
# u4 对照见 yardsticks.tsv，按四卡小时比，不按版本号比。
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd)
source "$here/env.sh"
run=$1 first=${FIRST:-52} tables=${TABLES:-s273=/root/work/s273,u4_v569=/root/work/u4_v569}
name=$(basename "$run") failures=0
mkdir -p evals
newest() { ls "$run/snapshots" 2> /dev/null | grep -xE '[0-9]+' | sort -n | tail -1; }
due() { local snapshot=$(newest); [ -n "$snapshot" ] && (( 10#$snapshot >= first )) && [ ! -e "evals/$name-$snapshot.done" ]; }
judge() {
  local snapshot=$(newest) table
  say "$name v$((10#$snapshot)) games=$(bash "$here/games.sh" "$run" | tail -1 | cut -f2)"
  # 最早几个大版本差距大、间隔短，用四分之一的牌山。
  for table in ${tables//,/ }; do
    WALLS=${WALLS:-$(( 10#$snapshot < 54 ? 2048 : 8192 ))} \
      bash "$here/evaluate.sh" "$run/snapshots/$snapshot" "$name-$snapshot" "${table#*=}" "${table%%=*}"
  done
  touch "evals/$name-$snapshot.done"
}
if [ ! -d "$run" ]; then
  prism settings create --run "$run" --settings "$here/train.toml" --set "machine.gpus=[${DEVICES//gpu/}]" \
    ${START:+--set "start='$START'"} ${SETTINGS:-} > "$name.log" 2>&1 || { say "$name SETTINGS FAILED"; exit 1; }
fi
while :; do
  due && judge
  [ -e STOP ] && break
  started=$SECONDS
  prism train --run "$run" >> "$name.log" 2>&1 &
  training=$!
  while sleep 5; kill -0 $training 2> /dev/null; do
    if [ -e STOP ] || due; then prism control stop --run "$run" >> "$name.log" 2>&1; break; fi
  done
  wait $training && { failures=0; continue; }
  grep "Command finished: prism train" "$name.log" | tail -1 | grep -q STOPPED && { failures=0; continue; }
  (( SECONDS - started > 1800 )) && failures=0
  failures=$((failures + 1))
  say "$name TRAIN FAILED ($failures of 3)"
  [ $failures = 3 ] && exit 1
  sleep 30
done
say "$name stopped (STOP)"
