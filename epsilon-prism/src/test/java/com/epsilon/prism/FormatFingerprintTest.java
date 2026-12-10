package com.epsilon.prism;

import com.epsilon.agent.observe.ObservationSchema;
import com.epsilon.mahjong.rules.RankUtility;
import com.epsilon.mahjong.rules.Variant;
import com.epsilon.prism.auxiliary.OracleCodec;
import com.epsilon.prism.auxiliary.OutcomeCodec;
import com.epsilon.prism.auxiliary.TargetSchema;
import com.epsilon.prism.input.InputSchema;
import org.testng.Assert;
import org.testng.annotations.Test;

/** 観測と補助の教師の形式を既存のフィンガープリントと照合する。 */
public class FormatFingerprintTest {

  @Test
  public void formatFingerprintsStayTheSame() {
    Assert.assertEquals(OutcomeCodec.of(Variant.TENHOU_4P).fingerprint(), "a71ba8e0c3e8c105");
    Assert.assertEquals(OracleCodec.of(Variant.TENHOU_4P).fingerprint(), "77275bf2f7b5ae35");
  }

  /** 三麻の補助の教師の幅とフィンガープリントを確かめる。 */
  @Test
  public void threePlayerAuxiliaryFormatsDiffer() {
    Assert.assertNotEquals(
        OutcomeCodec.of(Variant.TENHOU_3P).fingerprint(),
        OutcomeCodec.of(Variant.TENHOU_4P).fingerprint());
    Assert.assertNotEquals(
        OracleCodec.of(Variant.TENHOU_3P).fingerprint(),
        OracleCodec.of(Variant.TENHOU_4P).fingerprint());
    Assert.assertEquals(OracleCodec.of(Variant.TENHOU_3P).opponents(), 2);
    TargetSchema three = TargetSchema.of(Variant.TENHOU_3P);
    Assert.assertEquals(three.width(TargetSchema.CandidateTarget.WINNER), 2);
    Assert.assertEquals(
        three.candidateWidth(), TargetSchema.of(Variant.TENHOU_4P).candidateWidth() - 1);
    Assert.assertEquals(three.fingerprint(), "396d676ebb8abdb3");
  }

  /** 連盟の四人打ちは、配布済みの v760 と同じ入力とヘッドのフィンガープリントを持つので、その重みをそのまま読める。 */
  @Test
  public void jpmlReadsTheReleasedFourPlayerWeights() {
    Assert.assertEquals(InputSchema.JPML.fingerprint(), "eeeb4f583cd2b92a");
    Assert.assertEquals(InputSchema.FOUR_PLAYER.fingerprint(), "eeeb4f583cd2b92a");
    Assert.assertEquals(TargetSchema.of(Variant.JPML_4P).fingerprint(), "391be70aa4a7bf7b");
    Assert.assertEquals(InputSchema.JPML.variant(), Variant.JPML_4P);
    Assert.assertEquals(InputSchema.JPML.utility(), RankUtility.JPML);
    Assert.assertEquals(InputSchema.FOUR_PLAYER.utility(), RankUtility.TENHOU);
  }

  /** 四人打ちの観測（O）の形式は、以前の PRISM と同じフィンガープリントを持つ。 */
  @Test
  public void observationKeepsTheOldFingerprint() {
    Assert.assertEquals(ObservationSchema.of(Variant.TENHOU_4P).fingerprint(), "bb3db98cb8b5b43a");
  }
}
