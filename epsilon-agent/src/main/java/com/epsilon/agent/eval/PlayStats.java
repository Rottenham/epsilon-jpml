package com.epsilon.agent.eval;

import com.epsilon.agent.facts.SafetyClass;
import com.epsilon.mahjong.action.Action;
import com.epsilon.mahjong.action.Meld;
import com.epsilon.mahjong.engine.Decisions;
import com.epsilon.mahjong.engine.EventKind;
import com.epsilon.mahjong.engine.EventLog;
import com.epsilon.mahjong.engine.FullView;
import com.epsilon.mahjong.engine.RoundEnd;
import com.epsilon.mahjong.engine.SeatView;
import com.epsilon.mahjong.engine.TurnEvent;
import com.epsilon.mahjong.rules.EndKind;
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
 * 鳴いた手（暗槓だけの手は門前と数える）の和了は、数・点・役ごとの数を別にも数える（門前の和了は全体との差）。
 *
 * <p>役牌の鳴きも数える。門前で純手牌に役牌がちょうど 2 枚あるとき、その牌が他家から出てポンできる場面のうち、対子になってから 1 回目の場面（それより前に出た牌は
 * 数えない）でポンしたか、1 回目を見送った後の 2 回目の場面でポンしたか（ロンした場面は数えない）。手を開く最初の鳴きのうち、役牌の面子を作らず、鳴いた後の
 * 純手牌の役牌が対子 1 つだけ（ほかの役牌の対子も刻子も無い）の鳴き（後付け）。
 *
 * <p>大きい失点（1400 点以上・2100 点以上）は、その局の終わり方で原因に分けて数える: 自分の放銃（うち親への放銃。ダブロンで親が
 * 含まれれば親）、親のツモ、子のツモ、流局でノーテン（うち一人だけノーテン）。どれにも当たらない失点（流し満貫や包など）は、
 * 大きい失点の数との差。子の席で受けた親のツモは、点に依らず数える。
 *
 * <p>絞りは局末に公開イベントの記録から数える。自分の打牌の数と、そのうち鳴かれた打牌を、鳴きの種類で 4 つに分ける: 字牌のポン・
 * 大明槓で鳴いた席の役牌（三元牌・鳴いた席の自風・場風）、それ以外の字牌のポン・大明槓、チー（下家）、数牌のポン・大明槓。同じ
 * 分け方で、鳴いたのが親のときと、鳴く前に親が既に暗槓でない副露を持っていたときも数える。降りの打牌は、自分は立直しておらず
 * 他家の立直があり、打った牌が全ての立直者の河にある（現物）打牌とし、そのうち子・親に鳴かれた数を数える（聴牌かどうかは見ない）。
 *
 * <p>立直への守備は、手の状態の表で数える。状態は、暗槓でない副露の数（0・1・2・3 以上）× 聴牌か × 手にある全ての立直者への安全牌
 * （その立直者の河にある種類か、立直の成立後に誰かが打った種類）の枚数（0・1・2 以上）。自分が立直しておらず他家の立直がある最初の
 * 打牌の判断（局ごと・席ごとに 1 回）で、そのときの 14 枚の状態（聴牌は 1 枚打てば聴牌になること）を数え、その局に立直者へ放銃したら
 * 同じ状態を放銃の表にも数える。放銃は、自分の最後の打牌の判断の状態（聴牌はその打牌の後に聴牌か。立直者がいなければ安全牌は 0 枚）
 * で、立直者への放銃（ダブロンなら誰かが立直）とそれ以外の放銃に分けて数える。自分が立直中の立直者への放銃は別に数える。
 *
 * <p>押し引きは、自分が立直しておらず他家の立直がある打牌の判断ごとに、打つ前の 14 枚の状態（1 枚打って届く最小の向聴 0・1・2・3 以上 ×
 * 暗槓でない副露があるか × 同じ安全牌の枚数）で数える。安全牌でない打牌を押しとし、その打牌で立直者へ放銃したか、打った後も聴牌か
 * （聴牌を保つ打牌とそのうちの押し・放銃）も数える。
 *
 * <p>危険度は、同じ打牌の判断ごとに、立直者ごとの牌の安全度の区分（{@link SafetyClass}）で数える。打った牌と、最も安全な合法の打牌
 * （区分の参考の放銃率の立直者についての和が最小の牌。同じなら打った牌）の区分を、向聴 × 副露があるかの区分ごとに（判断 × 立直者）の
 * 数で数え、打った牌がその立直者に放銃されたら、その区分も数える。区分ごとの放銃率は後から全ての判断で求め、平均の危険度と、打った牌と
 * 最も安全な牌の危険度の差（余計な危険度）を出す。最も安全な牌より参考の放銃率が高い牌を打った判断の数も数える。
 *
 * <p>同じ打牌の判断ごとに、危険の段階（{@link SafetyClass.Risk}。牌の段階は立直者ごとの段階の最大）で、合法の打牌のうち最も低い段階 ×
 * 打った牌の段階を、14 枚の向聴（0・1・2・3 以上）ごとに数え、そのうち打った牌で立直者へ放銃した判断も数える（現物があるのに危険な牌を
 * 打ったか）。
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
    CHEAP_CHILD_DEAL_INS,
    OPEN_WINS,
    OPEN_WIN_POINTS,
    YAKUHAI_PON_CHANCES,
    YAKUHAI_PONS,
    YAKUHAI_SECOND_CHANCES,
    YAKUHAI_SECOND_PONS,
    FIRST_CALLS,
    ATOZUKE_CALLS,
    LOSS_1400_DEAL_INS,
    LOSS_1400_DEALER_DEAL_INS,
    LOSS_1400_DEALER_TSUMOS,
    LOSS_1400_CHILD_TSUMOS,
    LOSS_1400_NOTENS,
    LOSS_1400_SOLE_NOTENS,
    LOSS_2100_DEAL_INS,
    LOSS_2100_DEALER_DEAL_INS,
    LOSS_2100_DEALER_TSUMOS,
    LOSS_2100_CHILD_TSUMOS,
    LOSS_2100_NOTENS,
    LOSS_2100_SOLE_NOTENS,
    DEALER_TSUMOS_SUFFERED,
    DISCARDS,
    FED_YAKUHAI_PONS,
    FED_HONOR_PONS,
    FED_CHIS,
    FED_NUMBER_PONS,
    DEALER_FED_YAKUHAI_PONS,
    DEALER_FED_HONOR_PONS,
    DEALER_FED_CHIS,
    DEALER_FED_NUMBER_PONS,
    OPEN_DEALER_FED_YAKUHAI_PONS,
    OPEN_DEALER_FED_HONOR_PONS,
    OPEN_DEALER_FED_CHIS,
    OPEN_DEALER_FED_NUMBER_PONS,
    FOLD_DISCARDS,
    FOLD_CHILD_FEEDS,
    FOLD_DEALER_FEEDS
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
  private static final int[] LOSS_LEVELS = {LOSS_1400, LOSS_2100};
  private static final int LOSS_SOURCES =
      Count.LOSS_2100_DEAL_INS.ordinal() - Count.LOSS_1400_DEAL_INS.ordinal();
  private static final int FEED_KINDS =
      Count.DEALER_FED_YAKUHAI_PONS.ordinal() - Count.FED_YAKUHAI_PONS.ordinal();
  private static final int YAKUMAN_HAN = 13;
  private static final int MAX_SEATS = 4;
  private static final int COUNTS = Count.values().length;
  private static final ScoringYaku[] YAKU = ScoringYaku.values();
  private static final int OPEN_YAKU = COUNTS + YAKU.length;
  private static final int MELD_STATES = 4;
  private static final int SAFE_STATES = 3;

  /** 立直への守備の表の大きさ（副露の数 × 聴牌か × 安全牌の枚数）。 */
  private static final int STATES = MELD_STATES * 2 * SAFE_STATES;

  /** スロットの列の中の立直への守備の表の位置: 立直を受けた局、そのうち立直者へ放銃した局、立直者への放銃、それ以外の放銃、自分が立直中の立直者への放銃（1 列）。 */
  private static final int FACED = OPEN_YAKU + YAKU.length;

  private static final int FACED_DEALT = FACED + STATES;
  private static final int RIICHI_DEAL_INS = FACED_DEALT + STATES;
  private static final int DAMA_DEAL_INS = RIICHI_DEAL_INS + STATES;
  private static final int DEAL_INS_IN_RIICHI = DAMA_DEAL_INS + STATES;

  /** 立直を受けた打牌ごとの表の数え方。聴牌を保つ打牌は、打った後の 13 枚で聴牌の打牌。 */
  private enum Push {
    DECISIONS,
    PUSHES,
    DEAL_INS,
    TENPAI_KEPT,
    TENPAI_KEPT_PUSHES,
    TENPAI_KEPT_DEAL_INS
  }

  /** 立直を受けた打牌の表の大きさ（14 枚の向聴 0・1・2・3 以上 × 副露があるか × 安全牌の枚数）。 */
  private static final int PUSH_STATES = HeldHand.BUCKETS * SAFE_STATES;

  /** スロットの列の中の立直を受けた打牌の表の位置。{@link Push} の順に、それぞれ状態の順に並ぶ。 */
  private static final int PUSH = DEAL_INS_IN_RIICHI + 1;

  /** 危険度の表の数え方（どれも 判断 × 立直者 の数）: 打った牌の区分、最も安全な打牌の区分、打った牌がその立直者に放銃された区分。 */
  private enum Danger {
    CHOSEN,
    SAFEST,
    RONNED
  }

  private static final int CLASSES = SafetyClass.values().length;
  private static final int DANGER_CELLS = HeldHand.BUCKETS * CLASSES;

  /** スロットの列の中の危険度の表の位置。{@link Danger} の順に、手の区分 × 安全度の区分の順に並ぶ。続けて、手の区分ごとの余計な危険度のある判断の数。 */
  private static final int DANGER = PUSH + Push.values().length * PUSH_STATES;

  private static final int EXCESS = DANGER + Danger.values().length * DANGER_CELLS;
  private static final int RISKS = SafetyClass.Risk.values().length;

  /** 共起の表の大きさ（14 枚の向聴 × 最も低い段階 × 打った牌の段階）。 */
  private static final int JOINT_CELLS = HeldHand.SHANTEN_STATES * RISKS * RISKS;

  /** スロットの列の中の共起の表の位置: 判断の数、そのうち立直者へ放銃した数の順。 */
  private static final int JOINT = EXCESS + HeldHand.BUCKETS;

  private static final int SLOT_COLUMNS = JOINT + 2 * JOINT_CELLS;
  private static final int NO_STATE = -1;
  private static final int IN_RIICHI = -2;

  private final int slots;

  /** 添字は [スロット × スロットの列の数 ＋ 数の種類]。数の種類の後ろに、全ての和了の役の数、鳴いた手の和了の役の数の順に、それぞれ役の順に並ぶ。 */
  private final long[] counts;

  /** 局の中で、席が対子の役牌のポンを見送った回数（添字は [席 × 牌の種類の数 ＋ 牌の種類]）。局末に 0 に戻す。 */
  private final byte[] passedPons = new byte[MAX_SEATS * Tiles.KINDS];

  /** 局の中で、席が立直を受けた最初の打牌の判断の状態と、最後の打牌の判断の状態（立直中は IN_RIICHI）。局末に NO_STATE に戻す。 */
  private final int[] facedStates = new int[MAX_SEATS];

  private final int[] lastStates = new int[MAX_SEATS];

  /** 局の中で、席の最後の打牌の判断が立直を受けた打牌なら、その状態 × 2 ＋ 聴牌を保ったか。それ以外は NO_STATE。局末に NO_STATE に戻す。 */
  private final int[] lastPushes = new int[MAX_SEATS];

  /** 席の最後の立直を受けた打牌の、立直者ごとの安全度の区分（添字は [席 × 席の数の上限 ＋ 立直者]）。lastPushes が 0 以上の間だけ読む。 */
  private final byte[] lastClasses = new byte[MAX_SEATS * MAX_SEATS];

  /** 席の最後の立直を受けた打牌の、共起の表の位置。lastPushes が 0 以上の間だけ読む。 */
  private final int[] lastJoints = new int[MAX_SEATS];

  private final HeldHand hand = new HeldHand();

  /** @param slots 卓のスロットの数（1 以上） */
  public PlayStats(int slots) {
    if (slots < 1) {
      throw new IllegalArgumentException("Play stats count at least one slot: " + slots);
    }
    this.slots = slots;
    counts = new long[slots * SLOT_COLUMNS];
    resetStates();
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
    int player = decisions.seat(decision);
    if (riichi(view, player)) {
      lastStates[player] = IN_RIICHI;
      lastPushes[player] = NO_STATE;
    }
    int n = decisions.legalCount(decision);
    if (n < 2) {
      return;
    }
    int seats = view.variant().seats();
    int slot = slotOfSeat[player];
    boolean canCall = false;
    boolean canRiichi = false;
    long discardKinds = 0;
    int ponTile = -1;
    for (int index = 0; index < n; index++) {
      Action legal = Action.of(decisions.legal(decision, index));
      switch (legal.type()) {
        case CHI -> canCall = true;
        case PON -> {
          canCall = true;
          ponTile = legal.tile();
        }
        case RIICHI_DAHAI -> canRiichi = true;
        case DAHAI -> discardKinds |= Tiles.bit(legal.tile());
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
    boolean closed = !open(view, player);
    if (closed
        && ponTile >= 0
        && action.type() != Action.Type.RON_AGARI
        && view.count(ponTile) == 2
        && yakuhai(view, player, ponTile)) {
      int key = player * Tiles.KINDS + ponTile;
      long pon = action.type() == Action.Type.PON ? 1 : 0;
      if (passedPons[key] == 0) {
        add(slot, Count.YAKUHAI_PON_CHANCES, 1);
        add(slot, Count.YAKUHAI_PONS, pon);
      } else if (passedPons[key] == 1) {
        add(slot, Count.YAKUHAI_SECOND_CHANCES, 1);
        add(slot, Count.YAKUHAI_SECOND_PONS, pon);
      }
      if (pon == 0) {
        passedPons[key]++;
      }
    }
    if (call && closed) {
      add(slot, Count.FIRST_CALLS, 1);
      boolean yakuhaiMeld = action.type() != Action.Type.CHI && yakuhai(view, player, action.tile());
      add(slot, Count.ATOZUKE_CALLS, !yakuhaiMeld && singleYakuhaiPair(view, player) ? 1 : 0);
    }
    if (discardKinds == 0 || riichi(view, player)) {
      return;
    }
    int threats = 0;
    for (int seat = 0; seat < seats; seat++) {
      if (seat != player && riichi(view, seat)) {
        threats |= 1 << seat;
      }
    }
    boolean discard =
        action.type() == Action.Type.DAHAI || action.type() == Action.Type.RIICHI_DAHAI;
    lastPushes[player] = NO_STATE;
    if (discard) {
      lastStates[player] = defenceState(view, player, threats, action.tile());
    }
    if (threats == 0) {
      return;
    }
    if (discard) {
      countPush(slot, view, player, threats, action.tile(), discardKinds);
    }
    if (facedStates[player] == NO_STATE) {
      facedStates[player] = defenceState(view, player, threats, NO_STATE);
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
    if (discard && safe(view, threats, action.tile())) {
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
    boolean soleNoten =
        outcome.kind() == EndKind.EXHAUSTIVE
            && Integer.bitCount(outcome.tenpaiMask()) == seats - 1;
    boolean dealerRon = false;
    for (int index = 0; outcome.kind() == EndKind.RON && index < outcome.winnerCount(); index++) {
      dealerRon |= outcome.winner(index) == dealer;
    }
    int openSeats = 0;
    for (int seat = 0; seat < seats; seat++) {
      int slot = slotOfSeat[seat];
      add(slot, Count.HANDS, 1);
      add(slot, Count.NET_POINTS, end.delta(seat));
      add(slot, Count.LOSSES_1400, end.delta(seat) <= LOSS_1400 ? 1 : 0);
      add(slot, Count.LOSSES_2100, end.delta(seat) <= LOSS_2100 ? 1 : 0);
      int lossSources =
          switch (outcome.kind()) {
            case RON ->
                seat != outcome.loser()
                    ? 0
                    : lossBit(Count.LOSS_1400_DEAL_INS)
                        | (dealerRon ? lossBit(Count.LOSS_1400_DEALER_DEAL_INS) : 0);
            case TSUMO ->
                seat == outcome.winner(0)
                    ? 0
                    : lossBit(
                        outcome.winner(0) == dealer
                            ? Count.LOSS_1400_DEALER_TSUMOS
                            : Count.LOSS_1400_CHILD_TSUMOS);
            case EXHAUSTIVE ->
                outcome.nagashiMask() != 0 || (outcome.tenpaiMask() & 1 << seat) != 0
                    ? 0
                    : lossBit(Count.LOSS_1400_NOTENS)
                        | (soleNoten ? lossBit(Count.LOSS_1400_SOLE_NOTENS) : 0);
            case ABORTIVE -> 0;
          };
      for (int level = 0; level < LOSS_LEVELS.length; level++) {
        for (int bits = end.delta(seat) <= LOSS_LEVELS[level] ? lossSources : 0;
            bits != 0;
            bits &= bits - 1) {
          counts[slot * SLOT_COLUMNS
                  + Count.LOSS_1400_DEAL_INS.ordinal()
                  + level * LOSS_SOURCES
                  + Integer.numberOfTrailingZeros(bits)]++;
        }
      }
      if (seat != dealer && (lossSources & lossBit(Count.LOSS_1400_DEALER_TSUMOS)) != 0) {
        add(slot, Count.DEALER_TSUMOS_SUFFERED, 1);
      }
      add(slot, Count.DEALER_RIICHI_HANDS, dealerRiichi && seat != dealer ? 1 : 0);
      if (riichi(view, seat)) {
        add(slot, Count.RIICHI_HANDS, 1);
      }
      if (open(view, seat)) {
        add(slot, Count.OPEN_HANDS, 1);
        openSeats |= 1 << seat;
      }
    }
    Arrays.fill(passedPons, (byte) 0);
    EventLog log = view.events();
    int[] openMelds = new int[seats];
    long[] rivers = new long[seats];
    int riichiSeats = 0;
    for (int event = 0; event < log.size(); event++) {
      int seat = log.seat(event);
      if (log.kind(event) == EventKind.MELD) {
        openMelds[seat] += Meld.of(log.meld(event)).type() == Meld.Type.ANKAN ? 0 : 1;
      }
      if (log.kind(event) != EventKind.DISCARD) {
        continue;
      }
      int kind = log.tile(event);
      int slot = slotOfSeat[seat];
      int threats = riichiSeats & ~(1 << seat);
      boolean folding = threats != 0 && threats == riichiSeats;
      for (int threat = threats; threat != 0; threat &= threat - 1) {
        folding &= Tiles.contains(rivers[Integer.numberOfTrailingZeros(threat)], kind);
      }
      add(slot, Count.DISCARDS, 1);
      add(slot, Count.FOLD_DISCARDS, folding ? 1 : 0);
      int caller = log.calledBy(event);
      if (caller != EventLog.NONE) {
        Count feed =
            Meld.of(log.meld(event + 1)).type() == Meld.Type.CHI
                ? Count.FED_CHIS
                : kind < Tiles.TON
                    ? Count.FED_NUMBER_PONS
                    : yakuhai(view, caller, kind) ? Count.FED_YAKUHAI_PONS : Count.FED_HONOR_PONS;
        int fed = slot * SLOT_COLUMNS + feed.ordinal();
        counts[fed]++;
        if (caller == dealer) {
          counts[fed + FEED_KINDS]++;
          counts[fed + 2 * FEED_KINDS] += openMelds[dealer] > 0 ? 1 : 0;
        }
        if (folding) {
          add(slot, caller == dealer ? Count.FOLD_DEALER_FEEDS : Count.FOLD_CHILD_FEEDS, 1);
        }
      }
      rivers[seat] |= 1L << kind;
      riichiSeats |= log.riichi(event) ? 1 << seat : 0;
    }
    int turn =(full.variant().liveWall() - view.liveLeft()) / seats;
    int phase = Math.min(PHASES.length - 1, turn / TURNS_PER_PHASE);
    int riichiLoser = NO_STATE;
    switch (outcome.kind()) {
      case TSUMO -> {
        int winner = outcome.winner(0);
        int slot = slotOfSeat[winner];
        add(slot, Count.TSUMO, 1);
        addWin(slot, end.score(0), end.delta(winner), phase, (openSeats >> winner & 1) != 0);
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
          addWin(
              slotOfSeat[winner],
              end.score(index),
              end.delta(winner),
              phase,
              (openSeats >> winner & 1) != 0);
          toRiichi |= riichi(view, winner);
          toHigh |= childRon(end.score(index)) >= HIGH_RON;
          cheapChild |= winner != dealer && childRon(end.score(index)) <= CHEAP_RON;
        }
        if (dealerRiichi && loser != dealer && cheapChild) {
          add(loserSlot, Count.CHEAP_CHILD_DEAL_INS, 1);
        }
        if (toRiichi) {
          add(loserSlot, Count.DEAL_INS_TO_RIICHI, 1);
          riichiLoser = loser;
        }
        int state = lastStates[loser];
        if (toRiichi && state == IN_RIICHI) {
          counts[loserSlot * SLOT_COLUMNS + DEAL_INS_IN_RIICHI]++;
        } else if (state >= 0) {
          counts[loserSlot * SLOT_COLUMNS + (toRiichi ? RIICHI_DEAL_INS : DAMA_DEAL_INS) + state]++;
        }
        int push = lastPushes[loser];
        if (toRiichi && push >= 0) {
          int base = loserSlot * SLOT_COLUMNS + PUSH + push / 2;
          counts[base + Push.DEAL_INS.ordinal() * PUSH_STATES]++;
          counts[base + Push.TENPAI_KEPT_DEAL_INS.ordinal() * PUSH_STATES] += push % 2;
          int ronned =
              loserSlot * SLOT_COLUMNS
                  + DANGER
                  + Danger.RONNED.ordinal() * DANGER_CELLS
                  + push / 2 / SAFE_STATES * CLASSES;
          counts[loserSlot * SLOT_COLUMNS + JOINT + JOINT_CELLS + lastJoints[loser]]++;
          for (int index = 0; index < outcome.winnerCount(); index++) {
            int winner = outcome.winner(index);
            if (riichi(view, winner)) {
              counts[ronned + lastClasses[loser * MAX_SEATS + winner]]++;
            }
          }
        }
        if (toHigh) {
          add(loserSlot, Count.HIGH_DEAL_INS, 1);
        }
      }
      case EXHAUSTIVE -> {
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
    for (int seat = 0; seat < seats; seat++) {
      int state = facedStates[seat];
      if (state >= 0) {
        int base = slotOfSeat[seat] * SLOT_COLUMNS + state;
        counts[base + FACED]++;
        counts[base + FACED_DEALT] += seat == riichiLoser ? 1 : 0;
      }
    }
    resetStates();
  }

  private void resetStates() {
    Arrays.fill(facedStates, NO_STATE);
    Arrays.fill(lastStates, NO_STATE);
    Arrays.fill(lastPushes, NO_STATE);
  }

  /**
   * 立直への守備の表の中での手の状態の位置。
   *
   * @param threats 立直者の席のビット（無ければ安全牌は 0 枚）
   * @param discarded 打つ牌の種類（打った後の 13 枚で聴牌かを見る）。NO_STATE なら 14 枚で、1 枚打てば聴牌になるかを見る
   */
  private int defenceState(SeatView view, int seat, int threats, int discarded) {
    int openMelds = hand.load(view, seat);
    if (discarded >= 0) {
      hand.remove(discarded);
    }
    int tenpai = hand.shanten() <= 0 ? 1 : 0;
    return (Math.min(openMelds, MELD_STATES - 1) * 2 + tenpai) * SAFE_STATES
        + safeState(view, safeKinds(view, threats));
  }

  /**
   * 立直を受けた打牌を、打つ前の 14 枚の状態（向聴・副露があるか・安全牌の枚数）の表と危険度の表に数え、局末の放銃に備えて覚える。押しは安全牌でない打牌。
   *
   * @param threats 立直者の席のビット（1 つ以上）
   * @param discardKinds 合法の打牌の種類
   */
  private void countPush(
      int slot, SeatView view, int seat, int threats, int discarded, long discardKinds) {
    long safeKinds = safeKinds(view, threats);
    int bucket = hand.bucket(view, seat);
    hand.remove(discarded);
    int kept = hand.shanten() <= 0 ? 1 : 0;
    int pushed = Tiles.contains(safeKinds, discarded) ? 0 : 1;
    int state = bucket * SAFE_STATES + safeState(view, safeKinds);
    int base = slot * SLOT_COLUMNS + PUSH + state;
    counts[base + Push.DECISIONS.ordinal() * PUSH_STATES]++;
    counts[base + Push.PUSHES.ordinal() * PUSH_STATES] += pushed;
    counts[base + Push.TENPAI_KEPT.ordinal() * PUSH_STATES] += kept;
    counts[base + Push.TENPAI_KEPT_PUSHES.ordinal() * PUSH_STATES] += kept * pushed;
    lastPushes[seat] = state * 2 + kept;
    int safest = discarded;
    double least = reference(view, threats, discarded);
    int chosenRisk = risk(view, threats, discarded);
    int leastRisk = chosenRisk;
    for (long rest = discardKinds; rest != 0; rest &= rest - 1) {
      int kind = Long.numberOfTrailingZeros(rest);
      double danger = reference(view, threats, kind);
      if (danger < least) {
        least = danger;
        safest = kind;
      }
      leastRisk = Math.min(leastRisk, risk(view, threats, kind));
    }
    lastJoints[seat] = (bucket / 2 * RISKS + leastRisk) * RISKS + chosenRisk;
    counts[slot * SLOT_COLUMNS + JOINT + lastJoints[seat]]++;
    int danger = slot * SLOT_COLUMNS + DANGER + bucket * CLASSES;
    for (int threat = threats; threat != 0; threat &= threat - 1) {
      int riichiSeat = Integer.numberOfTrailingZeros(threat);
      SafetyClass chosen = safetyClass(view, riichiSeat, discarded);
      lastClasses[seat * MAX_SEATS + riichiSeat] = (byte) chosen.ordinal();
      counts[danger + Danger.CHOSEN.ordinal() * DANGER_CELLS + chosen.ordinal()]++;
      counts[danger + Danger.SAFEST.ordinal() * DANGER_CELLS + safetyClass(view, riichiSeat, safest).ordinal()]++;
    }
    counts[slot * SLOT_COLUMNS + EXCESS + bucket] += safest == discarded ? 0 : 1;
  }

  /** その種類の、立直者についての参考の放銃率（%）の和。 */
  private static double reference(SeatView view, int threats, int kind) {
    double sum = 0;
    for (int threat = threats; threat != 0; threat &= threat - 1) {
      sum += safetyClass(view, Integer.numberOfTrailingZeros(threat), kind).reference;
    }
    return sum;
  }

  /** その種類の、立直者についての危険の段階の最大。 */
  private static int risk(SeatView view, int threats, int kind) {
    int risk = 0;
    for (int threat = threats; threat != 0; threat &= threat - 1) {
      risk = Math.max(risk, safetyClass(view, Integer.numberOfTrailingZeros(threat), kind).risk.ordinal());
    }
    return risk;
  }

  /** 立直者に対するその種類の安全度の区分。見えない枚数は、牌の数から見えている枚数と自分の純手牌を引いたもの。 */
  private static SafetyClass safetyClass(SeatView view, int riichiSeat, int kind) {
    return SafetyClass.of(
        kind,
        view.riverKinds(riichiSeat),
        view.riichiSafe(riichiSeat),
        each -> view.variant().tiles().copies(each) - view.visible(each) - view.count(each));
  }

  /** 全ての立直者への安全牌（その立直者の河にある種類か、立直の成立後に誰かが打った種類）の種類の集合。立直者がいなければ空。 */
  private static long safeKinds(SeatView view, int threats) {
    long safeKinds = threats == 0 ? 0 : -1L;
    for (int threat = threats; threat != 0; threat &= threat - 1) {
      int riichiSeat = Integer.numberOfTrailingZeros(threat);
      safeKinds &= view.riverKinds(riichiSeat) | view.riichiSafe(riichiSeat);
    }
    return safeKinds;
  }

  /** 純手牌にある安全牌の枚数の段階（0・1・2 以上）。 */
  private static int safeState(SeatView view, long safeKinds) {
    int safeTiles = 0;
    for (int kind = 0; kind < Tiles.KINDS; kind++) {
      safeTiles += Tiles.contains(safeKinds, kind) ? view.count(kind) : 0;
    }
    return Math.min(safeTiles, SAFE_STATES - 1);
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
    Arrays.fill(passedPons, (byte) 0);
    resetStates();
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
    return yakuShares(slot, COUNTS, Count.WINS);
  }

  /** @return そのスロットの鳴いた手の和了のうち、その役を含む和了の割合（{@link #yakuShares} と同じ形） */
  public Map<String, Double> openYakuShares(int slot) {
    return yakuShares(slot, OPEN_YAKU, Count.OPEN_WINS);
  }

  private Map<String, Double> yakuShares(int slot, int firstYaku, Count wins) {
    double perWin = Math.max(1, get(slot, wins));
    Map<String, Double> shares = new LinkedHashMap<>();
    for (ScoringYaku yaku : YAKU) {
      long count = counts[slot * SLOT_COLUMNS + firstYaku + yaku.ordinal()];
      if (count > 0) {
        shares.put(yaku.name(), count / perWin);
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
   *     （{@code highWinShare}、5200 点以上）の割合、1 局あたりの高い和了（{@code highWinRate}）、1 局あたりに高い手へ放銃した割合（{@code highDealInRate}）、流局のうち聴牌
   *     していた割合（{@code drawTenpaiRate}）。1 局あたりの、1400 点以上・2100 点以上失った割合（{@code loss1400Rate}・
   *     {@code loss2100Rate}。立直の供託と罰符も含む）、一人だけノーテンで流局した割合（{@code soleNotenRate}）、打牌を親に鳴かれた
   *     割合（{@code dealerFeedRate}）。親が立直した子の局のうち、子の安い手（子のロン 2000 点以下）に放銃した割合
   *     （{@code cheapChildDealInRate}。差し込みを含む）。鳴いた局・門前の局それぞれの和了率（{@code openWinRate}・{@code closedWinRate}）、
   *     和了のうち鳴いた手の割合（{@code openWinShare}）、和了 1 回あたりの点の増減（{@code openWinPoints}・{@code closedWinPoints}）。
   *     対子の役牌の 1 回目の場面のうち、そこでポンした割合（{@code yakuhaiPonRate}）と、見送って 2 回目の場面でポンした割合
   *     （{@code yakuhaiSecondPonRate}）、手を開く最初の
   *     鳴きのうち後付けの割合（{@code atozukeRate}）と 1 局あたりの後付けの割合（{@code atozukeHandRate}）
   */
  public Map<String, Double> style(int slot) {
    double wins = Math.max(1, get(slot, Count.WINS));
    double hands = Math.max(1, get(slot, Count.HANDS));
    double draws = Math.max(1, get(slot, Count.DRAWS));
    Map<String, Double> values = new LinkedHashMap<>();
    values.put("cheapWinShare", get(slot, Count.CHEAP_WINS) / wins);
    values.put("highWinShare", get(slot, Count.HIGH_WINS) / wins);
    values.put("highWinRate", get(slot, Count.HIGH_WINS) / hands);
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
    long openHands = get(slot, Count.OPEN_HANDS);
    long openWins = get(slot, Count.OPEN_WINS);
    long closedWins = get(slot, Count.WINS) - openWins;
    values.put("openWinRate", openWins / Math.max(1.0, openHands));
    values.put("closedWinRate", closedWins / Math.max(1.0, get(slot, Count.HANDS) - openHands));
    values.put("openWinShare", openWins / wins);
    values.put("openWinPoints", get(slot, Count.OPEN_WIN_POINTS) / Math.max(1.0, openWins));
    values.put(
        "closedWinPoints",
        (get(slot, Count.WIN_POINTS) - get(slot, Count.OPEN_WIN_POINTS))
            / Math.max(1.0, closedWins));
    values.put("yakuhaiPonRate", ratio(slot, Count.YAKUHAI_PONS, Count.YAKUHAI_PON_CHANCES));
    values.put("yakuhaiSecondPonRate", ratio(slot, Count.YAKUHAI_SECOND_PONS, Count.YAKUHAI_PON_CHANCES));
    values.put("atozukeRate", ratio(slot, Count.ATOZUKE_CALLS, Count.FIRST_CALLS));
    values.put("atozukeHandRate", ratio(slot, Count.ATOZUKE_CALLS, Count.HANDS));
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

  /** 1400 点以上の失点の原因の並びの中での、その原因の位置のビット。 */
  private static int lossBit(Count source) {
    return 1 << (source.ordinal() - Count.LOSS_1400_DEAL_INS.ordinal());
  }

  private static int childRon(WinScore score) {
    return ScoreMath.ron(score.base(), false);
  }

  /**
   * 和了 1 回を、和了の数と点、巡目の段階ごとの数・翻・点、安い・高い和了の数、役ごとの数に足す。鳴いた手の和了は、その数・点・
   * 役ごとの数にも足す。役満は 1 倍につき 13 翻と数える。
   */
  private void addWin(int slot, WinScore score, int points, int phase, boolean open) {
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
    if (open) {
      add(slot, Count.OPEN_WINS, 1);
      add(slot, Count.OPEN_WIN_POINTS, points);
    }
    for (long bits = score.yaku(); bits != 0; bits &= bits - 1) {
      counts[base + COUNTS + Long.numberOfTrailingZeros(bits)]++;
      if (open) {
        counts[base + OPEN_YAKU + Long.numberOfTrailingZeros(bits)]++;
      }
    }
  }

  private double ratio(int slot, Count part, Count whole) {
    return get(slot, part) / Math.max(1.0, get(slot, whole));
  }

  private long get(int slot, Count count) {
    return counts[slot * SLOT_COLUMNS + count.ordinal()];
  }

  /** 暗槓でない副露があるか。 */
  private static boolean open(SeatView view, int seat) {
    for (int meld = 0; meld < view.meldCount(seat); meld++) {
      if (Meld.of(view.meld(seat, meld)).type() != Meld.Type.ANKAN) {
        return true;
      }
    }
    return false;
  }

  /** その席の役牌（三元牌・自風・場風）か。 */
  private static boolean yakuhai(SeatView view, int seat, int kind) {
    return kind >= Tiles.HAKU
        || kind == view.variant().seatWind(view.round(), seat)
        || kind == view.variant().roundWind(view.round());
  }

  /** 純手牌の役牌が対子 1 つだけ（ほかの役牌の対子も刻子も無い）か。 */
  private static boolean singleYakuhaiPair(SeatView view, int seat) {
    int pairs = 0;
    for (int kind = Tiles.TON; kind < Tiles.KINDS; kind++) {
      if (yakuhai(view, seat, kind)) {
        int held = view.count(kind);
        if (held >= 3) {
          return false;
        }
        pairs += held == 2 ? 1 : 0;
      }
    }
    return pairs == 1;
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
