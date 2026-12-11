#include "test_device.h"
#include "board_mixing.h"
#include "device_stream.h"
#include "inference_device.h"
#include <stdexcept>
#include <string>
#include <vector>

namespace {
using prism::board::Shape;

// 段が作る丸めは board_mixing.cu の pack と同じ（最近接偶数）。
uint16_t roundToBf16(float value) { return prism::bf16RoundActivation(value); }

int meldKindCount(int meldKinds) {
  int count = 0;
  for (int kind = 0; kind < prism::board::kMeldKinds; ++kind) count += (meldKinds >> kind) & 1;
  return count;
}

// 番号 tile の牌のドラの値。抜きドラの印は抜きドラのあるルールだけ渡すので、kNoNuki ではどの牌も減らさない（Java の BoardMix.raw と同じ）。
int omote(int dora, int tile, int nuki) {
  return nuki != prism::board::kNoNuki && tile == nuki ? dora - 1 : dora;
}

// Java の BoardMix.raw が作る生の値（1 行の牌の数は tiles）。
std::vector<uint16_t> reference(const Shape& s, const std::vector<uint8_t>& categories, int seats, int rows, int tiles,
                                int stride) {
  std::vector<uint16_t> out(static_cast<size_t>(rows) * tiles * s.channels);
  for (int t = 0; t < rows * tiles; ++t) {
    const uint8_t* cols = categories.data() + static_cast<size_t>(t) * stride;
    const int tile = t % tiles;
    uint16_t* dest = out.data() + static_cast<size_t>(t) * s.channels;
    for (int i = 0; i < 4; ++i) {
      dest[i] = roundToBf16(cols[s.hand] > i ? 1.0f : 0.0f);
      dest[4 + i] = roundToBf16(cols[s.unseen] > i ? 1.0f : 0.0f);
    }
    dest[8] = roundToBf16(omote(cols[s.dora], tile, s.nuki) * 0.25f);
    dest[9] = roundToBf16(cols[s.red]);
    dest[10] = roundToBf16(cols[s.green]);
    int next = prism::board::kMeldChannel;
    for (int seat = 0; seat < seats; ++seat) {
      const int meld = cols[s.meld + seat];
      for (int kind = 0; kind < prism::board::kMeldKinds; ++kind) {
        if (s.meldKinds & (1 << kind))
          dest[next++] = roundToBf16(kind == prism::board::kNuki ? (meld >> kind) * 0.25f : (meld >> kind) & 1);
      }
    }
  }
  return out;
}

// 1 段分の牌の入力を GPU に渡し、全ての牌の生の値（番号 0 の牌と抜きドラの牌を含む）を CPU の値とビットで比べる。
void check(int device, int seats, int tiles, int nuki, int meldKinds) {
  prism::runtime::DeviceScope scope(device);
  cudaStream_t stream;
  PRISM_GPU(cudaStreamCreateWithFlags(&stream, cudaStreamNonBlocking));
  prism::runtime::DeviceStream lane(device, stream);

  const int rows = 2;
  const int stride = 5 + seats;
  Shape s{};
  s.boards = 4;
  s.entries = 1;
  s.channels = 64;
  s.groups = 9;
  s.hand = 0;
  s.unseen = 1;
  s.dora = 2;
  s.red = 3;
  s.green = 4;
  s.meld = 5;
  s.nuki = nuki;
  s.meldKinds = meldKinds;
  s.rawChannels = prism::board::kMeldChannel + seats * meldKindCount(meldKinds);

  std::vector<uint8_t> categories(static_cast<size_t>(rows) * tiles * stride);
  for (int t = 0; t < rows * tiles; ++t) {
    uint8_t* cols = categories.data() + static_cast<size_t>(t) * stride;
    const int tile = t % tiles;
    cols[s.hand] = static_cast<uint8_t>((tile * 7 + t) % 5);
    cols[s.unseen] = static_cast<uint8_t>((tile * 3 + 1) % 6);
    cols[s.dora] = static_cast<uint8_t>(1 + (tile * 5 + t) % 4);  // 1 枚引いても 0 以上が残る
    cols[s.red] = static_cast<uint8_t>(tile % 2);
    cols[s.green] = static_cast<uint8_t>((tile + 1) % 2);
    for (int seat = 0; seat < seats; ++seat) {
      int meld = 0;
      for (int kind = 0; kind < prism::board::kMeldKinds; ++kind) {
        if (meldKinds & (1 << kind)) meld |= ((tile + seat + kind) % 3) << kind;
      }
      cols[s.meld + seat] = static_cast<uint8_t>(meld);
    }
  }

  const size_t outBytes = static_cast<size_t>(rows) * tiles * s.channels * sizeof(uint16_t);
  uint8_t* deviceCategories;
  uint16_t* deviceOut;
  PRISM_GPU(cudaMalloc(&deviceCategories, categories.size()));
  PRISM_GPU(cudaMalloc(&deviceOut, outBytes));
  lane.upload(deviceCategories, categories.data(), categories.size());
  prism::board::rawChannels(s, deviceCategories, stride, seats, tiles, rows, deviceOut, stream);
  std::vector<uint16_t> out(outBytes / sizeof(uint16_t));
  lane.download(out.data(), deviceOut, outBytes);
  lane.synchronize();

  const auto expected = reference(s, categories, seats, rows, tiles, stride);
  const std::string where = std::to_string(seats) + " seats, " + std::to_string(tiles) + " tiles, nuki " +
                            std::to_string(nuki);
  for (int t = 0; t < rows * tiles; ++t) {
    for (int c = 0; c < s.rawChannels; ++c) {
      const size_t at = static_cast<size_t>(t) * s.channels + c;
      if (out[at] != expected[at])
        throw std::runtime_error("board raw value of token " + std::to_string(t) + " channel " + std::to_string(c) +
                                 " is " + std::to_string(out[at]) + ", expected " + std::to_string(expected[at]) + " (" +
                                 where + ")");
    }
  }
  // 番号 0 の牌のドラを、抜きドラのないルールで減らしていないこと（抜きドラの番号 0 なら減らすこと）。
  for (int t = 0; t < rows * tiles; t += tiles) {
    const size_t at = static_cast<size_t>(t) * s.channels + 8;
    const int want = omote(categories[static_cast<size_t>(t) * stride + s.dora], 0, s.nuki);
    if (out[at] != roundToBf16(want * 0.25f))
      throw std::runtime_error("the dora of tile 0 is " + std::to_string(out[at]) + ", expected " +
                               std::to_string(roundToBf16(want * 0.25f)) + " (" + where + ")");
  }
  PRISM_GPU(cudaFree(deviceOut));
  PRISM_GPU(cudaFree(deviceCategories));
  PRISM_GPU(cudaStreamDestroy(stream));
}
}  // namespace

int main(int argc, char** argv) {
  if (!prism::test::hasDevice()) return 77;
  if (argc < 2) throw std::invalid_argument("Expected CUDA device ordinals");
  for (int i = 1; i < argc; ++i) {
    const int device = std::stoi(argv[i]);
    check(device, 3, 27, 0, 0b1111);                      // 三人打ち・抜きドラありで、番号 0 の牌が抜きドラ
    check(device, 3, 27, 26, 0b1111);                     // 抜きドラありで、抜きドラが最後の牌
    check(device, 4, 34, prism::board::kNoNuki, 0b0111);  // 四人打ち・抜きドラなし（番号 0 の牌を減らさない）
    check(device, 4, 34, 30, 0b0111);                     // 四人打ち・抜きドラあり
    check(device, 4, 34, 0, 0b1111);                      // 四人打ちの形で、番号 0 の牌が抜きドラ
  }
}