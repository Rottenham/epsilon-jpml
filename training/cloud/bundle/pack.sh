#!/usr/bin/env bash
# Packs stage/ (from build-native.sh or an unpacked native-linux.tgz) into prism4p-linux.jar.
set -euo pipefail
cd /root/work && source env.sh
cp prism4p-jpml.jar prism4p-linux.jar
jar uf prism4p-linux.jar -C stage jnilib -C stage native
find stage -type f -exec ls -la {} \;
