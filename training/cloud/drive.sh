#!/usr/bin/env bash
# drive.sh INSTANCE NAME "SCRIPT..." [LIMIT_SECONDS] [REMOTE_ENV]: upload the kit and prepare (unless /root/work is already there),
# then run each bundle SCRIPT in turn (skipping ones already started, so it can take over a running box). With RESUME
# naming a run, a fresh box first gets that run's local mirror, settings and logs, so the script continues the run.
# Every minute it mirrors the progress, the logs, the evals and the runs (snapshots, GRP records, state, sealed row cohorts
# (those with rows.json); not work/) into results/NAME, and drops local row cohorts the box has deleted. Rows (up to keepCohorts of them, ~21 GB at 65536 games) let
# a new box redo a consolidation the lost box had not finished. Each script gets the box's vCPUs (Vast's cpu_cores_effective; nproc counts the whole host) as CORES. The
# kit is one archive: the bundle without the weights none of the job's scripts names, the jar without other systems'
# natives, and the Linux natives. Uploads run in the background and log their progress every 10 seconds. It retires the
# box when Vast has not reported it running within BOOT_LIMIT seconds (default 360: Vast bills the image pull) or reports
# it exited, unknown or stopped, or offline with no ssh (also later), when its sshd does not answer within 240 seconds after that, when
# its guard (which the supervisor puts in the onstart script) is not running, when an upload would still take over 3
# minutes (60 for a resumed run's mirror, rows included; or its size check fails) on three samples in a row after its first 30 seconds,
# when a prepare stage outlasts the limit prepare.sh gives it (timed on the laptop's clock) or prepare reports PREPARE_FAILED, when the scripts are
# done, at the time limit, or when results/NAME/RETIRE or results/NAME/REPLACE (holding the reason) appears (also during
# uploads). A box Vast no longer lists ends the driver with VANISHED. A fresh box drops the local prepare.out and any
# ALL_DONE in the local finetune.out, which belong to the box before. ssh and vastai calls time out. Retiring tries a final
# mirror (three times, once the box has the kit) and then destroys the box: a stopped box would keep billing its disk
# with nothing left to end it, so at most the files the last mirrors missed are lost. What the box does goes to
# results/NAME/phase (PHASE SINCE DETAIL) for the supervisor's status line.
id=$1; name=$2; scripts=$3; limit=${4:-3600}; remote_env=${5:-}
VAST="$APPDATA/Python/Python312/Scripts/vastai.exe"
S=$(cd "$(dirname "$0")" && pwd)
results="$S/results/$name"
deadline=$(( $(date +%s) + limit ))
boot_deadline=$(( $(date +%s) + ${BOOT_LIMIT:-360} ))
mkdir -p "$results"
say() { echo "$(date +%H:%M:%S) $name $*"; }
late() { [ "$(date +%s)" -gt "$deadline" ]; }
vast() { timeout 120 "$VAST" "$@"; }
SSHO="-i $HOME/.ssh/id_ed25519_vast -o StrictHostKeyChecking=accept-new -o ConnectTimeout=20 -o LogLevel=ERROR -o ServerAliveInterval=30"
run() { timeout 300 ssh $SSHO -p "$port" root@"$ip" "$@"; }
fetch() { run "cd /root/work && tar czf - --ignore-failed-read *.out *.log *.toml rx3 cross 2>/dev/null" | tar xzf - -C "$results" 2>/dev/null; }
phase() {  # PHASE [DETAIL...]: keeps the phase's start while it lasts
  local current since
  read -r current since _ 2> /dev/null < "$results/phase"
  [ "$current" = "$1" ] || since=$(date +%s)
  echo "$1 $since ${*:2}" > "$results/phase"
}

