import test from "node:test";
import assert from "node:assert/strict";
import * as THREE from "three";
import { FRAMINGS } from "../../src/features/replay/table/renderer/framing.ts";
import {
  playerRowSpan,
  RIVER_ROW_TILES,
} from "../../src/features/replay/table/renderer/tileLayout.ts";
import {
  projectPoint,
  screenBounds,
} from "../../src/features/replay/table/renderer/projection.ts";
import {
  DRAW_LABEL_EDGE,
  DRAW_LABEL_GAP,
  drawLabelHeight,
} from "../../src/features/replay/screen/drawLabel.ts";
import {
  CANDIDATE_COLUMN_RIGHT,
  DESKTOP_REFERENCE_WIDTH,
  MODERN_SIDE,
  isSmall,
  uiScale,
} from "../../src/features/replay/screen/screenForm.ts";
import {
  FELT_CORNER,
  FELT_SIZE,
} from "../../src/features/replay/table/renderer/tableMetrics.ts";
import { positionDrawArrival } from "../../src/features/replay/table/renderer/tiles.ts";
import { meld } from "./fixtures.mjs";
import {
  DESKTOP_BAR,
  EPSILON,
  SCREEN_SIZES,
  VARIANTS,
  buildFrame,
  formOf,
  makeMeld,
  makeTileProjectionFixture,
} from "./table-fixtures.mjs";

function screenRectanglesOverlap(a, b) {
  return (
    a.x < b.x + b.w - EPSILON &&
    a.x + a.w > b.x + EPSILON &&
    a.y < b.y + b.h - EPSILON &&
    a.y + a.h > b.y + EPSILON
  );
}

test("fixed cameras and felt contain complete rows including hidden hands and added kans", () => {
  const fixture = makeTileProjectionFixture();
  try {
    for (const [width, height, mode, sidebar] of SCREEN_SIZES) {
      fixture.fit(width, height, mode, sidebar);
      const { feltSurface } = fixture.table;
      const felt = {
        minX: (-FELT_SIZE / 2) * feltSurface.scale.x,
        maxX: (FELT_SIZE / 2) * feltSurface.scale.x,
        minY: (-FELT_SIZE / 2) * feltSurface.scale.y,
        maxY: (FELT_SIZE / 2) * feltSurface.scale.y,
      };
      for (const melds of [
        [],
        ...VARIANTS.map((m) =>
          Array.from({ length: 4 }, () => makeMeld(m.type, m.calledIndex)),
        ),
      ])
        for (const reveal of [true, false]) {
          buildFrame(
            fixture,
            mode,
            Array.from({ length: 4 }, () => melds),
            0,
            0,
            reveal,
            false,
          );
          for (const group of fixture.table.pieces.children.filter(
            (g) => g.isGroup && g.userData.kind !== "river",
          )) {
            group.updateWorldMatrix(true, true);
            const box = new THREE.Box3().setFromObject(group);
            assert.ok(
              box.min.x >= felt.minX &&
                box.max.x <= felt.maxX &&
                box.min.y >= felt.minY &&
                box.max.y <= felt.maxY,
              `${width}x${height}: a player row extends beyond the felt`,
            );
            const rect = screenBounds(
              [group],
              fixture.table.camera,
              width,
              height,
            );
            assert.ok(
              rect.x >= -EPSILON &&
                rect.x + rect.w <= width + EPSILON &&
                rect.y >= -EPSILON &&
                rect.y + rect.h <= height + EPSILON,
              `${width}x${height}: a standing tile or added kan leaves the table camera`,
            );
          }
        }
    }
  } finally {
    fixture.dispose();
  }
});

