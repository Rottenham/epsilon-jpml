#!/usr/bin/env bash
# kit.sh JAR：把要上传的东西放进 KIT：v4.1 的 JAR、脚本（取自已提交的版本，换行符是 LF）、u4 的程序、两个对手。
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
source "$here/conf.sh"
projects=$HOME/Projects/MahjongAI
rm -rf "$KIT"; mkdir -p "$KIT"
cp "$1" "$KIT/prism.jar"
git -C "$here/../.." -c core.autocrlf=false archive --format=tar HEAD:jpml | (mkdir -p "$KIT/jpml" && tar xf - -C "$KIT/jpml")
find "$KIT/jpml" -name '*.sh' -exec sed -i 's/\r$//' {} +
cp "$projects/references/epsilon-release/cloud-u4/bundle/prism4p-jpml.jar" "$KIT/u4.jar"
cp "$projects/references/epsilon-release/cloud-u4/native-linux.tgz" "$KIT/"
cp -r "$projects/references/epsilon-release/cloud-u4/bundle/s273-jpml" "$KIT/s273"
cp -r "$projects/open-source/epsilon-jpml/weights/u4_v569" "$KIT/u4_v569"
for file in prism.jar u4.jar native-linux.tgz jpml/cloud/box.sh jpml/peer/PeerServer.java s273/policy.json u4_v569/policy.json; do
  [ -s "$KIT/$file" ] || { echo "missing $file"; exit 1; }
done
du -sh "$KIT"
