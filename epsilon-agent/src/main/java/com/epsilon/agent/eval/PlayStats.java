package com.epsilon.agent.eval;

import com.epsilon.mahjong.action.Action;
import com.epsilon.mahjong.action.Meld;
import com.epsilon.mahjong.engine.Decisions;
import com.epsilon.mahjong.engine.FullView;
import com.epsilon.mahjong.engine.RoundEnd;
import com.epsilon.mahjong.engine.SeatView;
import com.epsilon.mahjong.engine.TurnEvent;
import com.epsilon.mahjong.rules.RoundOutcome;
import com.epsilon.mahjong.rules.ScoreMath;
import com.epsilon.mahjong.score.RiichiState;
import com.epsilon.mahjong.score.ScoringYaku;
import com.epsilon.mahjong.score.WinScore;
import com.epsilon.mahjong.tile.Tiles;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 対局の内訳（診断用）。スロットごとに、局の結果と判断の傾向を席あたりで数える。どの席がどのスロットかは、半荘ごとの割り当てで渡す。
 *
 * <p>判断の傾向として数えるのは次の 4 つ。自分は立直しておらず他家の立直を受けて打牌するとき、全ての立直者の現物があればそれを切ったか。
 * 鳴ける場面で鳴いたか。立直できる場面で立直したか。抜いた北の数。和了ごとには、役（{@link ScoringYaku}）ごとにその役を含む和了の数と、巡目の段階ごとの和了の数・翻・点も数える。
 *
 * <p>1 つのインスタンスに同時に書けるのは 1 つのスレッドだけ。半荘ごとに数えて、牌山や卓でまとめるときに {@link #add} で足す。数は全て整数
 * なので、結果は足す順に依らない。
 */
public final class PlayStats {

  private enum Count {
    HANDS,
    WINS,
    TSUMO,
    DEAL_INS,
    DEAL_INS_TO_RIICHI,
    RIICHI_HANDS,
    OPEN_HANDS,
    DRAWS,
    TENPAI_AT_DRAW,
    WIN_POINTS,
    DEAL_IN_POINTS,
    NET_POINTS,
    THREAT_DISCARDS,
    THREAT_WITH_SAFE,
    THREAT_CHOSE_SAFE,
    CALL_CHANCES,
    CALLS_TAKEN,
    RIICHI_CHANCES,
    RIICHI_TAKEN,
    NUKIS,
    WINS_EARLY,
    WINS_MID,
    WINS_LATE,
    HAN_EARLY,
    HAN_MID,
    HAN_LATE,
    WIN_POINTS_EARLY,
    WIN_POINTS_MID,
    WIN_POINTS_LATE,
    CHEAP_WINS,
    HIGH_WINS,
    HIGH_DEAL_INS,
    LOSSES_1400,
    LOSSES_2100,
    SOLE_NOTENS,
    DEALER_FEEDS,
    DEALER_RIICHI_HANDS,
    CHEAP_CHILD_DEAL_INS
  }

  /** 和了の巡目の段階の名前。巡目は局末までに山から引いた牌の数 ÷ 席の数で、6 巡目までが序盤、12 巡目までが中盤。 */
  private static final String[] PHASES = {"early", "mid", "late"};

  private static final int TURNS_PER_PHASE = 6;

  /** 安い和了・高い和了の境目。手の基本点を子のロンの点に直した値で、本場と供託は含めない（高いのは子の 5200 点以上）。 */
  private static final int CHEAP_RON = 2_000;

  private static final int HIGH_RON = 5_200;

  /** 大きい失点の境目（1 局の点の動き。立直の供託と罰符を含む）。 */
  private static final int LOSS_1400 = -1_400;

  private static final int LOSS_2100 = -2_100;
  private static final int YAKUMAN_HAN = 13;
  private static final int COUNTS = Count.values().length;
  private static final ScoringYaku[] YAKU = ScoringYaku.values();
  private static final int SLOT_COLUMNS = COUNTS + YAKU.length;

  private final int slots;

  /** 添字は [スロット × スロットの列の数 ＋ 数の種類]。役の数は数の種類の後ろに、役の順に並ぶ。 */
  private final long[] counts;

  /** @param slots 卓のスロットの数（1 以上） */
  public PlayStats(int slots) {
    if (slots < 1) {
      throw new IllegalArgumentException("Play stats count at least one slot: " + slots);
    }
    this.slots = slots;
    counts = new long[slots * SLOT_COLUMNS];
  }

  /** @return スロットの数 */
  public int slots() {
    return slots;
  }

  /**
   * 主経路の判断を数える。合法手が 1 つだけの判断は数えない。
   *
   * @param slotOfSeat 席ごとのスロット
   * @param decision 判断の番号
   * @param choice 選んだ手（合法手の何番目か）
   */
  public void decided(
      int[] slotOfSeat, SeatView view, Decisions decisions, int decision, int choice) {
    int n = decisions.legalCount(decision);
    if (n < 2) {
      return;
    }
    int player = decisions.seat(decision);
    int seats = view.variant().seats();
    int slot = slotOfSeat[player];
    boolean canCall = false;
    boolean canRiichi = false;
    boolean canDiscard = false;
    for (int index = 0; index < n; index++) {
      switch (Action.of(decisions.legal(decision, index)).type()) {
        case CHI, PON -> canCall = true;
        case RIICHI_DAHAI -> canRiichi = true;
        case DAHAI -> canDiscard = true;
        default -> {}
      }
    }
    Action action = Action.of(decisions.legal(decision, choice));
    if (canCall) {
      add(slot, Count.CALL_CHANCES, 1);
      if (action.type() == Action.Type.CHI || action.type() == Action.Type.PON) {
        add(slot, Count.CALLS_TAKEN, 1);
      }
    }
    if (canRiichi) {
      add(slot, Count.RIICHI_CHANCES, 1);
      if (action.type() == Action.Type.RIICHI_DAHAI) {
        add(slot, Count.RIICHI_TAKEN, 1);
      }
    }
    if (action.type() == Action.Type.NUKI) {
      add(slot, Count.NUKIS, 1);
    }
    boolean call =
        action.type() == Action.Type.CHI
            || action.type() == Action.Type.PON
            || action.type() == Action.Type.DAIMINKAN;
    if (call && player == view.dealer() && view.last().kind() == TurnEvent.Kind.DISCARD) {
      add(slotOfSeat[view.last().seat()], Count.DEALER_FEEDS, 1);
    }
    if (!canDiscard || riichi(view, player)) {
      return;
    }
    int threats = 0;
    for (int seat = 0; seat < seats; seat++) {
      if (seat != player && riichi(view, seat)) {
        threats |= 1 << seat;
      }
    }
    if (threats == 0) {
      return;
    }
    add(slot, Count.THREAT_DISCARDS, 1);
    boolean safeAvailable = false;
    for (int index = 0; index < n; index++) {
      Action candidate = Action.of(decisions.legal(decision, index));
      if (candidate.type() == Action.Type.DAHAI && safe(view, threats, candidate.tile())) {
        safeAvailable = true;
      }
    }
    if (!safeAvailable) {
      return;
    }
    add(slot, Count.THREAT_WITH_SAFE, 1);
    if ((action.type() == Action.Type.DAHAI || action.type() == Action.Type.RIICHI_DAHAI)
        && safe(view, threats, action.tile())) {
      add(slot, Count.THREAT_CHOSE_SAFE, 1);
    }
  }

  /**
   * 主経路の局末を数える。
   *
   * @param slotOfSeat 席ごとのスロット
   */
  public void roundEnded(int[] slotOfSeat, FullView full, RoundEnd end) {
    int seats = full.variant().seats();
    SeatView view = full.seat(0);
    RoundOutcome outcome = end.outcome();
    int dealer = view.dealer();
    boolean dealerRiichi = riichi(view, dealer);
    for (int seat = 0; seat < seats; seat++) {
      int slot = slotOfSeat[seat];
      add(slot, Count.HANDS, 1);
      add(slot, Count.NET_POINTS, end.delta(seat));
      add(slot, Count.LOSSES_1400, end.delta(seat) <= LOSS_1400 ? 1 : 0);
      add(slot, Count.LOSSES_2100, end.delta(seat) <= LOSS_2100 ? 1 : 0);
      add(slot, Count.DEALER_RIICHI_HANDS, dealerRiichi && seat != dealer ? 1 : 0);
      if (riichi(view, seat)) {
        add(slot, Count.RIICHI_HANDS, 1);
      }
      for (int meld = 0; meld < view.meldCount(seat); meld++) {
        if (Meld.of(view.meld(seat, meld)).type() != Meld.Type.ANKAN) {
          add(slot, Count.OPEN_HANDS, 1);
          break;
        }
      }
    }
    int turn = (full.variant().liveWall() - view.liveLeft()) / seats;
    int phase = Math.min(PHASES.length - 1, turn / TURNS_PER_PHASE);
    switch (outcome.kind()) {
      case TSUMO -> {
        int winner = outcome.winner(0);
        int slot = slotOfSeat[winner];
        add(slot, Count.TSUMO, 1);
        addWin(slot, end.score(0), end.delta(winner), phase);
      }
      case RON -> {
        int loser = outcome.loser();
        int loserSlot = slotOfSeat[loser];
        add(loserSlot, Count.DEAL_INS, 1);
        add(loserSlot, Count.DEAL_IN_POINTS, -end.delta(loser));
        boolean toRiichi = false;
        boolean toHigh = false;
        boolean cheapChild = false;
        for (int index = 0; index < outcome.winnerCount(); index++) {
          int winner = outcome.winner(index);
          addWin(slotOfSeat[winner], end.score(index), end.delta(winner), phase);
          toRiichi |= riichi(view, winner);
          toHigh |= childRon(end.score(index)) >= HIGH_RON;
          cheapChild |= winner != dealer && childRon(end.score(index)) <= CHEAP_RON;
        }
        if (dealerRiichi && loser != dealer && cheapChild) {
          add(loserSlot, Count.CHEAP_CHILD_DEAL_INS, 1);
        }
        if (toRiichi) {
          add(loserSlot, Count.DEAL_INS_TO_RIICHI, 1);
        }
        if (toHigh) {
          add(loserSlot, Count.HIGH_DEAL_INS, 1);
        }
      }
      case EXHAUSTIVE -> {
        boolean soleNoten = Integer.bitCount(outcome.tenpaiMask()) == seats - 1;
        for (int seat = 0; seat < seats; seat++) {
          add(slotOfSeat[seat], Count.DRAWS, 1);
          if (soleNoten && (outcome.tenpaiMask() & 1 << seat) == 0) {
            add(slotOfSeat[seat], Count.SOLE_NOTENS, 1);
          }
          if ((outcome.tenpaiMask() & 1 << seat) != 0) {
            add(slotOfSeat[seat], Count.TENPAI_AT_DRAW, 1);
          }
        }
      }
      case ABORTIVE -> {}
    }
  }

  /**
   * ほかの内訳を足す。
   *
   * @param other スロットの数が同じ内訳
   */
  public void add(PlayStats other) {
    if (other.slots != slots) {
      throw new IllegalArgumentException(
          "Play stats of " + other.slots + " slots added to " + slots);
    }
    for (int index = 0; index < counts.length; index++) {
      counts[index] += other.counts[index];
    }
  }

  /** 全ての数を 0 に戻す。 */
  public void clear() {
    Arrays.fill(counts, 0);
  }

  /** @return 列の数（スロットの数 × 数の種類の数） */
  public int columns() {
    return counts.length;
  }

  /** 全ての数を、スロットの順、スロットの中は数の種類の順に、それぞれ前にタブを付けて行に足す（決闘の games.tsv の列）。 */
  public void appendTo(StringBuilder line) {
    for (long count : counts) {
      line.append('\t').append(count);
    }
  }

  /**
   * {@link #appendTo} と同じ順に並べた数を足す。
   *
   * @param columns 数（{@link #columns} 個）
   * @throws IllegalArgumentException 数の個数が合わないとき
   */
  public void addColumns(long[] columns) {
    if (columns.length != counts.length) {
      throw new IllegalArgumentException(
          "Play stats have " + counts.length + " columns, not " + columns.length);
    }
    for (int index = 0; index < counts.length; index++) {
      counts[index] += columns[index];
    }
  }

  /** @return そのスロットの席で打った局の数（席ごとに数えた局の和） */
  public long seatHands(int slot) {
    return get(slot, Count.HANDS);
  }

  /** @return そのスロットの率（1 席・1 局あたり。局が無ければ 0） */
  public Rates rates(int slot) {
    double hands = Math.max(1, get(slot, Count.HANDS));
    return new Rates(
        get(slot, Count.WINS) / hands,
        get(slot, Count.DEAL_INS) / hands,
        get(slot, Count.RIICHI_HANDS) / hands,
        get(slot, Count.OPEN_HANDS) / hands,
        get(slot, Count.NUKIS) / hands);
  }

  /** @return そのスロットの和了のうち、その役を含む和了の割合（役の名前ごと、役の順。1 度も出ていない役は含めない） */
  public Map<String, Double> yakuShares(int slot) {
    double wins = Math.max(1, get(slot, Count.WINS));
    Map<String, Double> shares = new LinkedHashMap<>();
    for (ScoringYaku yaku : YAKU) {
      long count = counts[slot * SLOT_COLUMNS + COUNTS + yaku.ordinal()];
      if (count > 0) {
        shares.put(yaku.name(), count / wins);
      }
    }
    return shares;
  }

  /**
   * @return そのスロットの、和了の巡目の段階（early・mid・late）ごとの 1 席・1 局あたりの和了率（{@code <段階>WinRate}）と、和了 1 回
   *     あたりの平均の翻（{@code <段階>Han}）・点の増減（{@code <段階>Points}）
   */
  public Map<String, Double> phases(int slot) {
    double hands = Math.max(1, get(slot, Count.HANDS));
    int base = slot * SLOT_COLUMNS;
    Map<String, Double> values = new LinkedHashMap<>();
    for (int phase = 0; phase < PHASES.length; phase++) {
      long wins = counts[base + Count.WINS_EARLY.ordinal() + phase];
      double perWin = Math.max(1, wins);
      values.put(PHASES[phase] + "WinRate", wins / hands);
      values.put(PHASES[phase] + "Han", counts[base + Count.HAN_EARLY.ordinal() + phase] / perWin);
      values.put(
          PHASES[phase] + "Points", counts[base + Count.WIN_POINTS_EARLY.ordinal() + phase] / perWin);
    }
    return values;
  }

  /**
   * @return そのスロットの打ち方の割合: 和了のうち安い和了（{@code cheapWinShare}、子のロンに直して 2000 点以下）と高い和了
   *     （{@code highWinShare}、5200 点以上）の割合、1 局あたりに高い手へ放銃した割合（{@code highDealInRate}）、流局のうち聴牌
   *     していた割合（{@code drawTenpaiRate}）。1 局あたりの、1400 点以上・2100 点以上失った割合（{@code loss1400Rate}・
   *     {@code loss2100Rate}。立直の供託と罰符も含む）、一人だけノーテンで流局した割合（{@code soleNotenRate}）、打牌を親に鳴かれた
   *     割合（{@code dealerFeedRate}）。親が立直した子の局のうち、子の安い手（子のロン 2000 点以下）に放銃した割合
   *     （{@code cheapChildDealInRate}。差し込みを含む）
   */
  public Map<String, Double> style(int slot) {
    double wins = Math.max(1, get(slot, Count.WINS));
    double hands = Math.max(1, get(slot, Count.HANDS));
    double draws = Math.max(1, get(slot, Count.DRAWS));
    Map<String, Double> values = new LinkedHashMap<>();
    values.put("cheapWinShare", get(slot, Count.CHEAP_WINS) / wins);
    values.put("highWinShare", get(slot, Count.HIGH_WINS) / wins);
    values.put("highDealInRate", get(slot, Count.HIGH_DEAL_INS) / hands);
    values.put("drawTenpaiRate", get(slot, Count.TENPAI_AT_DRAW) / draws);
    values.put("loss1400Rate", get(slot, Count.LOSSES_1400) / hands);
    values.put("loss2100Rate", get(slot, Count.LOSSES_2100) / hands);
    values.put("soleNotenRate", get(slot, Count.SOLE_NOTENS) / hands);
    values.put("dealerFeedRate", get(slot, Count.DEALER_FEEDS) / hands);
    values.put(
        "cheapChildDealInRate",
        get(slot, Count.CHEAP_CHILD_DEAL_INS)
            / Math.max(1.0, get(slot, Count.DEALER_RIICHI_HANDS)));
    return values;
  }

  /**
   * 1 席・1 局あたりの率。
   *
   * @param win 和了
   * @param dealIn 放銃
   * @param riichi 立直した局
   * @param open 鳴いた局（暗槓だけの局は数えない）
   * @param nuki 抜いた北
   */
  public record Rates(double win, double dealIn, double riichi, double open, double nuki) {

    /** @return この率 − ほかの率 */
    public Rates minus(Rates other) {
      return new Rates(
          win - other.win,
          dealIn - other.dealIn,
          riichi - other.riichi,
          open - other.open,
          nuki - other.nuki);
    }
  }

  private void add(int slot, Count count, long amount) {
    counts[slot * SLOT_COLUMNS + count.ordinal()] += amount;
  }

  private static int childRon(WinScore score) {
    return ScoreMath.ron(score.base(), false);
  }

  /**
   * 和了 1 回を、和了の数と点、巡目の段階ごとの数・翻・点、安い・高い和了の数、役ごとの数に足す。役満は 1 倍につき 13 翻と
   * 数える。
   */
  private void addWin(int slot, WinScore score, int points, int phase) {
    add(slot, Count.WINS, 1);
    add(slot, Count.WIN_POINTS, points);
    int base = slot * SLOT_COLUMNS;
    counts[base + Count.WINS_EARLY.ordinal() + phase]++;
    counts[base + Count.HAN_EARLY.ordinal() + phase] +=
        score.yakuman() > 0 ? YAKUMAN_HAN * score.yakuman() : score.han();
    counts[base + Count.WIN_POINTS_EARLY.ordinal() + phase] += points;
    int value = childRon(score);
    add(slot, Count.CHEAP_WINS, value <= CHEAP_RON ? 1 : 0);
    add(slot, Count.HIGH_WINS, value >= HIGH_RON ? 1 : 0);
    for (long bits = score.yaku(); bits != 0; bits &= bits - 1) {
      counts[base + COUNTS + Long.numberOfTrailingZeros(bits)]++;
    }
  }

  private long get(int slot, Count count) {
    return counts[slot * SLOT_COLUMNS + count.ordinal()];
  }

  private static boolean riichi(SeatView view, int seat) {
    return view.riichi(seat) != RiichiState.NONE;
  }

  /** 全ての立直者の現物か（どの立直者の河にもある牌種か）。 */
  private static boolean safe(SeatView view, int threats, int kind) {
    for (int seat = 0; seat < view.variant().seats(); seat++) {
      if ((threats & (1 << seat)) != 0 && !Tiles.contains(view.riverKinds(seat), kind)) {
        return false;
      }
    }
    return true;
  }
}
