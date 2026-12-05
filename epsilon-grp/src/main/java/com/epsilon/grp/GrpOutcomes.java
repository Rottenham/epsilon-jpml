package com.epsilon.grp;

import com.epsilon.mahjong.rules.JpmlScore;
import com.epsilon.mahjong.rules.RankUtility;
import com.epsilon.mahjong.rules.TableState;
import com.epsilon.mahjong.rules.Variant;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * GRP が確率を出す終局の結果の表。ルールごとに 1 つ持つ。天鳳のルールでは、結果は最終順位の順列（{@link RankPermutations}）そのもの。
 * JPML では順位点が浮いた人の数でも変わるので、結果は順列と浮いた人の数（0〜S）の組で、番号は 順列 × (S ＋ 1) ＋ 浮いた人の数。浮いた人は
 * 最終の点が {@link JpmlScore#TARGET} 以上の人で、順位の上から浮いた人の数だけが浮いている。同点で順位点を分け合うことは表さない。
 * どのメソッドもメモリを確保しない。
 */
public final class GrpOutcomes {

  private static final Map<Variant, GrpOutcomes> TABLES = tables();

  private final Variant variant;
  private final RankPermutations permutations;
  private final int seats;

  /** 浮いた人の数の取りうる値の数（天鳳のルールでは 1）。 */
  private final int floatings;

  private final int count;

  private GrpOutcomes(Variant variant) {
    this.variant = variant;
    permutations = RankPermutations.of(variant);
    seats = variant.seats();
    floatings = variant == Variant.JPML_4P ? seats + 1 : 1;
    count = permutations.count() * floatings;
  }

  public static GrpOutcomes of(Variant variant) {
    return TABLES.get(Objects.requireNonNull(variant, "variant"));
  }

  public Variant variant() {
    return variant;
  }

  /** 結果の数。 */
  public int count() {
    return count;
  }

  /** 結果が浮いた人の数も表すなら true（JPML）。 */
  public boolean floating() {
    return floatings > 1;
  }

  /**
   * 結果の中で相対席が取る順位を返す。
   *
   * @param outcome 結果の番号
   * @param seat 相対席
   */
  public int rank(int outcome, int seat) {
    Objects.checkIndex(outcome, count);
    return permutations.rank(outcome / floatings, seat);
  }

  /**
   * 親が d 席先へ移った卓の相対席で数えた結果を、元の卓の相対席で数えた結果に直す（{@link RankPermutations#rotate}）。浮いた人の
   * 数は変わらない。
   *
   * @param outcome 移った後の卓の相対席で数えた結果の番号
   * @param shift 親が移った席の数 d
   */
  public int rotate(int outcome, int shift) {
    Objects.checkIndex(outcome, count);
    return permutations.rotate(outcome / floatings, shift) * floatings + outcome % floatings;
  }

  /**
   * 終局の点で決まる結果の番号を返す。順位は {@link RankPermutations#realized} と同じ。
   *
   * @param finalScores 絶対席ごとの最終の点
   * @param dealer 親の絶対席。結果の席は、この席を 0 とする相対席
   */
  public int realized(int[] finalScores, int dealer) {
    int floating = 0;
    if (floatings > 1) {
      for (int score : finalScores) {
        floating += score >= JpmlScore.TARGET ? 1 : 0;
      }
    }
    return permutations.realized(finalScores, dealer) * floatings + floating;
  }

  /**
   * 結果の確率と局末の卓から、絶対席ごとの Φ を書く。順位で決まる効用では Φ_i = Σ_o p(o)·u_{rank(o, i)}。点で決まる効用
   * （{@link RankUtility#JPML}）では、順位点の期待値に、局末の点を最終の点の期待値とした素点を足して {@link JpmlScore#POINTS_PER_UTILITY}
   * で割る（{@link ScoreSmooth} の素点と同じ）。結果の番号の順に、結果の中では相対席の順に足すので、天鳳のルールでは
   * {@link RankPermutations#phi} とビット単位で同じ値になる。
   *
   * @param probabilities 結果ごとの確率。席は親を 0 とする相対席
   * @param out 出力先（長さ S）
   * @throws IllegalArgumentException 点で決まる効用なのに、結果が浮いた人の数を表さないとき
   */
  public void phi(double[] probabilities, GrpState state, RankUtility utility, double[] out) {
    outcomePhi(probabilities, state.dealer(), utility, out);
    if (!utility.rankOnly()) {
      for (int seat = 0; seat < seats; seat++) {
        out[seat] += rawPoints(state.score(seat));
      }
    }
  }

  /** {@link #phi(double[], GrpState, RankUtility, double[])} の、半荘が続く卓を読む版。 */
  public void phi(double[] probabilities, TableState table, RankUtility utility, double[] out) {
    outcomePhi(probabilities, table.dealer(), utility, out);
    if (!utility.rankOnly()) {
      for (int seat = 0; seat < seats; seat++) {
        out[seat] += rawPoints(table.score(seat));
      }
    }
  }

  /**
   * {@link #phi(double[], GrpState, RankUtility, double[])} の、最終の点の期待値を渡す版。局末の点の代わりに、終盤の数え上げ
   * （{@link FinalRound}）が求めた最終の点の期待値を素点に使う。
   *
   * @param dealer 親の絶対席
   * @param expectedScores 絶対席ごとの最終の点の期待値
   */
  public void phi(
      double[] probabilities,
      int dealer,
      double[] expectedScores,
      RankUtility utility,
      double[] out) {
    outcomePhi(probabilities, dealer, utility, out);
    if (!utility.rankOnly()) {
      for (int seat = 0; seat < seats; seat++) {
        out[seat] += rawPoints(expectedScores[seat]);
      }
    }
  }

  /**
   * 結果の確率から、絶対席ごとの順位の周辺確率を求める。結果の番号の順に、結果の中では相対席の順に足す。
   *
   * @param probabilities 結果ごとの確率。席は親を 0 とする相対席
   * @param dealer 親の絶対席
   * @param out 出力先（長さ S²。並びは [絶対席 × S ＋ 順位]）
   */
  public void marginals(double[] probabilities, int dealer, double[] out) {
    requireLengths(probabilities, out, seats * seats);
    Arrays.fill(out, 0);
    for (int outcome = 0; outcome < count; outcome++) {
      for (int seat = 0; seat < seats; seat++) {
        out[Seats.absolute(dealer, seat, seats) * seats + rank(outcome, seat)] +=
            probabilities[outcome];
      }
    }
  }

  private void outcomePhi(double[] probabilities, int dealer, RankUtility utility, double[] out) {
    requireLengths(probabilities, out, seats);
    if (!utility.rankOnly() && floatings == 1) {
      throw new IllegalArgumentException(
          utility + " needs the floating count, which " + variant + " outcomes do not hold");
    }
    Objects.checkIndex(dealer, seats);
    Arrays.fill(out, 0);
    for (int outcome = 0; outcome < count; outcome++) {
      double probability = probabilities[outcome];
      int floating = outcome % floatings;
      for (int seat = 0; seat < seats; seat++) {
        int rank = rank(outcome, seat);
        double value =
            utility.rankOnly()
                ? utility.value(variant, rank)
                : JpmlScore.rankPoints(floating, rank) / JpmlScore.POINTS_PER_UTILITY;
        out[Seats.absolute(dealer, seat, seats)] += probability * value;
      }
    }
  }

  private static double rawPoints(double score) {
    return (score - JpmlScore.TARGET) / 1000.0 / JpmlScore.POINTS_PER_UTILITY;
  }

  private void requireLengths(double[] probabilities, double[] out, int outLength) {
    if (probabilities.length != count || out.length != outLength) {
      throw new IllegalArgumentException(
          "Expected "
              + count
              + " probabilities and "
              + outLength
              + " values, got "
              + probabilities.length
              + " and "
              + out.length);
    }
  }

  private static Map<Variant, GrpOutcomes> tables() {
    Map<Variant, GrpOutcomes> tables = new EnumMap<>(Variant.class);
    for (Variant variant : Variant.values()) {
      tables.put(variant, new GrpOutcomes(variant));
    }
    return tables;
  }
}
