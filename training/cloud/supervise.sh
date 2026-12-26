#!/usr/bin/env bash
# supervise.sh [CONFIG]: keeps the jobs in CONFIG (default supervise.conf) training until each reaches its target version,
# without anyone watching. Each job has its own drive.sh, which mirrors the run home every minute and destroys its box
# after a final mirror. Every box carries guard.sh from its first second (rent puts it in the onstart script). Every
# minute the supervisor:
# - moves each box's deadline (/root/deadline, which guard.sh enforces on the box) to the moment the account's total
#   spend (Vast's total_spend, which ignores the credit and any automatic top-up) would reach SPEND_LIMIT less
#   BILLING_RESERVE plus BILLING_LAG_MINUTES (default 5) of the instances' hourly cost (billing lag, the guard's polling)
#   at the hourly cost of every instance in any state plus MAX_DPH for each box the jobs may still rent. Should the
#   laptop sleep or the supervisor die, the boxes destroy themselves there, so spending never passes the limit. Each box
#   also destroys itself at its expiry (MAX_BOX_HOURS after it was rented, set at rental in its onstart script, so it
#   holds from the first second; the probe moves it when MAX_BOX_HOURS changes); a job is replaced (no blacklist)
#   RETIRE_MINUTES before it;
# - destroys every instance on the account that no running driver owns (a crashed driver, a failed destroy, a rental
#   whose reply was lost), and stops only once the account has no instance left;
# - retires every job (mirror first) while the deadline is less than RETIRE_MINUTES (default 10) away;
# - probes each box (at most a minute; results/NAME/guard shows the guard and its key check) and restarts its guard
#   should it have died: REPLACE (the driver mirrors and frees the box, then the job moves on) when the guard cannot be
#   restarted, when the guard reports that the instance's key failed its check (or has not checked within 5 minutes),
#   when Vast shows the box exited, unknown or stopped (offline only counts once unreachable),
#   after 5 minutes without a working GPU (util >= 5% with memory in use) under a running prism, after STALE_MINUTES
#   without any file change in /root/work, after 5 minutes unreachable, or after 15 collect minutes under half the
#   BASELINE decisions/s of its GPU count (an alert after 5);
# - estimates (estimate.py) when each job reaches its target from its measured speed (from the fourth rows sample of a
#   collect); should that come after the budget of the job boxes alone (no orphans, no boxes still to rent) runs out for
#   5 minutes in a row, alerts once (LATE) and keeps training: only results/NAME/STOP_OK, approved by the user, stops
#   the run at its next version (STOPPED); the budget deadline below still ends the box when the money runs out;
# - starts a driver for each job that has none: on the job's box while it is up and was not retired; else on a newly
#   rented box (at most MAX_RENTALS rental attempts, only on mains power, only while the budget, less what the other job
#   boxes may still bill until their expiry, pays SETUP_MINUTES of boot and prepare plus the work left at the baseline
#   speed, at most MAX_BOX_HOURS, at MAX_DPH) that resumes the run from the local mirror; a job is held after
#   MAX_RENT_FAILURES (default 5) rentals in a row fail;
# - blacklists the machine of a box that failed to boot, failed its smoke test, was slow (prepare; upload, unless two
#   boxes in a row were, which points at the laptop's uplink and holds the job) or was replaced for its own fault, never
#   of a box that merely vanished or reached its expiry;
# - runs the DECIDE comparison until it retires the weaker arm;
# - retires an arm whose FASTFAIL_TABLE evaluations stop paying: the first must beat the start by one standard error,
#   each later one must beat the one before;
# - keeps at most MAX_BOXES jobs on boxes; a job never started waits in JOBS order until a box is free.
# A job whose box ends short of its target without a new version three times is held. Actions, alerts and evaluations
# go to supervisor/*.log, and
# each minute a line per active job to supervisor/status.log (job | machine | phase | time in it | progress and rate |
# GPU util | CPU of the box's vCPUs | ETA | budget stop | spent/limit); alerts also raise a Windows notification. It
# re-reads CONFIG every minute (the kill switch reads the same file, named in supervisor/conf.path), touches
# supervisor/heartbeat (the kill switch alerts when it goes stale while instances exist), holds a Windows keep-awake
# request while any instance exists (idle sleep only: closing the lid still sleeps the laptop), alerts when Vast cannot
# be read for 3 minutes or a pass takes over 3 minutes, and runs once (supervisor/lock). It exits once every job is done
# or held and the account has no instance left, or when supervisor/FINISHED appears (the kill switch writes it).
S=$(cd "$(dirname "$0")" && pwd)
RETIRE_MINUTES=10 SETUP_MINUTES=8 MAX_RENT_FAILURES=5 BILLING_LAG_MINUTES=5
CONF=$(cd "$(dirname "${1:-$S/supervise.conf}")" && pwd)/$(basename "${1:-supervise.conf}")
source <(tr -d '\r' < "$CONF")
VAST="$APPDATA/Python/Python312/Scripts/vastai.exe"
SSHO="-i $HOME/.ssh/id_ed25519_vast -o ConnectTimeout=15 -o LogLevel=ERROR -o ServerAliveInterval=15 -o ServerAliveCountMax=2"
L=$S/supervisor
mkdir -p "$L"
[ -e "$L/FINISHED" ] && exit 0
if ! mkdir "$L/lock" 2> /dev/null; then grep -qs supervise "/proc/$(cat "$L/lock/pid" 2> /dev/null)/cmdline" && exit 0; fi
echo $$ > "$L/lock/pid"
trap 'rm -rf "$L/lock"' EXIT
echo "$CONF" > "$L/conf.path"
touch "$L/blacklist" "$L/rentals"
DISK=${DISK:-80}
declare -A idle unreachable slow sample late ontime guardwait
now() { date +%s; }
log() { echo "$(date '+%m-%d %H:%M:%S') $*" >> "$L/supervise.log"; }
alert() { log "ALERT $*"; echo "$(date '+%m-%d %H:%M') $*" >> "$L/alerts.log"; bash "$S/notify.sh" "Prism supervisor" "$*" & }
# Prints a Python expression over the instance (i) with id $1 in the listing $instances; i is {} when absent.
field() { echo "$instances" | python -c "import json,sys; i=next((i for i in json.load(sys.stdin) if str(i['id'])=='$1'), {}); print($2)" 2>/dev/null | tr -d '\r'; }
latest() { ls "$1/snapshots" 2>/dev/null | sort | tail -1 | sed 's/^0*//'; }
procs() { local f arg line; for f in /proc/[0-9]*/cmdline; do line=; while IFS= read -r -d '' arg; do line+="$arg "; done 2> /dev/null < "$f"; echo "$line"; done; }
# NAME INSTANCE of each running driver, found by its command line (so it holds across supervisor restarts).
drivers() { procs | sed -nE "s#^[^ ]*bash $S/[.]drive-([^ ]+)[.]sh ([0-9]+) .*#\1 \2#p"; }
driver_alive() { drivers | grep -q "^$1 "; }
vast() { timeout 120 "$VAST" "$@"; }
destroy() { vast destroy instance "$1" -y 2> /dev/null | grep -q destroying; }
on_battery() { [ "$(powershell.exe -NoProfile -Command '(Get-CimInstance Win32_Battery).BatteryStatus' 2> /dev/null | tr -d '\r')" = 1 ]; }
# Holds a Windows keep-awake request (ES_CONTINUOUS | ES_SYSTEM_REQUIRED) from a hidden PowerShell while supervisor/awake
# exists.
keep_awake() {
  [ -e "$L/awake" ] && grep -qsi powershell "/proc/$(cat "$L/awake.pid" 2> /dev/null)/cmdline" && return
  touch "$L/awake"
  AWAKE=$(cygpath -w "$L/awake") nohup powershell.exe -NoProfile -WindowStyle Hidden -Command 'Add-Type -Name P -Namespace W -MemberDefinition "[DllImport(\"kernel32.dll\")] public static extern uint SetThreadExecutionState(uint f);"; if (-not [W.P]::SetThreadExecutionState([uint32]2147483649)) { exit 1 }; while (Test-Path $env:AWAKE) { Start-Sleep 20 }' > /dev/null 2>&1 < /dev/null &
  echo $! > "$L/awake.pid"
}
# True while the budget left pays DOLLARS more.
affordable() { [ -n "$left" ] && python -c "import sys; sys.exit(0 if $left >= $1 else 1)" 2>/dev/null; }
# Prints the BASELINE decisions/s and games/hour of REMOTE_ENV's GPU count (else of the nearest smaller one).
baseline() {  # REMOTE_ENV
  local gpus
  gpus=$(sed -n 's/.*GPUS=\([0-9]*\).*/\1/p' <<< "$1")
  for (( gpus = ${gpus:-1}; gpus > 0; gpus-- )); do [ -n "${BASELINE[gpus]}" ] && { echo "${BASELINE[gpus]}"; return; }; done
}
# Prints estimate.py's GAMES PERCENT DPS SECONDS MEASURED for the job.
estimate() {  # NAME ARM TARGET REMOTE_ENV [ITERATION STEP ROWS ROWS_PER_SECOND]
  python "$S/estimate.py" "$S/results/$1" "$2" "$3" $(baseline "$4") "${@:5}" 2> /dev/null | tr -d '\r'
}
clock() { [ -n "$1" ] && date -d "@$1" +%H:%M || echo "?"; }
# Asks the run on the box to stop at its next safe point (STEP) or after its open iteration (ITERATION); with STOP,
# finetune.sh then ends every arm.
control_stop() {  # IP PORT ARM AT [STOP]
  timeout 120 ssh -n $SSHO -p "$2" root@"$1" "cd /root/work && ${5:+touch STOP &&} source env.sh && java -jar prism4p-linux.jar control stop --run runs/$3 --at $4"
}
status_line() {  # NAME PHASE SINCE PROGRESS GPU CPU ETA
  echo "$(date +%H:%M) | $1 | m$(cat "$S/results/$1/machine" 2> /dev/null || echo -) | $2 | $(( ($(now) - ${3:-$(now)}) / 60 ))m | ${4:--} | gpu ${5:--} | cpu ${6:--} | eta ${7:--} | stop $(clock "$deadline") | \$${spent:-?}/\$$SPEND_LIMIT" >> "$L/status.log"
}
# The status line of a job whose box shows no live Prism step: the driver's phase, with DETAIL after its own.
phase_line() {  # NAME [DETAIL]
  local phase since detail
  read -r phase since detail 2> /dev/null < "$S/results/$1/phase"
  status_line "$1" "${phase:-renting}" "$since" "$detail${2:+ $2}"
}

