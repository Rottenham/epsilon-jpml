package com.epsilon.mahjong.rules;

import java.util.function.IntUnaryOperator;

/**
 * 最終順位の効用 u_r（r は 0 始まりの順位）。定数の名前は PRISM の入力のフィンガープリントと系譜の config.json に入るので、変えない。
 * 値を変えたいときは新しい定数を足す。値は席の数ごとに 1 列あり、列の長さは席の数と同じ。{@link #JPML} だけは点で決まり、列を持たない。
 */
public enum RankUtility {
  /** 四人打ちは [2/3, 1/3, 0, −1]。三人打ちは [1, 0, −1]（三麻の七段の段位 pt の比 +135 : 0 : −135）。 */
  TENHOU(new double[] {2.0 / 3, 1.0 / 3, 0, -1}, new double[] {1, 0, -1}),
  /** u_r = 1 − 2r/(S − 1)。S は席の数。 */
  AVERAGE_RANK(new double[] {1, 1.0 / 3, -1.0 / 3, -1}, new double[] {1, 0, -1}),
  /** 日本プロ麻雀連盟の最終得点（{@link JpmlScore}）÷ {@link JpmlScore#POINTS_PER_UTILITY}。点で決まるので、順位ごとの値は持たない。 */
  JPML();

  /**
   * {@link #TENHOU} の値を天鳳の段位 pt に直す倍率。四人打ちは +90 : +45 : 0 : −135（南の鳳凰卓の十段）、三人打ちは +135 : 0 : −135
   * （三麻の七段）になる。
   */
  public static final double TENHOU_POINTS = 135;

  /** [席の数] → 順位ごとの値。 */
  private final double[][] bySeats;

  RankUtility(double[]... utilities) {
    int maxSeats = 0;
    for (double[] values : utilities) {
      maxSeats = Math.max(maxSeats, values.length);
    }
    bySeats = new double[maxSeats + 1][];
    for (double[] values : utilities) {
      bySeats[values.length] = values;
    }
  }

  /** 終局の効用が順位だけで決まるなら true。false の効用には {@link #value} が無く、{@link #finalValues} で点から求める。 */
  public boolean rankOnly() {
    return this != JPML;
  }

  public double value(Variant variant, int rank) {
    if (!rankOnly()) {
      throw new IllegalStateException(this + " depends on the final scores, not only on the rank");
    }
    return bySeats[variant.seats()][rank];
  }

  /** 終局の卓の、席ごとの効用を書く。 */
  public void finalValues(TableState table, double[] out) {
    if (rankOnly()) {
      for (int seat = 0; seat < out.length; seat++) out[seat] = value(table.variant(), table.rank(seat));
    } else {
      jpml(table::score, out);
    }
  }

  /** 席ごとの終局の点から、席ごとの効用を書く。 */
  public void finalValues(Variant variant, int[] scores, double[] out) {
    if (rankOnly()) {
      for (int seat = 0; seat < out.length; seat++) out[seat] = value(variant, Placement.rank(scores, seat));
    } else {
      jpml(seat -> scores[seat], out);
    }
  }

  private static void jpml(IntUnaryOperator score, double[] out) {
    JpmlScore.points(score, out);
    for (int seat = 0; seat < out.length; seat++) out[seat] /= JpmlScore.POINTS_PER_UTILITY;
  }
}