test("foreground hands and melds avoid rivers, other players and controls throughout draw animation", () => {
  const fixture = makeTileProjectionFixture();
  const meldsBySeat = [
    [],
    [makeMeld("CHI", 0), makeMeld("KAKAN", 1), makeMeld("PON", 2)],
    [makeMeld("PON", 1)],
    Array.from({ length: 4 }, () => makeMeld("DAIMINKAN", 3)),
  ];
  try {
    for (const [width, height, mode, sidebar] of SCREEN_SIZES) {
      const controls = fixture.fit(width, height, mode, sidebar);
      for (let viewSeat = 0; viewSeat < 4; viewSeat++)
        for (let drawnSeat = 0; drawnSeat < 4; drawnSeat++)
          for (const reveal of [true, false]) {
            const { arrival } = buildFrame(
              fixture,
              mode,
              meldsBySeat,
              viewSeat,
              drawnSeat,
              reveal,
            );
            const tableTiles = fixture.table.pieces.children.filter(
              (g) => g.isGroup,
            );
            for (const remaining of [0, 1]) {
              positionDrawArrival(arrival, remaining);
              const tableBoxes = tableTiles.map((g) =>
                screenBounds([g], fixture.table.camera, width, height),
              );
              for (const box of tableBoxes)
                assert.equal(
                  screenRectanglesOverlap(box, controls),
                  false,
                  `${width}x${height}: controls cover a table tile`,
                );
              const frontBoxes = fixture.table.handGroup.children
                .filter((g) => g.isGroup)
                .map((g) =>
                  screenBounds([g], fixture.table.handCamera, width, height),
                );
              for (const box of frontBoxes) {
                assert.ok(
                  box.x >= -EPSILON &&
                    box.x + box.w <= width + EPSILON &&
                    box.y >= -EPSILON &&
                    box.y + box.h <= height + EPSILON,
                  `${width}x${height}: a foreground hand or meld leaves the viewport`,
                );
                assert.equal(
                  screenRectanglesOverlap(box, controls),
                  false,
                  `${width}x${height}: controls cover a foreground tile`,
                );
                for (const other of tableBoxes)
                  assert.equal(
                    screenRectanglesOverlap(box, other),
                    false,
                    `${width}x${height}, seat ${viewSeat}: a foreground tile covers a table tile`,
                  );
              }
              const gap =
                Math.min(...frontBoxes.map((b) => b.y)) -
                Math.max(...tableBoxes.map((b) => b.y + b.h));
              assert.ok(
                gap >= 6,
                `${width}x${height}: only ${gap.toFixed(2)}px separate the table and foreground row`,
              );
            }
          }
    }
  } finally {
    fixture.dispose();
  }
});

test("changing meld counts, viewpoint and reveal settings keeps both camera projections fixed", () => {
  const fixture = makeTileProjectionFixture();
  try {
    for (const [width, height, mode, sidebar] of SCREEN_SIZES) {
      fixture.fit(width, height, mode, sidebar);
      const cameras = () =>
        [fixture.table.camera, fixture.table.handCamera].flatMap((camera) => [
          ...camera.matrixWorld.elements,
          ...camera.projectionMatrix.elements,
        ]);
      const original = cameras();
      for (const melds of [
        [],
        [makeMeld("PON", 0)],
        Array.from({ length: 4 }, () => makeMeld("DAIMINKAN", 3)),
      ])
        for (let viewSeat = 0; viewSeat < 4; viewSeat++)
          for (const reveal of [true, false]) {
            buildFrame(
              fixture,
              mode,
              Array.from({ length: 4 }, () => melds),
              viewSeat,
              viewSeat,
              reveal,
              false,
            );
            fixture.fit(width, height, mode, sidebar);
            assert.deepEqual(
              cameras(),
              original,
              "a replay update moved a camera",
            );
          }
    }
  } finally {
    fixture.dispose();
  }
});

