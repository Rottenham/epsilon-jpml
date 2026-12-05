package com.epsilon.grp;

import com.epsilon.mahjong.rules.JpmlScore;
import com.epsilon.mahjong.rules.RankUtility;
import com.epsilon.mahjong.rules.Variant;
import org.testng.Assert;
import org.testng.annotations.Test;

/**
 * JPML の最後の局の数え上げ。結果は順列 × 浮いた人の数（{@link GrpOutcomes}）で、確率の和は 1。Φ は順位点の期待値と、数え上げた
 * 最終の点の期待値の素点の和で、順位点の部分は席の和が 0。最終の点の期待値の和は、配給点の和から場に残る供託と立直棒の分を引いた
 * 範囲に入る。Phi の終盤の項目は数え上げと同じ値を出す。
 */
public class JpmlFinalRoundTest {

  private static final Variant JPML = Variant.JPML_4P;
  private static final double TOLERANCE = 1e-9;

  @Test
  public void jpmlEnumerationValuesRankPointsAndTheEnumeratedRawScores() {
    FinalRound round =
        FinalRound.of(
            GrpFixtures.outcomes(new OutcomeShape(JPML, GrpFixtures.plainFields(), 8), 17, 0.5),
            GrpFixtures.network(GrpFixtures.shape(JPML, 8, false), 19, 0.5),
            0);
    FinalRoundWorkspace workspace = FinalRoundWorkspace.of(round);
    GrpOutcomes outcomes = GrpOutcomes.of(JPML);
    GrpState south4 = new GrpState(JPML, 7, 1, 1, new int[] {33_000, 31_000, 29_000, 26_000});
    double[] p = new double[outcomes.count()];
    Assert.assertEquals(round.permutations(south4, workspace, p), 0.0);
    double total = 0;
    for (double probability : p) total += probability;
    Assert.assertEquals(total, 1, TOLERANCE);
    Assert.assertTrue(
        workspace.terminalMass() > 0 && workspace.terminalMass() < 1,
        "terminal mass " + workspace.terminalMass());

    double[] expected = new double[4];
    workspace.expectedScores(expected);
    double scores = 0;
    for (double score : expected) scores += score;
    int start = 4 * JPML.startPoints();
    Assert.assertTrue(
        scores <= start + TOLERANCE && scores >= start - Variant.DEPOSIT * (1 + 4) - TOLERANCE,
        "expected final scores sum to " + scores);

    double[] phi = new double[4];
    round.phi(south4, RankUtility.JPML, workspace, phi);
    double rankPoints = 0;
    for (int seat = 0; seat < 4; seat++) {
      double raw = (expected[seat] - JpmlScore.TARGET) / 1000 / JpmlScore.POINTS_PER_UTILITY;
      double ranked = 0;
      for (int outcome = 0; outcome < outcomes.count(); outcome++) {
        int relative = Math.floorMod(seat - south4.dealer(), 4);
        ranked +=
            p[outcome]
                * JpmlScore.rankPoints(outcome % 5, outcomes.rank(outcome, relative))
                / JpmlScore.POINTS_PER_UTILITY;
      }
      Assert.assertEquals(phi[seat], raw + ranked, TOLERANCE, "seat " + seat);
      rankPoints += ranked;
    }
    Assert.assertEquals(rankPoints, 0, TOLERANCE);

    double[] late = new double[4];
    Phi.late(round, RankUtility.JPML, 1024).values(south4, late);
    Assert.assertEquals(late, phi, TOLERANCE);
  }
}
