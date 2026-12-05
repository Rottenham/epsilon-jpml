package com.epsilon.mahjong.engine;

import com.epsilon.mahjong.rules.Variant;
import com.epsilon.mahjong.score.RiichiState;
import com.epsilon.mahjong.tile.TileSet;
import com.epsilon.mahjong.tile.Tiles;
import java.util.Arrays;
import java.util.stream.IntStream;
import org.testng.Assert;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Factory;
import org.testng.annotations.Test;

/**
 * 判断する席から見えない牌の並べ直し（{@link Engine#resampleHidden}）を、四人打ちと三人打ちで確かめる。
 *
 * <ul>
 *   <li>判断する席の見えるもの（自分の手・公開の状態）は変わらない。他家の純手牌の枚数と面子も変わらない。
 *   <li>見えない牌の集合は変わらず、牌山はルールの牌の置換のまま。誰にも見えない牌と種類ごとの枚数が合う。
 *   <li>立直した他家は聴牌のままで、待ちは自分の河にも（見逃しの印が無ければ）立直の後に通った牌にも無い。
 *   <li>並べ直した後も局末まで合法に打てる。
 *   <li>立直していない他家の手には、見えない牌が一様に入る。立直した他家の手は元の手から離れる。
 * </ul>
 */
public class ResampleHiddenTest {

  private static final int STEPS = 30_000;
  private static final int RIICHI_SWAPS = 400;

  private final Variant variant;
  private final TileSet set;
  private final int seats;
  private final RuleWorkspace ws;

  @Factory(dataProvider = "variants")
  public ResampleHiddenTest(Variant variant) {
    this.variant = variant;
    set = variant.tiles();
    seats = variant.seats();
    ws = new RuleWorkspace(variant);
  }

  @DataProvider
  public static Object[][] variants() {
    return new Object[][] {{Variant.TENHOU_4P}, {Variant.TENHOU_3P}};
  }

  @Test
  public void resamplingKeepsTheObserversViewAndTheRules() {
    RandomGames games = RandomGames.start(variant, 505, new GreedyChooser(variant));
    int checks = 0;
    int riichiChecks = 0;
    int changedHands = 0;
    int accepted = 0;
    for (int step = 0; step < STEPS; step++) {
      Engine engine = games.engine;
      int observer = soleDecider(games);
      if (observer >= 0 && step % 4 == 0) {
        Engine copy = engine.copy();
        accepted += copy.resampleHidden(observer, step * 0x9E3779B97F4A7C15L, RIICHI_SWAPS, ws);
        assertSameView(engine, copy, observer);
        assertSameHiddenSet(engine, copy, observer);
        assertTilesAccounted(copy);
        riichiChecks += assertRiichiHandsValid(engine, copy, observer);
        changedHands += opponentsTiles(engine, observer).equals(opponentsTiles(copy, observer)) ? 0 : 1;
        if (checks % 3 == 0) {
          playToRoundEnd(copy, step);
        }
        checks++;
      }
      games.step();
    }
    Assert.assertTrue(checks > 2_000, checks + " checks");
    Assert.assertTrue(riichiChecks > 100, riichiChecks + " riichi opponents");
    Assert.assertTrue(accepted > riichiChecks * 10, accepted + " accepted riichi swaps");
    Assert.assertTrue(changedHands > checks * 9 / 10, changedHands + " of " + checks + " changed");
  }

  /** 立直の無い判断の時点を固め、他家 1 人の純手牌に見えない牌がそれぞれ枚数 / 見えない牌の数の割合で入るかを 5σ で確かめる。 */
  @Test
  public void opponentHandsGetHiddenTilesUniformly() {
    RandomGames games = RandomGames.start(variant, 606, new GreedyChooser(variant));
    int observer = -1;
    for (int step = 0; step < 12 || observer < 0 || anyRiichi(games.engine); step++) {
      games.step();
      observer = soleDecider(games);
    }
    int opponent = (observer + 1) % seats;
    int[] pool = hiddenFrom(games.engine, observer);
    int handSize = concealed(games.engine, opponent).length;
    int runs = 20_000;
    int[] inHand = new int[Tiles.PHYSICAL_IDS];
    for (int run = 0; run < runs; run++) {
      Engine copy = games.engine.copy();
      copy.resampleHidden(observer, 0xC0FFEEL + run, RIICHI_SWAPS, ws);
      for (int tile : concealed(copy, opponent)) {
        inHand[tile]++;
      }
    }
    double p = (double) handSize / pool.length;
    double sigma = Math.sqrt(runs * p * (1 - p));
    for (int tile : pool) {
      Assert.assertTrue(
          Math.abs(inHand[tile] - runs * p) < 5 * sigma,
          "tile " + tile + " in hand " + inHand[tile] + " times, expected " + runs * p);
    }
  }

