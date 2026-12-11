package com.epsilon.prism.policy;

import com.epsilon.agent.facts.SafetyClass;
import com.epsilon.agent.facts.SeatFacts;
import com.epsilon.agent.facts.TileCounts;
import com.epsilon.agent.observe.Observation;
import com.epsilon.mahjong.action.Action;
import com.epsilon.mahjong.score.RiichiState;
import com.epsilon.mahjong.shape.HandShape;
import com.epsilon.mahjong.shape.ShapeAnalyzer;
import com.epsilon.mahjong.tile.Tiles;

/**
 * 評価だけのための弃和の偏り（{@link PolicyParams#foldBias}）。他家が立直し、自分は立直しておらず、14 枚の向聴（1 枚打って届く最小の向聴。
 * 3 以上は 3。epsilon-agent の PlayStats の押し引きと同じ）が指定の向聴のとき、打牌（立直の打牌を含む）の s から λ × 危険度を引く。
 * 危険度は、立直者ごとの牌の安全度の区分（{@link SafetyClass}）の実測の放銃率の和（確率）。記録 O だけから求める。
 */
final class FoldBias {
  private static final int TOP_SHANTEN = 3;

  private FoldBias() {}

  /**
   * @param o 判断の記録
   * @param legal 合法手の行動の番号
   * @param scores 合法手ごとの s（書き換える）
   * @param lambda 危険度あたりに引く値。0 なら何もしない
   * @param shanten 偏りを掛ける 14 枚の向聴
   */
  static void apply(Observation o, int[] legal, float[] scores, float lambda, int shanten) {
    if (lambda == 0 || o.riichi(0) != RiichiState.NONE || !discards(legal)) {
      return;
    }
    int threats = 0;
    for (int seat = 1; seat < o.variant().seats(); seat++) {
      threats |= o.riichi(seat) != RiichiState.NONE ? 1 << seat : 0;
    }
    if (threats == 0) {
      return;
    }
    SeatFacts seats = new SeatFacts(o.variant());
    TileCounts tiles = new TileCounts(o.variant());
    seats.load(o);
    tiles.load(o);
    if (bestShanten(o, seats, tiles) != shanten) {
      return;
    }
    for (int a = 0; a < legal.length; a++) {
      Action action = Action.of(legal[a]);
      if (action.type() != Action.Type.DAHAI && action.type() != Action.Type.RIICHI_DAHAI) {
        continue;
      }
      double danger = 0;
      for (int threat = threats; threat != 0; threat &= threat - 1) {
        int seat = Integer.numberOfTrailingZeros(threat);
        danger +=
            SafetyClass.of(action.tile(), seats.riverKinds(seat), seats.riichiSafe(seat), tiles::unseen)
                    .measured
                / 100;
      }
      scores[a] -= (float) (lambda * danger);
    }
  }

  private static boolean discards(int[] legal) {
    for (int code : legal) {
      Action.Type type = Action.of(code).type();
      if (type == Action.Type.DAHAI || type == Action.Type.RIICHI_DAHAI) {
        return true;
      }
    }
    return false;
  }

  /** 1 枚打って届く最小の向聴（0 から 3 に収める）。 */
  private static int bestShanten(Observation o, SeatFacts seats, TileCounts tiles) {
    HandShape hand = new HandShape();
    for (int meld = 0; meld < seats.meldCount(0); meld++) {
      hand.addMeld();
    }
    for (int kind = 0; kind < Tiles.KINDS; kind++) {
      for (int copy = 0; copy < tiles.hand(kind); copy++) {
        hand.add(kind);
      }
    }
    ShapeAnalyzer analyzer = new ShapeAnalyzer(o.variant());
    int best = TOP_SHANTEN;
    for (int kind = 0; kind < Tiles.KINDS; kind++) {
      if (tiles.hand(kind) > 0) {
        hand.remove(kind);
        best = Math.min(best, analyzer.shanten(hand));
        hand.add(kind);
      }
    }
    return Math.max(0, best);
  }
}