test("a desktop frame of any size shows the same picture, scaled with the frame", () => {
  // 4 つポンした列で比べる。ツモ牌のラベルは基準の幅より広い枠でも大きくならず、牌の下にはその高さを残す。
  // 長い列では牌が小さく、基準より狭い枠でその高さを足すので、基準の幅からの枠で比べる。槓を 3 つ以上した列は、
  // Modern で候補欄の間に収めると基準の幅でも牌が小さく、その高さを足すので比べない。
  const fixture = makeTileProjectionFixture(
    playerRowSpan(Array.from({ length: 4 }, () => makeMeld("PON", 0))),
  );
  try {
    for (const form of ["modern", "sidebar"]) {
      const pictures = [1920, DESKTOP_REFERENCE_WIDTH, 1600, 2560].map(
        (width) => {
          const height = (width * 9) / 16,
            scale = width / DESKTOP_REFERENCE_WIDTH;
          const anchors = fixture.composition.fit(
            width,
            height,
            form,
            DESKTOP_BAR.height * scale,
            scale,
          );
          const { camera, handCamera, feltSurface } = fixture.table;
          // カメラの位置と投影、卓面の広げ方は枠の大きさによらず、各部の位置は枠の高さに比例する。
          return [
            ...camera.position.toArray(),
            ...camera.projectionMatrix.elements,
            ...handCamera.position.toArray(),
            ...handCamera.projectionMatrix.elements,
            ...feltSurface.scale.toArray(),
            anchors.handTop / height,
            anchors.playbackTop / height,
            anchors.hudTop / height,
          ];
        },
      );
      for (const picture of pictures.slice(1))
        picture.forEach((value, index) =>
          assert.ok(
            Math.abs(value - pictures[0][index]) < 1e-9,
            `${form}: number ${index} of the picture changes with the frame size`,
          ),
        );
    }
  } finally {
    fixture.dispose();
  }
});

test("the label of the drawn tile fits below the foreground hand, above the Modern bar and inside the table", () => {
  for (const melds of [
    [],
    [makeMeld("PON", 0), makeMeld("CHI", 0)],
    Array.from({ length: 4 }, () => makeMeld("DAIMINKAN", 3)),
  ]) {
    const fixture = makeTileProjectionFixture(playerRowSpan(melds));
    try {
      for (const [width, height, mode, sidebar] of [
        ...SCREEN_SIZES.filter(([, , mode]) => mode === "desktop"),
        [1280, 720, "desktop", false],
        [1280, 720, "desktop", true],
      ]) {
        const controls = fixture.fit(width, height, mode, sidebar),
          form = formOf(mode, sidebar);
        buildFrame(
          fixture,
          mode,
          Array.from({ length: 4 }, () => melds),
          0,
          0,
          true,
          false,
        );
        // 手前の手牌の牌はどれも同じ高さに立つ。ラベルは、牌の下の端から決まった間を空けて置く。
        const tiles = fixture.table.handGroup.children
            .filter((g) => g.isGroup && g.userData.kind === "hand")
            .map((g) =>
              screenBounds([g], fixture.table.handCamera, width, height),
            ),
          labelBottom =
            Math.max(...tiles.map((box) => box.y + box.h)) +
            DRAW_LABEL_GAP +
            drawLabelHeight(uiScale({ width, height }, form), form);
        assert.ok(
          labelBottom <=
            (sidebar ? height - DRAW_LABEL_EDGE : controls.y) + EPSILON,
          `${width}x${height}, ${form}, ${melds.length} melds: the label of the drawn tile ends ${labelBottom.toFixed(2)}px down`,
        );
        // 副露の無い手牌では牌が大きく、ラベルは手牌の箱の中に収まる。PC の枠では、操作バーとの間は縮尺どおりのまま。
        if (sidebar || melds.length > 0 || isSmall({ width, height }, form))
          continue;
        const row = screenBounds(
          [fixture.composition.handEnvelope],
          fixture.table.handCamera,
          width,
          height,
        );
        assert.ok(
          Math.abs(
            controls.y -
              (row.y + row.h) -
              FRAMINGS.modern.bar.gap * uiScale({ width, height }, form),
          ) < 1e-6,
          `${width}x${height}: the bar leaves its scaled distance to a closed hand`,
        );
      }
    } finally {
      fixture.dispose();
    }
  }
});

