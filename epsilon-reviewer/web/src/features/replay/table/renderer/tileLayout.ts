import type { Meld } from "@epsilon-reviewer/protocol/result";
import type { TableDimensions } from "./projection.ts";

export const PLAYER_ROW_WIDTH = 23;
export const PLAYER_ROW_CENTER = 0.24;
/** 河の 1 段に並べる牌の数と、河の段の数の下限。 */
export const RIVER_ROW_TILES = 6;
export const RIVER_ROWS = 3;
const HAND_PITCH = 1.012;
const DRAW_GAP = 0.48;
const HAND_MELD_GAP = 0.6;
const TILE_GAP = 0.025;
const MELD_GAP = 0.45;
const ADDED_KAN_OFFSET = 1 + TILE_GAP;
/** 列の真ん中の線から、加槓で足した牌の卓の中央の側の端までの長さ（牌の幅が 1）。列でいちばん卓の中央へ出る所。 */
export const ADDED_KAN_REACH = ADDED_KAN_OFFSET + 1 / 2;
/** 河の右端の横向きの牌の分に足す、抜いた北までの間隔（河の牌の幅を 1 とした比）。 */
const NUKI_GAP = 0.5;

export interface MeldPlacement {
  readonly meld: Meld;
  readonly index: number;
  readonly x: number;
  /** 卓の中央の側へのずれ。ずれるのは加槓で足した牌だけで、ほかの牌は 0。 */
  readonly y: number;
  readonly added: boolean;
  readonly sideways: boolean;
}

export interface PlayerRow {
  readonly handLeft: number;
  readonly melds: readonly MeldPlacement[];
  readonly width: number;
}

export function concealedTileX(
  index: number,
  drawn: boolean,
  handLeft: number,
): number {
  return handLeft + index * HAND_PITCH + (drawn ? DRAW_GAP : 0);
}

/**
 * 抜いた北の index 枚目（0 から）の中心。席から見た座標（x は右、y は奥）で返す。北は副露・手牌の列とは別に卓の上に置き、その席の
 * 河と下家の河の間の隅に、河の 3 段目と同じ奥行きで、河の牌の間隔で右へ並べる。河の右端からは、横向きの立直の宣言牌の分と間隔を
 * 空ける。
 */
export function nukiTilePosition(
  index: number,
  river: Pick<
    TableDimensions,
    "riverStart" | "pitchX" | "pitchY" | "riverWidth" | "riverRadius"
  >,
): { x: number; y: number } {
  const riverRight = river.riverStart + 5 * river.pitchX + river.riverWidth / 2;
  return {
    x:
      riverRight +
      river.riverWidth * (1 / 3 + NUKI_GAP + 1 / 2) +
      index * river.pitchX,
    y: -river.riverRadius - 2 * river.pitchY,
  };
}

function meldTileWidth(meld: Meld, index: number): number {
  if (meld.type === "KAKAN" && index === meld.addedIndex) return 0;
  return index === meld.calledIndex ? 4 / 3 : 1;
}

function meldWidth(meld: Meld): number {
  const baseCount = meld.tiles.length - (meld.type === "KAKAN" ? 1 : 0);
  let width = (baseCount - 1) * TILE_GAP;
  for (let index = 0; index < meld.tiles.length; index++)
    width += meldTileWidth(meld, index);
  return width;
}

/** 河に並ぶ牌の数から、河の段の数を返す。 */
export function riverRowCount(tiles: number): number {
  return Math.max(RIVER_ROWS, Math.ceil(tiles / RIVER_ROW_TILES));
}

export function measurePlayerRowWidth(melds: readonly Meld[]): number {
  return (
    (13 - 3 * melds.length) * HAND_PITCH +
    1 +
    DRAW_GAP +
    (melds.length ? HAND_MELD_GAP : 0) +
    melds.reduce((sum, meld) => sum + meldWidth(meld), 0) +
    Math.max(0, melds.length - 1) * MELD_GAP
  );
}

/** 列を置く幅に足す、牌の列の外の余白。 */
const PLAYER_ROW_MARGIN = 0.4;

/** 副露 melds の席の列を置くのに要る幅。牌の列の幅に余白を足した長さ。 */
export function playerRowSpan(melds: readonly Meld[]): number {
  return measurePlayerRowWidth(melds) + PLAYER_ROW_MARGIN;
}

// 最初の副露は対局を通して同じ右端に置き、後の副露はその左へ足していく。副露の中の牌の順は変えない。
export function layoutPlayerRow(
  melds: readonly Meld[],
  rowWidth = PLAYER_ROW_WIDTH,
): PlayerRow {
  const width = measurePlayerRowWidth(melds);
  const handWidth = (13 - 3 * melds.length) * HAND_PITCH + 1 + DRAW_GAP;
  const right = PLAYER_ROW_CENTER + rowWidth / 2;
  // 手牌はツモ枠を含めて中央に置く。副露に重なるときだけ、重なる分を左へずらす。
  const left = Math.min(PLAYER_ROW_CENTER - handWidth / 2, right - width);
  const placements: MeldPlacement[] = [];
  let end = right;
  for (const meld of melds) {
    const start = end - meldWidth(meld);
    let offset = 0,
      calledX = 0;
    for (let index = 0; index < meld.tiles.length; index++) {
      const added = meld.type === "KAKAN" && index === meld.addedIndex;
      const tileWidth = meldTileWidth(meld, index);
      const x = added ? calledX : start + offset + tileWidth / 2;
      if (index === meld.calledIndex) calledX = x;
      // 加槓で足した牌は鳴いた横向きの牌の奥に置き、両方の牌面が見えるようにする。
      placements.push({
        meld,
        index,
        x,
        y: added ? ADDED_KAN_OFFSET : 0,
        added,
        sideways: index === meld.calledIndex || added,
      });
      if (!added) offset += tileWidth + TILE_GAP;
    }
    end = start - MELD_GAP;
  }
  return { handLeft: left + 0.5, melds: placements, width };
}

/** 列を卓に置く形。 */
export interface PlacedRow {
  /** 列の中の並び。 */
  readonly row: PlayerRow;
  /** 列の牌の幅（列の中の長さ 1 が、卓の上でいくつになるか）。 */
  readonly scale: number;
  /** 列の中の x を、席から見た卓の上の x に直す。 */
  readonly x: (rowX: number) => number;
}

/**
 * 副露 melds の他家の列を、卓の上の箱（幅 opponentRowWidth × opponentScale）に置く。列を置く幅が箱より長い席は、
 * その席の牌だけを縮めて箱の幅に収める。箱の右端（最初の副露の右端）は、列の長さによらず卓の上の同じ所にある。
 */
export function placeOpponentRow(
  melds: readonly Meld[],
  dimensions: Pick<TableDimensions, "opponentRowWidth" | "opponentScale">,
): PlacedRow {
  const box = dimensions.opponentRowWidth,
    width = Math.max(box, playerRowSpan(melds)),
    scale = (dimensions.opponentScale * box) / width,
    center = PLAYER_ROW_CENTER * dimensions.opponentScale;
  return {
    row: layoutPlayerRow(melds, width),
    scale,
    x: (rowX) => (rowX - PLAYER_ROW_CENTER) * scale + center,
  };
}
