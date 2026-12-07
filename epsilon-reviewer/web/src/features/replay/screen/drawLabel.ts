import { LAYOUT_OF, type ScreenForm } from "./screenForm.ts";

/** ツモ牌のラベルと牌の間（px）。 */
export const DRAW_LABEL_GAP = 5;
/** ツモ牌のラベルと卓の端の間（px）。 */
export const DRAW_LABEL_EDGE = 3;
/** ツモ牌のラベルの字の大きさの上限と下限（px）。 */
const FONT = { largest: 14, smallest: 11 } as const;
/** 横長の形で、字が上限の大きさになる部品の縮尺。これより小さい縮尺では、字を縮尺に合わせて縮める。 */
const LARGEST_FONT_SCALE = 0.9;

/** ツモ牌のラベルの字の大きさ（px）。横長の形では部品の縮尺に合わせ、上限と下限で止める。縦の形では下限の大きさ。 */
export function drawLabelFont(scale: number, form: ScreenForm): number {
  return LAYOUT_OF[form] === "desktop"
    ? Math.max(
        FONT.smallest,
        Math.min(FONT.largest, (FONT.largest * scale) / LARGEST_FONT_SCALE),
      )
    : FONT.smallest;
}

/** ツモ牌のラベルの高さ（px）。行の高さは字より 6px 高く、上下に 1px ずつ余白がある。 */
export function drawLabelHeight(scale: number, form: ScreenForm): number {
  return drawLabelFont(scale, form) + 8;
}
