#!/usr/bin/env bash
# killswitch.sh: the budget's last line, independent of supervise.sh (it reads only SPEND_LIMIT, MAX_BOXES,
# BILLING_RESERVE, BILLING_LAG_MINUTES, MAX_DPH and MAX_BOX_HOURS from the supervisor's config, which supervisor/conf.path names (else
# supervise.conf), and the rentals log). The PrismKillswitch scheduled task runs it every 5 minutes, also on battery; in
# PowerShell, it was created by:
#   Register-ScheduledTask PrismKillswitch -Action (New-ScheduledTaskAction wscript.exe C:\path\to\training\cloud\killswitch.vbs) -Trigger (New-ScheduledTaskTrigger -Once -At (Get-Date) -RepetitionInterval (New-TimeSpan -Minutes 5)) -Settings (New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -StartWhenAvailable -MultipleInstances IgnoreNew -ExecutionTimeLimit (New-TimeSpan -Minutes 30))
# Each run it destroys every instance Vast shows exited, unknown, offline or stopped (they bill disk with no guard left on
# them), or not running 8 minutes after it was first seen (a box stuck loading has no guard yet), or still listed 15 minutes
# past MAX_BOX_HOURS (its guard could not destroy it), and alerts when
# instances exist while the supervisor's heartbeat (supervisor/heartbeat) is over 3 minutes old and some instance has
# no driver of its own (a .drive-NAME.sh ID process, as a one-off evaluation box has; those are only logged).
# When the account has spent (|total_spend|) SPEND_LIMIT less the reserve (BILLING_RESERVE plus BILLING_LAG_MINUTES,
# default 5, of the instances' hourly cost), when more than MAX_BOXES + KILLSWITCH_EXTRA_BOXES + 1 instances exist, or when
# more than 2 x (MAX_BOXES + KILLSWITCH_EXTRA_BOXES) + 3 rentals began within the last hour (Vast's start_date of every instance it has listed, and the
# rentals log), it writes supervisor/FINISHED, ends the local supervisor and drivers, and destroys every instance on the
# account until a fresh listing shows none. A vastai call that keeps failing raises an alert, as does every trip. It
# logs to supervisor/killswitch.log.
set -o pipefail
S=$(cd "$(dirname "$0")" && pwd)
L=$S/supervisor
vast() { timeout 120 "$APPDATA/Python/Python312/Scripts/vastai.exe" "$@"; }
mkdir -p "$L"
touch "$L/rentals" "$L/killswitch.seen"
log() { echo "$(date '+%m-%d %H:%M:%S') $*" >> "$L/killswitch.log"; }
alert() { log "ALERT $*"; bash "$S/notify.sh" "Prism kill switch" "$*"; }
CONF=$(cat "$L/conf.path" 2> /dev/null); [ -f "$CONF" ] || CONF=$S/supervise.conf
conf() { tr -d '\r' < "$CONF" | sed -nE "s/(^|.*[ ;])$1=[\"']?([0-9.]+).*/\2/p" | tail -1; }
retry() {  # FUNCTION: runs it up to five times, 20 seconds apart, until it succeeds; else alerts and exits
  local try
  for try in 1 2 3 4 5; do "$1" && return; sleep 20; done
  alert "vastai failed five times in a row ($1); the kill switch tries again in 5 minutes"
  exit 1
}
spending() { spent=$(vast show user --raw 2> /dev/null | python -c "import json,sys; print(round(abs(json.load(sys.stdin)['total_spend']), 3))" 2> /dev/null | tr -d '\r'); }
listing() { instances=$(vast show instances --raw 2> /dev/null | python -c "import json,sys; d=json.load(sys.stdin); assert isinstance(d, list); print(json.dumps(d))" 2> /dev/null); }
ids() { echo "$instances" | python -c "import json,sys; print(' '.join(str(i['id']) for i in json.load(sys.stdin)))" | tr -d '\r'; }
cmdlines() { for f in /proc/[0-9]*/cmdline; do tr '\0' ' ' < "$f"; echo; done 2> /dev/null; }
local_jobs() { cmdlines | grep -cE '^[^ ]*bash ([^ ]*/)?(supervise|[.]drive-[^ ]+)[.]sh'; }
# Destroys every instance until a fresh listing shows none; false when some survive five rounds.
destroy_all() {
  local round left id
  for round in 1 2 3 4 5; do
    retry listing
    left=$(ids)
    [ -n "$left" ] || return 0
    for id in $left; do
      if vast destroy instance "$id" -y 2> /dev/null | grep -q destroying; then log "destroyed instance $id"
      else log "could not destroy instance $id"; fi
    done
    sleep 30
  done
  false
}

