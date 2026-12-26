#!/usr/bin/env bash
# move.sh ARM OLD_INSTANCE NEW_INSTANCE: once the old box has closed its iteration (control stop at ITERATION), stop
# its script, copy the run with its settings, logs and evaluations straight to the new box (after the new box has
# started preparing), check the sizes, mark the run ready for resume.sh there, and destroy the old box.
arm=$1; old=$2; new=$3
VAST="$APPDATA/Python/Python312/Scripts/vastai.exe"
say() { echo "$(date +%H:%M:%S) move-$arm $*"; }
SSHO="-i $HOME/.ssh/id_ed25519_vast -o StrictHostKeyChecking=accept-new -o ConnectTimeout=20 -o LogLevel=ERROR -o ServerAliveInterval=30"
where() { "$VAST" show instance "$1" --raw | python -c "import json,sys; d=json.load(sys.stdin); print(d['public_ipaddr'], d['ports']['22/tcp'][0]['HostPort'])" | tr -d '\r'; }
read -r oip oport < <(where "$old")
on_old() { ssh $SSHO -p "$oport" root@"$oip" "$@"; }
until on_old "grep -q 'trained to v' /root/work/finetune.out && ! pgrep -f 'prism4p-linux.jar train' > /dev/null && tail -1 /root/work/finetune.out | grep -q 'trained to v'"; do sleep 20; done
on_old "pkill -f finetune.sh; pkill -f prism4p-linux.jar; sleep 3; ls /root/work/runs/$arm/snapshots | tail -1"
say "old box stopped at $(on_old "tail -1 /root/work/finetune.out")"
until read -r nip nport < <(where "$new") && [ -n "$nport" ] && [ "$nport" != None ] \
  && ssh $SSHO -p "$nport" root@"$nip" 'test -e /root/work/prepare.out' 2>/dev/null; do sleep 20; done
on_new() { ssh $SSHO -p "$nport" root@"$nip" "$@"; }
key=$(on_old "test -f /root/.ssh/move || ssh-keygen -q -t ed25519 -N '' -f /root/.ssh/move; cat /root/.ssh/move.pub")
on_new "mkdir -p /root/.ssh && echo '$key' >> /root/.ssh/authorized_keys"
files="runs/$arm $arm.toml $arm.log $arm-eval.log finetune.out evals/$arm"
start=$(date +%s)
on_old "cd /root/work && tar cf - $files | ssh -i /root/.ssh/move -o StrictHostKeyChecking=accept-new -p $nport root@$nip 'tar xf - -C /root/work'" \
  || { say "COPY FAILED"; exit 1; }
src=$(on_old "cd /root/work && du -sb $files | awk '{s+=\$1} END {print s}'")
dst=$(on_new "cd /root/work && du -sb $files | awk '{s+=\$1} END {print s}'")
say "copied $src bytes in $(( $(date +%s) - start ))s, new box has $dst"
[ "$src" = "$dst" ] || { say "SIZE MISMATCH, old box kept"; exit 1; }
on_new "touch /root/work/runs/$arm.ready"
"$VAST" destroy instance "$old" > /dev/null 2>&1 <<< "y"
say "MOVED, old box $old DESTROYED"
