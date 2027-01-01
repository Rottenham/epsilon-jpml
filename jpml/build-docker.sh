#!/usr/bin/env bash
# 在 Windows 的 Git Bash 里用 Docker 编译已提交的 v4.1，JAR 写到 OUT。ARCHS：89 = RTX 40 系，120 = RTX 50 系。
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd -W)
git_dir=$(cd "$(git -C "$here" rev-parse --git-common-dir)" && pwd -W)
OUT=${OUT:?目标目录}
mkdir -p "$OUT"
docker build -t prism-build - < "$here/Dockerfile"
MSYS_NO_PATHCONV=1 docker run --rm -e ARCHS="${ARCHS:-89;120}" \
  -v "$git_dir:/git:ro" -v "$(cd "$OUT" && pwd -W):/out" -v prism-build-m2:/root/.m2 -v prism-build-src:/build \
  -v "$(cd ~/.m2 && pwd -W)/settings.xml:/root/.m2/settings.xml:ro" prism-build bash -euc '
    git config --global safe.directory "*"
    rm -rf /build/src && git clone -q --branch v4.1 --single-branch /git /build/src && cd /build/src
    JAVA_HOME=$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")") bash jpml/build-linux.sh
    cp epsilon-prism/target/epsilon-prism-1.0-SNAPSHOT-all.jar /out/prism.jar
    git rev-parse HEAD > /out/commit.txt'
