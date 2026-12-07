import * as THREE from "three";
import {
  DRAW_LABEL_EDGE,
  DRAW_LABEL_GAP,
  drawLabelHeight,
} from "../../screen/drawLabel.ts";
import { LAYOUT_OF, type ScreenForm } from "../../screen/screenForm.ts";
import { FRAMINGS } from "./framing.ts";
import {
  local,
  SURFACE_REFERENCE_RADIUS,
  pointBounds,
  tableDimensions,
  type Bounds,
  type TableDimensions,
} from "./projection.ts";
import type { TableScene } from "./scene.ts";
import {
  DRAW_LIFT,
  FELT_CORNER,
  FELT_SIZE,
  HAND_TILE_REACH,
  TILE_BASE_Z,
  TILE_DEPTH,
} from "./tableMetrics.ts";
import {
  PLAYER_ROW_CENTER,
  PLAYER_ROW_WIDTH,
  RIVER_ROWS,
} from "./tileLayout.ts";
import type { SeatSlot } from "./types.ts";

/** 卓を画面に収めた後の各部の位置。それぞれ .em-device の CSS 変数（px）に書く。 */
export interface Anchors {
  /** --em-hand-top: 手前の手牌の上端。 */
  readonly handTop: number;
  /** --em-playback-top: 操作バーの上端。 */
  readonly playbackTop: number;
  /** --em-review-top: 縦長の画面で、卓の下の一覧の上端。 */
  readonly reviewTop: number;
  /** --em-hud-top: ドラ表示ともしもの欄の上端。 */
  readonly hudTop: number;
}

export interface Composition {
  readonly cameraEnvelope: Readonly<Record<SeatSlot, THREE.Mesh>>;
  readonly handEnvelope: THREE.Mesh;
  readonly rowWidth: number;
  readonly riverRows: number;
  /**
   * 卓と手牌のカメラを画面に収め、各部の位置を返す。画面の大きさ・形・操作バーの高さ・縮尺が前と同じなら、
   * 何もせず前の位置を返す。
   *
   * @param width 卓の幅（px）
   * @param height 卓の高さ（px）
   * @param playbackHeight 操作バーの高さ（px）
   * @param scale 部品と間隔の縮尺
   */
  fit(
    width: number,
    height: number,
    form: ScreenForm,
    playbackHeight: number,
    scale: number,
  ): Anchors;
}

/** 手前の手牌を映すカメラの仰角（度）と、そのカメラが見る点。 */
const HAND_ELEVATION = 40;
const HAND_TARGET = new THREE.Vector3(0.22, 0, 0.72);
/** 手前の牌の幅は、自分の河の牌の幅のこの倍にする。立てた牌を読みやすくする。 */
const HAND_TO_RIVER = 1.37;
/** 卓が使える画面の幅の割合。 */
const TABLE_WIDTH_SHARE = 0.955;
/** 卓のカメラを遠ざける 1 回の距離と、遠ざける回数の上限。 */
const DISTANCE_STEP = 0.25;
const DISTANCE_STEPS = 400;
/** 縦長の画面で、手前の手牌の下の端から卓の下の一覧までの間（px）。 */
const REVIEW_GAP = 44;

const radians = (degrees: number) => (degrees * Math.PI) / 180;

/**
 * 卓の中心から左右に x、手前に y 離れた卓面の高さの点が、角の丸い正方形の卓面の中に入る、いちばん小さい卓の拡大率。
 */
function feltExpansion(x: number, y: number): number {
  const half = FELT_SIZE / 2,
    // 卓の中心から、角の丸みの円の中心までの距離。
    inner = half - FELT_CORNER,
    far = Math.max(x, y),
    near = Math.min(x, y),
    straight = far / half;
  // 近いほうの距離が角の丸みに掛からなければ、遠いほうの距離が辺に届く拡大率でよい。
  if (near <= inner * straight) return straight;
  // 点が角の丸みの円の上に来る拡大率 e。(far - inner·e)² + (near - inner·e)² = (FELT_CORNER·e)² を解く。
  const a = 2 * inner ** 2 - FELT_CORNER ** 2,
    b = inner * (far + near);
  return (b - Math.sqrt(b ** 2 - a * (far ** 2 + near ** 2))) / a;
}

