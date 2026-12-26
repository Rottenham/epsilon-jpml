#!/usr/bin/env bash
# handover-finetune.sh [AT], on the box (reload.sh --handover): moves a job that an older drive.sh started, whose wrapper
# ends the job (ALL_DONE) once finetune.sh exits, onto drive.sh's reloading loop with the files reload.sh staged in .next,
# keeping the run, the box and the driver. It checks, then waits in the background: when a train or consolidate prism runs
# whose result is the first evaluated version at or past AT (any, without AT) it kills the old wrapper, then the old
# finetune.sh, but not that prism: its step finishes and stays. Once no prism runs, .next moves into place and
# the loop starts with the old wrapper's environment; the new finetune.sh evaluates and goes on from that version. Killing
# only at a train or consolidate loses no evaluation line (each would replay as "already measured"). STEP (default 8:
# arms V4 and S) is the versions per segment. Lines in finetune.out: HANDOVER.
cd "$(dirname "$0")" || exit 1
pids() { local f; for f in /proc/[0-9]*/cmdline; do [[ $(tr '\0' ' ' 2> /dev/null < "$f") =~ $1 ]] && { f=${f%/cmdline}; echo "${f#/proc/}"; }; done; }
say() { echo "$(date +%H:%M:%S) HANDOVER $*" >> finetune.out; }
wrapper=$(pids 'PREPARE_DONE.*bash finetune\.sh; echo ALL_DONE') script=$(pids '(^|/)bash finetune\.sh $')
envargs=$(tr '\0' ' ' < "/proc/$wrapper/cmdline" 2> /dev/null | sed -n 's/.*; env \(.*\) bash finetune\.sh; echo ALL_DONE.*/\1/p')
if [ "$1" != --run ]; then
  grep -qsa '[R]ELOADED' /proc/[0-9]*/cmdline && { echo "the box already runs a reloading loop"; exit 1; }
  [ -z "$(pids 'handover-finetune\.sh --run')" ] || { echo "a handover already waits on the box"; exit 1; }
  [ "$(wc -w <<< "$wrapper $script")" = 2 ] && [ -n "$envargs" ] || { echo "the box runs no single old wrapper and finetune.sh"; exit 1; }
  [ -s .next/finetune.sh ] || { echo "no finetune.sh staged in .next"; exit 1; }
  nohup bash "$0" --run "$@" > /dev/null 2>&1 < /dev/null &
  echo "handover queued${1:+ for v$1}"; exit 0
fi
step=${STEP:-8} at=${2:-0} arms=$(sed -n 's/.*ARMS=\([^ ]*\).*/\1/p' <<< "$envargs")
newest() { local arm last=1 version; for arm in ${arms//,/ }; do version=$(ls "runs/$arm/snapshots" 2> /dev/null | sort | tail -1)
  (( 10#${version:-1} > last )) && last=$(( 10#$version )); done; echo $last; }
boundary=$(( at > 1 ? (at + step - 2) / step * step + 1 : 0 ))
# A train ends at the next segment boundary; a consolidation runs at its version.
ready() { version=$(newest)
  for running in train consolidate; do [ -n "$(pids "java -jar prism4p-linux\\.jar $running ")" ] && break; running=""; done
  case $running in train) (( version >= boundary - step ));; consolidate) (( version >= boundary ));; *) false;; esac; }
# Frozen, the old finetune.sh cannot start its next step between the check and the kill.
while :; do
  kill -0 "$script" 2> /dev/null || { say "abandoned: finetune.sh ended at v$(newest)"; exit 1; }
  ready && kill -STOP "$script" && { ready && break; kill -CONT "$script"; }
  sleep 2
done
kill -9 "$wrapper" || { kill -CONT "$script"; say "abandoned: the old wrapper was gone at v$version"; exit 1; }
kill -9 "$script"
tail -n 1 finetune.out | grep -q ALL_DONE && { say "abandoned: the job had ended"; exit 1; }
echo "$envargs" > handover.env
say "stopped the old loop at v$version during its $running; waits for its prism"
while [ -n "$(pids 'prism4p-linux\.jar')" ]; do sleep 5; done
mv -f .next/* . && rmdir .next
say "starts the reloading loop at v$(newest)"
nohup bash -c "until grep -q PREPARE_DONE prepare.out 2>/dev/null; do sleep 10; done; while env $envargs bash finetune.sh; [ -e RELOAD ]; do rm -f RELOAD; echo \$(date +%H:%M:%S) RELOADED >> finetune.out; done; echo ALL_DONE >> finetune.out" > /dev/null 2>&1 < /dev/null &
