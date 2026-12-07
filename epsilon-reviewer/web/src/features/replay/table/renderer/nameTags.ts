import type { ScreenForm } from "../../screen/screenForm.ts";
import type { ScreenRect } from "./projection.ts";
import type { SeatSlot } from "./types.ts";

/** 名札の左上を置く点（卓の左上から、px）。 */
export type Spot = readonly [x: number, y: number];

/** 名札 1 枚の置き場所を決めるときに見るもの。矩形は卓の左上から測る（px）。 */
export interface TagSite {
  /** 卓の幅。 */
  readonly width: number;
  /** 卓の高さ。 */
  readonly height: number;
  /** その席の手牌の列。 */
  readonly row: ScreenRect;
  /** 名札の幅と高さ、名札の上に空ける「リーチ」の文字の高さ。 */
  readonly tag: {
    readonly w: number;
    readonly h: number;
    readonly riichi: number;
  };
  /** ドラ表示。 */
  readonly dora: ScreenRect;
  /** 操作バー。 */
  readonly playback: ScreenRect;
  /** 部品と間隔の縮尺。名札の周りの間隔に掛ける。 */
  readonly scale: number;
}

/** 名札の大きさ（px）。 */
export interface TagBox {
  /** 幅。null の名札は、名前を省略せずに中身の幅に合わせる。 */
  readonly width: number | null;
  readonly height: number;
  /** 画面の左右の端との間の下限。 */
  readonly edge: number;
  /**
   * 立直した席の名札の上に出る「リーチ」の文字の高さ。名札は局面ごとに動かさないので、立直していないときも、この高さを
   * 足した矩形でほかの物と重ならない所に置く。
   */
  readonly riichi: number;
}

/** 候補欄の上端を決めるときに見るもの（px）。 */
export interface CandidateSite {
  /** 卓の高さ。 */
  readonly height: number;
  /** 上家（画面の左の席）の名札の下端。 */
  readonly tagBottom: number;
  /** 候補欄の高さ。 */
  readonly candidatesHeight: number;
  /** 部品と間隔の縮尺。 */
  readonly scale: number;
}

type Spots = (site: TagSite) => readonly Spot[];

/**
 * 卓の左に重ねる候補欄の上端と、3 番目の候補を外すか（tight）。上位に入らなかった実際の選択まで並べた欄が、欄の
 * 決まった場所（欄の高さによらない所）から卓の下の端までに収まらないときだけ、3 番目の候補を外して、実際の選択を
 * その場所に出す。
 *
 * @param candidatesTop 欄の上端を決める、形ごとの決まり
 * @param heightOf 3 番目の候補を外した（true）・外さない（false）欄の高さ（px）を測る
 * @param yielding 実際の選択に場所を譲れる 3 番目の候補があるか
 */
export function fitCandidates(
  candidatesTop: (site: CandidateSite) => number,
  site: Omit<CandidateSite, "candidatesHeight">,
  heightOf: (tight: boolean) => number,
  yielding: boolean,
): { readonly top: number; readonly tight: boolean } {
  const topOf = (candidatesHeight: number) =>
    candidatesTop({ ...site, candidatesHeight });
  const full = topOf(heightOf(false));
  const tight = yielding && full < topOf(0);
  return { top: tight ? topOf(heightOf(true)) : full, tight };
}

/** 画面の形ごとの、名札の大きさと置き方。 */
export interface NameTagRules {
  /**
   * 名札の大きさ。
   *
   * @param scale 部品と間隔の縮尺
   */
  size(seat: SeatSlot, scale: number): TagBox;
  /** 席ごとの置き場所の候補。先の物ほど優先する。 */
  readonly spots: Readonly<Record<SeatSlot, Spots>>;
  /** 名札を手牌に近い側の端で留めるか。留めると、名前の長さで名札の幅が変わっても手牌の側へ伸びない。 */
  readonly anchored: boolean;
  /** 見ている席の名札を、手前の手牌の囲みに重ねてよいか。囲みが牌の手前に余白を持つ形で true にする。 */
  readonly overlapsOwnRow: boolean;
  /** もしもの欄が開く場所（卓の右上の、ドラ表示と左右対称の所）を、閉じている間も空けておくか。 */
  readonly reservesPanel: boolean;
  /** 卓の左に重ねる候補欄の上端。候補欄を卓に重ねない形は null。 */
  readonly candidatesTop: ((site: CandidateSite) => number) | null;
}

// 手牌の列から見た名札の位置。
const left = (s: TagSite) => s.row.x - s.tag.w - 10 * s.scale;
const right = (s: TagSite) => s.row.x + s.row.w + 10 * s.scale;
const centered = (s: TagSite) => s.row.x + s.row.w / 2 - s.tag.w / 2;
const above = (s: TagSite) => s.row.y - s.tag.h - 8 * s.scale;
const below = (s: TagSite) => s.row.y + s.row.h + 8 * s.scale;
/** 名札の上下の真ん中を、列の上から share（0〜1）の高さに合わせる。 */
const level = (s: TagSite, share: number) =>
  s.row.y + s.row.h * share - s.tag.h / 2;

