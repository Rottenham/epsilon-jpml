#!/usr/bin/env bash
# Installs the tools (the CUDA runtime image has everything else: libtorch brings its CUDA libraries, the natives link
# cudart statically). apt gets retries; if the JDK still is missing (flaky mirrors), Temurin 21 comes from Adoptium instead.
set -uo pipefail
export DEBIAN_FRONTEND=noninteractive
apt-get -o Acquire::Retries=5 -o Acquire::http::Timeout=20 -o DPkg::Lock::Timeout=300 update -qq
apt-get -o Acquire::Retries=5 -o Acquire::http::Timeout=20 -o DPkg::Lock::Timeout=300 install -y -qq openjdk-21-jdk-headless curl >/dev/null
if [ ! -x /usr/lib/jvm/java-21-openjdk-amd64/bin/jar ]; then
  mkdir -p /opt/jdk
  curl -fsSL --retry 5 "https://api.adoptium.net/v3/binary/latest/21/ga/linux/x64/jdk/hotspot/normal/eclipse" | tar xz -C /opt/jdk --strip-components=1
fi
source /root/work/env.sh
java -version 2>&1 | head -1; nproc; nvidia-smi --query-gpu=name,memory.total,driver_version --format=csv,noheader
