package com.epsilon.mahjong.rules;

import java.util.function.IntUnaryOperator;

/**
 * 日本プロ麻雀連盟の最終得点。最終得点 = (終局の点 − 30000) / 1000 ＋ 順位点で、順位点は 30000 点以上（浮き）の席の数で決まる。
 * 同点の席は、占める順位の順位点を足して等分する。どの組み合わせでも順位点の和は 0。
 */
public final class JpmlScore {

  /** 返し点で、浮きの境目。 */
  public static final int TARGET = 30_000;

  /** {@link RankUtility#JPML} の効用 1 あたりの最終得点。終局の効用の散らばりを {@link RankUtility#TENHOU} と同じくらいにする。 */
  public static final double POINTS_PER_UTILITY = 30;

  /** [浮きの席の数][順位] → 順位点。誰も浮かないのは場に供託が残ったときで、2 人浮きと同じ。4 人浮きは全員ちょうど 30000 点。 */
  private static final int[][] RANK_POINTS = {
    {8, 4, -4, -8}, {12, -1, -3, -8}, {8, 4, -4, -8}, {8, 3, 1, -12}, {0, 0, 0, 0}
  };

  private JpmlScore() {}

  public static int rankPoints(int floating, int rank) {
    return RANK_POINTS[floating][rank];
  }

  /**
   * 終局の点から、席ごとの最終得点を書く。
   *
   * @param score 席 → 終局の点
   * @param out 書き先（長さ 4）
   */
  public static void points(IntUnaryOperator score, double[] out) {
    int seats = out.length;
    int floating = 0;
    for (int seat = 0; seat < seats; seat++) {
      floating += score.applyAsInt(seat) >= TARGET ? 1 : 0;
    }
    for (int seat = 0; seat < seats; seat++) {
      int own = score.applyAsInt(seat);
      int above = 0;
      int tied = 0;
      for (int other = 0; other < seats; other++) {
        int theirs = score.applyAsInt(other);
        above += theirs > own ? 1 : 0;
        tied += theirs == own ? 1 : 0;
      }
      int shared = 0;
      for (int rank = above; rank < above + tied; rank++) {
        shared += RANK_POINTS[floating][rank];
      }
      out[seat] = (own - TARGET) / 1000.0 + shared / (double) tied;
    }
  }
}
