package com.epsilon.agent.facts;

import static com.epsilon.agent.facts.SafetyClass.GENBUTSU;
import static com.epsilon.agent.facts.SafetyClass.HALF_SUJI_456;
import static com.epsilon.agent.facts.SafetyClass.HONOR_0;
import static com.epsilon.agent.facts.SafetyClass.HONOR_1;
import static com.epsilon.agent.facts.SafetyClass.HONOR_2;
import static com.epsilon.agent.facts.SafetyClass.HONOR_3;
import static com.epsilon.agent.facts.SafetyClass.KABE;
import static com.epsilon.agent.facts.SafetyClass.NON_SUJI_19;
import static com.epsilon.agent.facts.SafetyClass.NON_SUJI_28;
import static com.epsilon.agent.facts.SafetyClass.NON_SUJI_37;
import static com.epsilon.agent.facts.SafetyClass.NON_SUJI_456;
import static com.epsilon.agent.facts.SafetyClass.ONE_CHANCE;
import static com.epsilon.agent.facts.SafetyClass.PASSED;
import static com.epsilon.agent.facts.SafetyClass.SUJI_19;
import static com.epsilon.agent.facts.SafetyClass.SUJI_28;
import static com.epsilon.agent.facts.SafetyClass.SUJI_37;
import static com.epsilon.agent.facts.SafetyClass.SUJI_456;
import static com.epsilon.mahjong.tile.Tiles.COPIES;
import static com.epsilon.mahjong.tile.Tiles.HAKU;
import static com.epsilon.mahjong.tile.Tiles.M1;
import static com.epsilon.mahjong.tile.Tiles.M2;
import static com.epsilon.mahjong.tile.Tiles.M3;
import static com.epsilon.mahjong.tile.Tiles.M4;
import static com.epsilon.mahjong.tile.Tiles.M5;
import static com.epsilon.mahjong.tile.Tiles.M6;
import static com.epsilon.mahjong.tile.Tiles.M7;
import static com.epsilon.mahjong.tile.Tiles.M8;
import static com.epsilon.mahjong.tile.Tiles.M9;
import static com.epsilon.mahjong.tile.Tiles.P1;
import static com.epsilon.mahjong.tile.Tiles.P6;
import static com.epsilon.mahjong.tile.Tiles.P9;
import static com.epsilon.mahjong.tile.Tiles.S5;
import static com.epsilon.mahjong.tile.Tiles.S8;
import static com.epsilon.mahjong.tile.Tiles.TON;
import static com.epsilon.mahjong.tile.Tiles.bit;

import java.util.Map;
import org.testng.Assert;
import org.testng.annotations.Test;

/** 安全度の区分のテスト。手で決めた河・通った牌・見えない枚数で、定石どおりの区分になる。 */
public class SafetyClassTest {

  private static SafetyClass of(int kind, long river, long passed, Map<Integer, Integer> unseen) {
    return SafetyClass.of(kind, river, passed, each -> unseen.getOrDefault(each, COPIES));
  }

  private static SafetyClass of(int kind, long river) {
    return of(kind, river, 0L, Map.of());
  }

  @Test
  public void classesFollowTheDefenceRules() {
    Assert.assertEquals(of(M5, bit(M5)), GENBUTSU);
    Assert.assertEquals(of(M5, 0L, bit(M5), Map.of()), PASSED);
    Assert.assertEquals(of(M5, bit(M5), bit(M5), Map.of()), GENBUTSU);
    Assert.assertEquals(of(TON, 0L), HONOR_0);
    Assert.assertEquals(of(HAKU, 0L, 0L, Map.of(HAKU, 3)), HONOR_1);
    Assert.assertEquals(of(HAKU, 0L, 0L, Map.of(HAKU, 2)), HONOR_2);
    Assert.assertEquals(of(HAKU, 0L, 0L, Map.of(HAKU, 1)), HONOR_3);
    Assert.assertEquals(of(HAKU, 0L, 0L, Map.of(HAKU, 0)), HONOR_3);
    Assert.assertEquals(of(M1, bit(M4)), SUJI_19);
    Assert.assertEquals(of(P9, 0L, bit(P6), Map.of()), SUJI_19);
    Assert.assertEquals(of(M2, bit(M5)), SUJI_28);
    Assert.assertEquals(of(S8, bit(S5)), SUJI_28);
    Assert.assertEquals(of(M3, bit(M6)), SUJI_37);
    Assert.assertEquals(of(M7, bit(M4)), SUJI_37);
    Assert.assertEquals(of(M5, bit(M2) | bit(M8)), SUJI_456);
    Assert.assertEquals(of(M4, bit(M1), bit(M7), Map.of()), SUJI_456);
    Assert.assertEquals(of(M6, bit(M3)), HALF_SUJI_456);
    Assert.assertEquals(of(M1, 0L), NON_SUJI_19);
    Assert.assertEquals(of(M2, 0L), NON_SUJI_28);
    Assert.assertEquals(of(M3, bit(M1)), NON_SUJI_37);
    Assert.assertEquals(of(M5, bit(M1) | bit(M9)), NON_SUJI_456);
    // 筋は別の色の牌では成り立たない
    Assert.assertEquals(of(P1, bit(M4)), NON_SUJI_19);
  }

  @Test
  public void wallsAndOneChances() {
    Assert.assertEquals(of(M1, 0L, 0L, Map.of(M2, 0)), KABE);
    Assert.assertEquals(of(M1, bit(M4), 0L, Map.of(M2, 0)), KABE);
    Assert.assertEquals(of(M1, 0L, 0L, Map.of(M2, 1)), ONE_CHANCE);
    Assert.assertEquals(of(M1, bit(M4), 0L, Map.of(M2, 1)), SUJI_19);
    Assert.assertEquals(of(M5, 0L, 0L, Map.of(M4, 0, M6, 0)), KABE);
    Assert.assertEquals(of(M5, 0L, 0L, Map.of(M4, 0)), NON_SUJI_456);
    Assert.assertEquals(of(M5, 0L, 0L, Map.of(M4, 0, M7, 1)), ONE_CHANCE);
    Assert.assertEquals(of(M5, 0L, 0L, Map.of(M4, 1, M7, 2)), NON_SUJI_456);
    Assert.assertEquals(of(M5, bit(M2), 0L, Map.of(M4, 0, M6, 1)), HALF_SUJI_456);
  }

  @Test
  public void referenceRatesOrderTheClasses() {
    Assert.assertEquals(GENBUTSU.reference, 0.0);
    Assert.assertTrue(HONOR_3.reference < SUJI_19.reference && SUJI_19.reference < NON_SUJI_19.reference);
    Assert.assertTrue(SUJI_456.reference < HALF_SUJI_456.reference && HALF_SUJI_456.reference < NON_SUJI_456.reference);
    Assert.assertTrue(KABE.reference < ONE_CHANCE.reference && ONE_CHANCE.reference < NON_SUJI_19.reference);
  }
}
