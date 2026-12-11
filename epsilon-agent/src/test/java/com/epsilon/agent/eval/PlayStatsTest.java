package com.epsilon.agent.eval;

import static com.epsilon.mahjong.rules.Variant.TENHOU_4P;

import com.epsilon.agent.facts.SafetyClass;
import com.epsilon.agent.observe.Observation;
import com.epsilon.agent.play.GameKey;
import com.epsilon.agent.play.GameObserver;
import com.epsilon.agent.play.TableLoop;
import com.epsilon.agent.play.TableSettings;
import com.epsilon.agent.policy.Evaluation;
import com.epsilon.agent.policy.InlinePolicy;
import com.epsilon.mahjong.action.Action;
import com.epsilon.mahjong.action.Meld;
import com.epsilon.mahjong.engine.Decisions;
import com.epsilon.mahjong.engine.FullView;
import com.epsilon.mahjong.engine.RoundEnd;
import com.epsilon.mahjong.engine.SeatView;
import com.epsilon.mahjong.rules.EndKind;
import com.epsilon.mahjong.rules.RoundOutcome;
import com.epsilon.mahjong.rules.ScoreMath;
import com.epsilon.mahjong.rules.TableState;
import com.epsilon.mahjong.rules.Variant;
import com.epsilon.mahjong.score.RiichiState;
import com.epsilon.mahjong.score.ScoringYaku;
import com.epsilon.mahjong.shape.HandShape;
import com.epsilon.mahjong.shape.ShapeAnalyzer;
import com.epsilon.mahjong.tile.Tiles;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.LongAdder;
import org.testng.Assert;
import org.testng.annotations.Test;

/**
 * 対局の集計のテスト。候補の局の数・和了率・放銃率・立直した局の割合・和了の役の割合・高い手への放銃率・流局の聴牌率・大きい失点・一人ノーテン・親に鳴かれた打牌と、鳴いた手の和了の数と役の割合、スロットごとの点の増減、鳴ける場面・鳴いた回数、立直できる場面・
 * 立直した回数、大きい失点の原因・打牌の数と鳴かれた打牌の内訳（局末の面子から）・降りの打牌とそれを鳴かれた数・立直への守備の表（立直を受けた手の状態と放銃したときの状態）は、観測のフックで数え直した値と一致する。
 */
public class PlayStatsTest {

  /** スロットごとに数え直す数と、{@link PlayStats#appendTo} の列でスロットの中の何番目に書かれるか。 */
  enum Column {
    NET_POINTS(11),
    CALL_CHANCES(15),
    CALLS_TAKEN(16),
    RIICHI_CHANCES(17),
    RIICHI_TAKEN(18),
    YAKUHAI_PON_CHANCES(40),
    YAKUHAI_PONS(41),
    YAKUHAI_SECOND_CHANCES(42),
    YAKUHAI_SECOND_PONS(43),
    FIRST_CALLS(44),
    ATOZUKE_CALLS(45),
    LOSS_1400_DEAL_INS(46),
    LOSS_1400_DEALER_DEAL_INS(47),
    LOSS_1400_DEALER_TSUMOS(48),
    LOSS_1400_CHILD_TSUMOS(49),
    LOSS_1400_NOTENS(50),
    LOSS_1400_SOLE_NOTENS(51),
    LOSS_2100_DEAL_INS(52),
    LOSS_2100_DEALER_DEAL_INS(53),
    LOSS_2100_DEALER_TSUMOS(54),
    LOSS_2100_CHILD_TSUMOS(55),
    LOSS_2100_NOTENS(56),
    LOSS_2100_SOLE_NOTENS(57),
    DEALER_TSUMOS_SUFFERED(58),
    DISCARDS(59),
    FED_YAKUHAI_PONS(60),
    FED_HONOR_PONS(61),
    FED_CHIS(62),
    FED_NUMBER_PONS(63),
    DEALER_FED_YAKUHAI_PONS(64),
    DEALER_FED_HONOR_PONS(65),
    DEALER_FED_CHIS(66),
    DEALER_FED_NUMBER_PONS(67),
    OPEN_DEALER_FED_YAKUHAI_PONS(68),
    OPEN_DEALER_FED_HONOR_PONS(69),
    OPEN_DEALER_FED_CHIS(70),
    OPEN_DEALER_FED_NUMBER_PONS(71),
    FOLD_DISCARDS(72),
    FOLD_CHILD_FEEDS(73),
    FOLD_DEALER_FEEDS(74);

    static final int COUNT = values().length;

    final int index;

    Column(int index) {
      this.index = index;
    }
  }

  /** 候補の席（牌山の番号を 4 で割った余り）について局の結果を、スロットごと（候補は 0、相手は 1）に点の増減と判断を数え直す。 */
  static final class Recount implements GameObserver {
    final LongAdder hands = new LongAdder(),
        wins = new LongAdder(),
        dealIns = new LongAdder(),
        riichi = new LongAdder(),
        highDealIns = new LongAdder(),
        draws = new LongAdder(),
        drawTenpai = new LongAdder(),
        losses2100 = new LongAdder(),
        soleNotens = new LongAdder(),
        dealerFeeds = new LongAdder();

    /** 添字は [スロット × 数の種類の数 ＋ 数の種類]。 */
    final AtomicLongArray columns = new AtomicLongArray(2 * Column.COUNT);

    /** スロットごとの和了の数と、役ごとにその役を含む和了の数（添字は [スロット × 役の数 ＋ 役]）。鳴いた手の和了だけのものも。 */
    final AtomicLongArray slotWins = new AtomicLongArray(2), openWins = new AtomicLongArray(2);