  /** 立直した他家の手は、並べ直すたびに元の手から離れる（元の手と同じ物理牌の割合の平均が 0.7 未満）。 */
  @Test
  public void riichiHandsMoveAwayFromTheTrueHand() {
    RandomGames games = RandomGames.start(variant, 707, new GreedyChooser(variant));
    double overlapSum = 0;
    int samples = 0;
    for (int step = 0; step < STEPS && samples < 400; step++) {
      int observer = soleDecider(games);
      if (observer >= 0) {
        for (int seat = 0; seat < seats; seat++) {
          if (seat != observer && games.engine.view(observer).riichi(seat) != RiichiState.NONE) {
            int[] truth = concealed(games.engine, seat);
            Engine copy = games.engine.copy();
            copy.resampleHidden(observer, step * 31L + seat, 2_000, ws);
            int[] sampled = concealed(copy, seat);
            overlapSum += (double) Arrays.stream(sampled).filter(tile -> contains(truth, tile)).count()
                / truth.length;
            samples++;
          }
        }
      }
      games.step();
    }
    Assert.assertTrue(samples >= 100, samples + " riichi samples");
    Assert.assertTrue(overlapSum / samples < 0.7, "mean overlap " + overlapSum / samples);
  }

  /** 判断する席が 1 つだけならその席、そうでなければ −1。 */
  private static int soleDecider(RandomGames games) {
    if (games.boundary() != Boundary.DECISIONS) {
      return -1;
    }
    Decisions decisions = games.engine.decisions();
    int seat = decisions.seat(0);
    for (int slot = 1; slot < decisions.size(); slot++) {
      if (decisions.seat(slot) != seat) {
        return -1;
      }
    }
    return seat;
  }

  private boolean anyRiichi(Engine engine) {
    for (int seat = 0; seat < seats; seat++) {
      if (engine.view(0).riichi(seat) != RiichiState.NONE) {
        return true;
      }
    }
    return false;
  }

  private void assertSameView(Engine before, Engine after, int observer) {
    SeatView expected = before.view(observer);
    SeatView actual = after.view(observer);
    for (int index = 0; index < set.size(); index++) {
      int tile = set.physicalId(index);
      Assert.assertEquals(actual.holds(tile), expected.holds(tile), "own tile " + tile);
    }
    Assert.assertEquals(actual.waits(), expected.waits());
    Assert.assertEquals(actual.furiten(), expected.furiten());
    Assert.assertEquals(actual.liveLeft(), expected.liveLeft());
    for (int kind = 0; kind < Tiles.KINDS; kind++) {
      Assert.assertEquals(actual.visible(kind), expected.visible(kind), "visible " + kind);
    }
    for (int seat = 0; seat < seats; seat++) {
      Assert.assertEquals(actual.riverKinds(seat), expected.riverKinds(seat));
      Assert.assertEquals(actual.riichi(seat), expected.riichi(seat));
      Assert.assertEquals(actual.meldCount(seat), expected.meldCount(seat));
      Assert.assertEquals(actual.nuki(seat), expected.nuki(seat));
      for (int meld = 0; meld < expected.meldCount(seat); meld++) {
        Assert.assertEquals(actual.meld(seat, meld), expected.meld(seat, meld));
      }
      if (seat != observer) {
        Assert.assertEquals(concealed(after, seat).length, concealed(before, seat).length);
      }
    }
  }

