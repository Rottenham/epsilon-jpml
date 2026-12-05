package com.epsilon.grp;

import com.epsilon.mahjong.rules.JpmlScore;
import com.epsilon.mahjong.rules.Variant;
import java.util.Arrays;
import java.util.OptionalDouble;

/**
 * 点数からなめらかに求める順位の周辺確率。各席の最終の点が互いに独立な正規分布 N(局末の点, σ²) に従うとみなし（σ = 係数·√残りの
 * 局の数）、最終順位の分布を出す。点数だけで順位を決める（階段状の関数）と、どの候補を選んでも判断する席の順位が変わらない判断では、
 * ラベルの差がちょうど 0 になる。この分布は点差に応じてなめらかに動くので、そうした判断にも差が残る。
 *
 * <p>係数は、PRISM の四人打ちの自己対局で、局末から半荘の終わりまでに動いた点の標準偏差を測り、√残りの局の数で割ったもの。残りの局の
 * 数は次局から南場の最後の局までを数え、西入なら 1。三人打ちの係数は持たないので、三人打ちでは使えない。
 *
 * <p>席 i の順位の分布は、自分の最終の点 X についてガウス・エルミートの 20 点で積分して求める。X を決めたとき、他の席が X より上に
 * いる確率は席ごとに独立とする。StrictMath だけを使うので、同じ入力にはビット単位で同じ値を返す。分布は自分の点に対して単調に動く。
 */
public final class ScoreSmooth {

  /** 天鳳の四人打ちの係数。残り 1 局あたりの、最終の点の標準偏差（点）。 */
  static final double SIGMA_PER_HAND_4P = 5140;

  /** JPML の係数。v760 から JPML で学び直した自己対局の 13 万半荘で測った値（grp-sigma）。一発・裏・赤が無いので天鳳より小さい。 */
  static final double SIGMA_PER_HAND_JPML = 4330;

  /** ガウス・エルミートの点の数。 */
  static final int NODES = 20;

  /** 標準正規分布で積分するときの点 z_k = √2·x_k と、重み w_k/√π（和は 1）。 */
  private static final double[] Z = new double[NODES];

  private static final double[] W = new double[NODES];

  /** erfc を近似する多項式の係数（u = 1/(1 + |x|/2) の冪の順）。 */
  private static final double[] ERFC = {
    -1.26551223,
    1.00002368,
    0.37409196,
    0.09678418,
    -0.18628806,
    0.27886807,
    -1.13520398,
    1.48851587,
    -0.82215223,
    0.17087277
  };

  /** 浮きの境目で分けた区間ごとの、ガウス・ルジャンドルの点の数。 */
  static final int JPML_NODES = 16;

  /** [0, 1] のガウス・ルジャンドルの点と重み（和は 1）。 */
  private static final double[] U = new double[JPML_NODES];

  private static final double[] V = new double[JPML_NODES];

  /** 標準正規分布の逆関数を近似する有理式の係数（Acklam。相対誤差 1.15e-9）。A・B は中央、C・D は裾。 */
  private static final double[] A = {
    -3.969683028665376e+01, 2.209460984245205e+02, -2.759285104469687e+02,
    1.383577518672690e+02, -3.066479806614716e+01, 2.506628277459239e+00
  };

  private static final double[] B = {
    -5.447609879822406e+01, 1.615858368580409e+02, -1.556989798598866e+02,
    6.680131188771972e+01, -1.328068155288572e+01, 1
  };

  private static final double[] C = {
    -7.784894002430293e-03, -3.223964580411365e-01, -2.400758277161838e+00,
    -2.549732539343734e+00, 4.374664141464968e+00, 2.938163982698783e+00
  };

  private static final double[] D = {
    7.784695709041462e-03, 3.224671290700398e-01, 2.445134137142996e+00, 3.754408661907416e+00, 1
  };

  private static final double TAIL = 0.02425;

  static {
    legendre(U, V);
    hermite(Z, W);
    for (int k = 0; k < NODES; k++) {
      Z[k] *= StrictMath.sqrt(2);
      W[k] /= StrictMath.sqrt(Math.PI);
    }
  }

  private ScoreSmooth() {}

  /**
   * そのルールで使う σ の係数。
   *
   * @return 残り 1 局あたりの、最終の点の標準偏差（点）。係数を持たないルール（三人打ち）では空
   */
  public static OptionalDouble sigmaPerHand(Variant variant) {
    return switch (variant) {
      case TENHOU_4P -> OptionalDouble.of(SIGMA_PER_HAND_4P);
      case JPML_4P -> OptionalDouble.of(SIGMA_PER_HAND_JPML);
      case TENHOU_3P -> OptionalDouble.empty();
    };
  }