test("a repeated fit with the same viewport, layout, controls and table style reuses the cameras", () => {
  const fixture = makeTileProjectionFixture();
  try {
    const scale = 1366 / DESKTOP_REFERENCE_WIDTH;
    const first = fixture.composition.fit(1366, 768, "modern", 59, scale);
    const projection = fixture.table.camera.projectionMatrix.elements.slice();
    fixture.table.camera.projectionMatrix.elements[8] = 99;
    assert.equal(
      fixture.composition.fit(1366, 768, "modern", 59, scale),
      first,
    );
    assert.equal(fixture.table.camera.projectionMatrix.elements[8], 99);
    const refitted = fixture.composition.fit(1366, 768, "modern", 60, scale);
    assert.notEqual(refitted, first);
    assert.notEqual(fixture.table.camera.projectionMatrix.elements[8], 99);
    assert.notEqual(
      fixture.composition.fit(1366, 768, "sidebar", 60, scale),
      refitted,
      "switching the table style refits the cameras",
    );
    assert.notEqual(
      fixture.composition.fit(1366, 768, "sidebar", 60, 1),
      fixture.composition.fit(1366, 768, "sidebar", 60, scale),
      "a new scale refits the cameras",
    );
    fixture.composition.fit(1366, 768, "modern", 59, scale);
    assert.deepEqual(
      fixture.table.camera.projectionMatrix.elements,
      projection,
    );
  } finally {
    fixture.dispose();
  }
});

test("a record-wide measured row contains every draw and later call without moving the cameras", () => {
  const records = [
    [],
    [makeMeld("PON", 1)],
    [makeMeld("CHI", 0), makeMeld("KAKAN", 2)],
    [makeMeld("CHI", 0), makeMeld("PON", 2), makeMeld("ANKAN")],
    Array.from({ length: 4 }, () => makeMeld("DAIMINKAN", 3)),
  ];
  for (const finalMelds of records) {
    const stages = Array.from({ length: finalMelds.length + 1 }, (_, count) =>
      finalMelds.slice(0, count),
    );
    const rowWidth = Math.max(...stages.map(playerRowSpan));
    const fixture = makeTileProjectionFixture(rowWidth);
    try {
      for (const [width, height, mode, sidebar] of SCREEN_SIZES) {
        const controls = fixture.fit(width, height, mode, sidebar);
        const cameras = () =>
          [fixture.table.camera, fixture.table.handCamera].flatMap((camera) => [
            ...camera.matrixWorld.elements,
            ...camera.projectionMatrix.elements,
          ]);
        const original = cameras();
        const handEnvelope = screenBounds(
          [fixture.composition.handEnvelope],
          fixture.table.handCamera,
          width,
          height,
        );
        const fitsInside = (box, container) =>
          box.x >= container.x - EPSILON &&
          box.x + box.w <= container.x + container.w + EPSILON &&
          box.y >= container.y - EPSILON &&
          box.y + box.h <= container.y + container.h + EPSILON;
        const screen = { x: 0, y: 0, w: width, h: height };
        for (const melds of stages)
          for (const reveal of [true, false]) {
            const { arrival } = buildFrame(
              fixture,
              mode,
              Array.from({ length: 4 }, () => melds),
              0,
              0,
              reveal,
            );
            fixture.fit(width, height, mode, sidebar);
            assert.deepEqual(
              cameras(),
              original,
              "a later call changed the camera selected for the whole record",
            );
            for (const remaining of [0, 1]) {
              positionDrawArrival(arrival, remaining);
              const front = fixture.table.handGroup.children
                .filter((group) => group.isGroup)
                .map((group) =>
                  screenBounds(
                    [group],
                    fixture.table.handCamera,
                    width,
                    height,
                  ),
                );
              const table = fixture.table.pieces.children
                .filter((group) => group.isGroup)
                .map((group) =>
                  screenBounds([group], fixture.table.camera, width, height),
                );
              for (const box of [...front, ...table]) {
                assert.ok(
                  fitsInside(box, screen),
                  `${width}x${height}, row ${rowWidth}: a tile leaves the viewport`,
                );
                assert.equal(
                  screenRectanglesOverlap(box, controls),
                  false,
                  `${width}x${height}, row ${rowWidth}: controls cover a tile`,
                );
              }
              for (const box of front) {
                assert.ok(
                  fitsInside(box, handEnvelope),
                  `${width}x${height}, row ${rowWidth}: a foreground tile leaves its reserved hand envelope`,
                );
                for (const other of table)
                  assert.equal(
                    screenRectanglesOverlap(box, other),
                    false,
                    `${width}x${height}, row ${rowWidth}: the foreground covers a table tile`,
                  );
              }
            }
          }
      }
    } finally {
      fixture.dispose();
    }
  }
});