    /** 対局ごとに、最後の打牌が降り（他家の立直があり、自分は立直しておらず、全ての立直者の現物）だった席（違えば −1）。 */
    final Map<GameKey, Integer> foldingSeat = new ConcurrentHashMap<>();

    /** 対局ごとに、1 回の判断の中で選ばれた鳴き（席・種類）とロンの有無。最後の判断で、実際に通る鳴きを決める。 */
    final Map<GameKey, int[]> pendingCall = new ConcurrentHashMap<>();

    /** 対局ごと・局の中で、席と牌の種類ごとに対子の役牌のポンを見送った回数。 */
    final Map<GameKey, int[]> passed = new ConcurrentHashMap<>();

    /** 立直への守備の表の状態の数と列の数（各スロットの列の最後: 立直を受けた局、そのうち放銃、立直者への放銃、それ以外の放銃が各 24、立直中の放銃 1）。 */
    static final int STATES = 24, DEFENCE_COLUMNS = 4 * STATES + 1;

    final AtomicLongArray defence = new AtomicLongArray(2 * DEFENCE_COLUMNS);

    /** 対局ごと・局の中で、席ごとの立直を受けた最初の打牌の判断の状態（0〜3）と最後の打牌の判断の状態（4〜7。立直中は −2）。無ければ −1。 */
    final Map<GameKey, int[]> states = new ConcurrentHashMap<>();

    /** 押し引きの表の列の数（各スロットの列の最後: 判断・押し・放銃・聴牌を保つ判断・そのうち押し・そのうち放銃が各 24）。 */
    static final int PUSH_COLUMNS = 6 * STATES;

    final AtomicLongArray push = new AtomicLongArray(2 * PUSH_COLUMNS);

    /** 対局ごと・局の中で、席ごとの最後の打牌の判断が立直を受けた打牌なら、その状態 × 2 ＋ 聴牌を保ったか。無ければ −1。 */
    final Map<GameKey, int[]> lastPush = new ConcurrentHashMap<>();

    /**
     * 危険度の表の列の数（各スロットの列の最後: 打った牌・最も安全な打牌・放銃された牌の区分が各 8 手の区分 × 区分の数、手の区分ごとの余計な
     * 危険度のある判断 8）。
     */
    static final int CLASSES = SafetyClass.values().length, DANGER_CELLS = 8 * CLASSES, DANGER_COLUMNS = 3 * DANGER_CELLS + 8;

    final AtomicLongArray danger = new AtomicLongArray(2 * DANGER_COLUMNS);

    /** 対局ごと・局の中で、席の最後の立直を受けた打牌の、立直者ごとの区分（添字は [席 × 4 ＋ 立直者]）。 */
    final Map<GameKey, int[]> lastClasses = new ConcurrentHashMap<>();

    /** 共起の表の列の数（各スロットの列の最後: 判断・そのうち放銃が各 向聴 4 × 最も低い段階 4 × 打った牌の段階 4）。 */
    static final int JOINT_CELLS = 4 * 4 * 4, JOINT_COLUMNS = 2 * JOINT_CELLS;

    final AtomicLongArray joint = new AtomicLongArray(2 * JOINT_COLUMNS);

    /** 対局ごと・局の中で、席の最後の立直を受けた打牌の共起の表の位置。 */
    final Map<GameKey, int[]> lastJoint = new ConcurrentHashMap<>();

    /** 危険の段階: 現物・通った牌 0、筋 1/9・壁・2 枚以上見えた字牌 1、半筋・無筋 3、それ以外 2。 */
    static int risk(SafetyClass safety) {
      return switch (safety) {
        case GENBUTSU, PASSED -> 0;
        case SUJI_19, KABE, HONOR_2, HONOR_3 -> 1;
        case HALF_SUJI_456, NON_SUJI_19, NON_SUJI_28, NON_SUJI_37, NON_SUJI_456 -> 3;
        default -> 2;
      };
    }

    /** 牌の、立直者についての危険の段階の最大。 */
    static int risk(SeatView view, List<Integer> riichiSeats, int kind) {
      int worst = 0;
      for (int riichiSeat : riichiSeats) worst = Math.max(worst, risk(safetyClass(view, riichiSeat, kind)));
      return worst;
    }

    final AtomicLongArray yaku = new AtomicLongArray(2 * ScoringYaku.values().length),
        openYaku = new AtomicLongArray(2 * ScoringYaku.values().length);

    static Map<String, Double> yakuShares(AtomicLongArray yaku, AtomicLongArray wins, int slot) {
      Map<String, Double> shares = new LinkedHashMap<>();
      for (ScoringYaku each : ScoringYaku.values()) {
        long count = yaku.get(slot * ScoringYaku.values().length + each.ordinal());
        if (count > 0) shares.put(each.name(), count / (double) wins.get(slot));
      }
      return shares;
    }

    static boolean open(SeatView view, int seat) {
      for (int meld = 0; meld < view.meldCount(seat); meld++)
        if (Meld.of(view.meld(seat, meld)).type() != Meld.Type.ANKAN) return true;
      return false;
    }

    static boolean yakuhai(SeatView view, int seat, int kind) {
      return kind >= Tiles.HAKU
          || kind == Tiles.TON + Math.floorMod(seat - view.dealer(), 4)
          || kind == Tiles.TON + view.round() / 4;
    }

