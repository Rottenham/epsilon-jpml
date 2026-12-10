package com.epsilon.agent.eval;

import com.epsilon.mahjong.action.Meld;
import com.epsilon.mahjong.engine.SeatView;
import com.epsilon.mahjong.shape.HandShape;
import com.epsilon.mahjong.shape.ShapeAnalyzer;
import com.epsilon.mahjong.tile.Tiles;

/** 席の手（純手牌と副露）の形と向聴。判断ごとに {@link #load} で作り直す。同時に使えるのは 1 つのスレッドだけ。 */
final class HeldHand {

  static final int SHANTEN_STATES = 4;

  /** 立直を受けた打牌の手の区分の数（14 枚の向聴 0・1・2・3 以上 × 暗槓でない副露があるか）。 */
  static final int BUCKETS = SHANTEN_STATES * 2;

  private final HandShape shape = new HandShape();
  private ShapeAnalyzer analyzer;

  /** 席の手を入れる。 @return 暗槓でない副露の数 */
  int load(SeatView view, int seat) {
    shape.clear();
    for (int kind = 0; kind < Tiles.KINDS; kind++) {
      for (int copy = 0; copy < view.count(kind); copy++) {
        shape.add(kind);
      }
    }
    int openMelds = 0;
    for (int meld = 0; meld < view.meldCount(seat); meld++) {
      shape.addMeld();
      openMelds += Meld.of(view.meld(seat, meld)).type() == Meld.Type.ANKAN ? 0 : 1;
    }
    if (analyzer == null) {
      analyzer = new ShapeAnalyzer(view.variant());
    }
    return openMelds;
  }

  /** 席の手を入れ、その区分を返す。14 枚の向聴は 1 枚打って届く最小の向聴。 */
  int bucket(SeatView view, int seat) {
    boolean open = load(view, seat) > 0;
    return Math.min(SHANTEN_STATES - 1, Math.max(0, shanten())) * 2 + (open ? 1 : 0);
  }

  void remove(int kind) {
    shape.remove(kind);
  }

  int shanten() {
    return analyzer.shanten(shape);
  }
}
