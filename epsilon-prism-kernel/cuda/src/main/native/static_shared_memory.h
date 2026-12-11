#pragma once

#include <cstddef>
#include <stdexcept>
#include <string>

#include <cuda_runtime.h>

namespace prism::device {

// 一つのブロックで静的に確保できる共有メモリの上限。
inline constexpr std::size_t kStaticSharedBytes = 48 * 1024;

// 静的な 48 KB に収まらない作業領域（幅 512 のカーネル）は、起動時に大きさを渡して動的な共有メモリに置く。
template <class Shared>
inline constexpr bool kDynamicShared = sizeof(Shared) > kStaticSharedBytes;

// その作業領域を置く動的な共有メモリのバイト数（静的に置くなら 0。起動の 3 番目の引数に渡す）。
template <class Shared>
inline constexpr std::size_t sharedBytes = kDynamicShared<Shared> ? sizeof(Shared) : 0;

// 作業領域。静的な 48 KB に収まる幅は静的に、収まらない幅（512）だけ起動時に渡した領域に置く。
template <class Shared>
__device__ __forceinline__ Shared& sharedTile() {
  if constexpr (kDynamicShared<Shared>) {
    extern __shared__ __align__(16) unsigned char dynamicTile[];
    return *reinterpret_cast<Shared*>(dynamicTile);
  } else {
    __shared__ Shared tile;
    return tile;
  }
}

// 48 KB を超える共有メモリを求めるカーネルに、その大きさを許す。この GPU が確保できなければ、起動する前に例外にする
// （静かに別の道へ落とさない）。問い合わせと設定はカーネルごとに 1 回だけ。
template <class Shared, class Kernel>
inline void allowShared(Kernel kernel, const char* name) {
  if constexpr (kDynamicShared<Shared>) {
    static const bool allowed = [kernel, name] {
      int device = 0;
      int limit = 0;
      cudaError_t status = cudaGetDevice(&device);
      if (status == cudaSuccess) {
        status = cudaDeviceGetAttribute(&limit, cudaDevAttrMaxSharedMemoryPerBlockOptin, device);
      }
      const std::size_t bytes = sizeof(Shared);
      if (status == cudaSuccess && bytes <= static_cast<std::size_t>(limit)) {
        status = cudaFuncSetAttribute(kernel, cudaFuncAttributeMaxDynamicSharedMemorySize, static_cast<int>(bytes));
      }
      if (status != cudaSuccess) {
        (void)cudaGetLastError();
        throw std::runtime_error(std::string(name) + " needs " + std::to_string(bytes) +
                                 " bytes of shared memory in a block and this GPU allows " + std::to_string(limit) +
                                 ": " + cudaGetErrorString(status));
      }
      return true;
    }();
    (void)allowed;
  }
}

}  // namespace prism::device