    /** 手の状態: 副露（暗槓を除く、3 以上は 3）× 6 ＋ 聴牌 × 3 ＋ 全ての立直者に通る牌の枚数（2 以上は 2）。打つ牌が −1 なら、どれか 1 枚打って聴牌になるか。 */
    static int defenceState(SeatView view, int seat, int discarded) {
      HandShape hand = new HandShape();
      int melds = 0, safe = 0;
      for (int m = 0; m < view.meldCount(seat); m++) {
        hand.addMeld();
        if (Meld.of(view.meld(seat, m)).type() != Meld.Type.ANKAN) melds++;
      }
      for (int kind = 0; kind < Tiles.KINDS; kind++) {
        boolean threat = false, safeKind = true;
        for (int other = 0; other < 4; other++)
          if (other != seat && view.riichi(other) != RiichiState.NONE) {
            threat = true;
            safeKind &= Tiles.contains(view.riverKinds(other), kind) || Tiles.contains(view.riichiSafe(other), kind);
          }
        if (threat && safeKind) safe += view.count(kind);
        for (int copy = 0; copy < view.count(kind); copy++) hand.add(kind);
      }
      ShapeAnalyzer analyzer = new ShapeAnalyzer(view.variant());
      boolean tenpai = false;
      for (int kind = 0; kind < Tiles.KINDS; kind++)
        if (discarded < 0 ? view.count(kind) > 0 : kind == discarded) {
          HandShape rest = new HandShape();
          rest.copyFrom(hand);
          rest.remove(kind);
          tenpai |= analyzer.shanten(rest) <= 0;
        }
      return (Math.min(melds, 3) * 2 + (tenpai ? 1 : 0)) * 3 + Math.min(safe, 2);
    }

    /** 13 枚の向聴。 */
    static int shanten13(SeatView view, int seat, int removed) {
      HandShape hand = new HandShape();
      for (int m = 0; m < view.meldCount(seat); m++) hand.addMeld();
      for (int kind = 0; kind < Tiles.KINDS; kind++)
        for (int copy = 0; copy < view.count(kind) - (kind == removed ? 1 : 0); copy++) hand.add(kind);
      return new ShapeAnalyzer(view.variant()).shanten(hand);
    }

    /** 立直を受けた打牌を、1 枚ずつ打ってみた最小の向聴（3 以上は 3）× 6 ＋ 副露 × 3 ＋ 安全牌の枚数（2 以上は 2）の状態で数え、状態 × 2 ＋ 聴牌を保ったかを返す。 */
    int recountPush(GameKey game, SeatView view, Decisions decisions, int index, int seat, int discarded) {
      int best = 99;
      for (int kind = 0; kind < Tiles.KINDS; kind++)
        if (view.count(kind) > 0) best = Math.min(best, shanten13(view, seat, kind));
      int kept = shanten13(view, seat, discarded) <= 0 ? 1 : 0;
      int safeTiles = defenceState(view, seat, discarded) % 3;
      boolean safeDiscard = true;
      for (int other = 0; other < 4; other++)
        if (other != seat && view.riichi(other) != RiichiState.NONE)
          safeDiscard &= Tiles.contains(view.riverKinds(other), discarded) || Tiles.contains(view.riichiSafe(other), discarded);
      int state = (Math.min(best, 3) * 2 + (open(view, seat) ? 1 : 0)) * 3 + safeTiles;
      int pushed = safeDiscard ? 0 : 1;
      addPush(game, seat, state, 1);
      addPush(game, seat, STATES + state, pushed);
      addPush(game, seat, 3 * STATES + state, kept);
      addPush(game, seat, 4 * STATES + state, kept * pushed);
      recountDanger(game, view, decisions, index, seat, discarded, state / 3);
      return state * 2 + kept;
    }

    static SafetyClass safetyClass(SeatView view, int riichiSeat, int kind) {
      return SafetyClass.of(
          kind, view.riverKinds(riichiSeat), view.riichiSafe(riichiSeat), each -> 4 - view.visible(each) - view.count(each));
    }

    /** 打った牌と、合法の打牌のうち立直者についての参考の放銃率の和が最小の牌（同じなら打った牌）の区分を、立直者ごとに数え直す。 */
    void recountDanger(GameKey game, SeatView view, Decisions decisions, int index, int seat, int discarded, int bucket) {
      List<Integer> riichiSeats = new ArrayList<>();
      for (int other = 0; other < 4; other++)
        if (other != seat && view.riichi(other) != RiichiState.NONE) riichiSeats.add(other);
      int safest = discarded;
      double least = 0;
      for (int riichiSeat : riichiSeats) least += safetyClass(view, riichiSeat, discarded).reference;
      for (int a = 0; a < decisions.legalCount(index); a++) {
        Action legal = Action.of(decisions.legal(index, a));
        if (legal.type() != Action.Type.DAHAI) continue;
        double sum = 0;
        for (int riichiSeat : riichiSeats) sum += safetyClass(view, riichiSeat, legal.tile()).reference;
        if (sum < least) {
          least = sum;
          safest = legal.tile();
        }
      }
      int[] classes = lastClasses.computeIfAbsent(game, key -> new int[16]);
      for (int riichiSeat : riichiSeats) {
        classes[seat * 4 + riichiSeat] = safetyClass(view, riichiSeat, discarded).ordinal();
        addDanger(game, seat, bucket * CLASSES + classes[seat * 4 + riichiSeat]);
        addDanger(game, seat, DANGER_CELLS + bucket * CLASSES + safetyClass(view, riichiSeat, safest).ordinal());
      }
      if (safest != discarded) addDanger(game, seat, 3 * DANGER_CELLS + bucket);
      int leastRisk = 3;
      for (int a = 0; a < decisions.legalCount(index); a++) {
        Action legal = Action.of(decisions.legal(index, a));
        if (legal.type() == Action.Type.DAHAI) leastRisk = Math.min(leastRisk, risk(view, riichiSeats, legal.tile()));
      }
      int cell = (bucket / 2 * 4 + leastRisk) * 4 + risk(view, riichiSeats, discarded);
      lastJoint.computeIfAbsent(game, key -> new int[4])[seat] = cell;
      addJoint(game, seat, cell);
    }

