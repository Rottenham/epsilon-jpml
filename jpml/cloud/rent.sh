#!/usr/bin/env bash
# rent.sh CAP END：租 OFFER 里最便宜的一台并开始（或接着）训练。CAP 是这次最多花的美元，END 是结束时间（date 能读的格式），
# 两个限制谁先到听谁的。只有用户批准了 CAP 才能运行。
set -uo pipefail
here=$(cd "$(dirname "$0")" && pwd)
source "$here/conf.sh"
cap=$1 finish=$(date -d "$2" +%s) || exit 1
VAST=${VAST:-$APPDATA/Python/Python312/Scripts/vastai.exe}
[ -s "$KIT/prism.jar" ] || { echo "no kit: run kit.sh first"; exit 1; }
[ "$("$VAST" show instances --raw | tr -d '[:space:]')" = "[]" ] || { echo "another box is running"; exit 1; }
read -r offer machine dph < <("$VAST" search offers "$OFFER rentable=true reliability>0.98 inet_down_cost<=0.011 inet_up_cost<=0.011 pcie_bw>=25" \
  --type on-demand --storage $DISK -o dph --raw | python -c "
import json,sys
for offer in json.load(sys.stdin):
    if offer['dph_total'] <= $MAX_DPH: print(offer['id'], offer['machine_id'], offer['dph_total']); break" | tr -d '\r')
[ -n "${offer:-}" ] || { echo "no offer at or under \$$MAX_DPH/h"; exit 1; }
# 留 2% 给流量和计费延迟。
deadline=$(python -c "import time; print(int(min($finish, time.time() + 3600 * .98 * $cap / $dph)))" | tr -d '\r')
mkdir -p "$RESULTS"
cat > "$RESULTS/onstart.sh" <<EOF
echo $(( deadline + 600 )) > /root/expires
echo $(( deadline + 600 )) > /root/deadline
echo 1800 > /root/stale
[ -s /root/.guard_key ] || (umask 077; echo "\$CONTAINER_API_KEY" > /root/.guard_key)
[ -s /root/.guard_id ] || echo "\$CONTAINER_ID" > /root/.guard_id
echo $(sed '/^#/d' "$here/guard.sh" | tr -d '\r' | gzip -9 | base64 -w0) | base64 -d | gunzip > /root/guard.sh
nohup bash -c 'while :; do bash /root/guard.sh; sleep 5; done' > /dev/null 2>&1 < /dev/null &
EOF
id=$("$VAST" create instance "$offer" --image nvidia/cuda:12.8.1-runtime-ubuntu24.04 --disk $DISK --ssh --direct --cancel-unavail \
  --onstart "$(cygpath -w "$RESULTS/onstart.sh")" --label "v41-$RUN" --raw 2>&1 | python -c "
import json,sys
reply=sys.stdin.read()
print(json.loads(reply[reply.index('{'):]).get('new_contract') or '')" 2> /dev/null | tr -d '\r')
[ -n "$id" ] || { echo "the rental failed; check 'vastai show instances'"; exit 1; }
echo "$(date '+%m-%d %H:%M:%S') rented $id machine $machine \$$dph/h cap \$$cap until $(date -d @"$deadline" '+%m-%d %H:%M')" | tee -a "$RESULTS/drive.log"
tr -d '\r' < "$here/drive.sh" > "$here/.drive-v41.sh"
exec bash "$here/.drive-v41.sh" "$id" "$deadline"
