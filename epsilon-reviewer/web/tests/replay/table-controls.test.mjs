import test from "node:test";
import assert from "node:assert/strict";
import {
  BAR_WIDTHS,
  MINIMUM_UI_SCALE,
  SCENARIO_PANEL,
} from "../../src/features/replay/screen/screenForm.ts";
import {
  fitCandidates,
  NAME_TAGS,
} from "../../src/features/replay/table/renderer/nameTags.ts";
import {
  DESKTOP_BAR,
  PORTRAIT_BAR,
  SCENARIO_PANEL_STYLE,
} from "./table-fixtures.mjs";

test("the control sizes include the what-if button on every layout", () => {
  assert.deepEqual(DESKTOP_BAR, {
    widths: { full: 742, compact: 610, minimal: 544 },
    icon: 62,
    height: 62,
  });
  assert.deepEqual(PORTRAIT_BAR, {
    width: 176,
    height: 88,
    right: 10,
    top: 16,
  });
});

test("the Modern candidate column gives the third row to the actual choice only when the actual choice does not fit below the west name tag", () => {
  const { candidatesTop } = NAME_TAGS.modern;
  const site = { height: 375, tagBottom: 160, scale: 0.64 },
    // 候補欄の決まった場所（上家の名札の下）と、欄の下の端の限り。
    preferred = Math.max(375 * 0.35, 160 + 12 * 0.64),
    floor = 375 - 8 * 0.64;
  const fit = (full, squeezed, yielding) =>
    fitCandidates(
      candidatesTop,
      site,
      (tight) => (tight ? squeezed : full),
      yielding,
    );
  // 実際の選択まで並べても収まれば、3 番目の候補を外さない。
  assert.deepEqual(fit(floor - preferred - 1, 150, true), {
    top: preferred,
    tight: false,
  });
  // 収まらなければ、3 番目の候補を外した欄を決まった場所に置く。
  assert.deepEqual(fit(floor - preferred + 1, 150, true), {
    top: preferred,
    tight: true,
  });
  // 外しても収まらなければ、外した欄を下の端に収まる所まで上げる。
  assert.deepEqual(fit(260, 230, true), { top: floor - 230, tight: true });
  // 場所を譲れる候補が無ければ、欄を下の端に収まる所まで上げる。
  assert.deepEqual(fit(260, 0, false), { top: floor - 260, tight: false });
  // 候補欄を卓に重ねない形には、決まりが無い。
  assert.equal(NAME_TAGS.sidebar.candidatesTop, null);
});

test("the bar widths the screen form chooses between are the widths the stylesheet gives each form", () => {
  assert.deepEqual(DESKTOP_BAR.widths, BAR_WIDTHS);
});

test("the room the name tags leave for the what-if panel is the size the stylesheet gives the panel", () => {
  assert.equal(SCENARIO_PANEL_STYLE.minWidth, SCENARIO_PANEL.minWidth);
  assert.equal(SCENARIO_PANEL_STYLE.minimumScale, SCENARIO_PANEL.minimumScale);
  assert.ok(
    Math.abs(SCENARIO_PANEL_STYLE.height - SCENARIO_PANEL.height) < 1e-9,
    `the stylesheet makes the panel ${SCENARIO_PANEL_STYLE.height}px tall`,
  );
});

test("the buttons of the bar stay finger-sized at the smallest scale", () => {
  for (const units of [DESKTOP_BAR.icon, DESKTOP_BAR.height])
    assert.ok(
      units * MINIMUM_UI_SCALE >= 32,
      `${units} units shrink to ${units * MINIMUM_UI_SCALE}px`,
    );
});
