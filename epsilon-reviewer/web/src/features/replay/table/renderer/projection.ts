import * as THREE from "three";
import type { Layout } from "../../screen/screenForm.ts";
import {
  ADDED_KAN_REACH,
  layoutPlayerRow,
  PLAYER_ROW_CENTER,
  PLAYER_ROW_WIDTH,
  playerRowSpan,
  RIVER_ROWS,
} from "./tileLayout.ts";
import type { SeatSlot } from "./types.ts";

const angles: Readonly<Record<SeatSlot, number>> = {
  south: 0,
  east: Math.PI / 2,
  north: Math.PI,
  west: -Math.PI / 2,
};
const worldBox = new THREE.Box3();
const point = new THREE.Vector3();
const eye = new THREE.Vector3();

export interface TableDimensions {
  /** 河の段の数。 */
  readonly riverRows: number;
  readonly riverWidth: number;
  readonly pitchX: number;
  readonly pitchY: number;
  readonly centerWidth: number;
  readonly riverRadius: number;
  readonly riverOuter: number;
  readonly riverStart: number;
  /**
   * 他家の列を入れる箱の幅（列の中の長さ）。箱の卓の上の幅は opponentRowWidth × opponentScale。デスクトップの画面では
   * 副露の無い列を置く幅で、副露で列が箱より長くなった席は、その席の牌だけを縮めて箱に収める（placeOpponentRow）。
   * 縦の画面では、対局でいちばん長い列を置く幅。
   */
  readonly opponentRowWidth: number;
  /**
   * 箱にそのまま入る他家の列の牌の幅。デスクトップの画面では、箱の端が河の外の端より先へ伸びない幅にするので、
   * 左右の席の列が手前の河より手前へ出ない。縦の画面では河の牌と同じ幅。
   */
  readonly opponentScale: number;
  /** 卓の中心から、他家の列の真ん中の線までの距離。 */
  readonly opponentRadius: number;
}
/** 正規化した画面座標（-1..1）での範囲。 */
export interface Bounds {
  readonly minX: number;
  readonly minY: number;
  readonly maxX: number;
  readonly maxY: number;
}
/** 卓の左上から測った、画面上の矩形（CSS の px）。 */
export interface ScreenRect {
  readonly x: number;
  readonly y: number;
  readonly w: number;
  readonly h: number;
}

/** 河の牌と、他家の手牌の牌の幅。 */
const RIVER_WIDTH = 1.4;
/** 卓面のメッシュを作った牌の幅。副露の無い他家の手牌の列が、この幅の牌でちょうど収まる大きさに卓面を作ってある。 */
const SURFACE_TILE_WIDTH = 1.55;
/** 横長の画面で、他家の手牌の列を河から余分に離す距離。河のまわりに卓面をあけて、卓を広く見せる。 */
const DESKTOP_CLEARANCE = 1;
/** 河の外の端と、他家の列の卓の中央の側の端の間に、少なくとも空ける距離。 */
const RIVER_GAP = 0.35;

function opponentRowRadius(rowWidth: number, scale: number): number {
  return (PLAYER_ROW_CENTER + rowWidth / 2 + 2 / 3) * scale + 0.3;
}

/** 卓面のメッシュが、他家の手牌の列をちょうど収める半径。 */
export const SURFACE_REFERENCE_RADIUS = opponentRowRadius(
  layoutPlayerRow([]).width,
  SURFACE_TILE_WIDTH,
);

/**
 * 卓の上の河と他家の列の寸法。
 *
 * @param rowWidth 対局でいちばん長い列を置く幅（playerRowSpan）
 * @param riverRows 河の段の数
 */
export function tableDimensions(
  mode: Layout,
  rowWidth = PLAYER_ROW_WIDTH,
  riverRows = RIVER_ROWS,
): TableDimensions {
  const riverWidth = RIVER_WIDTH,
    pitchX = 1.425,
    pitchY = 1.915;
  const centerWidth = 6 * riverWidth,
    riverRadius = centerWidth / 2 + (riverWidth * 2) / 3 + 0.3;
  // 河の 4 段目より先の奥行き。河の外の端と他家の列を、この分だけ外へ出す。
  const extra = (riverRows - RIVER_ROWS) * pitchY,
    riverOuter =
      riverRadius + (RIVER_ROWS - 1) * pitchY + (riverWidth * 2) / 3 + extra;
  let opponentRowWidth = rowWidth,
    opponentScale = riverWidth,
    opponentRadius: number;
  if (mode === "desktop") {
    opponentRowWidth = playerRowSpan([]);
    opponentScale = Math.min(
      riverWidth,
      riverOuter / (PLAYER_ROW_CENTER + opponentRowWidth / 2),
    );
    // 副露の無い列は河から DESKTOP_CLEARANCE だけ余分に離し、加槓で足した牌も河の外の端から RIVER_GAP は離す。
    opponentRadius =
      riverOuter +
      RIVER_GAP +
      Math.max(
        (2 / 3) * opponentScale + DESKTOP_CLEARANCE,
        ADDED_KAN_REACH * opponentScale,
      );
  } else
    opponentRadius =
      Math.max(
        riverOuter - extra + (2 / 3) * riverWidth + RIVER_GAP,
        opponentRowRadius(rowWidth, riverWidth),
      ) + extra;
  return {
    riverRows,
    riverWidth,
    pitchX,
    pitchY,
    centerWidth,
    riverRadius,
    riverOuter,
    riverStart: centerWidth / 2 - riverWidth / 2 - 5 * pitchX,
    opponentRowWidth,
    opponentScale,
    opponentRadius,
  };
}

