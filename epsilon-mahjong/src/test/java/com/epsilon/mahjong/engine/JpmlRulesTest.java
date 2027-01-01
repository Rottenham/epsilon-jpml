package com.epsilon.mahjong.engine;

import com.epsilon.mahjong.rules.DealerOutcome;
import com.epsilon.mahjong.rules.EndKind;
import com.epsilon.mahjong.rules.Progression;
import com.epsilon.mahjong.rules.RoundOutcome;
import com.epsilon.mahjong.rules.TableState;
import com.epsilon.mahjong.rules.Variant;
import com.epsilon.mahjong.score.ScoringYaku;
import com.epsilon.mahjong.score.WinScore;
import java.util.List;
import org.testng.Assert;
import org.testng.annotations.Test;

/**
 * 日本プロ麻雀連盟の公式ルール（{@link Variant#JPML_4P}）を、貪欲な選び方の半荘を打ち進めて確かめる。
 *
 * <ul>
 *   <li>表示牌は局の始めの 1 枚だけ（槓ドラ・槓裏が無い）。立直の和了でも裏ドラ表示牌をめくらない。
 *   <li>和了の点に一発・裏ドラ・赤ドラが無い。13 翻以上は数え役満。
 *   <li>途中流局・ダブロン・流し満貫が無い。
 *   <li>西場へ進まず、点が 0 未満になっても半荘を続ける。終局で場に残った供託は消える。
 * </ul>
 */
public class JpmlRulesTest {

  private static final Variant VARIANT = Variant.JPML_4P;
  private static final int STEPS = 400_000;

  @Test
  public void selfPlayFollowsTheJpmlRules() {
    RandomGames games = RandomGames.start(VARIANT, 808, new GreedyChooser(VARIANT));
    int decisions = 0;
    int wins = 0;
    int riichiWins = 0;
    int kans = 0;
    int finishedGames = 0;
    int negativeScores = 0;
    int lateRiichis = 0;
    for (int step = 0; step < STEPS; step++) {
      Engine engine = games.engine;
      switch (games.boundary()) {
        case DECISIONS -> {
          SeatView view = engine.view(engine.decisions().seat(0));
          Assert.assertEquals(view.indicatorCount(), 1, "only the first dora indicator");
          for (int seat = 0; seat < VARIANT.seats(); seat++) {
            kans += kanCount(view, seat);
            negativeScores += view.score(seat) < 0 ? 1 : 0;
          }
          if (offersRiichi(engine.decisions())) {
            lateRiichis += view.liveLeft() < VARIANT.seats() ? 1 : 0;
            Assert.assertTrue(view.liveLeft() >= 1, "no riichi on the last tile");
          }
          decisions++;
        }
        case ROUND_END, GAME_END -> {
          RoundOutcome outcome = engine.roundEnd().outcome();
          Assert.assertNotEquals(outcome.kind(), EndKind.ABORTIVE, "no abortive draws");
          Assert.assertEquals(outcome.nagashiMask(), 0, "no nagashi mangan");
          if (outcome.kind() == EndKind.RON) {
            Assert.assertEquals(outcome.winnerCount(), 1, "the head bump leaves one winner");
          }
          for (int i = 0; i < outcome.winnerCount(); i++) {
            WinScore score = engine.roundEnd().score(i);
            Assert.assertFalse(score.has(ScoringYaku.IPPATSU), score.toString());
            Assert.assertEquals(score.ura(), 0, score.toString());
            Assert.assertEquals(score.aka(), 0, score.toString());
            Assert.assertTrue(score.han() < 13 || score.base() == 8000, "13 han is a kazoe yakuman: " + score);
            riichiWins += score.has(ScoringYaku.RIICHI) ? 1 : 0;
            wins++;
          }
          TableState table = engine.roundEnd().next();
          Assert.assertTrue(table.round() <= VARIANT.lastRound(), "no west round: " + table);
          if (games.boundary() == Boundary.GAME_END) {
            int total = 0;
            for (int seat = 0; seat < VARIANT.seats(); seat++) {
              total += table.score(seat);
            }
            Assert.assertEquals(table.kyotaku(), 0);
            Assert.assertTrue(total <= VARIANT.seats() * VARIANT.startPoints(), "deposits vanish");
            Assert.assertEquals(total % Variant.DEPOSIT, 0);
            finishedGames++;
          }
        }
      }
      games.step();
    }
    Assert.assertTrue(decisions > 100_000, decisions + " decisions");
    Assert.assertTrue(wins > 1_000, wins + " wins");
    Assert.assertTrue(riichiWins > 100, riichiWins + " riichi wins");
    Assert.assertTrue(kans > 0, "no kan was made");
    Assert.assertTrue(finishedGames > 100, finishedGames + " games");
    Assert.assertTrue(lateRiichis > 0, "no riichi was offered without a next draw");
  }

  /** 連盟のルールは立直に供託を要さないので、持ち点が 1,000 点未満の席にも立直を出す。 */
  @Test
  public void aSeatBelowTheDepositCanDeclareRiichi() {
    List<String> legal =
        Scene.withScores(Variant.JPML_4P, 500, 64_500, 25_000, 30_000)
            .hand(0, "123m456p789s1122z")
            .draw(0, "3z")
            .turn()
            .legal(0);
    Assert.assertTrue(legal.contains("RIICHI_TSUMOGIRI(W)"), legal.toString());
  }

  /** 南 4 局は、トップの親が和了・聴牌しても続き（和了止め・聴牌止めなし）、親が流れれば返し点に届く席が無くても終わる。 */
  @Test
  public void theLastRoundEndsOnlyWhenTheDealerPasses() {
    int last = VARIANT.lastRound();
    int[] dealerOnTop = {20_000, 25_000, 15_000, 60_000};
    int[] nobodyFloats = {29_000, 29_000, 29_000, 29_000};
    for (int[] scores : List.of(dealerOnTop, nobodyFloats)) {
      Assert.assertFalse(Progression.finishes(VARIANT, last, scores, DealerOutcome.CONTINUES));
      Assert.assertTrue(Progression.finishes(VARIANT, last, scores, DealerOutcome.PASSES));
    }
    int[] bust = {-5_000, 45_000, 40_000, 40_000};
    Assert.assertFalse(Progression.finishes(VARIANT, 0, bust, DealerOutcome.PASSES));
  }

  private static boolean offersRiichi(Decisions decisions) {
    for (int slot = 0; slot < decisions.size(); slot++) {
      for (int index = 0; index < decisions.legalCount(slot); index++) {
        if (com.epsilon.mahjong.action.Action.of(decisions.legal(slot, index)).type()
            == com.epsilon.mahjong.action.Action.Type.RIICHI_DAHAI) {
          return true;
        }
      }
    }
    return false;
  }

  private static int kanCount(SeatView view, int seat) {
    int count = 0;
    for (int index = 0; index < view.meldCount(seat); index++) {
      count += com.epsilon.mahjong.action.Meld.of(view.meld(seat, index)).type().kan() ? 1 : 0;
    }
    return count;
  }
}
