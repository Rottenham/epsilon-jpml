#!/usr/bin/env bash
# trim-libtorch.sh：删掉 DJL 缓存里 u4 的程序加载不了、两版都用不到的 libtorch 文件。要在 libtorch 下载好之后运行。
cd ~/.djl.ai/pytorch/2.11.0-cu128-linux-x86_64 || exit 1
rm -f libtorch_python.so libnnapi_backend.so libbackend_with_compiler.so libjitbackend_test.so libtorchbind_test.so \
  libaoti_custom_ops.so libcufile_rdma* libc10d_cuda_test.so
