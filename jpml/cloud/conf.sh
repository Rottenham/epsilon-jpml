# 一段训练的设置，rent.sh 和 drive.sh 共用。
RUN=v41
WORK=${WORK:-$HOME/Projects/MahjongAI/references/epsilon-release/v41}
KIT=$WORK/kit
RESULTS=$WORK/results
OFFER='machine_id in [36608,161523] num_gpus=4 gpu_name=RTX_5080'
MAX_DPH=1.25
DISK=200
STATE_MINUTES=${STATE_MINUTES:-20}
WRAP_MINUTES=${WRAP_MINUTES:-35}
