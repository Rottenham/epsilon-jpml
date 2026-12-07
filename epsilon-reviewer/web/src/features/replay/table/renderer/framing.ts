import { MODERN_SIDE, type ScreenForm } from "../../screen/screenForm.ts";

/**
 * 画面の形ごとの、卓と手前の手牌の収め方。composition は、この表の数だけで形の違いを決める。
 * 長さは部品の縮尺が 1 のときの px で、横長の形では枠の幅が 1440px のときの長さになる。角度は度。
 */
export interface Framing {
  /** 卓を映すカメラの仰角。 */
  readonly elevation: number;
  /** 卓を映すカメラの縦の画角。 */
  readonly fov: number;
  /** 画面の上に空ける高さ。 */
  readonly top: number;
  /**
   * 画面の下に空ける高さ。縦の画面では、卓の下の一覧の高さを含む。手前の手牌を画面の下に寄せる形では、牌の下に
   * ツモ牌のラベルの入る高さが残るまで広げる。
   */
  readonly bottom: number;
  /**
   * 卓と手前の手牌の間。
   *
   * @param width 卓の幅
   */
  gap(width: number): number;
  /** 手前の手牌の列に使える幅。 */
  handWidth(width: number): number;
  /**
   * 手前の手牌と副露の列の左の端を、画面の左の端からこれより内に置く。列は画面の左右の真ん中に置き、左の端がこれより
   * 外に出るときだけ、その分を右へずらす。
   */
  readonly handInset: number;
  /**
   * 手前の牌の幅の下限（px。縮尺は掛けない）。卓が小さく映っても、牌をこの幅までは広げる。0 の形では、手前の牌を
   * 河の牌との比より大きくしない。
   */
  readonly handMinimum: number;
  /** 卓の左右それぞれに空ける幅。 */
  readonly side: number;
  /** 余った高さのうち、卓の上に空ける割合。残りは手前の手牌の下に残る。卓と手牌の間には配らない。 */
  readonly spare: number;
  /** 操作バーの置き方。 */
  readonly bar: {
    /** 操作バーを何の下に置くか。 */
    readonly below: "table" | "hand";
    /** その物と操作バーの間。 */
    readonly gap: number;
    /**
     * 操作バーの高さを、卓と手牌を収める高さから引くか。手牌の下に操作バーを重ねずに置く形で true にする。その形では、
     * 手牌の牌と操作バーの間を、ツモ牌のラベルの入る高さが残るまで広げる。
     */
    readonly reserved: boolean;
  };
  /** ドラ表示を画面の上の端から離す長さ。 */
  readonly hudTop: number;
  /** ドラ表示を卓の上の端よりどれだけ上に置くか。画面の上の端から hudTop に固定する形は null。 */
  readonly hudAboveTable: number | null;
  /** 卓の枠を描くか。 */
  readonly framed: boolean;
  /** 卓面の布の拡大率（x・y）。null なら、牌の列の幅に合わせた卓の広げ方に従う。 */
  readonly felt: readonly [number, number] | null;
  /** 布の模様を繰り返す回数（x・y）。 */
  readonly weave: readonly [number, number];
  /**
   * 画面の下の辺の端から端まで卓面が届くように、正方形の卓を広げるか。卓の手前の枠は画面の下に隠れ、画面に映る
   * 卓面の奥行きは、卓面の幅を超えない。
   */
  readonly fill: boolean;
}

/**
 * 横長の 2 つの形に共通の収め方。卓のすぐ下に手前の手牌を置き、その組を画面の下に寄せる。余った高さは卓の上に空ける。
 * 対面の名札は手牌の横に置く。
 */
const DESKTOP = {
  elevation: 48,
  fov: 50,
  top: 12,
  bottom: 12,
  gap: () => 9,
  handWidth: (width: number) => width - width * 0.1,
  handInset: 0,
  handMinimum: 0,
  spare: 1,
  hudTop: 12,
  hudAboveTable: null,
  framed: true,
  felt: null,
  weave: [3, 3],
  fill: true,
} as const satisfies Partial<Framing>;

export const FRAMINGS: Readonly<Record<ScreenForm, Framing>> = {
  sidebar: {
    ...DESKTOP,
    side: 0,
    bar: { below: "hand", gap: 0, reserved: false },
  },
  modern: {
    ...DESKTOP,
    // 上家の牌を候補欄に入れず、右も同じだけ空けて卓を真ん中に置く。手前の手牌と副露の列は、候補欄に入るときだけ
    // 右へずらし、画面の右の端の手前までに収める。
    side: MODERN_SIDE,
    handWidth: (width) => width - MODERN_SIDE - width * 0.05,
    handInset: MODERN_SIDE,
    bar: { below: "hand", gap: 7.5, reserved: true },
  },
  portrait: {
    elevation: 68,
    fov: 55,
    top: 98,
    bottom: 300,
    gap: (width) => 21 + Math.max(8, Math.min(14, width * 0.025)),
    handWidth: (width) => width - 24,
    handInset: 0,
    handMinimum: 40,
    side: 0,
    spare: 0.5,
    bar: { below: "table", gap: 4, reserved: false },
    hudTop: 16,
    hudAboveTable: 88,
    framed: false,
    felt: [4, 6],
    weave: [12, 18],
    fill: false,
  },
};
