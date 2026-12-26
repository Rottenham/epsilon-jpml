#!/usr/bin/env bash
# For machines after the first: install tools, pack the prebuilt natives, warm the DJL libtorch cache, run the tiny smoke test.
# Each stage prints "STAGE NAME SECONDS EPOCH"; drive.sh retires the box (and the supervisor blacklists it) when a stage
# outlasts its SECONDS, and on PREPARE_FAILED (the smoke test did not train).
set -uo pipefail
cd /root/work
stage() { echo "STAGE $1 $2 $(date +%s)"; }
stage apt 300
bash setup.sh
stage pack 120
rm -rf stage && mkdir -p stage && tar xzf native-linux.tgz -C stage && bash pack.sh > /dev/null
stage libtorch 300
bash bench.sh warm 32 32 > /dev/null 2>&1
lib=~/.djl.ai/pytorch/2.11.0-cu128-linux-x86_64
rm -f $lib/libtorch_python.so $lib/libnnapi_backend.so $lib/libbackend_with_compiler.so $lib/libjitbackend_test.so \
  $lib/libtorchbind_test.so $lib/libaoti_custom_ops.so $lib/libcufile_rdma* $lib/libc10d_cuda_test.so $lib/*.a
stage smoke 240
bash bench.sh tiny 32 32 > smoke.out 2>&1; cat smoke.out
grep -q 'Command finished: prism train OK' smoke.out || { echo PREPARE_FAILED; exit 1; }
echo PREPARE_DONE
