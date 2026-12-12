package com.epsilon.prism.grp;

import com.epsilon.grp.GrpCheckpoint;
import com.epsilon.grp.OutcomeNetwork;
import com.epsilon.grp.train.CountFile;
import com.epsilon.grp.train.TrainingEnding;
import com.epsilon.prism.run.Snapshot;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

/**
 * run の外で q を学ぶ（{@link OutcomeFit}）テスト。学び直しの q と同じ形で、範囲の数のファイルの最後の局の行だけから学び、書いた q は
 * phi.start.outcomes と同じ読み方（{@link GrpCheckpoint#readOutcomes}）で読める。初めの 2 コホートしか無い範囲と、行の無い範囲は拒む。
 */
public class OutcomeFitTest {
  private Path run;
  private GrpFiles files;

  @BeforeMethod
  public void createRun() throws IOException {
    run = Files.createTempDirectory("prism-outcome-fit");
    files = new GrpFiles(run);
    for (int t = 1; t <= 5; t++)
      CountFile.write(files.counts(t), GrpFixtures.played(t, 1000L * t, 60, t).counted());
  }

  @AfterMethod(alwaysRun = true)
  public void deleteRun() throws IOException {
    Snapshot.deleteTree(run);
  }

  @Test(groups = "native")
  public void anOutcomeNetworkIsLearnedFromTheCountedFinalRounds() throws Exception {
    OutcomeFit.Fitted fitted = OutcomeFit.fit(run, 1, 5, 7, 1, () -> false);
    Assert.assertEquals(fitted.first(), 3, "the first two cohorts are never used");
    Assert.assertEquals(fitted.last(), 5);
    Assert.assertEquals(fitted.games(), 180);
    Assert.assertTrue(fitted.trainRows() > 0 && fitted.stopRows() > 0, fitted.toString());
    Assert.assertEquals(fitted.trained().ending(), TrainingEnding.COMPLETED);
    Path out = run.resolve("q");
    GrpCheckpoint.write(fitted.network(), out);
    OutcomeNetwork read = GrpCheckpoint.readOutcomes(out);
    Assert.assertEquals(read.shape(), GrpRefitter.outcomeShape(GrpFixtures.VARIANT));
  }

  @Test
  public void rangesWithoutUsableCohortsOrRowsAreRejected() {
    Assert.assertThrows(
        IllegalArgumentException.class, () -> OutcomeFit.fit(run, 1, 2, 7, 1, () -> false));
    Assert.assertThrows(
        IOException.class, () -> OutcomeFit.fit(run, 6, 7, 7, 1, () -> false));
  }
}
