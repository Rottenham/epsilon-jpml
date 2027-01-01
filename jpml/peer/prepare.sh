#!/usr/bin/env bash
# prepare.sh MODEL U4_JAR NATIVES：让 v4.1 能和 u4 的模型对打。把 Linux 本地库并进 u4 的 JAR（NATIVES 为空则不并），写出 MODEL/peer.args。
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd) model=$1 jar=$(realpath "$2") natives=${3:-}
if [ -n "$natives" ]; then
  unpacked=$(mktemp -d)
  tar xzf "$natives" -C "$unpacked"
  (cd "$unpacked" && jar uf "$jar" jnilib native)
  rm -rf "$unpacked"
fi
printf '%s\n' -Xmx4g -DPYTORCH_FLAVOR=cu128 -cp "$jar" "$here/PeerServer.java" . > "$model/peer.args"
