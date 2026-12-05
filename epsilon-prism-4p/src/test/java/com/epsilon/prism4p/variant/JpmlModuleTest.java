package com.epsilon.prism4p.variant;

import com.epsilon.mahjong.rules.RankUtility;
import com.epsilon.mahjong.rules.Variant;
import com.epsilon.prism.input.InputSchema;
import com.epsilon.prism.variant.PrismVariant;
import org.testng.Assert;
import org.testng.annotations.Test;

/** 連盟の四人打ちのモジュールが登録され、天鳳の四人打ちと同じ形と既定値で、最終得点を効用にする。 */
public class JpmlModuleTest {

  @Test
  public void jpmlModuleSharesTheFourPlayerShape() {
    PrismVariant jpml = PrismVariant.of(Variant.JPML_4P);
    PrismVariant tenhou = PrismVariant.of(Variant.TENHOU_4P);
    Assert.assertSame(jpml.input(), InputSchema.JPML);
    Assert.assertEquals(jpml.input().fingerprint(), tenhou.input().fingerprint());
    Assert.assertEquals(jpml.input().utility(), RankUtility.JPML);
    Assert.assertEquals(tenhou.input().utility(), RankUtility.TENHOU);
    Assert.assertNotNull(jpml.settings());
  }
}
