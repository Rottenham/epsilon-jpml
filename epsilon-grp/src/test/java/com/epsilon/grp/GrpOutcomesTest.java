package com.epsilon.grp;

import com.epsilon.mahjong.rules.JpmlScore;
import com.epsilon.mahjong.rules.Variant;
import java.util.Arrays;
import org.testng.Assert;
import org.testng.annotations.Test;

/** 終局の結果の表が、同点の順位点を JpmlScore と同じく分け合うことを確かめる。 */
public class GrpOutcomesTest {

  private static final Variant JPML = Variant.JPML_4P;

  /**
   * 同点の最終の点を、点の順序と両立する順列に等分すると、順位点は JpmlScore と同じになる。二点の同点、三点の同点、二組の同点、
   * 返し点ちょうどの同点を、親を全ての席にして確かめる。
   */
  @Test
  public void tiedFinalScoresSplitRankPointsLikeJpmlScore() {
    GrpOutcomes table = GrpOutcomes.of(JPML);
    int[][] finals = {
      {32_000, 32_000, 28_000, 28_000},
      {33_000, 33_000, 33_000, 21_000},
      {31_000, 29_000, 29_000, 31_000},
      {30_000, 30_000, 29_000, 31_000},
      {29_000, 29_000, 29_000, 29_000},
      {30_000, 30_000, 30_000, 30_000}
    };
    double[] expected = new double[4];
    double[] rankPoints = new double[4];
    double[] probabilities = new double[table.count()];
    for (int dealer = 0; dealer < 4; dealer++) {
      for (int[] scores : finals) {
        JpmlScore.points(seat -> scores[seat], expected);
        table.expectedRankPoints(scores, dealer, rankPoints);
        Arrays.fill(probabilities, 0);
        table.addRealized(probabilities, scores, dealer, 1.0);
        double mass = 0;
        for (double probability : probabilities) {
          mass += probability;
        }
        Assert.assertEquals(mass, 1.0, 1e-12, Arrays.toString(scores));
        for (int seat = 0; seat < 4; seat++) {
          double raw = (scores[seat] - JpmlScore.TARGET) / 1000.0;
          Assert.assertEquals(
              rankPoints[seat],
              expected[seat] - raw,
              1e-12,
              "dealer " + dealer + " " + Arrays.toString(scores) + " seat " + seat);
          int relative = Math.floorMod(seat - dealer, 4);
          double fromProbabilities = 0;
          for (int outcome = 0; outcome < table.count(); outcome++) {
            fromProbabilities +=
                probabilities[outcome]
                    * JpmlScore.rankPoints(outcome % 5, table.rank(outcome, relative));
          }
          Assert.assertEquals(
              fromProbabilities,
              rankPoints[seat],
              1e-12,
              "dealer " + dealer + " " + Arrays.toString(scores) + " seat " + seat);
        }
      }
    }
  }

  /** 天鳳のルールでは同点を起家に近い席が上とする 1 つの結果に足すので、結果の確率は変えない。 */
  @Test
  public void tenhouTiesStillUseTheSingleRealizedOutcome() {
    GrpOutcomes table = GrpOutcomes.of(Variant.TENHOU_4P);
    int[] scores = {32_000, 32_000, 28_000, 28_000};
    double[] probabilities = new double[table.count()];
    for (int dealer = 0; dealer < 4; dealer++) {
      Arrays.fill(probabilities, 0);
      table.addRealized(probabilities, scores, dealer, 0.25);
      double mass = 0;
      for (double probability : probabilities) {
        mass += probability;
      }
      Assert.assertEquals(mass, 0.25, 1e-12);
      Assert.assertEquals(probabilities[table.realized(scores, dealer)], 0.25, 1e-12);
    }
  }
}
