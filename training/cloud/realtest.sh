#!/usr/bin/env bash
# realtest.sh: the paid check of what the local sims cannot show, on two of the cheapest single-GPU boxes (RTX 30xx/A4000
# class, about $0.08/h; target spend under $0.15, hard cap: the kill switch trips at the spend this starts at + $0.30, and
# every box expires after 1 hour). Run by hand from cloud/, on mains power, with no instance on the account and no
# supervisor running; about 40 minutes. PrismSupervisor is disabled meanwhile (so it cannot start the real JOBS) and
# enabled again at the end; supervisor/ state is moved to supervisor/archive-pre-realtest-*/ (the blacklist stays).
# Box 1 (job rt1, one from-scratch S iteration):
#   A1 the guard's key check reaches the supervisor: results/rt1/guard says "up ok";
#   A2 the new status line shows the run collecting with a decisions/s rate;
#   A3 the onstart loop restarts a killed guard;
#   then the supervisor and driver are killed (a sleeping laptop) and the box's deadline set to now:
#   A4 the guard destroys its own box with the instance key (Vast stops listing it).
# Box 2 (job rt2):
#   B1 the guard's key check reaches the supervisor again; the supervisor and driver are killed;
#   B2 a guard given a bogus key reports fail (what the supervisor's probe reads);
#   with the deadline set to now:
#   B3 the last resort runs: three refused DELETEs, then a refused stop (guard.log, copied every 15 s);
#   B4 the box then leaves the running state (exited, offline or gone): the launch loop was ended;
#   B5 the kill switch destroys it.
# Prints PASS/FAIL per check to the terminal and supervisor/realtest.log; whatever happens, it destroys every jpml-rt box
# at the end and lists the instances left.
set -uo pipefail
S=$(cd "$(dirname "$0")" && pwd); cd "$S" || exit 1
VAST="$APPDATA/Python/Python312/Scripts/vastai.exe"
SSHO="-i $HOME/.ssh/id_ed25519_vast -o StrictHostKeyChecking=accept-new -o ConnectTimeout=15 -o LogLevel=ERROR"
L=supervisor
say() { echo "$(date +%H:%M:%S) $*" | tee -a "$L/realtest.log"; }
check() { if eval "$2"; then say "PASS $1"; else say "FAIL $1"; fi; }
vast() { timeout 120 "$VAST" "$@"; }
listing() { vast show instances --raw 2> /dev/null; }
status_of() { listing | python -c "import json,sys; i=next((i for i in json.load(sys.stdin) if str(i['id'])=='$1'), None); print('gone' if i is None else i.get('actual_status'))" 2> /dev/null | tr -d '\r'; }
on_box() { timeout 90 ssh $SSHO -p "$port" root@"$ip" "$@"; }
local_pids() { for f in /proc/[0-9]*/cmdline; do tr '\0' ' ' < "$f" 2> /dev/null | grep -qE "bash $S/(supervise|[.]drive-rt[12])[.]sh" && { f=${f%/cmdline}; echo "${f#/proc/}"; }; done; }
stop_local() { local pids; pids=$(local_pids); [ -n "$pids" ] && kill -9 $pids; sleep 2; [ -z "$(local_pids)" ] || say "WARNING: supervisor/driver processes survive: $(local_pids)"; }
finish() {
  stop_local
  for id in $(listing | python -c "import json,sys; print(' '.join(str(i['id']) for i in json.load(sys.stdin) if str(i.get('label')).startswith('jpml-rt')))" | tr -d '\r'); do
    vast destroy instance "$id" -y > /dev/null 2>&1 && say "destroyed instance $id"
  done
  touch "$L/FINISHED"; rm -f "$L/conf.path" "$L/awake"
  schtasks //change //tn PrismSupervisor //enable > /dev/null && say "PrismSupervisor enabled again"
  say "instances left: $(listing | python -c "import json,sys; print([(i['id'], i.get('label'), i.get('actual_status')) for i in json.load(sys.stdin)])" | tr -d '\r')"
}
# Waits up to MINUTES for CONDITION, printing the job's new status lines.
await() {  # JOB MINUTES CONDITION
  local until=$(( $(date +%s) + $2 * 60 )) seen
  seen=$(wc -l < "$L/status.log" 2> /dev/null || echo 0)
  until eval "$3" || [ "$(date +%s)" -gt "$until" ]; do
    sleep 20
    tail -n +$(( seen + 1 )) "$L/status.log" 2> /dev/null | grep " | $1 | " | tee -a "$L/realtest.log"
    seen=$(wc -l < "$L/status.log" 2> /dev/null || echo 0)
  done
}
start_supervisor() { rm -rf "$L/lock"; RT_JOB=$1 nohup bash "$S/supervise.sh" "$S/realtest.conf" >> "$L/realtest-supervisor.out" 2>&1 < /dev/null & }
box_address() { read -r ip port < <(vast show instance "$1" --raw | python -c "import json,sys; d=json.load(sys.stdin); p=((d.get('ports') or {}).get('22/tcp') or [{}])[0]; print(d.get('public_ipaddr'), p.get('HostPort'))" | tr -d '\r'); }

