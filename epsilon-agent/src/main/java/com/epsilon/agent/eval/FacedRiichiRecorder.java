package com.epsilon.agent.eval;

import com.epsilon.agent.observe.ObservationBatch;
import com.epsilon.agent.observe.ObservationWriter;
import com.epsilon.agent.play.GameKey;
import com.epsilon.agent.play.GameObserver;
import com.epsilon.mahjong.action.Action;
import com.epsilon.mahjong.engine.Decisions;
import com.epsilon.mahjong.engine.FullView;
import com.epsilon.mahjong.engine.RoundEnd;
import com.epsilon.mahjong.engine.SeatView;
import com.epsilon.mahjong.rules.EndKind;
import com.epsilon.mahjong.rules.RoundOutcome;
import com.epsilon.mahjong.rules.TableState;
import com.epsilon.mahjong.rules.Variant;
import com.epsilon.mahjong.score.RiichiState;
import com.epsilon.mahjong.tile.Tiles;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * 立直を受けた打牌の判断（{@link PlayStats} の押し引きと同じ判断: 自分は立直しておらず他家の立直があり、合法手が 2 つ以上で打牌を選んだ）を、
 * 判断の記録 O ごとファイルに書く。後からネットワークの読みのヘッドで危険度を測るため（epsilon-prism の danger-score）。主経路の観測として
 * 決闘に付け、局末にその局の判断を書く。打った牌に立直者がロンしたら、その立直者を記録に付ける。
 *
 * <p>システムプロパティ {@value #DIRECTORY} に書く先のディレクトリを指定したときだけ使う。ファイルは決闘の名前 ＋ {@code .faced.gz}。
 * 牌山の番号が計画の最初から {@value #WALLS}（既定 {@value #DEFAULT_WALLS}）未満の半荘だけを書く。
 */
public final class FacedRiichiRecorder implements GameObserver, AutoCloseable {

  public static final String DIRECTORY = "epsilon.facedRiichi";
  public static final String WALLS = "epsilon.facedRiichiWalls";

  /** 手の区分（{@link Decision#bucket}）の数。 */
  public static final int BUCKETS = HeldHand.BUCKETS;
  private static final int DEFAULT_WALLS = 1024;
  private static final int MAGIC = 0x46524331;

  /**
   * 1 つの判断。
   *
   * @param slot 打った席のスロット
   * @param bucket 打つ前の 14 枚の向聴 × 副露があるか（{@link HeldHand#bucket}）
   * @param chosen 打った牌の種類
   * @param discardKinds 合法の打牌の種類
   * @param ronnedBy 打った牌にロンした立直者の相対席（下家が 1）のビット
   * @param words 判断の記録 O
   */
  public record Decision(int slot, int bucket, int chosen, long discardKinds, int ronnedBy, long[] words) {}

  private record Scratch(ObservationWriter writer, ObservationBatch batch, HeldHand hand) {}

  /** 局の中で書く判断と、席ごとの最後の判断の位置（無ければ −1）。 */
  private record Round(List<Decision> decisions, int[] last) {}

  private final ArenaPlan plan;
  private final long wallEnd;
  private final DataOutputStream out;
  private final ThreadLocal<Scratch> scratch;
  private final Map<GameKey, Round> rounds = new ConcurrentHashMap<>();

  private FacedRiichiRecorder(ArenaPlan plan, Path file, int walls) throws IOException {
    this.plan = plan;
    wallEnd = plan.wallBase() + walls;
    Variant variant = plan.variant();
    scratch =
        ThreadLocal.withInitial(
            () -> new Scratch(new ObservationWriter(variant), new ObservationBatch(variant, 1024), new HeldHand()));
    Files.createDirectories(file.toAbsolutePath().getParent());
    out = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(file), 1 << 16)));
    out.writeInt(MAGIC);
    out.writeUTF(variant.name());
  }

  /**
   * @param plan 決闘の牌山の計画（打ち終えた牌山を除く前の計画）
   * @param name 決闘の名前
   * @return 書く先が指定されていなければ null
   */
  public static FacedRiichiRecorder open(ArenaPlan plan, String name) throws IOException {
    String directory = System.getProperty(DIRECTORY);
    if (directory == null || directory.isBlank()) return null;
    return new FacedRiichiRecorder(
        plan, Path.of(directory, name + ".faced.gz"), Integer.getInteger(WALLS, DEFAULT_WALLS));
  }

  @Override
  public void gameEnded(GameKey game, TableState last) {}

  @Override
  public void decided(GameKey game, SeatView view, Decisions decisions, int index, int choice) {
    if (game.wall() >= wallEnd) return;
    int seat = decisions.seat(index);
    Round round = rounds.computeIfAbsent(game, key -> new Round(new ArrayList<>(), new int[] {-1, -1, -1, -1}));
    boolean riichi = view.riichi(seat) != RiichiState.NONE;
    int n = decisions.legalCount(index);
    if (riichi) round.last[seat] = -1;
    if (riichi || n < 2) return;
    long discardKinds = 0;
    for (int legal = 0; legal < n; legal++) {
      Action action = Action.of(decisions.legal(index, legal));
      if (action.type() == Action.Type.DAHAI) discardKinds |= Tiles.bit(action.tile());
    }
    if (discardKinds == 0) return;
    round.last[seat] = -1;
    Action action = Action.of(decisions.legal(index, choice));
    boolean threatened = false;
    for (int other = 0; other < view.variant().seats(); other++) {
      threatened |= other != seat && view.riichi(other) != RiichiState.NONE;
    }
    if (!threatened
        || (action.type() != Action.Type.DAHAI && action.type() != Action.Type.RIICHI_DAHAI)) return;
    Scratch work = scratch.get();
    work.batch.clear();
    int captured = work.writer.capture(view, decisions, index, work.batch);
    int start = work.batch.start(captured);
    long[] words = Arrays.copyOfRange(work.batch.words(), start, start + work.batch.longs(captured));
    int slot = plan.slotTable()[game.placement()][seat];
    round.last[seat] = round.decisions.size();
    round.decisions.add(new Decision(slot, work.hand.bucket(view, seat), action.tile(), discardKinds, 0, words));
  }

  @Override
  public void roundEnded(GameKey game, FullView full, RoundEnd end) {
    Round round = rounds.remove(game);
    if (round == null || round.decisions.isEmpty()) return;
    RoundOutcome outcome = end.outcome();
    int seats = full.variant().seats();
    if (outcome.kind() == EndKind.RON && round.last[outcome.loser()] >= 0) {
      int loser = outcome.loser();
      int ronnedBy = 0;
      for (int index = 0; index < outcome.winnerCount(); index++) {
        int winner = outcome.winner(index);
        if (full.seat(0).riichi(winner) != RiichiState.NONE) ronnedBy |= 1 << Math.floorMod(winner - loser, seats);
      }
      Decision dealt = round.decisions.get(round.last[loser]);
      round.decisions.set(
          round.last[loser],
          new Decision(dealt.slot, dealt.bucket, dealt.chosen, dealt.discardKinds, ronnedBy, dealt.words));
    }
    try {
      synchronized (out) {
        for (Decision decision : round.decisions) {
          out.writeInt(decision.slot);
          out.writeByte(decision.bucket);
          out.writeByte(decision.chosen);
          out.writeLong(decision.discardKinds);
          out.writeByte(decision.ronnedBy);
          out.writeInt(decision.words.length);
          for (long word : decision.words) out.writeLong(word);
        }
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  @Override
  public void close() throws IOException {
    synchronized (out) {
      out.close();
    }
  }

  /** 書いた判断を読む。 */
  public static final class Reader implements AutoCloseable {
    private final DataInputStream in;
    private final Variant variant;

    public Reader(Path file) throws IOException {
      in = new DataInputStream(new GZIPInputStream(Files.newInputStream(file), 1 << 16));
      if (in.readInt() != MAGIC) throw new IOException("Not a faced-riichi record file: " + file);
      variant = Variant.valueOf(in.readUTF());
    }

    public Variant variant() {
      return variant;
    }

    /** @return 次の判断（終わりなら null） */
    public Decision next() throws IOException {
      int slot;
      try {
        slot = in.readInt();
      } catch (EOFException end) {
        return null;
      }
      int bucket = in.readByte();
      int chosen = in.readByte();
      long discardKinds = in.readLong();
      int ronnedBy = in.readByte();
      long[] words = new long[in.readInt()];
      for (int index = 0; index < words.length; index++) words[index] = in.readLong();
      return new Decision(slot, bucket, chosen, discardKinds, ronnedBy, words);
    }

    @Override
    public void close() throws IOException {
      in.close();
    }
  }
}