test("the desktop hand stays right below the table with the near river just beyond it, also in tall windows and with a fourth river row", () => {
  const rows = [
    [],
    [makeMeld("PON", 0)],
    [makeMeld("PON", 0), makeMeld("CHI", 0), makeMeld("PON", 1)],
    Array.from({ length: 4 }, () => makeMeld("DAIMINKAN", 3)),
  ];
  for (const riverRows of [3, 4])
    for (const melds of rows) {
      const fixture = makeTileProjectionFixture(
        playerRowSpan(melds),
        riverRows,
      );
      try {
        for (const [width, height, sidebar] of [
          [1920, 1080],
          [1920, 936],
          [1366, 768],
          [1536, 730],
          [1280, 1200],
          [1000, 1100],
          [900, 1400],
        ].flatMap((size) => [
          [...size, false],
          [...size, true],
        ])) {
          fixture.fit(width, height, "desktop", sidebar);
          // 左の席のツモ牌と副露は、その列の手前の端に並ぶ。
          buildFrame(
            fixture,
            "desktop",
            Array.from({ length: 4 }, () => melds),
            0,
            3,
            true,
            false,
            riverRows * RIVER_ROW_TILES,
          );
          const { camera, handCamera, pieces, handGroup } = fixture.table,
            label = `${width}x${height}, ${riverRows} river rows, ${melds.length} melds`;
          const bottom = (groups) =>
            Math.max(
              ...groups.map((group) => {
                const box = screenBounds([group], camera, width, height);
                return box.y + box.h;
              }),
            );
          const tiles = pieces.children.filter((g) => g.isGroup),
            river = tiles.filter(
              (g) => g.userData.kind === "river" && g.userData.seat === "south",
            );
          assert.equal(river.length, riverRows * RIVER_ROW_TILES);
          const handTop = Math.min(
            ...handGroup.children
              .filter((g) => g.isGroup)
              .map((g) => screenBounds([g], handCamera, width, height).y),
          );
          // 余った高さは卓と手牌の間に入らない。背の高い画面でも、手牌は卓のすぐ下にある。
          const below = handTop - bottom(tiles);
          assert.ok(
            below >= 6 && below <= 30,
            `${label}: ${below.toFixed(2)}px separate the table and the hand`,
          );
          // 左右の席の列は手前の河より手前へ出ないので、河の最後の段のすぐ下に手牌が来る。
          const beyond = handTop - bottom(river);
          assert.ok(
            beyond >= 6 && beyond <= 30,
            `${label}: ${beyond.toFixed(2)}px of felt lie between the near river and the hand`,
          );
        }
      } finally {
        fixture.dispose();
      }
    }
});

