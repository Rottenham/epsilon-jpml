// 盤の段の形。計画を作る側とカーネルの両方が読む。
#pragma once

namespace prism::board {

// 抜きドラのないルールの、抜きドラの牌の番号。牌の番号は 0 から始まるので、どの牌とも一致しない。
constexpr int kNoNuki = -1;

// 宣言の抜きドラ（牌のトークンの番号に 1 を足した値、抜きドラのないルールでは 0）から、抜きドラの牌の番号を作る。
constexpr int nukiToken(int declaredNukiTile) { return declaredNukiTile - 1; }

// 盤の段の数と幅、読む牌の入力の列。boards は全ての段の数、entries は埋め込みの直後に置く段の数。nuki は抜きドラの牌のトークンの
// 番号で、抜きドラのないルールは kNoNuki。
struct Shape {
  int boards, entries, channels, groups;
  int hand, unseen, dora, red, meld, green, nuki, rawChannels, meldKinds;
};
// 牌の入力から作る生の値のうち、副露より前に置く数（手牌 4・見えていない枚数 4・ドラ・赤・緑）。
constexpr int kMeldChannel = 11;
enum Meld { kChi, kPon, kKan, kNuki, kMeldKinds };

}  // namespace prism::board