limit=$(conf SPEND_LIMIT) boxes=$(conf MAX_BOXES) extra=$(conf KILLSWITCH_EXTRA_BOXES) reserve=$(conf BILLING_RESERVE) lag=$(conf BILLING_LAG_MINUTES) dph=$(conf MAX_DPH) box_hours=$(conf MAX_BOX_HOURS)
[ -n "$limit" ] && [ -n "$boxes" ] || { alert "cannot read SPEND_LIMIT and MAX_BOXES from $CONF"; exit 1; }
retry spending
retry listing
read -r count recent hourly cull < <(echo "$instances" | python -c "
import json,sys,time
now=time.time()
boxes=json.load(sys.stdin)
seen_path, rentals_path = sys.argv[1:]
seen=dict(line.split()[:2] for line in open(seen_path) if len(line.split()) >= 2)
for box in boxes: seen.setdefault(str(box['id']), str(box.get('start_date') or now))
open(seen_path, 'w').write(''.join(f'{id} {start}\n' for id, start in seen.items() if now - float(start) < 86400))
recent={id for id, start in seen.items() if now - float(start) < 3600}
for number, line in enumerate(open(rentals_path)):
    fields=line.split()
    if len(fields) >= 3 and now - float(fields[2]) < 3600: recent.add(fields[0] if fields[0] != '?' else f'?{number}')
hourly=sum(max(i.get('dph_total') or ${dph:-3}, (i.get('dph_base') or 0) + (i.get('storage_total_cost') or 0)) for i in boxes)
cull=[f\"{i['id']}:{i.get('actual_status')}\" for i in boxes if i.get('actual_status') in ('exited', 'unknown', 'offline')
      or i.get('intended_status') == 'stopped' or (i.get('actual_status') != 'running' and now - float(seen[str(i['id'])]) > 480)
      or now - float(seen[str(i['id'])]) > ${box_hours:-1} * 3600 + 900]
print(len(boxes) - len(cull), len(recent), round(hourly, 3), *cull)" "$(cygpath -w "$L/killswitch.seen")" "$(cygpath -w "$L/rentals")" | tr -d '\r')
[ -n "$recent" ] || { alert "could not count the instances and rentals"; exit 1; }
for box in $cull; do
  if vast destroy instance "${box%%:*}" -y 2> /dev/null | grep -q destroying; then alert "destroyed instance ${box%%:*} ($box: no guard runs on it)"
  else alert "could not destroy instance ${box%%:*} ($box)"; fi
done
heartbeat=$(( $(date +%s) - $(stat -c %Y "$L/heartbeat" 2> /dev/null || echo 0) ))
if [ "$count" -gt 0 ] && [ "$heartbeat" -gt 180 ]; then
  owned=$(cmdlines | grep -oE '[.]drive-[^ /]+[.]sh [0-9]+' | cut -d' ' -f2)
  unwatched=$(for id in $(ids); do grep -qx "$id" <<< "$owned" || echo "$id"; done | xargs)
  message="the supervisor's heartbeat is $(( heartbeat / 60 )) minutes old"
  if [ -n "$unwatched" ]; then alert "$message and no driver owns instance(s) $unwatched: nothing is watching them"
  else log "$message; every instance has its own driver"; fi
fi
max_recent=$(( 2 * (boxes + ${extra:-0}) + 3 )) reason="" limit=$(python -c "print(round($limit - ${reserve:-0.05} - $hourly * ${lag:-5} / 60, 3))" | tr -d '\r')
python -c "import sys; sys.exit(0 if $spent >= $limit else 1)" && reason="the account has spent \$$spent of its \$$limit limit (after the reserve)"
[ "$count" -gt $(( boxes + ${extra:-0} + 1 )) ] && reason="${reason:+$reason; }$count instances exist (MAX_BOXES=$boxes, KILLSWITCH_EXTRA_BOXES=${extra:-0})"
[ "$recent" -gt "$max_recent" ] && reason="${reason:+$reason; }$recent rentals began within the last hour (at most $max_recent)"
[ -n "$reason" ] || { log "ok: spent \$$spent of \$$limit, $count instances, $recent rentals in the last hour"; exit 0; }
running=$(local_jobs)
if [ "$count" = 0 ] && [ "$running" = 0 ] && [ -e "$L/FINISHED" ]; then log "tripped, nothing left to stop: $reason"; exit 0; fi
touch "$L/FINISHED"
if [ "$running" -gt 0 ]; then
  PATTERN='bash\.exe.? (\S*[/\x5C])?(supervise|\.drive-\S+)\.sh( |$)' powershell.exe -NoProfile -Command \
    'Get-CimInstance Win32_Process | Where-Object { $_.CommandLine -match $env:PATTERN } | Invoke-CimMethod -MethodName Terminate | Out-Null' > /dev/null 2>&1
  sleep 2
  [ "$(local_jobs)" = 0 ] || alert "TRIPPED, but supervisor or driver processes survive; end them by hand"
fi
if destroy_all; then
  rm -f "$L/awake"
  alert "TRIPPED ($reason): ended $running supervisor/driver processes, destroyed every instance, wrote supervisor/FINISHED"
else
  alert "TRIPPED ($reason), but instances $(ids) survive five destroy rounds; destroy them by hand"
fi