test("a landscape-oriented table is a square that fills the screen at every size and, in the Modern style, the table tiles and the bar stay clear of the candidate column", () => {
  const fixture = makeTileProjectionFixture();
  try {
    for (const [width, height, mode, sidebar] of [
      ...SCREEN_SIZES.filter(([, , mode]) => mode === "desktop"),
      ...[
        [2560, 1080],
        [1280, 1024],
        [1280, 1200],
        [1000, 1100],
        [900, 1400],
      ].flatMap((size) => [
        [...size, "desktop", false],
        [...size, "desktop", true],
      ]),
    ]) {
      const controls = fixture.fit(width, height, mode, sidebar);
      const { feltSurface, tableFrame, camera } = fixture.table;
      // 卓面は卓の中心に置いた正方形で、枠も同じ倍率で広がる。
      assert.equal(feltSurface.scale.x, feltSurface.scale.y);
      assert.equal(tableFrame.scale.x, feltSurface.scale.x);
      assert.equal(tableFrame.scale.y, feltSurface.scale.x);
      assert.deepEqual(feltSurface.position.toArray().slice(0, 2), [0, 0]);
      const half = (FELT_SIZE / 2) * feltSurface.scale.x,
        inner = half - FELT_CORNER * feltSurface.scale.x;
      // 画面の下の左右の角に映る卓の上の点が、角の丸い卓面の中にある。
      for (const x of [-1, 1]) {
        const ray = new THREE.Vector3(x, -1, 0.5)
          .unproject(camera)
          .sub(camera.position);
        const t = -camera.position.z / ray.z;
        const px = Math.abs(camera.position.x + ray.x * t),
          py = Math.abs(camera.position.y + ray.y * t);
        assert.ok(
          px <= half + EPSILON &&
            py <= half + EPSILON &&
            (px <= inner ||
              py <= inner ||
              Math.hypot(px - inner, py - inner) <= half - inner + EPSILON),
          `${width}x${height}: a bottom corner of the screen shows no felt`,
        );
      }
      // 手前の枠は画面の下に隠れる。画面に映る卓面の奥行きが幅より大きくなる画面では、卓面の手前の辺が
      // ちょうど画面の下の辺に来るまで卓を広げてある。
      assert.ok(
        projectPoint(new THREE.Vector3(0, -half, 0), camera, width, height).y >=
          height - EPSILON,
        `${width}x${height}: the near edge of the felt is on screen`,
      );
      if (sidebar) continue;
      const scale = uiScale({ width, height }, "modern"),
        candidatesRight = CANDIDATE_COLUMN_RIGHT * scale,
        side = MODERN_SIDE * scale;
      // 操作バーは、卓の左右に空ける幅の間で、画面の中にある。
      assert.ok(
        controls.x >= side - EPSILON &&
          controls.x + controls.w <= width - side + EPSILON &&
          controls.y + controls.h <= height + EPSILON,
        `${width}x${height}: the bar leaves the room between the candidate column and its mirror`,
      );
      // 手前の手牌と副露の列は、操作バーの上で終わる。
      const row = screenBounds(
        [fixture.composition.handEnvelope],
        fixture.table.handCamera,
        width,
        height,
      );
      assert.ok(
        row.y + row.h <= controls.y + EPSILON,
        `${width}x${height}: the bar covers the foreground row`,
      );
      // 対局でいちばん長い列が長くても、手前の手牌と副露の列は候補欄に入らず、画面の右の端の手前で終わる。
      assert.ok(
        row.x >= side - EPSILON && row.x + row.w <= width + EPSILON,
        `${width}x${height}: the foreground row enters the AI candidate column`,
      );
      for (const melds of [
        [],
        Array.from({ length: 4 }, () => makeMeld("DAIMINKAN", 3)),
      ]) {
        buildFrame(
          fixture,
          mode,
          Array.from({ length: 4 }, () => melds),
          0,
          0,
          true,
          false,
        );
        for (const group of fixture.table.pieces.children.filter(
          (g) => g.isGroup,
        ))
          assert.ok(
            screenBounds([group], camera, width, height).x >= candidatesRight,
            `${width}x${height}: a table tile enters the AI candidate column`,
          );
      }
    }
  } finally {
    fixture.dispose();
  }
});
