package com.epsilon.grp;

import com.epsilon.mahjong.rules.JpmlScore;
import com.epsilon.mahjong.rules.RankUtility;
import com.epsilon.mahjong.rules.Variant;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * GRP が確率を出す終局の結果の表。ルールごとに 1 つ持つ。天鳳のルールでは、結果は最終順位の順列（{@link RankPermutations}）そのもの。
 * JPML では順位点が浮いた人の数でも変わるので、結果は順列と浮いた人の数（0〜S）の組で、番号は 順列 × (S ＋ 1) ＋ 浮いた人の数。浮いた人は
 * 最終の点が {@link JpmlScore#TARGET} 以上の人で、順位の上から浮いた人の数だけが浮いている。どのメソッドもメモリを確保しない。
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
   * 終局の点で決まる結果の番号を返す。順位は {@link RankPermutations#realized} と同じで、同点なら起家に近い席が上。
   *
   * @param finalScores 絶対席ごとの最終の点
   * @param dealer 親の絶対席。結果の席は、この席を 0 とする相対席
   */
  public int realized(int[] finalScores, int dealer) {
    return permutations.realized(finalScores, dealer) * floatings + floatingCount(finalScores);
  }

  /**
   * 結果の確率と最終の点の期待値から、絶対席ごとの {@link RankUtility#JPML} の期待値を書く。
   *
   * @param probabilities 結果ごとの確率。席は親を 0 とする相対席
   * @param dealer 親の絶対席
   * @param expectedScores 絶対席ごとの最終の点の期待値
   * @param out 出力先（長さ S）
   * @throws IllegalArgumentException 結果が浮いた人の数を表さないルールのとき
   */
  public void jpmlUtility(
      double[] probabilities, int dealer, double[] expectedScores, double[] out) {
    requireLengths(probabilities, out, seats);
    if (floatings == 1) {
      throw new IllegalArgumentException(variant + " outcomes do not hold the floating count");
    }
    Arrays.fill(out, 0);
    for (int outcome = 0; outcome < count; outcome++) {
      for (int seat = 0; seat < seats; seat++) {
        out[Seats.absolute(dealer, seat, seats)] +=
            probabilities[outcome]
                * JpmlScore.rankPoints(outcome % floatings, rank(outcome, seat));
      }
    }
    for (int seat = 0; seat < seats; seat++) {
      double raw = (expectedScores[seat] - JpmlScore.TARGET) / 1000;
      out[seat] = (out[seat] + raw) / JpmlScore.POINTS_PER_UTILITY;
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

  /** 浮いた人の数（{@link JpmlScore#TARGET} 以上の席の数）。 */
  private int floatingCount(int[] finalScores) {
    if (finalScores.length != seats) {
      throw new IllegalArgumentException(
          variant + " needs " + seats + " scores, got " + finalScores.length);
    }
    if (floatings == 1) {
      return 0;
    }
    int floating = 0;
    for (int score : finalScores) {
      floating += score >= JpmlScore.TARGET ? 1 : 0;
    }
    return floating;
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