  /** 局末の卓から最終の点までの標準偏差（残りの局の数の平方根 × 係数）。 */
  private static double sigma(GrpState state) {
    return sigmaPerHand(state.variant()).getAsDouble()
        * StrictMath.sqrt(remainingRounds(state.variant(), state.round()));
  }

  /** σ の係数を持たないルールでは IllegalArgumentException を投げる。 */
  static void requireMeasured(Variant variant) {
    if (sigmaPerHand(variant).isEmpty()) {
      throw new IllegalArgumentException("The score-smooth sigma is not measured for " + variant);
    }
  }

  /**
   * 残りの局の数。次局から南場の最後の局までを数え、西入なら 1。σ はこの数の平方根に比例するので、係数を測るときもこの数で割る。
   *
   * @param round 次局の番号（東 1 局が 0）
   */
  public static int remainingRounds(Variant variant, int round) {
    return Math.max(1, variant.lastRound() + 1 - round);
  }

  /**
   * 局末の卓から、絶対席ごとの最終順位の周辺確率を書く。
   *
   * @param out 出力先（長さ S²。並びは [絶対席 × S ＋ 順位]）
   */
  static void marginals(GrpState state, double[] out) {
    Variant variant = state.variant();
    requireMeasured(variant);
    int seats = variant.seats();
    double sigma = sigma(state);
    Arrays.fill(out, 0);
    double[] above = new double[seats - 1];
    double[] ranks = new double[seats];
    for (int seat = 0; seat < seats; seat++) {
      for (int k = 0; k < NODES; k++) {
        int other = 0;
        for (int rival = 0; rival < seats; rival++) {
          if (rival != seat) {
            above[other++] = normalCdf((state.score(rival) - state.score(seat)) / sigma - Z[k]);
          }
        }
        // 上にいる席の数の分布（独立なベルヌーイの和）
        Arrays.fill(ranks, 0);
        ranks[0] = 1;
        for (int j = 0; j < seats - 1; j++) {
          double p = above[j];
          for (int r = j + 1; r > 0; r--) {
            ranks[r] = ranks[r] * (1 - p) + ranks[r - 1] * p;
          }
          ranks[0] *= 1 - p;
        }
        for (int r = 0; r < seats; r++) {
          out[seats * seat + r] += W[k] * ranks[r];
        }
      }
    }
  }

  /**
   * 局末の卓から、絶対席ごとの {@link com.epsilon.mahjong.rules.RankUtility#JPML} の効用の期待値を書く。最終の点の分布は
   * {@link #marginals} と同じ独立な正規分布で、素点の期待値は局末の点そのもの。順位点は浮きの席の数と順位で決まるので、自分の最終の点 X を
   * 浮きの境目の上下に分け、それぞれを確率の尺度のガウス・ルジャンドルで積分する。X を決めたとき、他の席は「上で浮き・上で沈み・下で浮き・
   * 下で沈み」のどれかに独立に入るので、上にいる席と浮いた席の数の同時分布を足し込んで求める。どの席でも順位点の期待値の和は 0。
   *
   * @param out 出力先（長さ S）
   */
  static void jpmlUtilities(GrpState state, double[] out) {
    Variant variant = state.variant();
    requireMeasured(variant);
    int seats = variant.seats();
    double sigma = sigma(state);
    double[][] counts = new double[seats][seats];
    for (int seat = 0; seat < seats; seat++) {
      double own = state.score(seat);
      double sinking = normalCdf((JpmlScore.TARGET - own) / sigma);
      double rankPoints = 0;
      for (int floats = 0; floats < 2; floats++) {
        double from = floats == 0 ? 0 : sinking;
        double width = floats == 0 ? sinking : 1 - sinking;
        for (int k = 0; k < JPML_NODES && width > 0; k++) {
          double x = own + sigma * inverseNormalCdf(from + width * U[k]);
          for (double[] row : counts) Arrays.fill(row, 0);
          counts[0][0] = 1;
          int added = 0;
          for (int rival = 0; rival < seats; rival++) {
            if (rival == seat) continue;
            double low = normalCdf((Math.min(x, JpmlScore.TARGET) - state.score(rival)) / sigma);
            double high = normalCdf((Math.max(x, JpmlScore.TARGET) - state.score(rival)) / sigma);
            boolean middleAbove = x < JpmlScore.TARGET;
            added++;
            for (int above = added; above >= 0; above--) {
              for (int floating = added; floating >= 0; floating--) {
                double both = above > 0 && floating > 0 ? counts[above - 1][floating - 1] : 0;
                double middle =
                    middleAbove
                        ? (above > 0 ? counts[above - 1][floating] : 0)
                        : (floating > 0 ? counts[above][floating - 1] : 0);
                counts[above][floating] =
                    counts[above][floating] * low + both * (1 - high) + middle * (high - low);
              }
            }
          }
          double expected = 0;
          for (int above = 0; above < seats; above++) {
            for (int floating = 0; floating < seats; floating++) {
              expected += counts[above][floating] * JpmlScore.rankPoints(floating + floats, above);
            }
          }
          rankPoints += width * V[k] * expected;
        }
      }
      out[seat] = ((own - JpmlScore.TARGET) / 1000 + rankPoints) / JpmlScore.POINTS_PER_UTILITY;
    }
  }

