package com.epsilon.grp;

import com.epsilon.mahjong.rules.Variant;
import java.nio.file.Files;
import java.nio.file.Path;
import org.testng.Assert;
import org.testng.annotations.Test;

/** 点の頭を持つ GRP は grp.json に scoreHead を書いて読み戻せ、点の頭の無いチェックポイントにはそのキーを書かない。 */
public class GrpScoreHeadTest {

  private static final Variant JPML = Variant.JPML_4P;

  @Test
  public void scoreHeadsRoundTrip() throws Exception {
    GrpShape shape = new GrpShape(JPML, GrpFixtures.plainFields(), 12, false, true);
    Assert.assertEquals(shape.outputs(), shape.classes() + 4);
    GrpNetwork network = GrpFixtures.network(shape, 41, 0.6);
    Path directory = Files.createTempDirectory("grp-score-head");
    Path saved = directory.resolve("scored");
    GrpCheckpoint.write(network, saved);
    Assert.assertTrue(Files.readString(saved.resolve("grp.json")).contains("scoreHead"));
    GrpNetwork read = GrpCheckpoint.read(saved);
    Assert.assertEquals(read.shape(), shape);
    Assert.assertEquals(read.weights(), network.weights());

    Path plain = directory.resolve("plain");
    GrpCheckpoint.write(GrpFixtures.network(GrpFixtures.shape(JPML, 12, false), 43, 0.6), plain);
    Assert.assertFalse(Files.readString(plain.resolve("grp.json")).contains("scoreHead"));
    Assert.assertFalse(GrpCheckpoint.read(plain).shape().scores());
  }
}
