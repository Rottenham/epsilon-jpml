package com.epsilon.prism.luck;

import com.epsilon.grp.Phi;
import com.epsilon.mahjong.rules.RankUtility;
import com.epsilon.mahjong.rules.TableState;
import com.epsilon.mahjong.rules.Variant;
import com.epsilon.mahjong.tile.Tiles;
import org.testng.Assert;
import org.testng.annotations.Test;

/**
 * 頭ハネ（ダブロンの無いルール）の栄和は、放銃者から手番が最も近い 1 人だけが和了する。放銃者 2 に席 1 と席 3 が栄和できれば席 3。
 * ダブロンのあるルールでは 2 人とも和了する。
 */
public class HeadBumpRonTest {
  private static final int LOSER = 2, NEAR = 3, FAR = 1, TILE = 5;
  private static final int NEAR_BASE = 8_000, FAR_BASE = 2_000;

  private static PhiStakes.Table bind(Variant variant, RankUtility utility) {
    return new PhiStakes(Phi.scoreRank(variant, utility)).bind(new TableState(variant), null, 0);
  }

  private static double[] ron(PhiStakes.Table table, int... winnerBases) {
    double[] values = new double[4];
    for (int seat = 0; seat < values.length; seat++) {
      table.clearWinners();
      for (int i = 0; i < winnerBases.length; i += 2) table.winner(winnerBases[i], winnerBases[i + 1]);
      values[seat] = table.ron(seat, LOSER);
    }
    return values;
  }

  private static LedgerTracker.SeatTable[] seen() {
    LedgerTracker.SeatTable[] seen = new LedgerTracker.SeatTable[4];
    for (int seat = 0; seat < seen.length; seat++) {
      int[] base = new int[Tiles.KINDS];
      boolean waits = seat == NEAR || seat == FAR;
      if (waits) base[TILE] = seat == NEAR ? NEAR_BASE : FAR_BASE;
      seen[seat] = new LedgerTracker.SeatTable(seat, waits ? 1L << TILE : 0, base);
    }
    return seen;
  }

  @Test
  public void jpmlStakesSettleOnlyTheHeadBumpWinner() {
    PhiStakes.Table table = bind(Variant.JPML_4P, RankUtility.JPML);
    double[] nearOnly = ron(table, NEAR, NEAR_BASE);
    Assert.assertEquals(ron(table, FAR, FAR_BASE, NEAR, NEAR_BASE), nearOnly);
    Assert.assertEquals(ron(table, NEAR, NEAR_BASE, FAR, FAR_BASE), nearOnly);
    Assert.assertNotEquals(ron(table, FAR, FAR_BASE), nearOnly);
  }

  @Test
  public void tenhouStakesStillSettleBothWinners() {
    PhiStakes.Table table = bind(Variant.TENHOU_4P, RankUtility.TENHOU);
    double[] both = ron(table, FAR, FAR_BASE, NEAR, NEAR_BASE);
    Assert.assertNotEquals(both, ron(table, NEAR, NEAR_BASE));
    Assert.assertTrue(both[FAR] > ron(table, NEAR, NEAR_BASE)[FAR]);
  }

  @Test
  public void jpmlLedgerRonGoesToTheHeadBumpWinner() {
    LedgerTracker.SeatTable[] seen = seen();
    int all = ~(1 << LOSER);
    Assert.assertEquals(LedgerTracker.ronWinners(Variant.JPML_4P, seen, 4, TILE, LOSER, all), 1 << NEAR);
    Assert.assertEquals(LedgerTracker.ronWinners(Variant.JPML_4P, seen, 4, TILE, LOSER, 1 << FAR), 0);
    Assert.assertEquals(
        LedgerTracker.ronWinners(Variant.JPML_4P, seen, 4, TILE, LOSER, all & ~(1 << NEAR)), 0);
  }

  @Test
  public void tenhouLedgerRonStillPaysEveryWinner() {
    LedgerTracker.SeatTable[] seen = seen();
    int all = ~(1 << LOSER);
    Assert.assertEquals(
        LedgerTracker.ronWinners(Variant.TENHOU_4P, seen, 4, TILE, LOSER, all),
        1 << NEAR | 1 << FAR);
    Assert.assertEquals(
        LedgerTracker.ronWinners(Variant.TENHOU_4P, seen, 4, TILE, LOSER, 1 << FAR), 1 << FAR);
  }
}
