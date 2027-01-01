package com.epsilon.grp;

import com.epsilon.mahjong.rules.Variant;
import java.util.Set;

/**
 * GrpNetwork の形。grp.json に書く。x → [Linear(hidden) → ReLU] × 2 → 終局の結果（GrpOutcomes）の数のロジット。点の頭を
 * 持つなら、出力層はその後ろに席の数の出力を続け、次局の親を 0 とする相対席ごとの (最終の点 − 局末の点) / {@link #SCORE_UNIT}
 * を出す。フィールドが 1 つも無いとき、隠れ層の幅が 1 未満のときは IllegalArgumentException を投げる。
 *
 * @param fields 使うフィールド。変更できない集合にして持つ
 * @param hidden 隠れ層の幅
 * @param phaseHeads true なら出力層を段階（GrpPhase）ごとに持つ
 * @param scores true なら点の頭を持つ
 */
public record GrpShape(
    Variant variant, Set<GrpField> fields, int hidden, boolean phaseHeads, boolean scores) {

  /** 点の頭が出す値の単位（点）。 */
  public static final double SCORE_UNIT = 10_000;

  public GrpShape {
    fields = GrpLayout.of(variant, fields).fields();
    if (hidden < 1) {
      throw new IllegalArgumentException("Hidden width must be positive: " + hidden);
    }
  }

  /** 点の頭を持たない形。 */
  public GrpShape(Variant variant, Set<GrpField> fields, int hidden, boolean phaseHeads) {
    this(variant, fields, hidden, phaseHeads, false);
  }

  public GrpLayout layout() {
    return GrpLayout.of(variant, fields);
  }

  /** 入力の幅。 */
  public int width() {
    return layout().width();
  }

  /** 出力層の数。 */
  public int heads() {
    return phaseHeads ? GrpPhase.values().length : 1;
  }

  /** 終局の結果の数（{@link GrpOutcomes}）。softmax を取るのはこの数の出力。 */
  public int classes() {
    return GrpOutcomes.of(variant).count();
  }

  /** 出力層の出力の数（終局の結果の数 ＋ 点の頭の席の数）。 */
  public int outputs() {
    return classes() + (scores ? variant.seats() : 0);
  }
}
