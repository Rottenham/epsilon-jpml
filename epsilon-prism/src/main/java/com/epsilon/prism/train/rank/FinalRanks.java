package com.epsilon.prism.train.rank;

import com.epsilon.mahjong.rules.RankUtility;
import com.epsilon.mahjong.rules.TableState;
import com.epsilon.mahjong.rules.Variant;
import java.util.Arrays;

/** 精算を終えた局末の状態から、最終順位の確率を見込む。どのスレッドからも呼べ、同じ状態には同じ値を返す。 */
@FunctionalInterface
public interface FinalRanks {

  /**
   * 確率 [絶対席][順位] を並べた新しい列。素点も効く連盟のルールでは、その後ろに {@link RankUtility#JPML} の期待値 [絶対席] を続ける。
   *
   * @param next 半荘が続く時の、次の局の始めの状態
   */
  double[] ranks(TableState next);

  /** 今の点の順位を、そのまま最終順位とみなした確率。半荘が終わった状態なら、実際の順位になる。 */
  static double[] standing(TableState table) {
    int seats = table.variant().seats();
    var ranks = new double[seats * seats];
    for (int seat = 0; seat < seats; seat++) ranks[seat * seats + table.rank(seat)] = 1;
    if (table.variant() != Variant.JPML_4P) return ranks;
    var values = new double[seats];
    RankUtility.JPML.finalValues(table, values);
    return withValues(ranks, values);
  }

  /** 順位の確率の後ろに、席ごとの効用の期待値を続けた列。 */
  static double[] withValues(double[] ranks, double[] values) {
    double[] outlook = Arrays.copyOf(ranks, ranks.length + values.length);
    System.arraycopy(values, 0, outlook, ranks.length, values.length);
    return outlook;
  }

  /**
   * 見込みから、1 席の効用の期待値を求める。
   *
   * @param outlook {@link #ranks} の並び
   * @param utilities 1 位から並べた順位の効用。効用の期待値を持つ見込みでは使わない
   */
  static double utility(double[] outlook, int seat, double[] utilities) {
    int seats = utilities.length;
    if (outlook.length > seats * seats) return outlook[seats * seats + seat];
    double sum = 0;
    for (int rank = 0; rank < seats; rank++) sum += utilities[rank] * outlook[seats * seat + rank];
    return sum;
  }
}
