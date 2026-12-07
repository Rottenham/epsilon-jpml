import * as THREE from "three";
import { DRAW_LABEL_EDGE, DRAW_LABEL_GAP } from "../../screen/drawLabel.ts";
import {
  LAYOUT_OF,
  SCENARIO_PANEL,
  type ScreenForm,
} from "../../screen/screenForm.ts";
import type { Composition } from "./composition.ts";
import { fitCandidates, NAME_TAGS, type NameTagRules } from "./nameTags.ts";
import {
  local,
  projectPoint,
  screenBounds,
  tableDimensions,
  type ScreenRect,
} from "./projection.ts";
import type { TableScene } from "./scene.ts";
import { DRAW_LIFT, TILE_BASE_Z, TILE_DEPTH } from "./tableMetrics.ts";
import { tileData, type DrawAnnotation } from "./tiles.ts";
import {
  concealedTileX,
  layoutPlayerRow,
  PLAYER_ROW_CENTER,
  RIVER_ROW_TILES,
} from "./tileLayout.ts";
import type { SeatSlot, TableHost } from "./types.ts";

const closedHandDrawX = concealedTileX(13, true, layoutPlayerRow([]).handLeft);
/** 名札が避ける他家の手牌の列を、いくつの矩形に区切るか。 */
const HAND_PIECES = 12;
/** 名札が避ける、ツモ牌のラベルの大きさ（px）。 */
const DRAW_LABEL = { w: 42, h: 22 };
/** 名札の置き場所の候補ごとに試す、上下のずらし。部品と間隔の縮尺を掛けて使う。 */
const NUDGES = [0, -8, 8, -16, 16, -24, 24];
/** 名札を置く順。見ている席の名札を先に置き、ほかの席の名札はその残りから選ぶ。 */
const PLACEMENT_ORDER = ["south", "north", "west", "east"] as const;

/** 2 つの矩形が、間を gap より狭くして並んでいるか。 */
const intersects = (a: ScreenRect, b: ScreenRect, gap: number) =>
  a.x < b.x + b.w + gap &&
  a.x + a.w > b.x - gap &&
  a.y < b.y + b.h + gap &&
  a.y + a.h > b.y - gap;
const overlap = (a: ScreenRect, b: ScreenRect) =>
  Math.max(0, Math.min(a.x + a.w, b.x + b.w) - Math.max(a.x, b.x)) *
  Math.max(0, Math.min(a.y + a.h, b.y + b.h) - Math.max(a.y, b.y));

export interface Labels {
  /** ツモ牌のラベルを牌の位置に合わせる。ツモ牌が届く動きの間は毎フレーム呼ぶ。 */
  animate(): void;
  /**
   * ツモ牌のラベルと名札を置き、候補欄の上端を決める。名札は、画面の形か名前が変わったときだけ置き直す。
   *
   * @param width 卓の幅（px）
   * @param height 卓の高さ（px）
   * @param uiScale 部品と間隔の縮尺
   * @param handTop 手前の手牌の上端（px）
   */
  update(
    width: number,
    height: number,
    form: ScreenForm,
    uiScale: number,
    handTop: number,
    draws: readonly DrawAnnotation[],
  ): void;
}