const inOrder =
  (...lists: readonly Spots[]): Spots =>
  (site) =>
    lists.flatMap((list) => list(site));

/** 上家: 手牌の列の左。左が画面の端でふさがっていれば、列の卓の内側（手前の端の近く）か、列の上か下。 */
const besideWest: Spots = (s) => [
  [left(s), level(s, 0.5)],
  [left(s), level(s, 0.75)],
  [left(s), level(s, 0.25)],
  [right(s), level(s, 0.75)],
  [centered(s), above(s)],
  [centered(s), below(s)],
];
/** 下家: 手牌の列の右。右がもしもの欄や画面の端でふさがっていれば、列の下か上か、卓の内側。 */
const besideEast: Spots = (s) => [
  [right(s), level(s, 0.5)],
  [right(s), level(s, 0.75)],
  [right(s), level(s, 0.25)],
  [centered(s), below(s)],
  [centered(s), above(s)],
  [left(s), level(s, 0.75)],
];
/** 対面: 手牌の列の上、左（ドラ表示より右）、右、下、画面の右上、ドラ表示の右。 */
const aroundNorth: Spots = (s) => [
  [centered(s), above(s)],
  [
    Math.max(
      s.dora.x + s.dora.w + 8 * s.scale,
      s.row.x - s.tag.w - 24 * s.scale,
    ),
    level(s, 0.5),
  ],
  [s.row.x + s.row.w + 32 * s.scale, level(s, 0.5)],
  [s.width / 2 - s.tag.w / 2, below(s)],
  [s.width - s.tag.w - 8 * s.scale, 8 * s.scale],
  [s.dora.x + s.dora.w + 8 * s.scale, 8 * s.scale],
];
/** 自家: 手前の手牌のすぐ下の、左の端・その右・真ん中。 */
const underRow: Spots = (s) => [
  [s.row.x, s.row.y + s.row.h + 4 * s.scale],
  [s.row.x + s.tag.w + 24 * s.scale, s.row.y + s.row.h + 4 * s.scale],
  [s.width / 2 - s.tag.w / 2, s.row.y + s.row.h + 4 * s.scale],
];
/** 手前の手牌の下にある操作バーの右と左。 */
const besideBar: Spots = (s) => [
  [
    s.playback.x + s.playback.w + 16 * s.scale,
    s.playback.y + s.playback.h / 2 - s.tag.h / 2,
  ],
  [
    s.playback.x - s.tag.w - 16 * s.scale,
    s.playback.y + s.playback.h / 2 - s.tag.h / 2,
  ],
];
/** 手前の手牌の左の端に合わせた、画面の下の端。 */
const bottomEdge: Spots = (s) => [[s.row.x, s.height - s.tag.h - 8 * s.scale]];

/** 横長の形では名前を省略せず、高さと端との間を部品の縮尺に合わせる。 */
const desktopSize = (_seat: SeatSlot, scale: number): TagBox => ({
  width: null,
  height: 26 * scale,
  edge: 6 * scale,
  riichi: 20 * scale,
});

const fixedSize =
  (boxes: Readonly<Record<SeatSlot, TagBox>>) =>
  (seat: SeatSlot): TagBox =>
    boxes[seat];

export const NAME_TAGS: Readonly<Record<ScreenForm, NameTagRules>> = {
  sidebar: {
    size: desktopSize,
    spots: {
      south: inOrder(bottomEdge, underRow),
      north: aroundNorth,
      west: besideWest,
      east: besideEast,
    },
    anchored: true,
    overlapsOwnRow: true,
    reservesPanel: true,
    candidatesTop: null,
  },
  modern: {
    size: desktopSize,
    spots: {
      south: inOrder(besideBar, underRow),
      north: aroundNorth,
      west: besideWest,
      east: besideEast,
    },
    anchored: true,
    overlapsOwnRow: false,
    reservesPanel: true,
    // 上家の名札より下に置く。画面の高さの 35% より上には出さない。その下に候補欄が収まらない低い画面では、
    // 画面の下の端に収まる所まで上げる。
    candidatesTop: ({ height, tagBottom, candidatesHeight, scale }) =>
      Math.min(
        Math.max(height * 0.35, tagBottom + 12 * scale),
        height - candidatesHeight - 8 * scale,
      ),
  },
  portrait: {
    // 上家と下家の名札は縦書きで、画面の左右の端に沿わせる。縦書きの名札の上は空けない。
    size: fixedSize({
      south: { width: 100, height: 20, edge: 6, riichi: 14 },
      north: { width: 80, height: 20, edge: 6, riichi: 14 },
      west: { width: 12, height: 92, edge: 2, riichi: 0 },
      east: { width: 12, height: 92, edge: 2, riichi: 0 },
    }),
    spots: {
      south: underRow,
      north: (s) => [
        [s.playback.x + 4, s.playback.y + 52],
        [8, s.row.y - 24],
        [s.width - s.tag.w - 8, s.row.y - 24],
      ],
      west: (s) => [[2, level(s, 0.5)]],
      east: (s) => [[s.width - 14, level(s, 0.5)]],
    },
    anchored: false,
    overlapsOwnRow: false,
    reservesPanel: false,
    candidatesTop: null,
  },
};
