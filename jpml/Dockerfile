# 编译训练 JAR 的环境。用法见 build-docker.sh。
FROM nvidia/cuda:12.8.1-devel-ubuntu24.04
RUN apt-get update && apt-get install -y --no-install-recommends openjdk-21-jdk-headless cmake ninja-build git curl unzip ca-certificates && rm -rf /var/lib/apt/lists/*
