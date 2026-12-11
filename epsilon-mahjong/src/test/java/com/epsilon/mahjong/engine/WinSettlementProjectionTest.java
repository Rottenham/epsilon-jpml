package com.epsilon.mahjong.engine;

import com.epsilon.mahjong.action.Action;
import com.epsilon.mahjong.rules.Variant;
import java.util.List;
import org.testng.Assert;
import org.testng.annotations.Test;

/** 席のビューから求める和了の精算を確かめる。 */
public class WinSettlementProjectionTest {

  private static final int RON = Action.code(Action.Type.RON_AGARI);

  /** 連盟のルールは裏ドラを数えないので、立直の和了でも裏ドラを求めない。天鳳のルールでは表示牌 1 枚をめくる。 */
  @Test
  public void uraDoraFollowsTheRule() {
    assertUra(Variant.JPML_4P, false, 0);
    assertUra(Variant.TENHOU_4P, true, 1);
  }

  /**
   * 立直して 5s か 8s を待つ席 2 が、席 3 の 5s をロンする 1 局の、席 2 の和了の精算を求めて確かめる。
   *
   * @param variant 打つルール
   * @param eligible 裏ドラを数える和了か
   * @param indicators めくる裏ドラ表示牌の数
   */
  private static void assertUra(Variant variant, boolean eligible, int indicators) {
    EngineScene scene =
        EngineScene.first(variant)
            .hand(0, "1478m369p149s123z")
            .hand(1, "258m19p258s34567z")
            .hand(2, "777z234m678m55p67s")
            .hand(3, "39m147p28p19s1234z")
            .draws("9m9p1z5s")
            .start();
    scene.play("0:DAHAI_TSUMOGIRI(9m)");
    scene.play("1:DAHAI_TSUMOGIRI(9p)");
    scene.play("2:RIICHI_TSUMOGIRI(E)");
    scene.play("3:DAHAI_TSUMOGIRI(5s)");
    Assert.assertEquals(scene.legal(2), List.of("RON_AGARI", "PASS"));
    WinSettlementProjection projection = new WinSettlementProjection(variant);
    projection.load(scene.view(2), RON, scene.ws);
    Assert.assertEquals(projection.uraEligible(), eligible, variant.name());
    Assert.assertEquals(projection.uraIndicators(), indicators, variant.name());
  }
}
