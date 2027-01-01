#!/usr/bin/env bash
# .drive-v41.sh INSTANCE DEADLINE：在笔记本上看着一台训练机，由 rent.sh 启动。总开关认 ".drive-NAME.sh ID" 这个名字。
# 上传程序（RESULTS 里有上次的状态就接着练）；每分钟备份日志、评测和新版本，状态文件每 STATE_MINUTES 分钟备份一次。
# 到 DEADLINE 前 WRAP_MINUTES 分钟让它停训并做最后评测。无论怎样结束都先备份再销毁机器，机器自己的 guard 是第二道保险。
id=$1 deadline=$2
here=$(cd "$(dirname "$0")" && pwd)
source "$here/conf.sh"
VAST=${VAST:-$APPDATA/Python/Python312/Scripts/vastai.exe}
say() { echo "$(date '+%m-%d %H:%M:%S') $*" | tee -a "$RESULTS/drive.log"; }
alert() { say "ALERT $*"; bash "$here/notify.sh" "v4.1 training" "$*" & }
sshopts=(-i "$HOME/.ssh/id_ed25519_vast" -o StrictHostKeyChecking=accept-new -o ConnectTimeout=12 -o LogLevel=ERROR -o ServerAliveInterval=15)
info() {
  timeout 60 "$VAST" show instance "$id" --raw 2> /dev/null | python -c "
import json,sys
box=json.load(sys.stdin)
port=(box.get('ports') or {}).get('22/tcp',[{}])[0].get('HostPort','-')
print(box.get('actual_status') or '-', (box.get('public_ipaddr') or '-').strip(), port, box.get('ssh_host') or '-', box.get('ssh_port') or '-')" 2> /dev/null | tr -d '\r'
}
run() { timeout "${LIMIT:-120}" ssh "${sshopts[@]}" -p "$port" root@"$ip" "$@"; }
connect() {  # 先试直连，再试 Vast 的中转。
  local status direct direct_port proxy proxy_port pair
  read -r status direct direct_port proxy proxy_port < <(info)
  [ "$status" = running ] || return 1
  for pair in "$direct $direct_port" "$proxy $proxy_port"; do
    read -r ip port <<< "$pair"
    [ "$port" != - ] && run true 2> /dev/null && return
  done
  false
}
gone() { timeout 60 "$VAST" show instances --raw 2> /dev/null | python -c "import json,sys; sys.exit(any(box['id'] == $id for box in json.load(sys.stdin)))"; }
# 把机器上比本地新或大小不同的文件取回来。先写临时目录再改名，中断不会弄坏上一份备份。
fetch() {  # FIND_ARGUMENTS
  local listed wanted
  listed=$(run "cd /root/work && find $1 -type f -printf '%s %T@ %p\n' 2> /dev/null; true") || return 1
  wanted=$(while read -r size time path; do
    [ "$(stat -c '%s %Y' "$RESULTS/$path" 2> /dev/null)" = "$size ${time%.*}" ] || echo "$path"
  done <<< "$listed")
  [ -n "$wanted" ] || return 0
  rm -rf "$RESULTS/.incoming"; mkdir -p "$RESULTS/.incoming"
  echo "$wanted" | LIMIT=900 run "cd /root/work && tar cf - --ignore-failed-read -T - 2> /dev/null" | tar xf - -C "$RESULTS/.incoming" || return 1
  (cd "$RESULTS/.incoming" && find . -type f) | while read -r path; do
    mkdir -p "$RESULTS/$(dirname "$path")"; mv -f "$RESULTS/.incoming/$path" "$RESULTS/$path"
  done
}
mirror() { fetch "*.out *.log evals runs/$RUN/logs runs/$RUN/grp runs/$RUN/settings.jsonl runs/$RUN/status.json $(snapshots)"; }
snapshots() { echo "\$(ls -d runs/$RUN/snapshots/*/policy.json 2> /dev/null | xargs -r -n1 dirname | tail -3)"; }
mirror_state() { fetch "runs/$RUN/training.bin runs/$RUN/state.json" && state_time=$(date +%s); }
finish() {
  trap - EXIT INT TERM
  if [ -n "$up" ]; then
    for try in 1 2 3; do mirror && mirror_state && say "final mirror done" && break; done
  fi
  for try in $(seq 30); do
    timeout 60 "$VAST" destroy instance "$id" -y > /dev/null 2>&1; sleep 5
    gone && { alert "box $id destroyed: ${reason:-driver ended}"; exit 0; }
    sleep 15
  done
  alert "COULD NOT DESTROY box $id"; exit 1
}
trap finish EXIT INT TERM
mkdir -p "$RESULTS"
boot_limit=$(( $(date +%s) + 420 ))
until connect; do
  [ "$(date +%s)" -gt $boot_limit ] && { reason="boot timeout"; exit 1; }
  sleep 6
done
say "box $id up at $ip:$port, deadline $(date -d @"$deadline" '+%m-%d %H:%M')"
if ! run '[ -s /root/work/finetune.out ]'; then
  [ "$(run 'for i in $(seq 20); do [ -s /root/guard.ok ] && break; sleep 3; done; cat /root/guard.ok')" = ok ] || { reason="no guard"; exit 1; }
  started=$(date +%s)
  run 'mkdir -p /root/work'
  tar cf - -C "$KIT" . | LIMIT=900 run 'tar xf - -C /root/work' || { reason="upload failed"; exit 1; }
  if [ -s "$RESULTS/runs/$RUN/training.bin" ]; then
    (cd "$RESULTS" && tar cf - evals "runs/$RUN") | LIMIT=1800 run 'tar xf - -C /root/work' || { reason="state upload failed"; exit 1; }
    say "resuming from the local mirror"
  fi
  rm -f "$RESULTS/finetune.out"
  say "uploaded in $(( $(date +%s) - started ))s"
  run 'cd /root/work; nohup setsid bash jpml/cloud/box.sh > box.out 2>&1 < /dev/null &'
fi
up=1 misses=0 state_time=$(date +%s) seen=$(cat "$RESULTS/finetune.out" 2> /dev/null | wc -l)
while sleep 60; do
  now=$(date +%s)
  if mirror; then misses=0; else misses=$((misses + 1)); connect; fi
  [ $misses = 10 ] && alert "no contact with box $id for 10 minutes"
  [ $misses -ge 30 ] && { [[ $(info) == running* ]] || { reason="box lost"; exit 1; }; }
  while read -r line; do
    say "box: $line"
    [[ $line == *FAILED* || $line == *EARLY* ]] && alert "$line"
  done < <(tail -n +$((seen + 1)) "$RESULTS/finetune.out" 2> /dev/null)
  seen=$(cat "$RESULTS/finetune.out" 2> /dev/null | wc -l)
  grep -q ALL_DONE "$RESULTS/finetune.out" 2> /dev/null && { reason="finished"; exit 0; }
  (( now - state_time >= STATE_MINUTES * 60 )) && mirror_state
  if [ -z "$wrapping" ] && (( now >= deadline - WRAP_MINUTES * 60 )); then
    run 'touch /root/work/STOP' && wrapping=1 && say "asked the box to stop and run its last evaluation"
  fi
  (( now >= deadline )) && { reason="deadline"; exit 0; }
done