    private void addJoint(GameKey game, int seat, int column) {
      int slot = seat == Math.floorMod(game.wall(), 4) ? 0 : 1;
      joint.incrementAndGet(slot * JOINT_COLUMNS + column);
    }

    private void addDanger(GameKey game, int seat, int column) {
      int slot = seat == Math.floorMod(game.wall(), 4) ? 0 : 1;
      danger.incrementAndGet(slot * DANGER_COLUMNS + column);
    }

    private void addPush(GameKey game, int seat, int column, long amount) {
      int slot = seat == Math.floorMod(game.wall(), 4) ? 0 : 1;
      push.addAndGet(slot * PUSH_COLUMNS + column, amount);
    }

    private void addDefence(GameKey game, int seat, int column) {
      int slot = seat == Math.floorMod(game.wall(), 4) ? 0 : 1;
      defence.incrementAndGet(slot * DEFENCE_COLUMNS + column);
    }

    long count(int slot, Column column) {
      return columns.get(slot * Column.COUNT + column.ordinal());
    }

    private void add(GameKey game, int seat, Column column, long amount) {
      int slot = seat == Math.floorMod(game.wall(), 4) ? 0 : 1;
      columns.addAndGet(slot * Column.COUNT + column.ordinal(), amount);
    }

    @Override
    public void gameEnded(GameKey game, TableState last) {}

    @Override
    public void decided(GameKey game, SeatView view, Decisions decisions, int slot, int choice) {
      int seat = decisions.seat(slot);
      Action picked = Action.of(decisions.legal(slot, choice));
      int[] state = states.computeIfAbsent(game, key -> new int[] {-1, -1, -1, -1, -1, -1, -1, -1});
      boolean canDiscard = false, threatened = false;
      for (int a = 0; a < decisions.legalCount(slot); a++)
        canDiscard |= Action.of(decisions.legal(slot, a)).type() == Action.Type.DAHAI;
      for (int other = 0; other < 4; other++)
        threatened |= other != seat && view.riichi(other) != RiichiState.NONE;
      int[] pushes = lastPush.computeIfAbsent(game, key -> new int[] {-1, -1, -1, -1});
      if (view.riichi(seat) != RiichiState.NONE) {
        state[4 + seat] = -2;
        pushes[seat] = -1;
      }
      else if (canDiscard && decisions.legalCount(slot) >= 2) {
        pushes[seat] = -1;
        if (picked.type() == Action.Type.DAHAI || picked.type() == Action.Type.RIICHI_DAHAI) {
          state[4 + seat] = defenceState(view, seat, picked.tile());
          if (threatened) pushes[seat] = recountPush(game, view, decisions, slot, seat, picked.tile());
        }
        if (threatened && state[seat] < 0) state[seat] = defenceState(view, seat, -1);
      }
      if (picked.type() == Action.Type.DAHAI || picked.type() == Action.Type.RIICHI_DAHAI) {
        add(game, seat, Column.DISCARDS, 1);
        boolean threat = false, folding = view.riichi(seat) == RiichiState.NONE;
        for (int other = 0; other < 4; other++)
          if (other != seat && view.riichi(other) != RiichiState.NONE) {
            threat = true;
            folding &= Tiles.contains(view.riverKinds(other), picked.tile());
          }
        folding &= threat;
        if (folding) add(game, seat, Column.FOLD_DISCARDS, 1);
        foldingSeat.put(game, folding ? seat : -1);
      }
      int[] pending = pendingCall.computeIfAbsent(game, key -> new int[] {-1, 0, 0});
      if (picked.type() == Action.Type.RON_AGARI) pending[2] = 1;
      if (picked.type() == Action.Type.PON || picked.type() == Action.Type.DAIMINKAN
          || (picked.type() == Action.Type.CHI && pending[0] < 0)) {
        pending[0] = seat;
        pending[1] = picked.type() == Action.Type.CHI ? 0 : 1;
      }
      if (slot == decisions.size() - 1) {
        if (pending[0] >= 0 && pending[2] == 0 && foldingSeat.getOrDefault(game, -1) == view.last().seat())
          add(game, view.last().seat(), pending[0] == view.dealer() ? Column.FOLD_DEALER_FEEDS : Column.FOLD_CHILD_FEEDS, 1);
        pendingCall.remove(game);
      }
      if (decisions.legalCount(slot) < 2) return;
      boolean canCall = false, canRiichi = false;
      for (int a = 0; a < decisions.legalCount(slot); a++) {
        Action.Type type = Action.of(decisions.legal(slot, a)).type();
        canCall |= type == Action.Type.CHI || type == Action.Type.PON;
        canRiichi |= type == Action.Type.RIICHI_DAHAI;
      }
      Action.Type chosen = Action.of(decisions.legal(slot, choice)).type();
      boolean call =
          chosen == Action.Type.CHI || chosen == Action.Type.PON || chosen == Action.Type.DAIMINKAN;
      if (call
          && seat == view.dealer()
          && view.last().seat() == Math.floorMod(game.wall(), 4)) dealerFeeds.increment();
      if (canCall) {
        add(game, seat, Column.CALL_CHANCES, 1);
        if (chosen == Action.Type.CHI || chosen == Action.Type.PON)
          add(game, seat, Column.CALLS_TAKEN, 1);
      }
      if (canRiichi) {
        add(game, seat, Column.RIICHI_CHANCES, 1);
        if (chosen == Action.Type.RIICHI_DAHAI) add(game, seat, Column.RIICHI_TAKEN, 1);
      }
      int discarded = view.last().tile();
      boolean canPon = false;
      for (int a = 0; a < decisions.legalCount(slot); a++)
        canPon |= Action.of(decisions.legal(slot, a)).type() == Action.Type.PON;
      if (!open(view, seat)
          && canPon
          && chosen != Action.Type.RON_AGARI
          && view.count(discarded) == 2
          && yakuhai(view, seat, discarded)) {
        int[] counts = passed.computeIfAbsent(game, key -> new int[4 * Tiles.KINDS]);
        int before = counts[seat * Tiles.KINDS + discarded];
        long pon = chosen == Action.Type.PON ? 1 : 0;
        if (before < 2) {
          add(game, seat, before == 0 ? Column.YAKUHAI_PON_CHANCES : Column.YAKUHAI_SECOND_CHANCES, 1);
          add(game, seat, before == 0 ? Column.YAKUHAI_PONS : Column.YAKUHAI_SECOND_PONS, pon);
        }
        if (pon == 0) counts[seat * Tiles.KINDS + discarded]++;
      }
      if (call && !open(view, seat)) {
        add(game, seat, Column.FIRST_CALLS, 1);
        int called = Action.of(decisions.legal(slot, choice)).tile();
        int pairs = 0, triplets = 0;
        for (int kind = 0; kind < Tiles.KINDS; kind++)
          if (yakuhai(view, seat, kind)) {
            pairs += view.count(kind) == 2 ? 1 : 0;
            triplets += view.count(kind) >= 3 ? 1 : 0;
          }
        boolean yakuhaiMeld = chosen != Action.Type.CHI && yakuhai(view, seat, called);
        if (!yakuhaiMeld && pairs == 1 && triplets == 0) add(game, seat, Column.ATOZUKE_CALLS, 1);
      }
    }