# Remote run files missing locally or of another size or modification time, one per line, rows and then evaluation games
# last (a mirror its timeout cuts short still brings the snapshots and the state). Fails when the box cannot be listed.
missing() {
  run "cd /root/work && { [ -d runs ] || exit 0; } && find runs \$(ls -d evals 2> /dev/null) \\( -path 'runs/*/work' -o -path 'runs/*/rows/*' -type d ! -exec test -e {}/rows.json \\; \\) -prune -o -type f ! -name '*.lock' -printf '%s %T@ %p\n'" \
    > "$results/.remote-files" || return 1
  while read -r size time path; do
    [ "$(stat -c '%s %Y' "$results/$path" 2>/dev/null)" = "$size ${time%.*}" ] || echo "$path"
  done < "$results/.remote-files" | awk '/\/rows\// { rows = rows $0 "\n"; next } /\/games\.tsv$/ { games = games $0 "\n"; next } 1; END { printf "%s%s", rows, games }'
}
mirror() {
  local need
  need=$(missing) || return 1
  [ -z "$need" ] || echo "$need" | run "cd /root/work && tar czf - -T - 2>/dev/null" | tar xzf - -C "$results" 2>/dev/null
  grep -q '/rows/' "$results/.remote-files" || return 0
  for dir in "$results"/runs/*/rows/*/; do
    dir=${dir%/}; grep -q " ${dir#$results/}/" "$results/.remote-files" || rm -rf "$dir"
  done
}
# True when a final mirror leaves nothing missing.
mirrored() { local left; mirror && left=$(missing) && [ -z "$left" ]; }
retire() {
  local tries=0 unmirrored=""
  phase retire "$1"
  if [ -n "$kit" ]; then
    fetch
    until mirrored; do (( ++tries < 3 )) || { unmirrored="; the final mirror FAILED"; break; }; sleep 20; done
  fi
  if vast destroy instance "$id" -y 2>/dev/null | grep -q destroying; then
    say "DESTROYED ($1; $(wc -l 2> /dev/null < "$results/.remote-files" || echo 0) run files on the box$unmirrored)"
  else
    say "DESTROY FAILED ($1$unmirrored): the supervisor destroys boxes no driver owns"
  fi
  exit 0
}
# Retires the box (after killing PID, a background upload) once RETIRE or REPLACE appears or the time limit passes.
check_stop() {  # [PID]
  local reason=""
  late && reason="time limit"
  [ -e "$results/RETIRE" ] && reason=requested
  [ -e "$results/REPLACE" ] && reason="replace: $(cat "$results/REPLACE")"
  [ -n "$reason" ] || return 0
  [ -n "$1" ] && kill "$1" 2> /dev/null
  retire "$reason"
}
# Copies FILE into the box's /root in the background, polling the remote size every 10 seconds (each poll touches
# /root/work/.upload, so the guard's no-change rule spares a long upload). It retires the box when the rest would take
# over LIMIT seconds (default 180) on three polls in a row.
upload() {  # FILE [LIMIT]
  local size sent=0 fresh rate elapsed started pid ticks=0 bad=0
  size=$(stat -c %s "$1") started=$(date +%s)
  scp -q $SSHO -P "$port" "$1" root@"$ip":/root/ &
  pid=$!
  while kill -0 $pid 2> /dev/null; do
    sleep 1
    (( ++ticks % 10 )) && continue
    fresh=$(timeout 20 ssh $SSHO -p "$port" root@"$ip" "touch /root/work/.upload 2> /dev/null; stat -c %s /root/${1##*/}" 2> /dev/null) && sent=$fresh
    elapsed=$(( $(date +%s) - started )); rate=$(( sent / (elapsed > 0 ? elapsed : 1) ))
    phase upload "$(( sent >> 20 ))/$(( size >> 20 ))MB $(( rate >> 10 ))KB/s"
    say "upload ${1##*/} $(( sent >> 20 ))/$(( size >> 20 )) MB at $(( rate >> 10 )) KB/s"
    check_stop $pid
    if (( elapsed >= 30 )) && { [ -z "$fresh" ] || (( rate == 0 || (size - sent) / rate > ${2:-180} )); }; then
      (( ++bad >= 3 )) && kill -0 $pid 2> /dev/null && { kill $pid; retire "slow upload $(( rate >> 10 )) KB/s"; }
    else
      bad=0
    fi
  done
  wait $pid || retire "upload failed"
}
# Packs the kit into results/NAME/kit.tgz.
pack() {
  local stage=$results/.kit dir script skip=()
  rm -rf "$stage" && mkdir -p "$stage"
  for dir in "$S"/bundle/*/; do
    dir=$(basename "$dir")
    grep -qF "$dir" - "$S/bundle/prepare.sh" "$S/bundle/bench.sh" $(for script in $scripts; do echo "$S/bundle/$script"; done) <<< "$remote_env" \
      || skip+=("--exclude=$dir")
  done
  python - "$S/bundle/prism4p-jpml.jar" "$stage/prism4p-jpml.jar" <<'PY' || return 1
import re, sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as jar, zipfile.ZipFile(sys.argv[2], "w") as slim:
    for entry in jar.infolist():
        if not re.match(r"native/windows|jnilib/win|(win|aix|freebsd|darwin)/|linux/(?!amd64/)", entry.filename):
            slim.writestr(entry, jar.read(entry))
PY
  tar czf "$results/kit.tgz" --owner=0 --group=0 --exclude=djl --exclude=kernel --exclude=./prism4p-jpml.jar "${skip[@]}" -C "$S/bundle" . \
    -C "$stage" prism4p-jpml.jar -C "$S" native-linux.tgz
}

port="" kit=""
phase boot
while :; do
  read -r status ip port cores < <(vast show instance "$id" --raw 2>/dev/null | python -c "import json,sys; d=json.load(sys.stdin); p=(d.get('ports') or {}).get('22/tcp') or [{}]; print('stopped' if d.get('intended_status') == 'stopped' else d.get('actual_status'), d.get('public_ipaddr'), p[0].get('HostPort'), int(d.get('cpu_cores_effective') or 0) or '')" 2>/dev/null | tr -d '\r')
  [ "$status" = running ] && [ -n "$port" ] && [ "$port" != None ] && break
  [ "$status" = offline ] && [ -n "$port" ] && [ "$port" != None ] && timeout 30 ssh $SSHO -p "$port" root@"$ip" true 2> /dev/null && break
  [[ $status =~ ^(exited|unknown|stopped)$ ]] && retire "boot failed ($status)"
  port=""
  { late || [ "$(date +%s)" -gt "$boot_deadline" ]; } && retire "boot timeout"
  check_stop
  sleep 20
done
say "running at $ip:$port${cores:+ with $cores vCPUs}"
phase ssh
boot_deadline=$(( $(date +%s) + 240 ))
# Vast reports a box running minutes before its sshd answers, so only a reachable box without a live guard lacks one.
until run true 2> /dev/null; do [ "$(date +%s)" -gt "$boot_deadline" ] && retire "boot timeout (no ssh)"; check_stop; sleep 15; done
for try in 1 2 3 4; do run 'kill -0 $(cat /root/guard.pid)' 2> /dev/null && break; [ $try = 4 ] && retire "no guard"; sleep 15; done
if ! run 'test -d /root/work'; then
  rm -f "$results/prepare.out"; sed -i '/ALL_DONE/d' "$results/finetune.out" 2> /dev/null
  # Packed per job, so drivers booting together never upload one another's half-written archive.
  pack || retire "pack failed"
  say "uploading the kit ($(( $(stat -c %s "$results/kit.tgz") >> 20 )) MB)"
  upload "$results/kit.tgz"
  rm -rf "$results/kit.tgz" "$results/.kit"
  run 'mkdir -p /root/work && tar xzf /root/kit.tgz -C /root/work && rm /root/kit.tgz && cd /root/work && sed -i "s/\r$//" *.sh; nohup bash prepare.sh > prepare.out 2>&1 < /dev/null &'
  say "started prepare"
  if [ -n "${RESUME:-}" ]; then
    # Uncompressed: weights and GRP files do not compress (4.9 GB packs in 20 s; gzip took 18 minutes). Packing can
    # still outlast STALE_MINUTES: keep /root/work fresh meanwhile, else the guard and the supervisor take the box for stuck.
    while sleep 60; do run 'touch /root/work/.upload' 2> /dev/null; done & keepalive=$!
    # Leaves out the row cohorts the newest finished consolidation consumed and stop commands left in control/.
    (cd "$results" && grep -v ALL_DONE finetune.out > .finetune.out
      newest=$(ls "runs/$RESUME/consolidated" 2> /dev/null | grep -xE '[0-9]+' | tail -1) skip=()
      for path in "runs/$RESUME"/rows/* "runs/$RESUME"/control/*-stop.json; do
        [[ -e $path && ( $path == */control/* || ${path##*/} =~ ^[0-9]+$ && 10#${path##*/} -lt 10#${newest:-0} ) ]] && skip+=(--exclude="$path")
      done
      tar cf resume.tar --transform 's/^\.finetune\.out$/finetune.out/' "${skip[@]}" \
        "runs/$RESUME" "$RESUME.toml" .finetune.out "$RESUME".log "$RESUME"-eval.log 2>/dev/null)
    kill $keepalive
    upload "$results/resume.tar" 3600
    run 'tar xf /root/resume.tar -C /root/work && rm /root/resume.tar' || retire "resume upload failed"
    # Else the old run's ALL_DONE would end this one should the first fetch fail.
    mv "$results/.finetune.out" "$results/finetune.out"
    rm -f "$results/resume.tar"
    say "uploaded run $RESUME at snapshot $(ls "$results/runs/$RESUME/snapshots" | tail -1)"
  fi