  /** 標準正規分布の累積分布関数の逆関数（Acklam の有理式近似）。p は丸めで端に着いても有限の値を返すよう (0, 1) に収める。 */
  static double inverseNormalCdf(double probability) {
    double p = Math.max(Double.MIN_NORMAL, Math.min(Math.nextDown(1.0), probability));
    if (p < TAIL || p > 1 - TAIL) {
      double q = StrictMath.sqrt(-2 * StrictMath.log(Math.min(p, 1 - p)));
      double x = polynomial(C, q) / polynomial(D, q);
      return p < TAIL ? x : -x;
    }
    double q = p - 0.5;
    double r = q * q;
    return polynomial(A, r) * q / polynomial(B, r);
  }

  /** 係数を次数の高い順に並べた多項式の値。 */
  private static double polynomial(double[] coefficients, double x) {
    double value = 0;
    for (double coefficient : coefficients) value = value * x + coefficient;
    return value;
  }

  /** [0, 1] のガウス・ルジャンドルの点と重みを、ニュートン法で求める。 */
  private static void legendre(double[] x, double[] w) {
    int n = x.length;
    for (int i = 0; i < (n + 1) / 2; i++) {
      double z = StrictMath.cos(Math.PI * (i + 0.75) / (n + 0.5));
      double derivative = 0;
      for (int iteration = 0; iteration < 100; iteration++) {
        double p1 = 1;
        double p2 = 0;
        for (int j = 0; j < n; j++) {
          double p3 = p2;
          p2 = p1;
          p1 = ((2 * j + 1) * z * p2 - j * p3) / (j + 1);
        }
        derivative = n * (z * p1 - p2) / (z * z - 1);
        double previous = z;
        z = previous - p1 / derivative;
        if (StrictMath.abs(z - previous) <= 1e-15) break;
      }
      x[i] = (1 - z) / 2;
      x[n - 1 - i] = (1 + z) / 2;
      w[i] = 1 / ((1 - z * z) * derivative * derivative);
      w[n - 1 - i] = w[i];
    }
  }

  /** 標準正規分布の累積分布関数。erfc の Chebyshev 近似で、相対誤差は 1.2e-7。t に対して単調。 */
  static double normalCdf(double t) {
    double x = -t / StrictMath.sqrt(2);
    double z = Math.abs(x);
    double u = 1 / (1 + 0.5 * z);
    double poly = 0;
    for (int i = ERFC.length - 1; i > 0; i--) {
      poly = (poly + ERFC[i]) * u;
    }
    double erfc = u * StrictMath.exp(-z * z + ERFC[0] + poly);
    return 0.5 * (x >= 0 ? erfc : 2 - erfc);
  }

  /** ガウス・エルミートの点と重みを、ニュートン法で求める（重み関数は e^{−x²}）。 */
  private static void hermite(double[] x, double[] w) {
    int n = x.length;
    double z = 0;
    for (int i = 0; i < (n + 1) / 2; i++) {
      if (i == 0) {
        z = StrictMath.sqrt(2.0 * n + 1) - 1.85575 * StrictMath.pow(2.0 * n + 1, -0.16667);
      } else if (i == 1) {
        z -= 1.14 * StrictMath.pow(n, 0.426) / z;
      } else if (i == 2) {
        z = 1.86 * z - 0.86 * x[0];
      } else if (i == 3) {
        z = 1.91 * z - 0.91 * x[1];
      } else {
        z = 2 * z - x[i - 2];
      }
      double derivative = 0;
      for (int iteration = 0; iteration < 100; iteration++) {
        double p1 = StrictMath.pow(Math.PI, -0.25);
        double p2 = 0;
        for (int j = 0; j < n; j++) {
          double p3 = p2;
          p2 = p1;
          p1 = z * StrictMath.sqrt(2.0 / (j + 1)) * p2 - StrictMath.sqrt((double) j / (j + 1)) * p3;
        }
        derivative = StrictMath.sqrt(2.0 * n) * p2;
        double previous = z;
        z = previous - p1 / derivative;
        if (StrictMath.abs(z - previous) <= 1e-14) {
          break;
        }
      }
      x[i] = z;
      x[n - 1 - i] = -z;
      w[i] = 2 / (derivative * derivative);
      w[n - 1 - i] = w[i];
    }
  }
}