    @Override
    public void roundEnded(GameKey game, FullView full, RoundEnd end) {
      passed.remove(game);
      recountDefence(game, full, end);
      int seat = Math.floorMod(game.wall(), 4);
      recountLosses(game, full, end);
      recountFeeds(game, full.seat(0));
      hands.increment();
      for (int other = 0; other < 4; other++) add(game, other, Column.NET_POINTS, end.delta(other));
      if (full.seat(seat).riichi(seat) != RiichiState.NONE) riichi.increment();
      RoundOutcome outcome = end.outcome();
      if (outcome.kind() == EndKind.TSUMO || outcome.kind() == EndKind.RON)
        for (int i = 0; i < outcome.winnerCount(); i++) {
          int slot = outcome.winner(i) == seat ? 0 : 1;
          boolean open = open(full.seat(0), outcome.winner(i));
          if (slot == 0) wins.increment();
          slotWins.incrementAndGet(slot);
          if (open) openWins.incrementAndGet(slot);
          for (ScoringYaku each : ScoringYaku.values())
            if (end.score(i).has(each)) {
              yaku.incrementAndGet(slot * ScoringYaku.values().length + each.ordinal());
              if (open) openYaku.incrementAndGet(slot * ScoringYaku.values().length + each.ordinal());
            }
        }
      if (outcome.kind() == EndKind.RON && outcome.loser() == seat) {
        dealIns.increment();
        boolean high = false;
        for (int i = 0; i < outcome.winnerCount(); i++)
          high |= ScoreMath.ron(end.score(i).base(), false) >= 5_200;
        if (high) highDealIns.increment();
      }
      if (outcome.kind() == EndKind.EXHAUSTIVE) {
        draws.increment();
        if ((outcome.tenpaiMask() & 1 << seat) != 0) drawTenpai.increment();
        else if (Integer.bitCount(outcome.tenpaiMask()) == 3) soleNotens.increment();
      }
      if (end.delta(seat) <= -2_100) losses2100.increment();
    }

    /** 立直への守備の表を数え直す。 */
    void recountDefence(GameKey game, FullView full, RoundEnd end) {
      int[] state = states.remove(game), pushes = lastPush.remove(game), classes = lastClasses.remove(game), cells = lastJoint.remove(game);
      if (state == null) return;
      RoundOutcome outcome = end.outcome();
      int loser = outcome.kind() == EndKind.RON ? outcome.loser() : -1;
      boolean toRiichi = false;
      for (int i = 0; loser >= 0 && i < outcome.winnerCount(); i++)
        toRiichi |= full.seat(0).riichi(outcome.winner(i)) != RiichiState.NONE;
      if (toRiichi && pushes != null && pushes[loser] >= 0) {
        addPush(game, loser, 2 * STATES + pushes[loser] / 2, 1);
        addPush(game, loser, 5 * STATES + pushes[loser] / 2, pushes[loser] % 2);
        addJoint(game, loser, JOINT_CELLS + cells[loser]);
        for (int i = 0; i < outcome.winnerCount(); i++)
          if (full.seat(0).riichi(outcome.winner(i)) != RiichiState.NONE)
            addDanger(game, loser, 2 * DANGER_CELLS + pushes[loser] / 2 / 3 * CLASSES + classes[loser * 4 + outcome.winner(i)]);
      }
      if (loser >= 0 && toRiichi && state[4 + loser] == -2) addDefence(game, loser, 4 * STATES);
      else if (loser >= 0 && state[4 + loser] >= 0)
        addDefence(game, loser, (toRiichi ? 2 : 3) * STATES + state[4 + loser]);
      for (int seat = 0; seat < 4; seat++)
        if (state[seat] >= 0) {
          addDefence(game, seat, state[seat]);
          if (seat == loser && toRiichi) addDefence(game, seat, STATES + state[seat]);
        }
    }

