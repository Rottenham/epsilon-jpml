package com.epsilon.grp;

import com.epsilon.mahjong.rules.JpmlScore;
import com.epsilon.mahjong.rules.Variant;
import java.util.Random;
import org.testng.Assert;
import org.testng.annotations.Test;

/** 終局の結果の番号と、JPML の効用の期待値が JpmlScore と合うことを確かめる。 */
public class GrpOutcomesTest {

  private static final Variant JPML = Variant.JPML_4P;

  /** 結果の番号は 順列 × 5 ＋ 浮いた人の数。天鳳のルールでは順列の番号そのもの。 */
  @Test
  public void realizedOutcomesCountTheFloatingSeats() {
    int[] scores = {24_000, 41_000, 30_000, 25_000};
    int permutation = RankPermutations.of(JPML).realized(scores, 1);
    Assert.assertEquals(GrpOutcomes.of(JPML).realized(scores, 1), permutation * 5 + 2);
    Assert.assertEquals(GrpOutcomes.of(Variant.TENHOU_4P).realized(scores, 1), permutation);
    Assert.assertEquals(GrpOutcomes.of(JPML).rank(permutation * 5 + 2, 0), 0);
  }

  /** 終局の点が 1 つに決まっていれば、効用の期待値は JpmlScore の最終得点 ÷ 30 になる。 */
  @Test
  public void certainOutcomesAreWorthTheFinalPoints() {
    GrpOutcomes table = GrpOutcomes.of(JPML);
    Random random = new Random(3);
    double[] expected = new double[4];
    double[] utility = new double[4];
    double[] finals = new double[4];
    for (int trial = 0; trial < 500; trial++) {
      int[] scores = new int[4];
      int left = 120_000;
      for (int seat = 0; seat < 3; seat++) {
        scores[seat] = 100 * (random.nextInt(600) - 60) + seat;
        left -= scores[seat];
      }
      scores[3] = left;
      for (int seat = 0; seat < 4; seat++) finals[seat] = scores[seat];
      JpmlScore.points(seat -> scores[seat], expected);
      for (int dealer = 0; dealer < 4; dealer++) {
        double[] probabilities = new double[table.count()];
        probabilities[table.realized(scores, dealer)] = 1;
        table.jpmlUtility(probabilities, dealer, finals, utility);
        for (int seat = 0; seat < 4; seat++) {
          Assert.assertEquals(
              utility[seat] * JpmlScore.POINTS_PER_UTILITY, expected[seat], 1e-9);
        }
      }
    }
  }

  @Test
  public void tenhouOutcomesHaveNoJpmlUtility() {
    Assert.assertThrows(
        IllegalArgumentException.class,
        () ->
            GrpOutcomes.of(Variant.TENHOU_4P)
                .jpmlUtility(new double[24], 0, new double[4], new double[4]));
  }
}
