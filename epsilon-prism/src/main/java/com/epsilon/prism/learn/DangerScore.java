package com.epsilon.prism.learn;

import ai.djl.Device;
import ai.djl.Model;
import ai.djl.ndarray.NDManager;
import ai.djl.training.ParameterStore;
import com.epsilon.agent.eval.FacedRiichiRecorder;
import com.epsilon.agent.eval.FacedRiichiRecorder.Decision;
import com.epsilon.agent.observe.Observation;
import com.epsilon.agent.runtime.NetworkRuntime;
import com.epsilon.agent.runtime.PinnedUploads;
import com.epsilon.agent.runtime.Precision;
import com.epsilon.mahjong.score.RiichiState;
import com.epsilon.mahjong.tile.Tiles;
import com.epsilon.prism.auxiliary.TargetSchema;
import com.epsilon.prism.auxiliary.TargetSchema.ReadingTarget;
import com.epsilon.prism.input.HostInputs;
import com.epsilon.prism.input.InputBlob.Axis;
import com.epsilon.prism.input.InputFormat;
import com.epsilon.prism.model.AuxiliaryLabels;
import com.epsilon.prism.model.NetworkInputs;
import com.epsilon.prism.model.Pass;
import com.epsilon.prism.model.PrismNetwork;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.IntStream;

/**
 * 決闘で書いた立直を受けた打牌の判断（{@link FacedRiichiRecorder}）の危険度を、バージョンの読みのヘッド（DANGER）で測る。順伝播だけで、
 * 重みは変えない（{@link ReadingProbe} と同じく、教師の無い学習の順伝播で補助のヘッドを計算する）。牌の危険度は、立直者ごとの放銃の確率
 * p から 1 − Π(1 − p)（どれかの立直者に放銃する確率）。判断ごとに、打った牌の危険度、合法の打牌の中の最小の危険度、実際に立直者へ
 * 放銃したかを、スロット × 手の区分（向聴 × 副露があるか）で足す。（判断 × 立直者）ごとに、打った牌の予測とその立直者のロンも足す（校正）。
 */
public final class DangerScore {

  private static final int MAX_ROWS = 512;

  /** 1 つのスロット・手の区分の和。 */
  static final class Cell {
    private long decisions;
    private double chosen;
    private double safest;
    private long dealtIn;
    private long pairs;
    private double pairPredicted;
    private long pairRonned;

    Map<String, Object> report() {
      var report = new LinkedHashMap<String, Object>();
      report.put("decisions", decisions);
      report.put("chosen", chosen);
      report.put("safest", safest);
      report.put("dealtIn", dealtIn);
      report.put("pairs", pairs);
      report.put("pairPredicted", pairPredicted);
      report.put("pairRonned", pairRonned);
      return report;
    }
  }

  private DangerScore() {}

  /**
   * @param records 判断のファイル
   * @param version バージョンのディレクトリ（m0 のように model.json のあるディレクトリ）
   * @param device 順伝播のデバイス
   * @return スロット → 手の区分ごとの和（JSON にできる入れ子の Map）
   */
  public static Map<String, Object> run(Path records, Path version, Device device) throws IOException {
    NetworkRuntime.initialize();
    var slots = new TreeMap<Integer, Cell[]>();
    try (Model model = Model.newInstance("epsilon-prism-v2", device, "PyTorch");
        var reader = new FacedRiichiRecorder.Reader(records)) {
      PrismNetwork network = PrismNetwork.load(version, model.getNDManager());
      model.setBlock(network);
      InputFormat format = network.shape().inputFormat(InputFormat.of(reader.variant()));
      TargetSchema heads = TargetSchema.of(format.variant());
      InputFormat.RowWriter writer = format.writer();
      HostInputs batch =
          HostInputs.allocate(
              format,
              StepFeed.capacity(format, FitPlan.TOKEN_BUDGET),
              bytes -> ByteBuffer.allocateDirect(bytes).order(ByteOrder.LITTLE_ENDIAN));
      Observation o = new Observation(reader.variant());
      List<Decision> members = new ArrayList<>(MAX_ROWS);
      try (PinnedUploads uploads = PinnedUploads.on(model.getNDManager())) {
        Decision next = reader.next();
        while (next != null) {
          batch.plan().clear();
          members.clear();
          while (next != null && members.size() < MAX_ROWS && batch.plan().add(o.bind(next.words(), 0)) >= 0) {
            members.add(next);
            next = reader.next();
          }
          if (members.isEmpty()) throw new IllegalStateException("a decision does not fit an empty batch");
          batch.plan().seal();
          int rows = members.size();
          int[][] tokens = new int[rows][Tiles.KINDS];
          for (int row = 0; row < rows; row++) {
            writer.write(o.bind(members.get(row).words(), 0), batch, row);
            for (int kind = 0; kind < Tiles.KINDS; kind++) tokens[row][kind] = writer.canonicalTile(kind);
          }
          var labels =
              new AuxiliaryLabels(
                  heads,
                  new int[0],
                  new int[0],
                  new float[0],
                  IntStream.range(0, rows).toArray(),
                  new float[rows * heads.opponents() * heads.readingWidth()]);
          float[] reading;
          try (NDManager scope = model.getNDManager().newSubManager()) {
            reading =
                network
                    .forward(
                        new ParameterStore(scope, false),
                        NetworkInputs.of(scope, uploads, batch.input()),
                        Pass.training(Precision.FLOAT32, new boolean[batch.plan().count(Axis.ACTION)], labels))
                    .auxiliary()
                    .reading()
                    .toFloatArray();
          }
          for (int row = 0; row < rows; row++) {
            Decision decision = members.get(row);
            Cell[] cells = slots.computeIfAbsent(decision.slot(), slot -> newCells());
            add(cells[decision.bucket()], decision, o.bind(decision.words(), 0), heads, reading, row, tokens[row]);
          }
        }
      }
    }
    var report = new LinkedHashMap<String, Object>();
    slots.forEach(
        (slot, cells) -> report.put(String.valueOf(slot), Arrays.stream(cells).map(Cell::report).toList()));
    return report;
  }

  private static Cell[] newCells() {
    Cell[] cells = new Cell[FacedRiichiRecorder.BUCKETS];
    for (int bucket = 0; bucket < cells.length; bucket++) cells[bucket] = new Cell();
    return cells;
  }

  private static void add(
      Cell cell, Decision decision, Observation o, TargetSchema heads, float[] reading, int row, int[] tokens) {
    int width = heads.readingWidth();
    int danger = heads.offset(ReadingTarget.DANGER);
    double safest = Double.POSITIVE_INFINITY;
    double chosen = 0;
    for (long rest = decision.discardKinds() | Tiles.bit(decision.chosen()); rest != 0; rest &= rest - 1) {
      int kind = Long.numberOfTrailingZeros(rest);
      double safe = 1;
      for (int opponent = 0; opponent < heads.opponents(); opponent++) {
        if (o.riichi(opponent + 1) == RiichiState.NONE) continue;
        double p = 1 / (1 + Math.exp(-reading[(row * heads.opponents() + opponent) * width + danger + tokens[kind]]));
        safe *= 1 - p;
        if (kind == decision.chosen()) {
          cell.pairs++;
          cell.pairPredicted += p;
          cell.pairRonned += decision.ronnedBy() >> (opponent + 1) & 1;
        }
      }
      safest = Math.min(safest, 1 - safe);
      if (kind == decision.chosen()) chosen = 1 - safe;
    }
    cell.decisions++;
    cell.chosen += chosen;
    cell.safest += safest;
    cell.dealtIn += decision.ronnedBy() != 0 ? 1 : 0;
  }
}