    /** 大きい失点を局の終わり方で原因に分けて数え直す。 */
    void recountLosses(GameKey game, FullView full, RoundEnd end) {
      RoundOutcome outcome = end.outcome();
      int dealer = full.seat(0).dealer();
      for (int seat = 0; seat < 4; seat++) {
        int delta = end.delta(seat);
        List<String> causes = new ArrayList<>();
        if (outcome.kind() == EndKind.RON && outcome.loser() == seat) {
          causes.add("DEAL_INS");
          for (int i = 0; i < outcome.winnerCount(); i++)
            if (outcome.winner(i) == dealer && !causes.contains("DEALER_DEAL_INS")) causes.add("DEALER_DEAL_INS");
        }
        if (outcome.kind() == EndKind.TSUMO && outcome.winner(0) != seat) {
          causes.add(outcome.winner(0) == dealer ? "DEALER_TSUMOS" : "CHILD_TSUMOS");
          if (outcome.winner(0) == dealer) add(game, seat, Column.DEALER_TSUMOS_SUFFERED, 1);
        }
        if (outcome.kind() == EndKind.EXHAUSTIVE && outcome.nagashiMask() == 0 && (outcome.tenpaiMask() & 1 << seat) == 0) {
          causes.add("NOTENS");
          if (Integer.bitCount(outcome.tenpaiMask()) == 3) causes.add("SOLE_NOTENS");
        }
        for (String cause : causes) {
          if (delta <= -1_400) add(game, seat, Column.valueOf("LOSS_1400_" + cause), 1);
          if (delta <= -2_100) add(game, seat, Column.valueOf("LOSS_2100_" + cause), 1);
        }
      }
    }

    /** 局末の面子から、鳴かれた打牌を鳴き元の席に数え直す（面子は鳴いた順に並ぶ）。 */
    void recountFeeds(GameKey game, SeatView view) {
      for (int caller = 0; caller < 4; caller++) {
        boolean openBefore = false;
        for (int index = 0; index < view.meldCount(caller); index++) {
          Meld meld = Meld.of(view.meld(caller, index));
          if (meld.type() == Meld.Type.ANKAN) continue;
          int discarder = meld.source().seat(caller, 4);
          String kind =
              meld.type() == Meld.Type.CHI
                  ? "CHIS"
                  : meld.called() < Tiles.TON
                      ? "NUMBER_PONS"
                      : yakuhai(view, caller, meld.called()) ? "YAKUHAI_PONS" : "HONOR_PONS";
          add(game, discarder, Column.valueOf("FED_" + kind), 1);
          if (caller == view.dealer()) {
            add(game, discarder, Column.valueOf("DEALER_FED_" + kind), 1);
            if (openBefore) add(game, discarder, Column.valueOf("OPEN_DEALER_FED_" + kind), 1);
          }
          openBefore = true;
        }
      }
    }
  }

  /** 見送りを選べるときは必ず見送り、それ以外はハッシュで手を選ぶ打ち手。鳴かないので門前のまま進み、立直の機会が出る。 */
  record Closed(ArenaTest.Hashed hashed) implements InlinePolicy {

    @Override
    public Variant variant() {
      return TENHOU_4P;
    }

    @Override
    public String label() {
      return "closed";
    }

    @Override
    public int act(Observation observation) {
      for (int a = 0; a < observation.legalActions(); a++)
        if (observation.action(a).type() == Action.Type.PASS) return a;
      return hashed.act(observation);
    }

    @Override
    public Evaluation evaluate(Observation observation) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void close() {}
  }