fi
kit=1
check_stop
for script in $scripts; do
  out=${script%.sh}.out
  # Start the script unless it runs or has ended (a box stopped and started again has it neither running nor ended).
  need=$(run "pgrep -f '[${script:0:1}]${script:1}' > /dev/null || tail -n 1 /root/work/$out 2>/dev/null | grep -q ALL_DONE || echo start")
  if [ "$need" = start ]; then
    timeout 120 scp -q $SSHO -P "$port" "$S/bundle/$script" root@"$ip":/root/work/ || retire "upload of $script failed"
    # A script that exits while /root/work/RELOAD exists (reload.sh) starts again, possibly replaced, instead of ending the job.
    run "cd /root/work && sed -i 's/\r$//' $script && touch $script.started; nohup bash -c 'until grep -q PREPARE_DONE prepare.out 2>/dev/null; do sleep 10; done; while env $remote_env ${cores:+CORES=$cores} bash $script; [ -e RELOAD ]; do rm -f RELOAD; echo \$(date +%H:%M:%S) RELOADED >> $out; done; echo ALL_DONE >> $out' > /dev/null 2>&1 < /dev/null &"
    say "started $script"
  fi
  reported=""
  while :; do
    fetch
    mirror
    # reload.sh's files enter the bundle only once the box switched to them, so a replacement box starts what this one ran.
    [ -s "$results/next/.after" ] && (( $(grep -cE ' ([R]ELOADED$|HANDOVER starts )' "$results/$out" 2> /dev/null) > $(cat "$results/next/.after") )) \
      && cp "$results"/next/* "$S/bundle/" && say "the bundle takes the reloaded $(ls "$results/next" | xargs)" && rm -rf "$results/next"
    state=$(tail -1 "$results/$out" 2>/dev/null || tail -1 "$results/prepare.out" 2>/dev/null)
    [ "$state" != "$reported" ] && { say "$state"; reported="$state"; }
    case "$state" in *ALL_DONE*) break;; esac
    box_state=$(vast show instances --raw 2>/dev/null | python -c "import json,sys; i=next((i for i in json.load(sys.stdin) if str(i['id'])=='$id'), None); print('gone' if i is None else 'stopped' if i.get('intended_status') == 'stopped' else i.get('actual_status'))" 2>/dev/null | tr -d '\r')
    [ "$box_state" = gone ] && { phase vanished; say "VANISHED (Vast no longer lists the box)"; exit 0; }
    # Vast flags healthy boxes offline at times: only an unreachable one is retired.
    [[ $box_state =~ ^(exited|unknown|stopped)$ ]] && retire "box $box_state"
    [ "$box_state" = offline ] && ! run true 2> /dev/null && retire "box offline"
    grep -q PREPARE_FAILED "$results/prepare.out" 2> /dev/null && retire "smoke test failed"
    if grep -q PREPARE_DONE "$results/prepare.out" 2> /dev/null; then
      phase run
    else
      read -r _ stage stage_limit _ < <(grep '^STAGE ' "$results/prepare.out" 2> /dev/null | tail -1)
      [ "$stage" = "$seen_stage" ] || seen_stage=$stage stage_since=$(date +%s)
      phase prepare "$stage"
      [ -n "$stage" ] && (( $(date +%s) - stage_since > stage_limit )) && retire "slow prepare: $stage over ${stage_limit}s"
    fi
    check_stop
    sleep 60
  done
done
run 'nvidia-smi --query-gpu=name --format=csv,noheader; nproc' > "$results/machine.txt" 2>/dev/null
retire "done"