/** 席から見た座標（x は右、y は奥）を卓の座標に直す。その席の向き（ラジアン）も一緒に返す。 */
export function local(seat: SeatSlot, x: number, y: number) {
  const a = angles[seat];
  return {
    x: x * Math.cos(a) - y * Math.sin(a),
    y: x * Math.sin(a) + y * Math.cos(a),
    angle: a,
  };
}

export function pointBounds(
  objects: readonly THREE.Object3D[],
  cam: THREE.Camera,
): Bounds {
  let minX = Infinity,
    minY = Infinity,
    maxX = -Infinity,
    maxY = -Infinity;
  for (const o of objects) {
    o.updateWorldMatrix(true, true);
    const b = worldBox.setFromObject(o);
    for (const x of [b.min.x, b.max.x])
      for (const y of [b.min.y, b.max.y])
        for (const z of [b.min.z, b.max.z]) {
          const p = point.set(x, y, z).project(cam);
          minX = Math.min(minX, p.x);
          maxX = Math.max(maxX, p.x);
          minY = Math.min(minY, p.y);
          maxY = Math.max(maxY, p.y);
        }
  }
  return { minX, minY, maxX, maxY };
}

export function screenBounds(
  objects: readonly THREE.Object3D[],
  camera: THREE.Camera,
  width: number,
  height: number,
): ScreenRect {
  const b = pointBounds(objects, camera);
  return {
    x: ((b.minX + 1) * width) / 2,
    y: ((1 - b.maxY) * height) / 2,
    w: ((b.maxX - b.minX) * width) / 2,
    h: ((b.maxY - b.minY) * height) / 2,
  };
}

export function projectPoint(
  p: THREE.Vector3,
  camera: THREE.Camera,
  width: number,
  height: number,
) {
  point.copy(p).project(camera);
  return { x: ((point.x + 1) * width) / 2, y: ((1 - point.y) * height) / 2 };
}

/**
 * オブジェクトが画面に映る輪郭（凸包）と、カメラからその中心までの距離を返す。輪郭は、メッシュごとの
 * バウンディングボックスの 8 隅を、箱の向きのまま画面に写して求める。そのため、傾けて立てた手牌でも、
 * ワールド座標の軸にそろえた箱と違って牌の外の角を含まない。
 * 並んだ牌の輪郭が重なる所では、目に近い牌が隣の牌の側面を隠す。手牌はどれも奥行きが同じなので、距離の近い方を
 * 上に重ねれば、見えている牌を指せる。
 */
export function screenHull(
  object: THREE.Object3D,
  camera: THREE.Camera,
  width: number,
  height: number,
) {
  object.updateWorldMatrix(true, true);
  worldBox.makeEmpty();
  const points: [number, number][] = [];
  object.traverse((child) => {
    if (!(child instanceof THREE.Mesh)) return;
    const geometry = child.geometry as THREE.BufferGeometry;
    if (!geometry.boundingBox) geometry.computeBoundingBox();
    const { min, max } = geometry.boundingBox!;
    for (const x of [min.x, max.x])
      for (const y of [min.y, max.y])
        for (const z of [min.z, max.z]) {
          point.set(x, y, z).applyMatrix4(child.matrixWorld);
          worldBox.expandByPoint(point);
          point.project(camera);
          points.push([
            ((point.x + 1) * width) / 2,
            ((1 - point.y) * height) / 2,
          ]);
        }
  });
  const distance = worldBox
    .getCenter(point)
    .distanceTo(eye.setFromMatrixPosition(camera.matrixWorld));
  return { points: convexHull(points), distance };
}

// 単調鎖法で凸包を求める。返す点は時計回り（画面の y は下向き）に並ぶ。
function convexHull(points: [number, number][]): [number, number][] {
  const sorted = points.slice().sort((a, b) => a[0] - b[0] || a[1] - b[1]);
  const cross = (
    o: [number, number],
    a: [number, number],
    b: [number, number],
  ) => (a[0] - o[0]) * (b[1] - o[1]) - (a[1] - o[1]) * (b[0] - o[0]);
  const chain = (list: [number, number][]) => {
    const hull: [number, number][] = [];
    for (const p of list) {
      while (hull.length >= 2 && cross(hull.at(-2)!, hull.at(-1)!, p) <= 0)
        hull.pop();
      hull.push(p);
    }
    return hull.slice(0, -1);
  };
  return [...chain(sorted), ...chain(sorted.reverse())];
}
