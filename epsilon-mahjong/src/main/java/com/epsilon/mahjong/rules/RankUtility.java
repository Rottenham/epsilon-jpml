package com.epsilon.mahjong.rules;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntUnaryOperator;

/**
 * 最終順位の効用 u_r（r は 0 始まりの順位）。定数の名前は PRISM の入力のフィンガープリントと系譜の config.json に入るので、変えない。
 * 値を変えたいときは新しい定数を足す。値は席の数ごとに 1 列あり、列の長さは席の数と同じ。効用を表示する単位の報酬に直す倍率も、
 * 席の数ごとに持つ（{@link #reward}）。{@link #JPML} だけは点で決まり、順位ごとの値は報酬の表示にだけ使う。
 */
public enum RankUtility {
  /** 四人打ちは [2/3, 1/3, 0, −1]。三人打ちは [1, 0, −1]（三麻の七段の段位 pt の比 +135 : 0 : −135）。 */
  TENHOU(
      RewardUnit.TENHOU_PT,
      new Seats(RankUtility.TENHOU_POINTS, 2.0 / 3, 1.0 / 3, 0, -1),
      new Seats(RankUtility.TENHOU_POINTS, 1, 0, -1)),
  /** u_r = 1 − 2r/(S − 1)。S は席の数。平均の順位との差 (S − 1)/2 − r の 2/(S − 1) 倍。 */
  AVERAGE_RANK(RewardUnit.RANK, new Seats(1.5, 1, 1.0 / 3, -1.0 / 3, -1), new Seats(1, 1, 0, -1)),
  /**
   * 平均順位に比例し、1 位と最下位の差を {@link #TENHOU} と同じにした効用。四人打ちは {@link #AVERAGE_RANK} の 5/6 倍の
   * [5/6, 5/18, −5/18, −5/6]、三人打ちは [1, 0, −1]。
   */
  AVERAGE_RANK_TENHOU_SPAN(
      RewardUnit.RANK,
      new Seats(1.8, 5.0 / 6, 5.0 / 18, -5.0 / 18, -5.0 / 6),
      new Seats(1, 1, 0, -1)),
  /**
   * 日本プロ麻雀連盟の最終得点（{@link JpmlScore}）÷ {@link JpmlScore#POINTS_PER_UTILITY}。点で決まるので {@link #value} は無い。
   * 報酬の順位の列は、2 人浮き（と誰も浮かない局）の順位点 +8 : +4 : −4 : −8 で、表示にだけ使う。
   */
  JPML(
      RewardUnit.JPML_PT,
      new Seats(
          JpmlScore.POINTS_PER_UTILITY,
          8 / JpmlScore.POINTS_PER_UTILITY,
          4 / JpmlScore.POINTS_PER_UTILITY,
          -4 / JpmlScore.POINTS_PER_UTILITY,
          -8 / JpmlScore.POINTS_PER_UTILITY));

  /**
   * {@link #TENHOU} の値を天鳳の段位 pt に直す倍率。四人打ちは +90 : +45 : 0 : −135（南の鳳凰卓の十段）、三人打ちは +135 : 0 : −135
   * （三麻の七段）になる。
   */
  public static final double TENHOU_POINTS = 135;

  /** 報酬を小数第 9 位に丸めるときに掛けて割る数。倍率を掛けたときの浮動小数点の端数を落とす。 */
  private static final double REWARD_DIGITS = 1e9;

  /**
   * 1 つの席の数での値。
   *
   * @param scale 効用 1 が報酬の単位でいくつか
   * @param utilities 順位ごとの効用
   */
  private record Seats(double scale, double... utilities) {}

  private final RewardUnit unit;

  /** [席の数] → 順位ごとの値。 */
  private final double[][] bySeats;

  /** [席の数] → 効用 1 が報酬の単位でいくつか。 */
  private final double[] scales;

  RankUtility(RewardUnit unit, Seats... tables) {
    this.unit = unit;
    int maxSeats = 0;
    for (Seats table : tables) {
      maxSeats = Math.max(maxSeats, table.utilities().length);
    }
    bySeats = new double[maxSeats + 1][];
    scales = new double[maxSeats + 1];
    for (Seats table : tables) {
      bySeats[table.utilities().length] = table.utilities();
      scales[table.utilities().length] = table.scale();
    }
  }

  /** 終局の効用が順位だけで決まるなら true。false の効用には {@link #value} が無く、{@link #finalValues} で点から求める。 */
  public boolean rankOnly() {
    return this != JPML;
  }

  /** 連盟の効用は四人打ちだけの規則なので、三人打ちの卓や点を渡すと IllegalArgumentException を投げる。 */
  private void requireFourPlayers(Variant variant) {
    if (this == JPML && variant.seats() != 4) {
      throw new IllegalArgumentException(this + " is a four-player rule, not " + variant);
    }
  }

  public double value(Variant variant, int rank) {
    if (!rankOnly()) {
      throw new IllegalStateException(this + " depends on the final scores, not only on the rank");
    }
    requireFourPlayers(variant);
    return bySeats[variant.seats()][rank];
  }

  /** 終局の卓の、席ごとの効用を書く。 */
  public void finalValues(TableState table, double[] out) {
    requireFourPlayers(table.variant());
    if (rankOnly()) {
      for (int seat = 0; seat < out.length; seat++) out[seat] = value(table.variant(), table.rank(seat));
    } else {
      jpml(table::score, out);
    }
  }

  /** 席ごとの終局の点から、席ごとの効用を書く。 */
  public void finalValues(Variant variant, int[] scores, double[] out) {
    requireFourPlayers(variant);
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

  /**
   * この効用で学んだモデルの報酬を、表示する単位で返す。順位 r の報酬は u_r の倍率倍で、小数第 9 位に丸める。
   *
   * @param variant ルール
   * @return 報酬
   */
  public RankReward reward(Variant variant) {
    requireFourPlayers(variant);
    double scale = scales[variant.seats()];
    double[] utilities = bySeats[variant.seats()];
    List<Double> ranks = new ArrayList<>(utilities.length);
    for (double utility : utilities) {
      ranks.add(Math.rint(scale * utility * REWARD_DIGITS) / REWARD_DIGITS);
    }
    return new RankReward(unit, scale, ranks);
  }
}
