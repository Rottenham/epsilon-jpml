#pragma once

#include <cstddef>

#include "hip_error.h"

namespace prism::device {

// 一つのブロックで静的に確保できる共有メモリの上限。
inline constexpr std::size_t kStaticSharedBytes = 64 * 1024;

// 静的な 64 KB に収まらない作業領域は、起動時に大きさを渡して動的な共有メモリに置く（今の幅はどれも収まる）。
template <class Shared>
inline constexpr bool kDynamicShared = sizeof(Shared) > kStaticSharedBytes;

// その作業領域を置く動的な共有メモリのバイト数（静的に置くなら 0。起動の 3 番目の引数に渡す）。
template <class Shared>
inline constexpr std::size_t sharedBytes = kDynamicShared<Shared> ? sizeof(Shared) : 0;

// 作業領域。静的な 64 KB に収まる幅は静的に、収まらない幅だけ起動時に渡した領域に置く。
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

// 64 KB を超える共有メモリを求めるカーネルに、その大きさを許す（今の幅はどれも要らない）。
template <class Shared, class Kernel>
inline void allowShared(Kernel kernel, const char*) {
  if constexpr (kDynamicShared<Shared>) {
    static const bool allowed = [kernel] {
      PRISM_HIP(hipFuncSetAttribute(kernel, hipFuncAttributeMaxDynamicSharedMemorySize, static_cast<int>(sizeof(Shared))));
      return true;
    }();
    (void)allowed;
  }
}

}  // namespace prism::device