export function createComposition(
  tableScene: TableScene,
  rowWidth = PLAYER_ROW_WIDTH,
  riverRows = RIVER_ROWS,
): Composition {
  const {
    camera,
    handCamera,
    tableFrame,
    feltSurface,
    fabricTex,
    centerGroup,
  } = tableScene;
  const { keep } = tableScene.resources;
  const riverEdge = new THREE.Vector3(),
    tileFoot = new THREE.Vector3(),
    corner = new THREE.Vector3();
  let fitted: {
    width: number;
    height: number;
    form: ScreenForm;
    playbackHeight: number;
    scale: number;
    anchors: Anchors;
  } | null = null;
  // 各席の河・手牌・加槓牌・ツモ牌を収める箱。
  const geometry = keep(new THREE.BoxGeometry(1, 1, 1));
  const envelope = () => new THREE.Mesh(geometry, tableScene.materials.black);
  const cameraEnvelope = {
    south: envelope(),
    east: envelope(),
    north: envelope(),
    west: envelope(),
  };
  const handEnvelope = new THREE.Mesh(
    keep(new THREE.BoxGeometry(rowWidth, 1.78, 1.48)),
    tableScene.materials.black,
  );
  handEnvelope.position.set(PLAYER_ROW_CENTER, -0.2, 0.74 + TILE_BASE_Z);

  /** 自家の河と、他家の手牌の列を収める箱を、牌の並びの大きさに合わせて置く。 */
  function placeEnvelopes(dimensions: TableDimensions) {
    const s = dimensions.opponentScale,
      front = cameraEnvelope.south;
    front.scale.set(
      5 * dimensions.pitchX + dimensions.riverWidth,
      (dimensions.riverRows - 1) * dimensions.pitchY +
        (4 / 3) * dimensions.riverWidth,
      TILE_DEPTH,
    );
    front.position.set(
      dimensions.riverStart + 2.5 * dimensions.pitchX,
      -dimensions.riverRadius -
        ((dimensions.riverRows - 1) / 2) * dimensions.pitchY,
      TILE_BASE_Z + TILE_DEPTH / 2,
    );
    (["north", "west", "east"] as const).forEach((seat) => {
      const m = cameraEnvelope[seat],
        p = local(seat, PLAYER_ROW_CENTER * s, -dimensions.opponentRadius),
        depth = (4 / 3) * s + DRAW_LIFT;
      m.scale.set(dimensions.opponentRowWidth * s, (4 / 3) * s, depth);
      m.rotation.z = p.angle;
      m.position.set(p.x, p.y, TILE_BASE_Z + depth / 2);
    });
  }

  /**
   * 画面に写した範囲 b の上端が画面の上から top（px）に来て、左右の真ん中が画面の真ん中から右へ shift（正規化した
   * 画面座標）の所に来るよう、投影をずらす。
   */
  function positionProjection(
    cam: THREE.PerspectiveCamera,
    b: Bounds,
    height: number,
    top: number,
    shift = 0,
  ) {
    cam.projectionMatrix.elements[8] = (b.minX + b.maxX) / 2 - shift;
    cam.projectionMatrix.elements[9] = b.maxY - (1 - (2 * top) / height);
    cam.projectionMatrixInverse.copy(cam.projectionMatrix).invert();
  }

  function fitComposition(
    width: number,
    height: number,
    form: ScreenForm,
    playbackHeight: number,
    scale: number,
  ): Anchors {
    const framing = FRAMINGS[form];
    tableFrame.visible = framing.framed;
    // 他家の手牌と副露の列が卓の縁にかからないよう、列の位置に合わせて卓面を広げる。
    const dimensions = tableDimensions(LAYOUT_OF[form], rowWidth, riverRows);
    const scaleTable = (expansion: number) => {
      const [feltX, feltY] = framing.felt ?? [expansion, expansion];
      tableFrame.scale.set(expansion, expansion, 1);
      feltSurface.scale.set(feltX, feltY, 1);
    };
    const tableExpansion = dimensions.opponentRadius / SURFACE_REFERENCE_RADIUS;
    scaleTable(tableExpansion);
    fabricTex.repeat.set(...framing.weave);
    const centerScale = dimensions.centerWidth / 5.65;
    centerGroup.scale.set(centerScale, centerScale, 1);
    placeEnvelopes(dimensions);

    const elevation = radians(framing.elevation),
      handElevation = radians(HAND_ELEVATION);
    camera.fov = framing.fov;
    camera.aspect = handCamera.aspect = width / height;
    // 収め方の表の長さは縮尺が 1 のときの px なので、画面の長さは縮尺で割って渡し、表の長さには縮尺を掛ける。
    const between = framing.gap(width / scale) * scale,
      sideReserve = framing.side * scale,
      availableHandWidth = framing.handWidth(width / scale) * scale,
      // 手牌の牌の下に残す高さ。ツモ牌のラベルが入る。
      labelRoom = DRAW_LABEL_GAP + drawLabelHeight(scale, form),
      top = framing.top * scale,
      nearRiverY = -dimensions.riverRadius - 2 * dimensions.pitchY,
      riverFaceZ = TILE_BASE_Z + TILE_DEPTH;
    let distance = 18,
      handDistance = 14,
      barGap = 0,
      // 手前の手牌の下に置く操作バーと、その間。
      belowHand = 0,
      // 画面の下に空ける高さ。
      bottom = 0,
      b!: Bounds,
      hb!: Bounds;
    const setTable = () => {
      camera.position.set(
        0,
        -1 - Math.cos(elevation) * distance,
        Math.sin(elevation) * distance,
      );
      camera.lookAt(0, -1, 0);
      camera.updateMatrixWorld();
      camera.updateProjectionMatrix();
      return pointBounds(Object.values(cameraEnvelope), camera);
    };
    const setHand = () => {
      handCamera.position.set(
        HAND_TARGET.x,
        -Math.cos(handElevation) * handDistance,
        HAND_TARGET.z + Math.sin(handElevation) * handDistance,
      );
      handCamera.lookAt(HAND_TARGET);
      handCamera.updateMatrixWorld();
      handCamera.updateProjectionMatrix();
      return pointBounds([handEnvelope], handCamera);
    };
    const pixelHeight = (bounds: Bounds) =>
      ((bounds.maxY - bounds.minY) * height) / 2;
    // 卓と手牌のカメラを一緒に合わせて収める。手前の牌の大きさは河の牌から決め、画面が大きいだけでは大きくしない。
    for (let i = 0; i < DISTANCE_STEPS; i++) {
      b = setTable();
      const riverLeft = riverEdge
        .set(-dimensions.riverWidth / 2, nearRiverY, riverFaceZ)
        .project(camera).x;
      const riverRight = riverEdge
        .set(dimensions.riverWidth / 2, nearRiverY, riverFaceZ)
        .project(camera).x;
      const riverPixels = ((riverRight - riverLeft) * width) / 2;
      const handPixels = Math.min(
        availableHandWidth,
        rowWidth * Math.max(framing.handMinimum, riverPixels * HAND_TO_RIVER),
      );
      const handWidth = (handPixels * 2) / width;
      hb = setHand();
      for (let adjustment = 0; adjustment < 6; adjustment++) {
        const projectedWidth = hb.maxX - hb.minX;
        if (Math.abs(projectedWidth - handWidth) * width < 0.1) break;
        handDistance *= projectedWidth / handWidth;
        hb = setHand();
      }
      // ラベルは、牌を囲む箱の手前の下の辺から下に置く。手牌の箱の下の端はそれより下にあり、その分にラベルが
      // 収まらない小さい牌では、足りない高さを操作バーとの間か、画面の下に空ける。
      const tileBottom = tileFoot
          .set(PLAYER_ROW_CENTER, -HAND_TILE_REACH, TILE_BASE_Z)
          .project(handCamera).y,
        labelGap = Math.max(
          0,
          labelRoom - ((tileBottom - hb.minY) * height) / 2,
        );
      barGap = framing.bar.reserved
        ? Math.max(framing.bar.gap * scale, labelGap)
        : framing.bar.gap * scale;
      belowHand = framing.bar.reserved ? barGap + playbackHeight : 0;
      bottom = Math.max(
        framing.bottom * scale,
        framing.bar.reserved ? 0 : labelGap + DRAW_LABEL_EDGE,
      );
      const total = pixelHeight(b) + between + pixelHeight(hb) + belowHand;
      if (
        ((b.maxX - b.minX) * width) / 2 <=
          Math.min(width * TABLE_WIDTH_SHARE, width - 2 * sideReserve) &&
        total <= height - top - bottom
      )
        break;
      distance += DISTANCE_STEP;
    }
    const tableHeight = pixelHeight(b),
      handHeight = pixelHeight(hb),
      total = tableHeight + between + handHeight + belowHand;
    const spare = Math.max(0, height - top - bottom - total);
    const tableTop = top + spare * framing.spare;
    positionProjection(camera, b, height, tableTop);
    if (framing.fill) {
      // 画面の下の左右の角が卓面の高さのどこに当たるかを求め、その点が卓面の中に入るまで、正方形の卓を広げる。
      // 卓の手前の辺は、画面の下の辺か、その外に来る。
      let reach = 0,
        depth = 0;
      for (const x of [-1, 1]) {
        const ray = corner
          .set(x, -1, 0.5)
          .unproject(camera)
          .sub(camera.position);
        reach = Math.max(
          reach,
          Math.abs(camera.position.x - (ray.x * camera.position.z) / ray.z),
        );
        depth = Math.max(
          depth,
          (ray.y * camera.position.z) / ray.z - camera.position.y,
        );
      }
      scaleTable(Math.max(tableExpansion, feltExpansion(reach, depth)));
    }
    const handTop = tableTop + tableHeight + between,
      hudTop = framing.hudTop * scale;
    // 列の左の端が handInset より外に出るときは、その分だけ列を右へずらす。
    const handShift = Math.max(
      0,
      framing.handInset * scale -
        (width - ((hb.maxX - hb.minX) * width) / 2) / 2,
    );
    positionProjection(
      handCamera,
      hb,
      height,
      handTop,
      (2 * handShift) / width,
    );
    return {
      handTop,
      playbackTop:
        framing.bar.below === "hand"
          ? handTop + handHeight + barGap
          : tableTop + tableHeight + barGap,
      reviewTop: tableTop + total + REVIEW_GAP,
      hudTop:
        framing.hudAboveTable === null
          ? hudTop
          : Math.max(hudTop, tableTop - framing.hudAboveTable * scale),
    };
  }

  return {
    cameraEnvelope,
    handEnvelope,
    rowWidth,
    riverRows,
    fit(width, height, form, playbackHeight, scale) {
      if (
        fitted?.width !== width ||
        fitted.height !== height ||
        fitted.form !== form ||
        fitted.playbackHeight !== playbackHeight ||
        fitted.scale !== scale
      )
        fitted = {
          width,
          height,
          form,
          playbackHeight,
          scale,
          anchors: fitComposition(width, height, form, playbackHeight, scale),
        };
      return fitted.anchors;
    },
  };
}
