package com.epsilon.mahjong.rules;

import org.testng.Assert;
import org.testng.annotations.Test;

/** 日本プロ麻雀連盟の最終得点（素点 ＋ 浮きの席の数で決まる順位点）を確かめる。 */
public class JpmlScoreTest {

  @Test
  public void rankPointsFollowTheFloatingSeats() {
    assertPoints(new int[] {45_000, 28_000, 25_000, 22_000}, 15 + 12, -2 - 1, -5 - 3, -8 - 8);
    assertPoints(new int[] {40_000, 32_000, 26_000, 22_000}, 10 + 8, 2 + 4, -4 - 4, -8 - 8);
    assertPoints(new int[] {35_000, 32_000, 31_000, 22_000}, 5 + 8, 2 + 3, 1 + 1, -8 - 12);
    assertPoints(new int[] {30_000, 30_000, 30_000, 30_000}, 0, 0, 0, 0);
  }

  @Test
  public void nobodyFloatsWhenDepositsStayOnTheTable() {
    assertPoints(new int[] {29_500, 28_800, 28_700, 27_000}, -0.5 + 8, -1.2 + 4, -1.3 - 4, -3 - 8);
  }

  @Test
  public void tiedSeatsShareTheirRankPoints() {
    assertPoints(new int[] {38_000, 26_000, 26_000, 30_000}, 8 + 8, -4 - 6, -4 - 6, 0 + 4);
    assertPoints(new int[] {35_000, 35_000, 25_000, 25_000}, 5 + 6, 5 + 6, -5 - 6, -5 - 6);
  }

  @Test
  public void utilityIsThePointsOverItsScaleAndHasNoRankColumn() {
    int[] scores = {45_000, 28_000, 25_000, 22_000};
    double[] utilities = new double[4];
    RankUtility.JPML.finalValues(Variant.JPML_4P, scores, utilities);
    Assert.assertEquals(utilities[0], 27 / JpmlScore.POINTS_PER_UTILITY, 1e-12);
    Assert.assertFalse(RankUtility.JPML.rankOnly());
    Assert.assertThrows(IllegalStateException.class, () -> RankUtility.JPML.value(Variant.JPML_4P, 0));
  }

  private static void assertPoints(int[] scores, double... expected) {
    double[] points = new double[4];
    JpmlScore.points(seat -> scores[seat], points);
    double sum = 0;
    for (int seat = 0; seat < 4; seat++) {
      Assert.assertEquals(points[seat], expected[seat], 1e-9, "seat " + seat);
      sum += points[seat] - (scores[seat] - JpmlScore.TARGET) / 1000.0;
    }
    Assert.assertEquals(sum, 0, 1e-9, "rank points add up to 0");
  }
}
