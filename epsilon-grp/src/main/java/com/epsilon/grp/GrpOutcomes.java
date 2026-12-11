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
 * 最終の点が {@link JpmlScore#TARGET} 以上の人で、順位の上から浮いた人の数だけが浮いている。同点の席は、点の順序と両立する順列
 * （同点の席の間で順位を入れ替えたもの）に一様に分け合うので、順位点は {@link JpmlScore#points} と同じく分け合う（{@link #addRealized}）。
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
   * 終局の点で決まる結果の番号を返す。順位は {@link RankPermutations#realized} と同じで、同点なら起家に近い席が上。同点の席が
   * 順位点を分け合う確率は {@link #addRealized} が、分け合った順位点は {@link #expectedRankPoints} が表す。
   *
   * @param finalScores 絶対席ごとの最終の点
   * @param dealer 親の絶対席。結果の席は、この席を 0 とする相対席
   */
  public int realized(int[] finalScores, int dealer) {
    return permutations.realized(finalScores, dealer) * floatings + floatingCount(finalScores);
  }

  /**
   * 終局の点で決まる結果の確率を足す。点の順位と両立する順列に weight を等分するので、同点の席は入れ替えた順列にも分かれ、Φ の
   * 順位点は {@link JpmlScore#points} と同じく分け合う。天鳳のルールでは同点を起家に近い席が上とする 1 つの結果に足す。
   *
   * @param out 結果ごとの確率に足す先（長さは結果の数）
   * @param finalScores 絶対席ごとの最終の点
   * @param dealer 親の絶対席
   * @param weight 足す確率
   */
  public void addRealized(double[] out, int[] finalScores, int dealer, double weight) {
    if (out.length != count) {
      throw new IllegalArgumentException("Expected " + count + " values, got " + out.length);
    }
    if (finalScores.length != seats) {
      throw new IllegalArgumentException(
          variant + " needs " + seats + " scores, got " + finalScores.length);
    }
    Objects.checkIndex(dealer, seats);
    if (floatings == 1) {
      out[permutations.realized(finalScores, dealer)] += weight;
      return;
    }
    int floating = floatingCount(finalScores);
    int agreeing = 0;
    for (int permutation = 0; permutation < permutations.count(); permutation++) {
      agreeing += agreesWithScores(finalScores, dealer, permutation) ? 1 : 0;
    }
    double share = weight / agreeing;
    for (int permutation = 0; permutation < permutations.count(); permutation++) {
      if (agreesWithScores(finalScores, dealer, permutation)) {
        out[permutation * floatings + floating] += share;
      }
    }
  }

  /**
   * 終局の点から、席ごとの順位点の期待値を書く。同点の席は、点の順序と両立する順列に一様に分け合うので、{@link JpmlScore#points}
   * と同じ分け合いになる。浮いた人の数は点から決まる。
   *
   * @param finalScores 絶対席ごとの最終の点
   * @param dealer 親の絶対席。結果の席は、この席を 0 とする相対席
   * @param out 出力先（長さ S。絶対席の順）
   * @throws IllegalStateException 浮いた人の数を表さないルールのとき
   */
  public void expectedRankPoints(int[] finalScores, int dealer, double[] out) {
    if (floatings == 1) {
      throw new IllegalStateException(variant + " outcomes do not hold the floating count");
    }
    int floating = floatingCount(finalScores);
    if (out.length != seats) {
      throw new IllegalArgumentException(
          variant + " needs " + seats + " values, got " + out.length);
    }
    Objects.checkIndex(dealer, seats);
    Arrays.fill(out, 0);
    int agreeing = 0;
    for (int permutation = 0; permutation < permutations.count(); permutation++) {
      if (agreesWithScores(finalScores, dealer, permutation)) {
        agreeing++;
        for (int seat = 0; seat < seats; seat++) {
          out[Seats.absolute(dealer, seat, seats)] +=
              JpmlScore.rankPoints(floating, permutations.rank(permutation, seat));
        }
      }
    }
    for (int seat = 0; seat < seats; seat++) {
      out[seat] /= agreeing;
    }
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

  /** 順列の順位が、点の大小関係と両立するなら true。同点の席どうしの順位は問わない。 */
  private boolean agreesWithScores(int[] finalScores, int dealer, int permutation) {
    for (int seat = 0; seat < seats; seat++) {
      int score = finalScores[Seats.absolute(dealer, seat, seats)];
      int rank = permutations.rank(permutation, seat);
      for (int other = seat + 1; other < seats; other++) {
        int otherScore = finalScores[Seats.absolute(dealer, other, seats)];
        int otherRank = permutations.rank(permutation, other);
        if (score > otherScore && rank >= otherRank) {
          return false;
        }
        if (score < otherScore && rank <= otherRank) {
          return false;
        }
      }
    }
    return true;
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
