#!/usr/bin/env bash
# 在仓库根目录运行，需要 Linux、JDK 21、CMake 3.28+、CUDA 12.8 的 nvcc 和 ~/.m2/settings.xml。产出带训练核的 JAR。
set -euo pipefail
./mvnw -q -Pcuda,native-cuda "-Dprism.cuda.arch=${ARCHS:-120}" -DskipTests -pl epsilon-prism -am package
ls -la epsilon-prism/target/epsilon-prism-1.0-SNAPSHOT-all.jar
