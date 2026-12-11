package com.epsilon.agent.facts;

import com.epsilon.agent.observe.Observation;
import com.epsilon.agent.observe.ObservationSchema.EventKind;
import com.epsilon.agent.observe.ObservationSchema.LastEvent;
import com.epsilon.mahjong.tile.Tiles;
import java.util.function.IntUnaryOperator;

/**
 * 相手の 1 席に対する牌の種類の安全度の区分（守備の定石）。自分から見える情報だけで決め、現物 → 立直の後に通った牌 → 壁 → 筋 →
 * ワンチャンスの順に優先する。筋は相手の現物（河と立直の後に通った種類）で見る。壁（ノーチャンス）は、その牌を待つ両面の形のどれも、
 * 形の牌のどちらかが自分から 4 枚見えていて作れないこと。ワンチャンスは、筋の無い牌で、残る形のどれも形の牌のどちらかが 3 枚見えて
 * いること。字牌は自分から見えている枚数（自分の純手牌を含む）で分ける。
 *
 * <p>区分ごとの参考の放銃率（%）は、reading-probe で測った立直者への実際の放銃率（2026-12-06、notes/jpml-improvements.md 三·補）。
 * ワンチャンスは測っていないので、壁と無筋の間の仮の値。実測の放銃率（%）は、S v273 対 v760 の決闘（2026-12-09、同 九）で測った値で、
 * 評価の弃和の偏り（epsilon-prism の FoldBias）が使う。見えている枚数 0 の字牌は打てないので測れず、参考の値のまま。
 */
public enum SafetyClass {
  GENBUTSU(0, 0, Risk.SAFE),
  PASSED(0, 0, Risk.SAFE),
  KABE(4.8, 1.71, Risk.LOW),
  ONE_CHANCE(7.0, 6.67, Risk.MEDIUM),
  SUJI_19(2.0, 1.14, Risk.LOW),
  SUJI_28(4.5, 2.73, Risk.MEDIUM),
  SUJI_37(5.0, 3.89, Risk.MEDIUM),
  SUJI_456(2.8, 2.43, Risk.MEDIUM),
  HALF_SUJI_456(9.3, 7.81, Risk.HIGH),
  NON_SUJI_19(9.4, 8.28, Risk.HIGH),
  NON_SUJI_28(9.6, 9.45, Risk.HIGH),
  NON_SUJI_37(10.5, 9.67, Risk.HIGH),
  NON_SUJI_456(14.4, 13.45, Risk.HIGH),
  HONOR_0(6.8, 6.8, Risk.MEDIUM),
  HONOR_1(4.3, 3.72, Risk.MEDIUM),
  HONOR_2(1.5, 1.68, Risk.LOW),
  HONOR_3(0.1, 0.25, Risk.LOW);

  /** 区分をまとめた危険の段階: 現物か通った牌、低い（筋 1/9・壁・2 枚以上見えた字牌）、中くらい、高い（半筋・無筋）。 */
  public enum Risk {
    SAFE,
    LOW,
    MEDIUM,
    HIGH
  }

  private static final int SUJI = 3;
  private static final int NINE = Tiles.SUIT_SIZE - 1;
  private static final SafetyClass[] VALUES = values();

  /** 参考の放銃率（%）。 */
  public final double reference;

  /** 実測の放銃率（%）。 */
  public final double measured;

  public final Risk risk;

  SafetyClass(double reference, double measured, Risk risk) {
    this.reference = reference;
    this.measured = measured;
    this.risk = risk;
  }

  /**
   * 相手の 1 席に対する、ルールの全ての種類の区分を書く。応答の判断では、直前の打牌はまだ通っていないので、立直の後に通った牌に入れない。
   *
   * @param seat 相手の相対席
   * @param o 判断の記録
   * @param seats o から読んだ席ごとの公開情報
   * @param tiles o から読んだ種類ごとの枚数
   * @param token 物理の牌の種類を、書く先の位置（牌のトークン）に直す
   * @param out 書く先
   */
  public static void classify(
      int seat, Observation o, SeatFacts seats, TileCounts tiles, IntUnaryOperator token, SafetyClass[] out) {
    int passedEnd = o.lastEvent() == LastEvent.DISCARD ? o.events() - 1 : o.events();
    int declaration = seats.riichiDeclaration(seat);
    long passed = 0L;
    for (int event = declaration < 0 ? passedEnd : declaration + 1; event < passedEnd; event++) {
      if (o.eventKind(event) == EventKind.DISCARD) passed |= Tiles.bit(o.discardTile(event));
    }
    for (long rest = o.variant().tiles().kinds(); rest != 0L; rest &= rest - 1) {
      int kind = Long.numberOfTrailingZeros(rest);
      out[token.applyAsInt(kind)] = of(kind, seats.riverKinds(seat), passed, tiles::unseen);
    }
  }

  /**
   * @param kind 牌の種類
   * @param river 相手の河にある種類
   * @param passed 相手の立直の後に通った種類
   * @param unseen 種類ごとの、自分から見えない枚数
   * @return その種類の区分
   */
  public static SafetyClass of(int kind, long river, long passed, IntUnaryOperator unseen) {
    if (Tiles.contains(river, kind)) return GENBUTSU;
    if (Tiles.contains(passed, kind)) return PASSED;
    if (!Tiles.Group.of(kind).suited()) {
      return VALUES[HONOR_0.ordinal() + Math.min(3, Tiles.COPIES - unseen.applyAsInt(kind))];
    }
    int number = Tiles.number(kind);
    int chances =
        Math.max(
            number >= 2 ? Math.min(unseen.applyAsInt(kind - 2), unseen.applyAsInt(kind - 1)) : 0,
            number <= NINE - 2 ? Math.min(unseen.applyAsInt(kind + 1), unseen.applyAsInt(kind + 2)) : 0);
    if (chances == 0) return KABE;
    long safe = river | passed;
    boolean low = number >= SUJI && Tiles.contains(safe, kind - SUJI);
    boolean high = number <= NINE - SUJI && Tiles.contains(safe, kind + SUJI);
    if (low || high) {
      return switch (Math.min(number, NINE - number)) {
        case 0 -> SUJI_19;
        case 1 -> SUJI_28;
        case 2 -> SUJI_37;
        default -> low && high ? SUJI_456 : HALF_SUJI_456;
      };
    }
    if (chances == 1) return ONE_CHANCE;
    return VALUES[NON_SUJI_19.ordinal() + Math.min(3, Math.min(number, NINE - number))];
  }
}