[ "$(listing)" = "[]" ] || { echo "the account has instances (or Vast cannot be read); not starting"; exit 1; }
[ -z "$(local_pids)" ] || { echo "a supervisor or driver runs; not starting"; exit 1; }
spent=$(vast show user --raw | python -c "import json,sys; print(round(abs(json.load(sys.stdin)['total_spend']), 3))" | tr -d '\r')
[ -n "$spent" ] || { echo "cannot read the spend"; exit 1; }
archive=$L/archive-pre-realtest-$(date +%m%d-%H%M); mkdir -p "$archive"
mv "$L"/{FINISHED,rentals,status.log,alerts.log,supervise.log,stderr.log,BUDGET,onstart.sh,heartbeat,awake,awake.pid,slow-upload,.battery} "$L"/.evals-* "$archive"/ 2> /dev/null
rm -rf "$L/lock" results/rt1 results/rt2
schtasks //change //tn PrismSupervisor //disable > /dev/null || { echo "cannot disable PrismSupervisor"; exit 1; }
trap finish EXIT
cat > realtest.conf <<CONF
# Written by realtest.sh: one tiny from-scratch S job on the cheapest single-GPU box.
JOBS=("\${RT_JOB:-rt1} S 2 ARMS=S GPUS=1 TABLES= ITERATIONS=1")
DECIDE=""
FASTFAIL_TABLE=""
MAX_BOXES=1
OFFER="num_gpus=1 gpu_name in [RTX_3060,RTX_3060_Ti,RTX_3070,RTX_3080,RTX_3090,RTX_4060_Ti,RTX_4070,RTX_A4000,RTX_A5000] cpu_cores_effective>=8 cuda_vers>=12.8 reliability>0.98 inet_down>=500 inet_down_cost<=0.005 inet_up_cost<=0.005 disk_space>=40 verified=true rentable=true geolocation notin [CN]"
MAX_DPH=0.15
MAX_RENTALS=4
SPEND_LIMIT=$(python -c "print(round($spent + 0.30, 3))" | tr -d '\r')
BILLING_RESERVE=0.05
BILLING_LAG_MINUTES=5
MAX_RENT_FAILURES=3
BASELINE=([1]="680000 225000")
SETUP_MINUTES=8
RETIRE_MINUTES=3
MAX_BOX_HOURS=1
STALE_MINUTES=10
CONF
say "start: spent \$$spent, kill switch at \$$(sed -n 's/^SPEND_LIMIT=//p' realtest.conf); state archived in $archive"

say "box 1: renting (job rt1)"
start_supervisor rt1
await rt1 30 'grep -qs "^up ok" results/rt1/guard && grep -qs " | rt1 | .*collect t=1 .*dec/s" $L/status.log'
check "A1 guard key check reached the supervisor (results/rt1/guard: $(cat results/rt1/guard 2> /dev/null))" 'grep -qs "^up ok" results/rt1/guard'
check "A2 status line shows collect with a rate" 'grep -qs " | rt1 | .*collect t=1 .*dec/s" $L/status.log'
stop_local
id=$(cat results/rt1/instance 2> /dev/null); [ -n "$id" ] || exit 1
box_address "$id"
say "box 1 is instance $id at $ip:$port; guard.ok: $(on_box 'cat /root/guard.ok; echo "(checked $(( $(stat -c %Y /root/guard.ok) - $(cat /root/booted) )) s after boot)"' | tr '\n' ' ')"
check "A3 the onstart loop restarts a killed guard" "on_box 'old=\$(cat /root/guard.pid); kill \$old; sleep 12; new=\$(cat /root/guard.pid); [ \"\$new\" != \"\$old\" ] && grep -qs guard.sh /proc/\$new/cmdline'"
on_box 'date +%s > /root/deadline' && say "box 1: deadline set to now; waiting for the guard"
for try in $(seq 18); do sleep 20; [ "$(status_of "$id")" = gone ] && break; done
check "A4 the guard destroyed its own box at the deadline (after $(( try * 20 )) s)" '[ "$(status_of "$id")" = gone ]'

say "box 2: renting (job rt2)"
start_supervisor rt2
await rt2 20 'grep -qs "^up ok" results/rt2/guard'
check "B1 guard key check reached the supervisor (results/rt2/guard: $(cat results/rt2/guard 2> /dev/null))" 'grep -qs "^up ok" results/rt2/guard'
stop_local
id=$(cat results/rt2/instance 2> /dev/null); [ -n "$id" ] || exit 1
box_address "$id"
say "box 2 is instance $id at $ip:$port"
on_box 'echo bogus > /root/.guard_key; kill $(cat /root/guard.pid)'; sleep 90
check "B2 a guard with a bogus key reports fail ($(on_box 'head -c 60 /root/guard.ok'))" "on_box 'grep -q ^fail /root/guard.ok'"
on_box 'date +%s > /root/deadline' && say "box 2: deadline set to now; waiting for the last resort"
for try in $(seq 48); do
  sleep 15
  on_box 'cat /root/guard.log' > results/rt2/guard.log.new 2> /dev/null && mv results/rt2/guard.log.new results/rt2/guard.log
  state=$(status_of "$id")
  [[ $state =~ ^(exited|offline|gone|stopped)$ ]] && break
  (( try % 4 )) || say "box 2: $state; guard: $(tail -1 results/rt2/guard.log 2> /dev/null | cut -c1-150)"
done
grep -E "DELETE|PUT|still up|killed" results/rt2/guard.log 2> /dev/null | cut -c1-200 | tee -a "$L/realtest.log"
check "B3 last resort ran: 3 refused DELETEs, then a refused stop (the launch-loop line may be cut off by the exit)"   '[ "$(grep -c " DELETE " results/rt2/guard.log)" -ge 3 ] && grep -q " PUT " results/rt2/guard.log'
check "B4 the box left the running state within 12 minutes ($state)" '[[ $state =~ ^(exited|offline|gone|stopped)$ ]]'
bash killswitch.sh; sleep 30
check "B5 the kill switch destroyed it" '[ "$(status_of "$id")" = gone ]'