start_driver() {  # NAME INSTANCE REMOTE_ENV RESUME_ARM ARM
  local d=$S/results/$1
  driver_alive "$1" && { alert "$1: refused a second driver"; return; }
  cp "$S/drive.sh" "$S/.drive-$1.sh"
  echo "$2" > "$d/instance"
  touch "$d/driver.started"
  echo "$(latest "$d/runs/$5" | grep . || echo 1)" > "$d/start-version"
  echo "=== $(date '+%m-%d %H:%M:%S') driver on instance $2${4:+, resuming $4}" >> "$d/driver.log"
  (cd "$S"; RESUME=$4 nohup bash "$S/.drive-$1.sh" "$2" "$1" finetune.sh $(( ${MAX_BOX_HOURS:-24} * 3600 )) "$3" >> "$d/driver.log" 2>&1 < /dev/null &)
  owned="$owned $2 "
  idle[$1]=0 unreachable[$1]=0
  log "$1: driver on instance $2${4:+, resuming $4 from v$(latest "$d/runs/$4")}"
}

# Rents the cheapest matching offer (priced with its disk) on a machine not blacklisted, with guard.sh, its expiry and
# the current deadline in the onstart script; counts the attempt unless Vast clearly refused it; prints the instance
# id ("?" when the reply was lost: the instance, if any, is destroyed next minute as unowned) and the machine id.
rent() {  # NAME
  local offer machine id
  read -r offer machine < <(vast search offers "$OFFER" --storage $DISK -o dph_total --raw 2>/dev/null | python -c "
import json,sys
banned=set(open(r'$(cygpath -w "$L/blacklist")').read().split())
o=next((o for o in json.load(sys.stdin) if str(o['machine_id']) not in banned and o['dph_total'] <= $MAX_DPH), None)
print(o['id'], o['machine_id']) if o else print()" | tr -d '\r')
  [ -n "$offer" ] || return 1
  expires=$(( $(now) + MAX_BOX_HOURS * 3600 ))
  cat > "$L/onstart.sh" <<EOF
[ -e /root/expires ] || echo $expires > /root/expires
[ -e /root/deadline ] || echo $deadline > /root/deadline
echo $(( STALE_MINUTES * 60 )) > /root/stale
[ -s /root/.guard_key ] || (umask 077; echo "\$CONTAINER_API_KEY" > /root/.guard_key)
[ -s /root/.guard_id ] || echo "\$CONTAINER_ID" > /root/.guard_id
echo $(sed '/^#/d' "$S/guard.sh" | gzip -9 | base64 -w0) | base64 -d | gunzip > /root/guard.sh
nohup bash -c 'while :; do bash /root/guard.sh; sleep 5; done' > /dev/null 2>&1 < /dev/null &
EOF
  # vastai --raw prints the reply on stdout, or {"error": true, "status_code": ...} on stderr when Vast answers an error.
  id=$(vast create instance "$offer" --image nvidia/cuda:12.8.1-runtime-ubuntu24.04 --disk $DISK --ssh --direct --cancel-unavail \
    --onstart "$(cygpath -w "$L/onstart.sh")" --label "jpml-$1" --raw 2>&1 | python -c "
import json,sys
text=sys.stdin.read()
replies=[]
for chunk in [text] + text.splitlines():
    try: replies.append(json.loads(chunk))
    except Exception: pass
reply=next((r for r in replies if isinstance(r, dict)), {})
refused=reply.get('success') is False or 400 <= (reply.get('status_code') or 0) < 500
print(reply.get('new_contract') or ('' if refused else '?'))" | tr -d '\r')
  [ -n "$id" ] && [ "$id" != "?" ] && echo "$expires" > "$S/results/$1/expires" && echo "$(( expires - MAX_BOX_HOURS * 3600 ))" > "$S/results/$1/rented"
  [ -n "$id" ] && echo "$id $1 $(now)" >> "$L/rentals" && echo "$id $machine"
}

# Decides what follows a job whose driver is gone, and starts the next driver when the job goes on.
restart() {  # NAME ARM TARGET REMOTE_ENV
  local d=$S/results/$1 last box version id machine failures seconds cost
  last=$(awk '/^=== /{l=""} /DESTROY|VANISHED/{l=$0} END{print l}' "$d/driver.log" 2>/dev/null)
  box=$(cat "$d/instance" 2>/dev/null)
  version=$(latest "$d/runs/$2")
  if [ -z "$last" ] && [[ $(field "$box" "i.get('actual_status')") =~ ^(running|loading|created|offline)$ ]]; then
    start_driver "$1" "$box" "$4" "" "$2"; return
  fi
  case "$last" in
    *"(boot timeout"*|*"(boot failed"*|*"(no guard"*|*"(replace: machine"*|*"(upload failed"*|*"(slow prepare"*|*"(smoke test failed"*|*"(box "*)
      cat "$d/machine" >> "$L/blacklist" 2>/dev/null ;;
  esac
  [[ -z $last || $last == *"(slow upload"* ]] || rm -f "$L/slow-upload"
  if [ -e "$d/RETIRE" ] || [ -e "$d/STOPPED" ]; then
    touch "$d/DONE"; log "$1: $( [ -e "$d/STOPPED" ] && echo "stopped for the budget" || echo retired) at v$version (${last:-no driver verdict})"; return
  fi
  if [ "${version:-0}" -ge "$3" ]; then
    touch "$d/DONE"; alert "$1 finished at v$version"; return
  fi
  case "$last" in
    *"(slow upload"*) echo "$(cat "$d/machine") slow-upload" >> "$L/blacklist"
      if [ -e "$L/slow-upload" ]; then
        sed -i '/slow-upload/d' "$L/blacklist"; rm -f "$L/slow-upload"; touch "$d/HOLD"
        alert "$1: two boxes in a row uploaded slowly, which points at the laptop's uplink; held at v${version:-1} (both machines are off the blacklist)"
        return
      fi
      touch "$L/slow-upload" ;;
    *"(done"*) if [ "${version:-1}" -gt "$(cat "$d/start-version" 2>/dev/null || echo 1)" ]; then rm -f "$d/failures"; else
        failures=$(( $(cat "$d/failures" 2>/dev/null || echo 0) + 1 )); echo "$failures" > "$d/failures"
        if [ "$failures" -ge 3 ]; then touch "$d/HOLD"; alert "$1 ended short of v$3 without a new version three times; held at v$version"; return; fi
      fi
      alert "$1 ended at v$version, short of v$3; resuming on a new box" ;;
  esac
  [ -n "$last" ] && echo "=== $(date '+%m-%d %H:%M:%S') verdict read" >> "$d/driver.log"
  if [ "$(wc -l < "$L/rentals")" -ge "$MAX_RENTALS" ]; then
    touch "$d/HOLD"; alert "$1 needs a box but $MAX_RENTALS rentals are used up; held at v$version"; return
  fi
  if on_battery; then
    [ -e "$L/.battery" ] || alert "$1 needs a box, but the laptop runs on battery: no rental until it is on mains power"
    touch "$L/.battery"; return
  fi
  rm -f "$L/.battery"
  read -r _ _ _ seconds _ < <(estimate "$1" "$2" "$3" "$4")
  cost=$(python -c "print(round(min($SETUP_MINUTES * 60 + ${seconds:-10**9}, $MAX_BOX_HOURS * 3600) / 3600 * $MAX_DPH, 2))" | tr -d '\r')
  if ! affordable "$cost + ${committed:-0}"; then
    touch "$d/HOLD"
    alert "$1 needs about \$$cost ($SETUP_MINUTES minutes of setup and $(( ${seconds:-0} / 60 )) of work to v$3 at the baseline speed, at most $MAX_BOX_HOURS h, at \$$MAX_DPH/h) but \$${left:-?} is left, less \$${committed:-0} the other boxes may still bill; held at v${version:-1}"
    return
  fi
  read -r id machine < <(rent "$1")
  if [ -z "$id" ] || [ "$id" = "?" ]; then
    failures=$(( $(cat "$d/rent-failures" 2>/dev/null || echo 0) + 1 )); echo "$failures" > "$d/rent-failures"
    if [ "$failures" -ge "$MAX_RENT_FAILURES" ]; then touch "$d/HOLD"; alert "$1: $failures rentals in a row failed; held at v${version:-1}"; return; fi
    alert "$1: $( [ -n "$id" ] && echo "the rental reply was lost" || echo "no matching offer could be rented"); retrying next minute"
    return
  fi
  rm -f "$d/rent-failures"
  echo "$machine" > "$d/machine"
  rm -f "$d/REPLACE"
  log "$1: rented instance $id on machine $machine"
  start_driver "$1" "$id" "$4" "$( [ "${version:-1}" -gt 1 ] && echo "$2")" "$2"
}