export function createLabels(
  host: TableHost,
  tableScene: TableScene,
  composition: Composition,
): Labels {
  const { camera, handCamera } = tableScene;
  const { cameraEnvelope, handEnvelope, rowWidth, riverRows } = composition;
  const { board, device, dora: doraElement, playerLabels } = host;
  const vector = new THREE.Vector3();
  let width = 0,
    height = 0,
    annotations: readonly DrawAnnotation[] = [],
    form: ScreenForm = "sidebar",
    placed = "";
  /** DOM の要素が卓の左上から見てどこにあるか。 */
  const domBox = (el: Element): ScreenRect => {
    const b = el.getBoundingClientRect(),
      hostRect = board.getBoundingClientRect();
    return {
      x: b.x - hostRect.x,
      y: b.y - hostRect.y,
      w: b.width,
      h: b.height,
    };
  };
  /** ツモ牌のラベルを置く点（x は左右の真ん中、y は上端）。ラベルはツモ牌の手前に置き、同じ列の副露から離す。 */
  function drawLabelPosition(
    rect: ScreenRect,
    seat: SeatSlot,
    labelWidth: number,
    labelHeight: number,
  ) {
    let x = rect.x + rect.w / 2,
      y = rect.y + rect.h + DRAW_LABEL_GAP;
    if (seat === "north") {
      x = rect.x - labelWidth / 2 - DRAW_LABEL_GAP;
      y = rect.y + (rect.h - labelHeight) / 2;
    } else if (seat === "east") {
      y = rect.y - labelHeight - DRAW_LABEL_GAP;
    }
    const edgeX = labelWidth / 2 + DRAW_LABEL_EDGE;
    return {
      x: Math.max(edgeX, Math.min(width - edgeX, x)),
      y: Math.max(
        DRAW_LABEL_EDGE,
        Math.min(height - labelHeight - DRAW_LABEL_EDGE, y),
      ),
    };
  }
  function layoutAnnotations() {
    for (const a of annotations) {
      const { seat, foreground } = tileData(a.group);
      const rect = screenBounds(
        [a.group],
        foreground ? handCamera : camera,
        width,
        height,
      );
      const p = drawLabelPosition(
        rect,
        seat,
        a.element.offsetWidth,
        a.element.offsetHeight,
      );
      a.element.style.left = p.x + "px";
      a.element.style.top = p.y + "px";
    }
  }
  /** 席から見た箱（幅 w・奥行き h・高さ d、中心が x・y、底が z）が画面に映る範囲。 */
  function projectedBox(
    w: number,
    h: number,
    d: number,
    seat: SeatSlot,
    x: number,
    y: number,
    z: number,
  ): ScreenRect {
    let left = Infinity,
      top = Infinity,
      right = -Infinity,
      bottom = -Infinity;
    for (const dx of [-w / 2, w / 2])
      for (const dy of [-h / 2, h / 2])
        for (const dz of [0, d]) {
          const q = local(seat, x + dx, y + dy);
          const p = projectPoint(
            vector.set(q.x, q.y, z + dz),
            camera,
            width,
            height,
          );
          left = Math.min(left, p.x);
          right = Math.max(right, p.x);
          top = Math.min(top, p.y);
          bottom = Math.max(bottom, p.y);
        }
    return { x: left, y: top, w: right - left, h: bottom - top };
  }
  /**
   * 名札が避ける牌の場所。今の牌の枚数によらず、河とツモ枠が最も広がったときの範囲で取る。
   *
   * @param ownRow 手前の手牌の囲み
   */
  function tileAreas(ownRow: ScreenRect): ScreenRect[] {
    const dimensions = tableDimensions(LAYOUT_OF[form], rowWidth, riverRows),
      areas: ScreenRect[] = [ownRow];
    // 他家の手牌の列は斜めに映り、列全体を囲む矩形は牌の無い卓面まで覆うので、列を短く区切った矩形で避ける。
    // 区切りごとに、表を上に寝かせた牌（広く低い）と、伏せて立てた牌（細く高い）の 2 つの箱を取る。どちらにも、
    // ツモ牌を持ち上げる高さを足す。
    const s = dimensions.opponentScale,
      box = dimensions.opponentRowWidth * s,
      piece = box / HAND_PIECES,
      shapes = [
        [(4 / 3) * s, TILE_DEPTH * s],
        [TILE_DEPTH * s, (4 / 3) * s],
      ] as const;
    for (const seat of ["north", "west", "east"] as const)
      for (let i = 0; i < HAND_PIECES; i++)
        for (const [across, tall] of shapes)
          areas.push(
            projectedBox(
              piece,
              across,
              tall + DRAW_LIFT,
              seat,
              PLAYER_ROW_CENTER * s - box / 2 + (i + 0.5) * piece,
              -dimensions.opponentRadius,
              TILE_BASE_Z,
            ),
          );
    for (const seat of ["south", "east", "north", "west"] as const) {
      for (let i = 0; i < riverRows * RIVER_ROW_TILES; i++)
        areas.push(
          projectedBox(
            dimensions.riverWidth,
            (dimensions.riverWidth * 4) / 3,
            TILE_DEPTH,
            seat,
            dimensions.riverStart + (i % RIVER_ROW_TILES) * dimensions.pitchX,
            -dimensions.riverRadius -
              Math.floor(i / RIVER_ROW_TILES) * dimensions.pitchY,
            TILE_BASE_Z,
          ),
        );
      if (seat !== "south")
        for (const lift of [0, DRAW_LIFT]) {
          const b = projectedBox(
            dimensions.opponentScale,
            TILE_DEPTH * dimensions.opponentScale,
            (4 / 3) * dimensions.opponentScale,
            seat,
            closedHandDrawX * dimensions.opponentScale,
            -dimensions.opponentRadius,
            TILE_BASE_Z + lift,
          );
          const p = drawLabelPosition(b, seat, DRAW_LABEL.w, DRAW_LABEL.h);
          areas.push({
            x: p.x - DRAW_LABEL.w / 2,
            y: p.y,
            w: DRAW_LABEL.w,
            h: DRAW_LABEL.h,
          });
        }
    }
    // 手前の手牌の上に出るツモ牌のラベルの高さ。
    areas.push({ x: ownRow.x, y: ownRow.y - 29, w: ownRow.w, h: 29 });
    return areas;
  }
  function layoutPlayerLabels(rules: NameTagRules, uiScale: number) {
    const bounds = (objects: readonly THREE.Object3D[], cam = camera) =>
      screenBounds(objects, cam, width, height);
    const rows: Record<SeatSlot, ScreenRect> = {
      south: bounds([handEnvelope], handCamera),
      north: bounds([cameraEnvelope.north]),
      west: bounds([cameraEnvelope.west]),
      east: bounds([cameraEnvelope.east]),
    };
    const blocked = tileAreas(rows.south);
    const dora = domBox(doraElement),
      bar = host.playback(),
      playback = bar ? domBox(bar) : { x: 0, y: height, w: 0, h: 0 };
    blocked.push(dora);
    if (rules.reservesPanel) {
      // もしもの欄は、ドラ表示と同じ高さの所に、卓の右の端から同じだけ離して開く。ドラ表示の小さい枠では、
      // 欄のほうが大きい。
      const w = Math.max(dora.w, SCENARIO_PANEL.minWidth),
        h = Math.max(
          dora.h,
          SCENARIO_PANEL.height *
            Math.max(SCENARIO_PANEL.minimumScale, uiScale),
        );
      blocked.push({ x: width - dora.x - w, y: dora.y, w, h });
    }
    for (const element of host.controls) blocked.push(domBox(element));
    // 三人打ちの空いた席の名札は置かない。
    for (const seat of PLACEMENT_ORDER) {
      const el = playerLabels[seat];
      if (el.hidden) continue;
      const row = rows[seat],
        box = rules.size(seat, uiScale);
      el.style.width = "";
      el.style.height = box.height + "px";
      const tag = {
        w: box.width ?? el.offsetWidth,
        h: box.height,
        riichi: box.riichi,
      };
      /** 名札と、その上の「リーチ」の文字が出る所を合わせた矩形。 */
      const withRiichi = (p: ScreenRect): ScreenRect => ({
        x: p.x,
        y: p.y - box.riichi,
        w: p.w,
        h: p.h + box.riichi,
      });
      if (box.width !== null) el.style.width = tag.w + "px";
      const candidates = rules.spots[seat]({
        width,
        height,
        row,
        tag,
        dora,
        playback,
        scale: uiScale,
      })
        .flatMap(([x, y]) => NUDGES.map((dy) => [x, y + dy * uiScale] as const))
        .map(
          ([x, y]): ScreenRect => ({
            x: Math.max(box.edge, Math.min(width - tag.w - box.edge, x)),
            y: Math.max(
              4 * uiScale + box.riichi,
              Math.min(height - tag.h - 4 * uiScale, y),
            ),
            w: tag.w,
            h: tag.h,
          }),
        );
      const avoid =
        rules.overlapsOwnRow && seat === "south"
          ? blocked.filter((r) => r !== rows.south)
          : blocked;
      // どこも空いていなければ、ほかの物と重なる面積がいちばん小さい所に置く。
      const covered = (p: ScreenRect) =>
        avoid.reduce((sum, r) => sum + overlap(withRiichi(p), r), 0);
      const chosen =
        candidates.find(
          (p) => !avoid.some((r) => intersects(withRiichi(p), r, 2 * uiScale)),
        ) ??
        candidates.reduce((best, p) => (covered(p) < covered(best) ? p : best));
      const anchorRight =
        rules.anchored && chosen.x + chosen.w / 2 < row.x + row.w / 2;
      el.style.left = anchorRight ? "auto" : chosen.x + "px";
      el.style.right = anchorRight
        ? width - chosen.x - chosen.w + "px"
        : "auto";
      el.style.top = chosen.y + "px";
      blocked.push(withRiichi(chosen));
    }
  }
  /**
   * 卓の左に重ねる候補欄の上端を決める。上位に入らなかった実際の選択まで並べた欄が収まらなければ、欄に data-tight を
   * 付けて 3 番目の候補を外す。卓の投影は動かさない。
   */
  function placeCandidates(rules: NameTagRules, uiScale: number) {
    if (rules.candidatesTop === null) return;
    const column = host.candidates(),
      tag = domBox(playerLabels.west);
    const { top, tight } = fitCandidates(
      rules.candidatesTop,
      { height, tagBottom: tag.y + tag.h, scale: uiScale },
      (squeezed) => {
        if (!column) return 0;
        column.toggleAttribute("data-tight", squeezed);
        return column.offsetHeight;
      },
      column?.querySelector(".is-yielding") != null,
    );
    column?.toggleAttribute("data-tight", tight);
    device.style.setProperty("--em-action-candidates-top", top + "px");
  }
  return {
    animate: layoutAnnotations,
    update(w, h, nextForm, uiScale, handTop, draws) {
      width = w;
      height = h;
      form = nextForm;
      annotations = draws;
      layoutAnnotations();
      const rules = NAME_TAGS[form];
      // 名札は、画面の形か名前が変わったときだけ置き直す。局面ごとに動かさない。
      const key = [
        w,
        h,
        form,
        uiScale,
        handTop,
        ...Object.values(playerLabels).map(
          (el) =>
            `${el.hidden}:${el.querySelector(".em-player-name")?.textContent ?? ""}`,
        ),
      ].join("|");
      if (key !== placed) {
        placed = key;
        layoutPlayerLabels(rules, uiScale);
      }
      placeCandidates(rules, uiScale);
    },
  };
}
