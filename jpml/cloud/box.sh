#!/usr/bin/env bash
# 租来的机器上的入口：装 Java，接好 u4 对手，训练到出现 STOP。进度写 finetune.out，结束时写 ALL_DONE。
cd /root/work
export JAR=/root/work/prism.jar PROGRESS=/root/work/finetune.out DEBIAN_FRONTEND=noninteractive
say() { echo "$(date +%H:%M:%S) $*" >> "$PROGRESS"; }
trap 'say ALL_DONE' EXIT
say install
for try in 1 2 3; do
  timeout 400 bash -c 'apt-get -o DPkg::Lock::Timeout=180 update -qq && apt-get -o DPkg::Lock::Timeout=180 install -y -qq openjdk-21-jdk-headless unzip' > apt.log 2>&1 && ok=1 && break
done
[ -n "${ok:-}" ] || { say "INSTALL FAILED"; exit 1; }
# 第一场让程序下载 libtorch，第二场确认 u4 对手能打，都成功才开训。
say check
if [ ! -s u4_v569/peer.args ]; then
  { bash jpml/peer/prepare.sh u4_v569 u4.jar native-linux.tgz && WALLS=8 bash jpml/evaluate.sh s273 check s273 s273 &&
    bash jpml/peer/trim-libtorch.sh && WALLS=8 bash jpml/evaluate.sh s273 check u4_v569 u4_v569; } > peer.log 2>&1 ||
    { rm -f u4_v569/peer.args; say "PEER FAILED"; exit 1; }
fi
while sleep 30; do
  echo "$(date +%H:%M:%S) $(cut -d' ' -f1 /proc/loadavg) $(nvidia-smi --query-gpu=utilization.gpu,memory.used --format=csv,noheader,nounits | tr -d ' ' | paste -sd' ') disk=$(df -m --output=used /root | tail -1 | tr -d ' ')"
done >> /root/util.out 2>&1 &  # 不放进 work：guard 靠 work 里多久没有新文件来发现卡死
sampler=$!
say train
bash jpml/train.sh runs/v41 > train.out 2>&1 || say "TRAIN STOPPED EARLY: $(tail -1 train.out)"
kill $sampler
