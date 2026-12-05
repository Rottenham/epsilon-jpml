package com.epsilon.grp;

import com.epsilon.mahjong.rules.JpmlScore;
import com.epsilon.mahjong.rules.Progression;
import com.epsilon.mahjong.rules.RankUtility;
import com.epsilon.mahjong.rules.RoundOutcome;
import com.epsilon.mahjong.rules.Settlement;
import com.epsilon.mahjong.rules.TableState;
import com.epsilon.mahjong.rules.Variant;
import java.util.Arrays;
import java.util.Random;
import org.testng.Assert;
import org.testng.annotations.Test;

/** 連盟の最終得点の効用（{@link RankUtility#JPML}）を、点数だけの Φ で求める。 */
public class JpmlScoreSmoothTest {
  private static final Variant JPML = Variant.JPML_4P;

  @Test
  public void inverseNormalCdfUndoesTheCdf() {
    for (double p = 0.001; p < 1; p += 0.0125) {
      Assert.assertEquals(ScoreSmooth.normalCdf(ScoreSmooth.inverseNormalCdf(p)), p, 1e-6, "p " + p);
    }
  }

  @Test
  public void rankPointsAddUpToZero() {
    Random random = new Random(11);
    for (int trial = 0; trial < 100; trial++) {
      int[] scores = randomScores(random);
      double[] utilities = smooth(scores, random.nextInt(8));
      double rankPoints = 0;
      for (int seat = 0; seat < 4; seat++) {
        rankPoints += utilities[seat] * JpmlScore.POINTS_PER_UTILITY - (scores[seat] - JpmlScore.TARGET) / 1000.0;
      }
      Assert.assertEquals(rankPoints, 0, 5e-3, Arrays.toString(scores));
    }
  }

  @Test
  public void matchesSampledFinalScores() {
    int[] scores = {36_000, 31_000, 29_000, 23_000};
    int round = 5;
    double sigma = ScoreSmooth.SIGMA_PER_HAND_JPML * Math.sqrt(ScoreSmooth.remainingRounds(JPML, round));
    Random random = new Random(3);
    int samples = 400_000;
    double[] sums = new double[4];
    double[] points = new double[4];
    int[] finals = new int[4];
    for (int sample = 0; sample < samples; sample++) {
      for (int seat = 0; seat < 4; seat++) {
        finals[seat] = (int) Math.round(scores[seat] + sigma * random.nextGaussian());
      }
      JpmlScore.points(seat -> finals[seat], points);
      for (int seat = 0; seat < 4; seat++) sums[seat] += points[seat];
    }
    double[] utilities = smooth(scores, round);
    for (int seat = 0; seat < 4; seat++) {
      Assert.assertEquals(
          utilities[seat] * JpmlScore.POINTS_PER_UTILITY, sums[seat] / samples, 0.05, "seat " + seat);
    }
  }

  @Test
  public void valueRisesSmoothlyWithOwnScore() {
    double previous = smooth(new int[] {14_900, 35_000, 35_000, 35_100}, 6)[0];
    for (int own = 15_000; own <= 45_000; own += 100) {
      int rest = (120_000 - own) / 300 * 100;
      double value = smooth(new int[] {own, rest, rest, 120_000 - own - 2 * rest}, 6)[0];
      Assert.assertTrue(value > previous, "not increasing at " + own);
      Assert.assertTrue(value - previous < 0.02, "jumps at " + own);
      previous = value;
    }
  }

  /** 浮きの境目から遠い点（大きな点・負の点）でも、どの席の値も有限。 */
  @Test
  public void extremeScoresStayFinite() {
    int[][] tables = {{150_000, -10_000, -10_000, -10_000}, {-40_000, 60_000, 50_000, 50_000}, {120_000, 0, 0, 0}};
    for (int[] scores : tables) {
      for (int round = 0; round < 8; round++) {
        for (double value : smooth(scores, round)) {
          Assert.assertTrue(Double.isFinite(value), Arrays.toString(scores) + " round " + round);
        }
      }
    }
    Assert.assertTrue(Double.isFinite(ScoreSmooth.inverseNormalCdf(0)));
    Assert.assertTrue(Double.isFinite(ScoreSmooth.inverseNormalCdf(1)));
  }

  @Test
  public void scoreRankAndFinishedTablesUseTheFinalPoints() {
    int[] scores = {45_000, 28_000, 25_000, 22_000};
    double[] direct = new double[4];
    RankUtility.JPML.finalValues(JPML, scores, direct);
    double[] ranked = new double[4];
    Phi.scoreRank(JPML, RankUtility.JPML).values(new GrpState(JPML, 3, 0, 0, scores), ranked);
    Assert.assertEquals(ranked, direct, 1e-12);
    TableState start = new TableState(JPML);
    start.set(JPML.lastRound(), 0, 0, scores);
    RoundOutcome allNoten = new RoundOutcome(JPML);
    int[] delta = new int[4];
    Settlement.apply(JPML, start, allNoten, delta);
    TableState finished = new TableState(JPML);
    Progression.next(start, allNoten, delta, finished);
    Assert.assertTrue(finished.gameOver(), finished.toString());
    double[] terminal = new double[4];
    Phi.scoreSmooth(JPML, RankUtility.JPML).values(finished, terminal);
    Assert.assertEquals(terminal, direct, 1e-12);
  }

  private static int[] randomScores(Random random) {
    int[] scores = new int[4];
    int total = 120_000 - 1000 * random.nextInt(3);
    for (int seat = 0; seat < 3; seat++) {
      scores[seat] = 100 * (100 + random.nextInt(400));
      total -= scores[seat];
    }
    scores[3] = total;
    return scores;
  }

  private static double[] smooth(int[] scores, int round) {
    double[] out = new double[4];
    Phi.scoreSmooth(JPML, RankUtility.JPML).values(new GrpState(JPML, round, 0, 0, scores), out);
    return out;
  }
}
