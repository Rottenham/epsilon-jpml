#!/usr/bin/env bash
# Builds the Linux DJL JNI and the PRISM CUDA kernels for sm_80, 86, 89, 90 and 120, then packs them into the jar.
# Needs the CUDA devel image (nvcc, headers), not the runtime image the supervisor rents.
set -euo pipefail
cd /root/work && source env.sh
apt-get install -y -qq cmake ninja-build ccache unzip zip > /dev/null
(cd djl/engines/pytorch/pytorch-native && chmod +x build.sh && ./build.sh 2.11.0 cu128 "" amd64) > build-djl.log 2>&1
cmake -S kernel/cuda/src/main/native -B kbuild -G Ninja -DCMAKE_BUILD_TYPE=Release "-DCMAKE_CUDA_ARCHITECTURES=80;86;89;90;120" -DBUILD_TESTING=OFF -DJAVA_AWT_LIBRARY=NotNeeded -DJAVA_AWT_INCLUDE_PATH=NotNeeded > build-kernel.log 2>&1
cmake --build kbuild --parallel >> build-kernel.log 2>&1
rm -rf stage && mkdir -p stage/jnilib/linux-x86_64/cu128
cmake --install kbuild --prefix stage --component jni >> build-kernel.log 2>&1
cp djl/engines/pytorch/pytorch-native/build/libdjl_torch.so stage/jnilib/linux-x86_64/cu128/
# The checked kernels load only under -Depsilon.prism.cuda.checked, which the boxes never set.
tar czf native-linux.tgz --exclude='*_check*' -C stage .
bash pack.sh
