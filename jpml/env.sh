# 各脚本共用。JAR、DEVICES 等可以用环境变量改。
JAR=${JAR:-/root/work/prism.jar}
DEVICES=${DEVICES:-$(nvidia-smi --query-gpu=index --format=csv,noheader | sed 's/^/gpu/' | paste -sd,)}
JAVA=${JAVA:-java}
prism() { "$JAVA" -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -jar "$JAR" "$@"; }
say() { echo "$(date +%H:%M:%S) $*" | tee -a "${PROGRESS:-finetune.out}"; }