  private void assertSameHiddenSet(Engine before, Engine after, int observer) {
    Assert.assertEquals(hiddenFrom(after, observer), hiddenFrom(before, observer));
  }

  /** 物理牌は高々 1 つの手にあり、誰にも見えない牌は手に無く、種類ごとの枚数が合う。牌山はルールの牌の置換。 */
  private void assertTilesAccounted(Engine engine) {
    FullView full = engine.full();
    int[] hiddenOfKind = new int[Tiles.KINDS];
    for (int index = 0; index < set.size(); index++) {
      int tile = set.physicalId(index);
      int holders = 0;
      for (int seat = 0; seat < seats; seat++) {
        holders += full.seat(seat).holds(tile) ? 1 : 0;
      }
      Assert.assertTrue(holders <= 1, "tile " + tile + " is in " + holders + " hands");
      if (full.hidden(tile)) {
        Assert.assertEquals(holders, 0, "the hidden tile " + tile + " is in a hand");
        hiddenOfKind[Tiles.kind(tile)]++;
      }
    }
    for (int kind = 0; kind < Tiles.KINDS; kind++) {
      Assert.assertEquals(hiddenOfKind[kind], full.unseen(kind), "kind " + kind);
    }
    int[] places = new int[Tiles.PHYSICAL_IDS];
    for (int tile : (int[]) Fields.read(Fields.read(Fields.read(engine, "round"), "wall"), "tiles")) {
      places[tile]++;
    }
    for (int index = 0; index < set.size(); index++) {
      Assert.assertEquals(places[set.physicalId(index)], 1, "tile " + set.physicalId(index));
    }
  }

  /**
   * 元の手が聴牌で自分の河の振聴でない立直の他家について、並べ直した手も同じ条件を満たすことを確かめ、確かめた席の数を返す（振聴の
   * 立直は元の手から動けないことがある）。
   */
  private int assertRiichiHandsValid(Engine before, Engine after, int observer) {
    int checked = 0;
    for (int seat = 0; seat < seats; seat++) {
      if (seat != observer
          && before.full().seat(seat).riichi(seat) != RiichiState.NONE
          && validRiichiHand(before.full().seat(seat), seat)) {
        Assert.assertTrue(validRiichiHand(after.full().seat(seat), seat), "riichi seat " + seat);
        checked++;
      }
    }
    return checked;
  }

  private static boolean validRiichiHand(SeatView hand, int seat) {
    return hand.waits() != 0 && (hand.waits() & hand.riverKinds(seat)) == 0;
  }

  private void playToRoundEnd(Engine copy, long seed) {
    RandomGames rest = new RandomGames(copy, Boundary.DECISIONS, seed, new GreedyChooser(variant));
    while (rest.boundary() == Boundary.DECISIONS) {
      rest.step();
      if (rest.boundary() == Boundary.DECISIONS) {
        assertTilesAccounted(copy);
      }
    }
  }

  /** 席から見えない牌（他家の純手牌と、誰にも見えない牌）を物理 id の昇順で返す。 */
  private int[] hiddenFrom(Engine engine, int observer) {
    FullView full = engine.full();
    return allTiles()
        .filter(tile -> full.hidden(tile) || opponentHolds(full, observer, tile))
        .toArray();
  }

  private boolean opponentHolds(FullView full, int observer, int tile) {
    for (int seat = 0; seat < seats; seat++) {
      if (seat != observer && full.seat(seat).holds(tile)) {
        return true;
      }
    }
    return false;
  }

  private String opponentsTiles(Engine engine, int observer) {
    StringBuilder tiles = new StringBuilder();
    for (int seat = 0; seat < seats; seat++) {
      if (seat != observer) {
        tiles.append(Arrays.toString(concealed(engine, seat)));
      }
    }
    return tiles.toString();
  }

  private int[] concealed(Engine engine, int seat) {
    SeatView hand = engine.full().seat(seat);
    return allTiles().filter(hand::holds).toArray();
  }

  private IntStream allTiles() {
    return IntStream.range(0, set.size()).map(set::physicalId);
  }

  private static boolean contains(int[] tiles, int tile) {
    return Arrays.stream(tiles).anyMatch(held -> held == tile);
  }
}