  @Test(timeOut = 300_000)
  public void candidateRatesMatchARecount() {
    var recount = new Recount();
    var stats = new PlayStats(2);
    try (var table = new TableLoop(new TableSettings(4, 2, 1000L, 4))) {
      var plan =
          ArenaTest.byGame(new Closed(new ArenaTest.Hashed(3)), new ArenaTest.Hashed(4), 64, 77, 0);
      Arena.play(
          table,
          plan,
          (wall, scores, games) -> {
            for (PlayStats game : games) {
              stats.add(game);
            }
            return true;
          },
          recount);
    }
    long hands = recount.hands.sum();
    Assert.assertTrue(hands >= 16, "hands " + hands);
    Assert.assertEquals(stats.seatHands(0), hands);
    Assert.assertEquals(stats.seatHands(1), 3 * hands);
    PlayStats.Rates candidate = stats.rates(0);
    Assert.assertEquals(candidate.win(), recount.wins.sum() / (double) hands, 1e-12);
    Assert.assertEquals(candidate.dealIn(), recount.dealIns.sum() / (double) hands, 1e-12);
    Assert.assertEquals(candidate.riichi(), recount.riichi.sum() / (double) hands, 1e-12);
    Assert.assertTrue(recount.riichi.sum() > 0, "no riichi hand");
    for (int slot = 0; slot < 2; slot++) {
      Assert.assertEquals(
          stats.yakuShares(slot),
          Recount.yakuShares(recount.yaku, recount.slotWins, slot),
          "slot " + slot);
      Assert.assertEquals(
          stats.openYakuShares(slot),
          Recount.yakuShares(recount.openYaku, recount.openWins, slot),
          "slot " + slot);
      Assert.assertEquals(
          stats.style(slot).get("openWinShare"),
          recount.openWins.get(slot) / (double) Math.max(1, recount.slotWins.get(slot)),
          1e-12);
    }
    Assert.assertFalse(stats.yakuShares(1).isEmpty(), "no yaku counted");
    Assert.assertTrue(recount.openWins.get(1) > 0, "no open win");
    Map<String, Double> style = stats.style(0);
    Assert.assertEquals(style.get("highDealInRate"), recount.highDealIns.sum() / (double) hands, 1e-12);
    Assert.assertEquals(
        style.get("drawTenpaiRate"),
        recount.drawTenpai.sum() / (double) Math.max(1, recount.draws.sum()),
        1e-12);
    Assert.assertEquals(style.get("loss2100Rate"), recount.losses2100.sum() / (double) hands, 1e-12);
    Assert.assertEquals(style.get("soleNotenRate"), recount.soleNotens.sum() / (double) hands, 1e-12);
    Assert.assertEquals(style.get("dealerFeedRate"), recount.dealerFeeds.sum() / (double) hands, 1e-12);
    Assert.assertTrue(style.get("loss1400Rate") >= style.get("loss2100Rate"), style.toString());
    Assert.assertTrue(recount.losses2100.sum() > 0, "no loss of 2100 or more");
    for (int slot = 0; slot < 2; slot++)
      Assert.assertTrue(
          stats.style(slot).get("cheapWinShare") + stats.style(slot).get("highWinShare") <= 1 + 1e-12,
          stats.style(slot).toString());
    for (int slot = 0; slot < 2; slot++) {
      Map<String, Double> phases = stats.phases(slot);
      double winRate = 0;
      for (String phase : new String[] {"early", "mid", "late"}) {
        winRate += phases.get(phase + "WinRate");
        if (phases.get(phase + "WinRate") > 0)
          Assert.assertTrue(phases.get(phase + "Han") >= 1, phase + " " + phases);
      }
      Assert.assertEquals(winRate, stats.rates(slot).win(), 1e-12, "slot " + slot);
    }
    StringBuilder line = new StringBuilder();
    stats.appendTo(line);
    String[] written = line.substring(1).split("\t");
    int perSlot = stats.columns() / stats.slots();
    for (int slot = 0; slot < 2; slot++)
      for (Column column : Column.values())
        Assert.assertEquals(
            Long.parseLong(written[slot * perSlot + column.index]),
            recount.count(slot, column),
            "slot " + slot + " " + column);
    long[] faced = new long[2], openFaced = new long[2], riichiDealIns = new long[2];
    for (int slot = 0; slot < 2; slot++) {
      for (int column = 0; column < Recount.DEFENCE_COLUMNS; column++) {
        long count = recount.defence.get(slot * Recount.DEFENCE_COLUMNS + column);
        Assert.assertEquals(
            Long.parseLong(written[slot * perSlot + perSlot - Recount.JOINT_COLUMNS - Recount.DANGER_COLUMNS - Recount.PUSH_COLUMNS - Recount.DEFENCE_COLUMNS + column]),
            count,
            "slot " + slot + " defence column " + column);
        if (column < Recount.STATES) faced[slot] += count;
        if (column < Recount.STATES && column >= 6) openFaced[slot] += count;
        if (column >= 2 * Recount.STATES && column < 3 * Recount.STATES || column == 4 * Recount.STATES)
          riichiDealIns[slot] += count;
      }
      Assert.assertTrue(
          riichiDealIns[slot] <= Long.parseLong(written[slot * perSlot + 4]),
          "riichi deal-in states exceed the deal-ins to riichi");
    }
    long[] pushTotals = new long[6];
    for (int slot = 0; slot < 2; slot++) {
      long pushDealIns = 0;
      for (int column = 0; column < Recount.PUSH_COLUMNS; column++) {
        long count = recount.push.get(slot * Recount.PUSH_COLUMNS + column);
        Assert.assertEquals(
            Long.parseLong(written[slot * perSlot + perSlot - Recount.JOINT_COLUMNS - Recount.DANGER_COLUMNS - Recount.PUSH_COLUMNS + column]),
            count,
            "slot " + slot + " push column " + column);
        pushTotals[column / Recount.STATES] += count;
        if (column / Recount.STATES == 2) pushDealIns += count;
      }
      Assert.assertTrue(
          pushDealIns <= riichiDealIns[slot], "push deal-ins exceed the riichi deal-in states");
    }
    Assert.assertTrue(
        pushTotals[1] > 0 && pushTotals[1] < pushTotals[0] && pushTotals[2] > 0,
        "no push, fold or push deal-in: " + Arrays.toString(pushTotals));
    long[] dangerTotals = new long[4];
    for (int slot = 0; slot < 2; slot++)
      for (int column = 0; column < Recount.DANGER_COLUMNS; column++) {
        long count = recount.danger.get(slot * Recount.DANGER_COLUMNS + column);
        Assert.assertEquals(
            Long.parseLong(written[slot * perSlot + perSlot - Recount.JOINT_COLUMNS - Recount.DANGER_COLUMNS + column]),
            count,
            "slot " + slot + " danger column " + column);
        dangerTotals[column / Recount.DANGER_CELLS] += count;
      }
    Assert.assertTrue(
        dangerTotals[0] == dangerTotals[1]
            && dangerTotals[0] >= pushTotals[0]
            && dangerTotals[2] >= pushTotals[2]
            && dangerTotals[3] > 0
            && dangerTotals[3] < pushTotals[0],
        "danger totals " + Arrays.toString(dangerTotals) + " against push totals " + Arrays.toString(pushTotals));
    long[] jointTotals = new long[2];
    long riskierThanGenbutsu = 0;
    for (int slot = 0; slot < 2; slot++)
      for (int column = 0; column < Recount.JOINT_COLUMNS; column++) {
        long count = recount.joint.get(slot * Recount.JOINT_COLUMNS + column);
        Assert.assertEquals(
            Long.parseLong(written[slot * perSlot + perSlot - Recount.JOINT_COLUMNS + column]),
            count,
            "slot " + slot + " joint column " + column);
        jointTotals[column / Recount.JOINT_CELLS] += count;
        int cell = column % Recount.JOINT_CELLS;
        if (column < Recount.JOINT_CELLS && cell / 4 % 4 == 0 && cell % 4 > 0) riskierThanGenbutsu += count;
        if (cell / 4 % 4 > cell % 4) Assert.assertEquals(count, 0, "chosen tile below the least risk, column " + column);
      }
    Assert.assertEquals(jointTotals[0], pushTotals[0], "joint decisions against push decisions");
    Assert.assertEquals(jointTotals[1], pushTotals[2], "joint deal-ins against push deal-ins");
    Assert.assertTrue(riskierThanGenbutsu > 0, "no riskier discard with genbutsu available");
    Assert.assertTrue(
        faced[0] > 0 && openFaced[1] > 0 && riichiDealIns[0] + riichiDealIns[1] > 0,
        "no riichi faced, open hand facing a riichi or riichi deal-in");
    Assert.assertEquals(openFaced[0], 0, "the closed candidate never calls");
    long sources2100 = 0;
    for (Column column :
        new Column[] {Column.LOSS_2100_DEAL_INS, Column.LOSS_2100_DEALER_TSUMOS, Column.LOSS_2100_CHILD_TSUMOS, Column.LOSS_2100_NOTENS})
      sources2100 += recount.count(0, column);
    Assert.assertTrue(sources2100 <= recount.losses2100.sum(), "loss causes exceed the losses");
    Assert.assertTrue(
        recount.count(0, Column.LOSS_2100_DEAL_INS) > 0
            && recount.count(1, Column.DEALER_FED_CHIS) + recount.count(1, Column.DEALER_FED_NUMBER_PONS) > 0
            && recount.count(0, Column.FED_CHIS) > 0
            && recount.count(0, Column.FOLD_DISCARDS) > 0
            && recount.count(1, Column.OPEN_DEALER_FED_CHIS)
                    + recount.count(1, Column.OPEN_DEALER_FED_NUMBER_PONS)
                > 0,
        "no deal-in loss, feed, dealer feed or folding discard");
    Assert.assertEquals(recount.count(0, Column.YAKUHAI_PONS), 0, "the closed candidate never calls");
    Assert.assertTrue(
        recount.count(0, Column.YAKUHAI_PON_CHANCES) > 0
            && recount.count(0, Column.YAKUHAI_SECOND_CHANCES) > 0
            && recount.count(1, Column.YAKUHAI_PONS) > 0
            && recount.count(1, Column.ATOZUKE_CALLS) > 0,
        "no yakuhai pon chances, second chances, pons or atozuke calls");
    Assert.assertEquals(
        stats.style(1).get("atozukeRate"),
        recount.count(1, Column.ATOZUKE_CALLS) / (double) recount.count(1, Column.FIRST_CALLS),
        1e-12);
    Assert.assertEquals(
        stats.style(1).get("atozukeHandRate"),
        recount.count(1, Column.ATOZUKE_CALLS) / (3.0 * hands),
        1e-12);
    Assert.assertTrue(
        recount.count(0, Column.CALL_CHANCES) > 0
            && recount.count(0, Column.RIICHI_CHANCES) > 0
            && recount.count(1, Column.CALLS_TAKEN) > 0,
        "no call or riichi chances");
  }
  /** 立直を受けた打牌の記録は、押し引きの表と同じ判断・手の区分・立直者への放銃を持つ。 */
  @Test(timeOut = 300_000)
  public void facedRiichiRecordsMatchThePushTable() throws Exception {
    var stats = new PlayStats(2);
    var plan = ArenaTest.byGame(new Closed(new ArenaTest.Hashed(3)), new ArenaTest.Hashed(4), 64, 77, 0);
    java.nio.file.Path directory = java.nio.file.Files.createTempDirectory("faced");
    System.setProperty(FacedRiichiRecorder.DIRECTORY, directory.toString());
    try (var table = new TableLoop(new TableSettings(4, 2, 1000L, 4));
        var recorder = FacedRiichiRecorder.open(plan, "test")) {
      Arena.play(
          table,
          plan,
          (wall, scores, games) -> {
            for (PlayStats game : games) stats.add(game);
            return true;
          },
          recorder);
    } finally {
      System.clearProperty(FacedRiichiRecorder.DIRECTORY);
    }
    long[] decisions = new long[2 * 8], dealtIn = new long[2 * 8];
    try (var reader = new FacedRiichiRecorder.Reader(directory.resolve("test.faced.gz"))) {
      for (var decision = reader.next(); decision != null; decision = reader.next()) {
        decisions[decision.slot() * 8 + decision.bucket()]++;
        dealtIn[decision.slot() * 8 + decision.bucket()] += decision.ronnedBy() != 0 ? 1 : 0;
        Assert.assertTrue((decision.discardKinds() & Tiles.bit(decision.chosen())) != 0 && decision.words().length > 0);
      }
    }
    StringBuilder line = new StringBuilder();
    stats.appendTo(line);
    String[] written = line.substring(1).split("	");
    int perSlot = stats.columns() / stats.slots(), push = perSlot - Recount.JOINT_COLUMNS - Recount.DANGER_COLUMNS - Recount.PUSH_COLUMNS;
    long total = 0;
    for (int slot = 0; slot < 2; slot++)
      for (int bucket = 0; bucket < 8; bucket++) {
        long tableDecisions = 0, tableDealIns = 0;
        for (int safe = 0; safe < 3; safe++) {
          tableDecisions += Long.parseLong(written[slot * perSlot + push + bucket * 3 + safe]);
          tableDealIns += Long.parseLong(written[slot * perSlot + push + 2 * Recount.STATES + bucket * 3 + safe]);
        }
        Assert.assertEquals(decisions[slot * 8 + bucket], tableDecisions, "slot " + slot + " bucket " + bucket);
        Assert.assertEquals(dealtIn[slot * 8 + bucket], tableDealIns, "slot " + slot + " bucket " + bucket);
        total += tableDecisions;
      }
    Assert.assertTrue(total > 0, "no decision facing a riichi");
  }
}
