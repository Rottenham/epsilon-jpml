package com.epsilon.grp;

import com.epsilon.mahjong.rules.JpmlScore;
import com.epsilon.mahjong.rules.RankUtility;
import com.epsilon.mahjong.rules.Variant;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import org.testng.Assert;
import org.testng.annotations.Test;

/**
 * 点の頭を持つ GRP。grp.json に scoreHead を書いて読み戻せ、点の頭の無いチェックポイントにはそのキーを書かない。Φ の素点は点の頭が
 * 出す最終の点の期待値で、順位点の部分は点の頭の無い同じ結果の確率と同じ。
 */
public class GrpScoreHeadTest {

  private static final Variant JPML = Variant.JPML_4P;

  @Test
  public void scoreHeadsRoundTripAndPriceTheRawPoints() throws Exception {
    GrpShape shape = new GrpShape(JPML, GrpFixtures.plainFields(), 12, false, true);
    Assert.assertEquals(shape.outputs(), shape.classes() + 4);
    GrpNetwork network = GrpFixtures.network(shape, 41, 0.6);
    Path directory = Files.createTempDirectory("grp-score-head");
    Path saved = directory.resolve("scored");
    GrpCheckpoint.write(network, saved);
    Assert.assertTrue(Files.readString(saved.resolve("grp.json")).contains("scoreHead"));
    GrpNetwork read = (GrpNetwork) GrpCheckpoint.read(saved);
    Assert.assertEquals(read.shape(), shape);
    Assert.assertEquals(read.weights(), network.weights());

    Path plain = directory.resolve("plain");
    GrpCheckpoint.write(GrpFixtures.network(GrpFixtures.shape(JPML, 12, false), 43, 0.6), plain);
    Assert.assertFalse(Files.readString(plain.resolve("grp.json")).contains("scoreHead"));
    Assert.assertFalse(((GrpNetwork) GrpCheckpoint.read(plain)).shape().scores());

    GrpWorkspace workspace = GrpWorkspace.of(shape);
    GrpOutcomes outcomes = GrpOutcomes.of(JPML);
    double[] probabilities = new double[shape.classes()];
    double[] expected = new double[4];
    double[] phi = new double[4];
    double[] ranked = new double[4];
    Random random = new Random(47);
    boolean moved = false;
    for (int trial = 0; trial < 50; trial++) {
      GrpState state = GrpFixtures.state(JPML, random);
      read.permutations(state, workspace, probabilities);
      read.expectedScores(workspace, expected);
      read.phi(state, RankUtility.JPML, workspace, phi);
      outcomes.phi(probabilities, state, RankUtility.JPML, ranked);
      for (int seat = 0; seat < 4; seat++) {
        double shift = (expected[seat] - state.score(seat)) / 1000 / JpmlScore.POINTS_PER_UTILITY;
        Assert.assertEquals(phi[seat], ranked[seat] + shift, 1e-9, state + " seat " + seat);
        moved |= Math.abs(expected[seat] - state.score(seat)) > 1;
      }
    }
    Assert.assertTrue(moved, "the score head never moved a score");
  }
}
