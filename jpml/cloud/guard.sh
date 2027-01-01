#!/usr/bin/env bash
# guard.sh, on the box: destroys this instance once the epoch in /root/deadline or in /root/expires has passed, 20
# minutes after the job ended (ALL_DONE) without the driver freeing the box (the driver's final mirror comes first; its
# loop can lag the box by 6 minutes; the stale rule is off once ALL_DONE is written), when /root/work is still missing 15 minutes
# after the guard first started (no kit arrived), or when no file in /root/work changed for /root/stale seconds (default
# 600). It destroys rather than stops, because a stopped box keeps billing its disk and nothing runs on it to end that.
# The supervisor writes guard.sh, the expiry (rental + MAX_BOX_HOURS), the first deadline and the stale
# limit into the instance's onstart script, which also saves the instance's id and key to /root/.guard_id and
# /root/.guard_key (0600) and restarts the guard whenever it exits, so the guard runs from the box's first second and at
# every container start, laptop or not; while the supervisor runs it moves the deadline (and the expiry, when MAX_BOX_HOURS changes) every minute. At start the guard
# installs curl and reads its own instance with its key: /root/guard.ok says ok or fail (the supervisor's probe replaces
# a box whose guard says fail). It uses the instance's own key (Vast's docs: it may start, stop or destroy only its own
# instance) and asks for the destroy three times a minute apart, then stops the box, and repeats that every round while
# the box lives. (Ending the container is no last resort: Vast restarts it, as the 12-06 real test showed; a box the
# guard cannot destroy is left to the kill switch, which destroys it 15 minutes past MAX_BOX_HOURS.)
id=$(cat /root/.guard_id 2>/dev/null); id=${id:-${CONTAINER_ID:-$(cat ~/.vast_containerlabel 2>/dev/null)}}; id=${id#C.}
key=$(cat /root/.guard_key 2>/dev/null); key=${key:-$(cat ~/.vast_api_key 2>/dev/null)}; key=${key:-$CONTAINER_API_KEY}
echo $$ > /root/guard.pid
[ -s /root/expires ] || echo $(( $(date +%s) + 8 * 3600 )) > /root/expires
[ -s /root/booted ] || date +%s > /root/booted
log() { echo "$(date) $*" >> /root/guard.log; }
# Calls the instance's API, leaving the reply in $reply (logged, cut short); true when Vast reports success.
api() {
  reply=$(curl -s -m 30 -X "$1" "https://console.vast.ai/api/v0/instances/$id/" -H "Authorization: Bearer $key" -H 'Content-Type: application/json' ${2:+-d "$2"} 2>&1)
  log "$1 $2: ${reply:0:300}"
  [[ $reply =~ \"success\":\ *true ]]
}
# The CUDA images ship without curl (setup.sh installs it too; apt waits for the other's lock).
command -v curl > /dev/null || timeout 600 bash -c 'apt-get -o Acquire::Retries=3 -o Acquire::http::Timeout=20 -o DPkg::Lock::Timeout=120 update -qq &&
  apt-get -o DPkg::Lock::Timeout=120 install -y -qq curl' > /dev/null 2>&1
for try in 1 2 3; do api GET; [[ $reply == *'"instances"'* ]] && break; sleep 20; done
if [[ $reply == *'"instances"'* ]]; then echo ok > /root/guard.ok; else echo "fail ${reply:0:120}" > /root/guard.ok; fi
while sleep 60; do
  now=$(date +%s) reason=""
  [ "$now" -ge "$(cat /root/deadline 2>/dev/null || echo 0)" ] && reason="deadline $(cat /root/deadline 2>/dev/null)"
  [ "$now" -ge "$(cat /root/expires 2>/dev/null || echo 0)" ] && reason="expired $(cat /root/expires)"
  if [ -d /root/work ]; then
    if tail -n 1 /root/work/finetune.out 2>/dev/null | grep -q ALL_DONE; then
      (( now - $(stat -c %Y /root/work/finetune.out) >= 1200 )) && reason="ended"
    else
      newest=$(find /root/work -type f -printf '%T@\n' 2>/dev/null | sort -n | tail -1 | cut -d. -f1)
      (( now - ${newest:-$now} >= $(cat /root/stale 2>/dev/null || echo 600) )) && reason="no file in /root/work changed since $newest"
    fi
  elif (( now - $(cat /root/booted) >= 900 )); then
    reason="no kit 15 minutes after boot"
  fi
  [ -n "$reason" ] || continue
  log "destroying instance $id: $reason"
  for try in 1 2 3; do api DELETE && sleep 60; sleep 60; done
  log "still up; stopping"
  api PUT '{"state": "stopped"}'
done
