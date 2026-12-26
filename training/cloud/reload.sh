#!/usr/bin/env bash
# reload.sh [--at N] [--handover] JOB [FILE...]: swaps the job's bundle files on its running box without a new box. Each
# FILE (default bundle/finetune.sh and bundle/lineage.toml, plus bundle/finetune.env when present) is staged in the box's
# /root/work/.next, replacing any staged before, and in RESULTS/JOB/next, which drive.sh copies into its bundle/ once the
# box switched to them, so a replacement box gets the same (a box lost before then leaves the bundle as it was). Then it
# writes /root/work/RELOAD holding N: finetune.sh ends at its first evaluated version at or past N (without --at: its
# next), moves .next into /root/work and drive.sh's loop starts it again.
# --handover is for a box whose job an older drive.sh started (no reloading loop): handover-finetune.sh there moves the
# job onto the loop with the staged files, at the first evaluated version at or past N (without --at: as soon as a train
# or consolidation runs), and the job, its box and its driver go on.
# The box comes from RESULTS/JOB (default results/: instance, and the driver's "running at" line for it). ssh and scp
# calls time out.
at="" handover=""
while [[ ${1:-} == --* ]]; do case $1 in --at) at=$2; shift 2;; --handover) handover=1; shift;; *) echo "unknown option $1"; exit 1;; esac; done
[[ -z $at || $at =~ ^[0-9]+$ ]] || { echo "--at takes a version number"; exit 1; }
job=$1; shift
S=$(cd "$(dirname "$0")" && pwd)
results=${RESULTS:-$S/results}/$job
SSHO="-i $HOME/.ssh/id_ed25519_vast -o StrictHostKeyChecking=accept-new -o ConnectTimeout=20 -o LogLevel=ERROR -o ServerAliveInterval=30"
files=("$@")
[ $# -gt 0 ] || files=("$S/bundle/finetune.sh" "$S/bundle/lineage.toml" $(ls "$S/bundle/finetune.env" 2> /dev/null))
for file in "${files[@]}"; do [ -s "$file" ] || { echo "no file $file"; exit 1; }; done
box=$(cat "$results/instance") || exit 1
read -r ip port < <(awk -v box="$box" '/^=== / { mine = $0 ~ ("driver on instance " box "([^0-9]|$)") }
  mine && match($0, /running at [0-9.]+:[0-9]+/) { split(substr($0, RSTART + 11, RLENGTH - 11), at, ":"); ip = at[1]; port = at[2] }
  END { print ip, port }' "$results/driver.log")
[ -n "$port" ] || { echo "no running box of instance $box in $results/driver.log"; exit 1; }
remote() { timeout 120 ssh $SSHO -p "$port" root@"$ip" "$@"; }
if [ -n "$handover" ]; then
  check='! grep -qsa "[R]ELOADED" /proc/[0-9]*/cmdline || { echo "the box already runs a reloading driver loop: reload without --handover"; exit 1; }'
  switch="bash handover-finetune.sh $at"
else
  check='grep -qsa "[R]ELOADED" /proc/[0-9]*/cmdline || { echo "the box runs no reloading driver loop"; exit 1; }
    grep -qF "mv -f .next/" /root/work/finetune.sh || { echo "the box runs a finetune.sh that takes no staged files"; exit 1; }'
  switch="echo $at > RELOAD"
fi
remote "$check"' && rm -rf /root/work/.next.new && mkdir /root/work/.next.new' || exit 1
timeout 300 scp -q $SSHO -P "$port" "${files[@]}" root@"$ip":/root/work/.next.new/ || { echo "upload failed"; exit 1; }
[ -z "$handover" ] || timeout 120 scp -q $SSHO -P "$port" "$S/handover-finetune.sh" root@"$ip":/root/work/ || { echo "upload failed"; exit 1; }
switches=$(remote "cd /root/work && sed -i 's/\r$//' .next.new/* ${handover:+handover-finetune.sh} \
  && { grep -cE ' ([R]ELOADED\$|HANDOVER starts )' finetune.out 2> /dev/null || :; } && rm -rf .next && mv .next.new .next && { $switch; } >&2") \
  || { echo "swap failed"; exit 1; }
rm -rf "$results/next" && mkdir "$results/next" && cp "${files[@]}" "$results/next/" && echo "${switches:-0}" > "$results/next/.after" \
  || { echo "could not stage the files in $results/next"; exit 1; }
echo "$job ${handover:+hands over to the reloading loop and }reloads at $([ -n "$at" ] && echo "the first evaluated version at or past v$at" || echo "its next evaluated version") with ${files[*]##*/}"