# Logs once that TARGET has played every evaluation table. It sends no stop: finetune.sh consolidates and ends by itself
# at its target (a pending control stop would end the next segment should the target be raised); the driver then
# mirrors the run and frees the box.
stop_at_target() {  # NAME ARM TARGET REMOTE_ENV
  local d=$S/results/$1 table tables
  [ "$(cat "$d/STOP_SENT" 2> /dev/null)" = "$3" ] && return
  [ "$(latest "$d/runs/$2")" -ge "$3" ] 2> /dev/null || return
  tables=$(sed -n 's/.*TABLES=\([^ ]*\).*/\1/p' <<< "$4")
  for table in ${tables//,/ }; do grep -qE "^[0-9:]+ $2 $table v$3 .*Command finished" "$d/finetune.out" || return; done
  echo "$3" > "$d/STOP_SENT" && log "$1: v$3 evaluated; the run ends after its consolidation"
}

replace() {  # NAME REASON
  [ -e "$S/results/$1/REPLACE" ] && return
  echo "$2" > "$S/results/$1/REPLACE"; alert "$1: ${2#machine: }; replacing box $(cat "$S/results/$1/instance")"
}

# Run on the box with $arm set: restarts the guard when it is not running (after giving the onstart loop that restarts
# it 6 seconds), then prints the prism processes, prepare, the seconds since a file in /root/work changed, the guard (up,
# restarted or down), its key check (ok, fail, or - before it checked), the prism CPU in hundredths of a core, the run's
# step in progress (- when none), its iteration and start (epoch), the rows its open collect has written, and
# util,memory per GPU. It reads /proc rather than pgrep, which the image may lack.
PROBE='alive() { grep -qs guard.sh /proc/$(cat /root/guard.pid 2> /dev/null)/cmdline; }
pids() { local f; for f in /proc/[0-9]*/cmdline; do tr "\0" " " < $f 2> /dev/null | grep -q "$1" && { f=${f%/cmdline}; echo ${f#/proc/}; }; done; }
guard=up
alive || sleep 6
if ! alive; then
  guard=down
  if [ -s /root/guard.sh ]; then nohup bash /root/guard.sh > /dev/null 2>&1 < /dev/null & sleep 2; alive && guard=restarted; fi
fi
newest=$(find /root/work -type f -printf "%T@\n" 2> /dev/null | sort -n | tail -1 | cut -d. -f1)
ticks() { awk "{print \$14 + \$15}" /proc/$pid/stat 2> /dev/null || echo 0; }
pid=$(pids "[p]rism4p-linux.jar train" | head -1) cpu=0
[ -n "$pid" ] && { before=$(ticks); sleep 1; cpu=$(( $(ticks) - before )); }
status=$(cat /root/work/runs/$arm/status.json 2> /dev/null)
step=$(grep -o "\"step\":\"[A-Z]*\"" <<< "$status" | cut -d\" -f4)
start=$(grep -hE "Pipeline - t=|Command started: prism train" /root/work/$arm.log 2> /dev/null | tail -1 | cut -d" " -f1)
echo $(pids "[p]rism4p-linux.jar" | wc -l) $(pids "[p]repare.sh" | wc -l) $(( $(date +%s) - ${newest:-$(date +%s)} )) $guard \
  $(cut -c1-4 /root/guard.ok 2> /dev/null || echo -) $cpu \
  ${step:--} $(grep -o "\"iteration\":[0-9]*" <<< "$status" | cut -d: -f2 | grep . || echo 0) $(date -d "${start:-now}" +%s) \
  $(( $(cat /root/work/runs/$arm/rows/*.part/*.idx 2> /dev/null | wc -c) / 8 )) \
  $(nvidia-smi --query-gpu=utilization.gpu,memory.used --format=csv,noheader,nounits | tr -d " ")'

# Moves the box's deadline and expiry (rental + MAX_BOX_HOURS), sends it the job's target (finetune.sh reloads NAME.target), probes it and writes its status line. Writes REPLACE when the box stalls, idles, collects
# too slowly, cannot be reached or has no guard that runs; stops the run at its next version when it would finish after
# the budget's deadline.
health() {  # NAME ARM TARGET REMOTE_ENV
  local d=$S/results/$1 box state ip port probe java prepare quiet guard guardok cpu step t since rows gpus gpu working=0 cores now rate=""
  local games percent dps seconds measured base eta sample_step sample_rows sample_time samples expiry
  box=$(cat "$d/instance")
  state=$(field "$box" "'stopped' if i.get('intended_status') == 'stopped' else i.get('actual_status')")
  # An offline box is probed like a running one (Vast flags healthy boxes offline at times); unreachable for 5 minutes replaces it.
  [[ $state =~ ^(exited|unknown|stopped)$ ]] && { replace "$1" "machine: Vast shows the box $state"; phase_line "$1"; return; }
  [ -s "$d/rented" ] && echo $(( $(cat "$d/rented") + MAX_BOX_HOURS * 3600 )) > "$d/expires"
  expiry=$(cat "$d/expires" 2> /dev/null)
  [ -s "$d/expires" ] && (( $(now) > $(cat "$d/expires") - RETIRE_MINUTES * 60 )) \
    && replace "$1" "its expiry at $(clock "$(cat "$d/expires")") is under $RETIRE_MINUTES minutes away"
  # A box that booted under this driver and is no longer running counts as unreachable.
  [ "$state" = running ] || { [ -n "$instances" ] && awk '/^=== /{b=0} /running at/{b=1} END{exit !b}' "$d/driver.log"; } \
    || { phase_line "$1"; return; }
  ip=$(field "$box" "i.get('public_ipaddr')"); port=$(field "$box" "((i.get('ports') or {}).get('22/tcp') or [{}])[0].get('HostPort')")
  probe=$(timeout 60 ssh -n $SSHO -p "$port" root@"$ip" "${deadline:+echo $deadline > /root/deadline.new && mv /root/deadline.new /root/deadline;} ${expiry:+echo $expiry > /root/expires.new && mv /root/expires.new /root/expires;} arm=$2; [ -d /root/work ] && [ \"\$(cat /root/work/$2.target 2> /dev/null)\" != $3 ] && echo $3 > /root/work/$2.target; $PROBE" 2>/dev/null)
  if [ -z "$probe" ]; then
    unreachable[$1]=$(( ${unreachable[$1]:-0} + 1 ))
    [ "${unreachable[$1]}" -ge 5 ] && replace "$1" "machine: unreachable for 5 minutes"
    phase_line "$1" "(unreachable ${unreachable[$1]}m)"; return
  fi
  unreachable[$1]=0
  stop_at_target "$1" "$2" "$3" "$4"
  read -r java prepare quiet guard guardok cpu step t since rows gpus <<< "$probe"
  echo "$guard $guardok" > "$d/guard"
  case $guard in
    restarted) alert "$1: the guard on box $box was not running; restarted it" ;;
    down) replace "$1" "machine: its guard is not running and could not be restarted" ;;
  esac
  case $guardok in
    ok) guardwait[$1]=0 ;;
    fail) replace "$1" "machine: its guard could not read its instance with the instance's key (/root/guard.ok)" ;;
    *) guardwait[$1]=$(( ${guardwait[$1]:-0} + 1 ))
      [ "${guardwait[$1]}" -ge 5 ] && replace "$1" "machine: its guard has not checked the instance's key within 5 minutes" ;;
  esac
  for gpu in $gpus; do [ "${gpu%,*}" -ge 5 ] && [ "${gpu#*,}" -ge 1000 ] && working=$(( working + 1 )); done
  gpus=$(sed -E 's/,[0-9]+//g; s/ /\//g' <<< "$gpus")
  if [ "$java" -gt 0 ] && [ "$working" = 0 ] && [ "$prepare" = 0 ]; then idle[$1]=$(( ${idle[$1]:-0} + 1 )); else idle[$1]=0; fi
  [ "${idle[$1]}" -ge 10 ] && replace "$1" "machine: no GPU working for 10 minutes under a running prism (util $gpus)"
  [ "$quiet" -ge $(( STALE_MINUTES * 60 )) ] && replace "$1" "machine: no file in /root/work changed for $(( quiet / 60 )) minutes"
  [ "$step" != - ] || { phase_line "$1"; return; }
  # The rows rate needs the sample before it in the same collect.
  now=$(now)
  read -r sample_step sample_rows sample_time samples <<< "${sample[$1]}"
  [ "$sample_step" = "$t/$step" ] && samples=$(( samples + 1 )) || samples=0
  [ "$step" = COLLECT ] && (( samples >= 3 )) && [ "$rows" -ge "$sample_rows" ] && rate=$(( (rows - sample_rows) / (now - sample_time) ))
  sample[$1]="$t/$step $rows $now $samples"
  read -r games percent dps seconds measured < <(estimate "$1" "$2" "$3" "$4" "$t" "$step" "$rows" "$rate")
  read -r base _ <<< "$(baseline "$4")"
  if [ -n "$dps" ] && [ "$dps" != - ]; then
    if (( dps * 2 < base )); then slow[$1]=$(( ${slow[$1]:-0} + 1 )); else slow[$1]=0; fi
    [ "${slow[$1]}" = 5 ] && alert "$1: collect at $dps decisions/s, under half the baseline $base, for 5 minutes"
    [ "${slow[$1]}" -ge 15 ] && replace "$1" "machine: collect under half the baseline speed for 15 minutes ($dps decisions/s)"
  fi
  eta=$(( now + ${seconds:-0} ))
  if [ "$measured" != 1 ] || [ -z "$eta_deadline" ]; then late[$1]=0 ontime[$1]=0
  elif (( eta + RETIRE_MINUTES * 60 > eta_deadline )); then late[$1]=$(( ${late[$1]:-0} + 1 )) ontime[$1]=0
  else ontime[$1]=$(( ${ontime[$1]:-0} + 1 )) late[$1]=0
  fi
  # A late estimate alone never stops the run: it alerts, and only results/NAME/STOP_OK, which the
  # user approves, stops it at its next version. The budget itself still ends the box at its deadline.
  if [ ! -e "$d/LATE" ] && [ "${late[$1]}" -ge 5 ]; then
    touch "$d/LATE"
    alert "$1 would reach v$3 at $(clock $eta), after the budget of the job boxes runs out at $(clock "$eta_deadline") (5 minutes in a row); it trains on until the user lowers the target, adds budget or approves results/$1/STOP_OK"
  elif [ -e "$d/LATE" ] && [ "${ontime[$1]}" -ge 5 ]; then
    rm -f "$d/LATE"; alert "$1 would reach v$3 at $(clock $eta) again, before $(clock "$eta_deadline")"
  fi
  if [ -e "$d/STOP_OK" ] && [ ! -e "$d/STOPPED" ]; then
    control_stop "$ip" "$port" "$2" ITERATION STOP >> "$d/stop.log" 2>&1 && touch "$d/STOPPED" && alert "$1: stopping at its next version (results/$1/STOP_OK)"
  fi
  cores=$(field "$box" "int(i.get('cpu_cores_effective') or 0)")
  status_line "$1" "${step,,} t=$t" "$since" "$( [ "$percent" != - ] && echo "$percent% of $games games")$( [ "$dps" != - ] && echo " $(( dps / 1000 ))k dec/s")" \
    "$gpus" "$( [ "${cores:-0}" -gt 0 ] && echo "$(( cpu / cores ))%")" "$(clock $eta)$( [ "$measured" = 1 ] || echo " (baseline)")"
}

# Appends each evaluation line of a job not yet copied to supervisor/evals.log.
record_evals() {  # NAME ARM
  local lines
  touch "$L/.evals-$1"
  lines=$(grep -hE "^[0-9:]+ $2 [a-z0-9]+ v[0-9]+ .*Command finished" "$S/results/$1/finetune.out" 2>/dev/null | grep -vxFf "$L/.evals-$1")
  [ -n "$lines" ] || return
  echo "$lines" >> "$L/.evals-$1"
  echo "$lines" | sed -E 's/^([0-9:]+) ([A-Z]+) ([a-z0-9]+) (v[0-9]+) (pt=[^ ]+ )?.* utility=([-+0-9.]+±[0-9.]+).*/\1 \2 \4 \3 \5utility=\6/' >> "$L/evals.log"
}

# Retires the arm (its driver mirrors the run and frees the box) once its FASTFAIL_TABLE evaluations, mirrored from the
# box, stop paying: the first must beat the start by one standard error, each later one must beat the one before.
fast_fail() {  # NAME ARM
  local d=$S/results/$1 reason
  [ -n "$FASTFAIL_TABLE" ] && [ ! -e "$d/RETIRE" ] || return
  reason=$(python - "$d/evals/$2/jobs" "$FASTFAIL_TABLE" <<'PY' 2>/dev/null | tr -d '\r' | head -1
import glob, json, os, sys
jobs, table = sys.argv[1:]
results = [json.load(open(f)) for f in sorted(glob.glob(os.path.join(jobs, f"v*-{table}", "result.json")))]
first = results[0] if results else None
if first and first["utility"]["mean"] < first["utility"]["error"]:
    print(f"v{first['version']} {table} utility {first['utility']['mean']:+.4f} is under one standard error ({first['utility']['error']:.4f})")
for previous, current in zip(results, results[1:]):
    if current["utility"]["mean"] <= previous["utility"]["mean"]:
        print(f"v{current['version']} {table} utility {current['utility']['mean']:+.4f} is not above v{previous['version']}'s {previous['utility']['mean']:+.4f}")
PY
)
  [ -n "$reason" ] || return
  touch "$d/RETIRE"
  echo "$(date +%H:%M:%S) $2 FAST-FAIL $reason" >> "$L/evals.log"
  alert "$1 fast-failed ($reason); retiring it"
}

# Destroys each instance that no running driver owns.
sweep() {
  local id label status
  echo "$instances" | python -c "import json,sys; [print(i['id'], i.get('label'), i.get('actual_status')) for i in json.load(sys.stdin)]" | tr -d '\r' \
    | while read -r id label status; do
        [[ $owned == *" $id "* ]] && continue
        destroy "$id" && alert "destroyed instance $id ($label, $status), which no driver owns" || alert "could not destroy instance $id ($label, $status), which no driver owns"
      done
}

log "supervisor started (pid $$)"
while :; do
  pass_start=$(now)
  [ -e "$L/FINISHED" ] && { log "supervisor/FINISHED appeared; the supervisor stops"; exit 0; }
  touch "$L/heartbeat"
  source <(tr -d '\r' < "$CONF")
  instances=$(vast show instances --raw 2>/dev/null | python -c "import json,sys; d=json.load(sys.stdin); assert isinstance(d, list); print(json.dumps(d))" 2>/dev/null)
  spent=$(vast show user --raw 2>/dev/null | python -c "import json,sys; print(round(abs(json.load(sys.stdin)['total_spend']), 2))" 2>/dev/null | tr -d '\r')
  if [ -n "$instances" ] && [ -n "$spent" ]; then failed_reads=0
  elif (( ++failed_reads == 3 )); then alert "Vast could not be read for 3 minutes (the network, or the key: a 401 also fails every destroy from the laptop)"
  fi
  if [ "$instances" = "[]" ]; then rm -f "$L/awake"; elif [ -n "$instances" ]; then keep_awake; fi
  busy=0 active=0
  for job in "${JOBS[@]}"; do
    read -r name _ <<< "$job"; d=$S/results/$name
    [ -e "$d/DONE" ] || [ -e "$d/HOLD" ] && continue
    active=$(( active + 1 )); [ -e "$d/driver.started" ] && busy=$(( busy + 1 ))
  done
  owned=" $(drivers | cut -d' ' -f2 | tr '\n' ' ') "
  left="" deadline="" eta_deadline="" committed=""
  if [ -n "$spent" ] && [ -n "$instances" ]; then
    # The boxes' deadline counts every instance and the boxes still to rent; a run's ETA is held against the job boxes
    # alone; committed is what the job boxes may still bill until their expiry.
    read -r left deadline eta_deadline committed < <(echo "$instances" | python -c "
import json,sys,time
now=time.time()
boxes=json.load(sys.stdin)
mine=[i for i in boxes if str(i['id']) in '$owned'.split()]
cost=lambda i: max(i.get('dph_total') or $MAX_DPH, (i.get('dph_base') or 0) + (i.get('storage_total_cost') or 0))
hourly=sum(map(cost, boxes))
left=$SPEND_LIMIT - $BILLING_RESERVE - hourly * $BILLING_LAG_MINUTES / 60 - $spent
spare=max(0, min(min($MAX_BOXES, $active) - len(boxes), $MAX_RENTALS - $(wc -l < "$L/rentals")))
until=lambda dph: int(now + max(0, left) / max(dph, 0.01) * 3600)
committed=sum(cost(i) * max(0, (i.get('start_date') or now) + $MAX_BOX_HOURS * 3600 - now) / 3600 for i in mine)
print(round(left, 3), until(hourly + spare * $MAX_DPH), until(sum(map(cost, mine))), round(committed, 2))" 2>/dev/null | tr -d '\r')
  fi
  if [ -n "$deadline" ] && [ $(( deadline - $(now) )) -lt $(( RETIRE_MINUTES * 60 )) ]; then
    [ -e "$L/BUDGET" ] || alert "the budget left (\$$left) lasts under $RETIRE_MINUTES minutes: retiring every job after its final mirror"
    touch "$L/BUDGET"
    for job in "${JOBS[@]}"; do read -r name _ <<< "$job"; mkdir -p "$S/results/$name" && touch "$S/results/$name/RETIRE"; done
  elif [ -n "$deadline" ]; then
    rm -f "$L/BUDGET"
  fi
  if [ -n "$DECIDE" ] && [ ! -e "$L/decided" ] && decision=$(bash "$S/decide.sh" $DECIDE); then
    echo "$decision" > "$L/decided"; alert "decision $decision"
  fi
  for job in "${JOBS[@]}"; do
    read -r name arm target remote_env <<< "$job"
    d=$S/results/$name
    mkdir -p "$d"
    record_evals "$name" "$arm"
    [ -e "$d/DONE" ] || [ -e "$d/HOLD" ] && continue
    fast_fail "$name" "$arm"
    if [ ! -e "$d/driver.started" ] && [ "$busy" -ge "$MAX_BOXES" ]; then
      status_line "$name" queued
    elif driver_alive "$name"; then
      health "$name" "$arm" "$target" "$remote_env"
    elif [ -z "$deadline" ]; then
      status_line "$name" "waiting for Vast"
    else
      [ -e "$d/driver.started" ] || busy=$(( busy + 1 ))
      restart "$name" "$arm" "$target" "$remote_env"
      [ -e "$d/DONE" ] || [ -e "$d/HOLD" ] || phase_line "$name"
    fi
  done
  [ -n "$instances" ] && sweep
  remaining=0
  for job in "${JOBS[@]}"; do read -r name _ <<< "$job"; [ -e "$S/results/$name/DONE" ] || [ -e "$S/results/$name/HOLD" ] || remaining=$(( remaining + 1 )); done
  if [ "$instances" = "[]" ] && [ "$remaining" = 0 ]; then
    echo "$(date +%H:%M) | every job done or held, no instance left | \$${spent:-?}/\$$SPEND_LIMIT" >> "$L/status.log"
    touch "$L/FINISHED"; alert "every job is done or held and no instance is left; the supervisor stops"; exit 0
  fi
  (( $(now) - pass_start > 180 )) && alert "a supervisor pass took $(( $(now) - pass_start )) s"
  sleep 60
done
