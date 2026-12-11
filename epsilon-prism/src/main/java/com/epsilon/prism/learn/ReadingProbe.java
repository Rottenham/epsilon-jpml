package com.epsilon.prism.learn;

import ai.djl.Device;
import ai.djl.Model;
import ai.djl.ndarray.NDArray;
import ai.djl.ndarray.NDManager;
import ai.djl.training.ParameterStore;
import com.epsilon.agent.facts.SafetyClass;
import com.epsilon.agent.facts.SeatFacts;
import com.epsilon.agent.facts.TileCounts;
import com.epsilon.agent.observe.Observation;
import com.epsilon.agent.runtime.NetworkRuntime;
import com.epsilon.agent.runtime.PinnedUploads;
import com.epsilon.agent.runtime.Precision;
import com.epsilon.mahjong.score.RiichiState;
import com.epsilon.mahjong.tile.Tiles;
import com.epsilon.prism.auxiliary.TargetSchema;
import com.epsilon.prism.auxiliary.TargetSchema.ReadingTarget;
import com.epsilon.prism.input.HostInputs;
import com.epsilon.prism.input.InputFormat;
import com.epsilon.prism.input.TileTokens;
import com.epsilon.prism.model.AuxiliaryLabels;
import com.epsilon.prism.model.Outputs;
import com.epsilon.prism.model.Pass;
import com.epsilon.prism.model.PrismNetwork;
import com.epsilon.prism.rows.Row;
import com.epsilon.prism.settings.FittingSettings;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 読みのヘッド（{@link ReadingTarget}）の当たり具合を、行の Oracle の教師と比べて測る。順伝播だけで、重みは変えない。相手は立直・副露・
 * 門前（立直なし）に分け、放銃の点は牌（字牌・幺九・中張）と自分の手のドラの枚数でも分ける。聴牌の相手への放銃は、牌の安全度の区分
 * （{@link SafetyClass}）でも分ける。聴牌かどうかが見えない相手では放銃の確率に聴牌の確率が混ざるので、放銃の確率を聴牌の確率で割った値
 * （聴牌のときの放銃の確率の見積もり）も並べる。
 */
public final class ReadingProbe {

  /** 相手の状態。門前は、立直も副露もしていない相手（聴牌ならヤミテン）。 */
  enum Stance {
    RIICHI,
    OPEN,
    CLOSED
  }

  /** 牌の区分。 */
  enum TileClass {
    HONOR,
    TERMINAL,
    MIDDLE
  }

  private static final int MAX_ROWS = 512;
  private static final double LOGIT_RANGE = 16;
  private static final int BINS = 3200;

  /** 0/1 の教師に対する確率の当たり具合（件数・平均・対数損失・AUC）。 */
  static final class Binary {
    private final long[] positives = new long[BINS];
    private final long[] negatives = new long[BINS];
    private long count;
    private double truths;
    private double probabilities;
    private double logLoss;

    void add(double logit, boolean truth) {
      double p = 1 / (1 + Math.exp(-logit));
      double clipped = Math.min(1 - 1e-7, Math.max(1e-7, p));
      count++;
      truths += truth ? 1 : 0;
      probabilities += p;
      logLoss -= truth ? Math.log(clipped) : Math.log(1 - clipped);
      double bounded = Math.min(LOGIT_RANGE, Math.max(-LOGIT_RANGE, logit));
      int bin = Math.min(BINS - 1, (int) ((bounded + LOGIT_RANGE) / (2 * LOGIT_RANGE) * BINS));
      (truth ? positives : negatives)[bin]++;
    }

    /** 正例を負例より高く並べる確率（ロジットの同じ区間は半分と数える。確率で区切ると 0 に近い区間に偏る）。 */
    private double auc() {
      double below = 0;
      double pairs = 0;
      long positive = 0;
      long negative = 0;
      for (int bin = 0; bin < BINS; bin++) {
        pairs += positives[bin] * (below + negatives[bin] / 2.0);
        below += negatives[bin];
        positive += positives[bin];
        negative += negatives[bin];
      }
      return positive == 0 || negative == 0 ? Double.NaN : pairs / ((double) positive * negative);
    }

    Map<String, Object> report() {
      var report = new LinkedHashMap<String, Object>();
      report.put("count", count);
      report.put("rate", truths / count);
      report.put("predicted", probabilities / count);
      report.put("logLoss", logLoss / count);
      report.put("auc", auc());
      return report;
    }
  }

  /** 点の当たり具合（件数・実際と予測の平均・平均絶対誤差）。 */
  static final class Points {
    private long count;
    private double actual;
    private double predicted;
    private double absolute;

    void add(double truth, double prediction) {
      count++;
      actual += truth;
      predicted += prediction;
      absolute += Math.abs(truth - prediction);
    }

    Map<String, Object> report() {
      var report = new LinkedHashMap<String, Object>();
      report.put("count", count);
      report.put("actual", actual / count);
      report.put("predicted", predicted / count);
      report.put("meanAbsoluteError", absolute / count);
      return report;
    }
  }

  private final TargetSchema heads;
  private final TileTokens tokens;
  private final Map<Stance, Binary> tenpai = new LinkedHashMap<>();
  private final Map<Stance, long[]> shanten = new LinkedHashMap<>();
  private final Map<Stance, Binary> danger = new LinkedHashMap<>();
  private final Map<Stance, Binary> waits = new LinkedHashMap<>();
  private final Map<Stance, Map<SafetyClass, Binary>> dangerBySafety = new LinkedHashMap<>();
  private final Map<Stance, Map<SafetyClass, Points>> dangerIfTenpaiBySafety = new LinkedHashMap<>();
  private final Map<String, Points> dealInPoints = new LinkedHashMap<>();
  private final Map<String, Points> dealInCost = new LinkedHashMap<>();
  private final Map<String, Points> pointsByOwnDora = new LinkedHashMap<>();
  private final Observation facts;
  private final SeatFacts seats;
  private final TileCounts counts;
  private final InputFormat.RowWriter writer;
  private final SafetyClass[] safety;

  private ReadingProbe(InputFormat format) {
    heads = TargetSchema.of(format.variant());
    tokens = TileTokens.of(format.variant());
    facts = new Observation(format.variant());
    seats = new SeatFacts(format.variant());
    counts = new TileCounts(format.variant());
    writer = format.writer();
    safety = new SafetyClass[tokens.count()];
    for (Stance stance : Stance.values()) {
      tenpai.put(stance, new Binary());
      shanten.put(stance, new long[2]);
      danger.put(stance, new Binary());
      waits.put(stance, new Binary());
      dangerBySafety.put(stance, new EnumMap<>(SafetyClass.class));
      dangerIfTenpaiBySafety.put(stance, new EnumMap<>(SafetyClass.class));
    }
  }

  /**
   * 行のストアの行で、バージョンの読みのヘッドを測る。
   *
   * @param store 行のストア
   * @param rows 測る行（Oracle の教師の無い行は飛ばされる）
   * @param version バージョンのディレクトリ（m0 のように model.json のあるディレクトリ）
   * @param fitting 行を学んだときの学習の設定（補助のヘッドの重みと和了の順の扱い）
   * @param device 順伝播のデバイス
   * @return 報告（JSON にできる入れ子の Map）
   * @throws IOException 行かネットワークを読めないとき
   */
  public static Map<String, Object> run(
      CohortStore store, int[] rows, Path version, FittingSettings fitting, Device device)
      throws IOException {
    NetworkRuntime.initialize();
    try (Model model = Model.newInstance("epsilon-prism-v2", device, "PyTorch")) {
      PrismNetwork network = PrismNetwork.load(version, model.getNDManager());
      model.setBlock(network);
      FitPlan plan =
          new FitPlan(fitting.fit(1, 1), network.shape(), fitting.auxiliary(), FitPlan.TOKEN_BUDGET, 0);
      InputFormat format = network.shape().inputFormat(InputFormat.of(store.variant()));
      ReadingProbe probe = new ReadingProbe(format);
      Encoder encoder = new Encoder(plan, store.variant());
      Teacher teacher = Teacher.RAW.withAgariOrder(fitting.agariOrder());
      HostInputs batch =
          HostInputs.allocate(
              format,
              StepFeed.capacity(format, plan.tokenBudget()),
              bytes -> ByteBuffer.allocateDirect(bytes).order(ByteOrder.LITTLE_ENDIAN));
      Observation planned = new Observation(store.variant());
      try (PinnedUploads uploads = PinnedUploads.on(model.getNDManager())) {
        List<Row> members = new ArrayList<>(MAX_ROWS);
        for (int next = 0; next < rows.length; ) {
          batch.plan().clear();
          members.clear();
          while (next < rows.length && members.size() < MAX_ROWS) {
            Row row = store.read(rows[next]);
            if (batch.plan().add(planned.bind(row.observation(), 0)) < 0) {
              if (members.isEmpty()) throw new IllegalStateException("a row does not fit an empty batch");
              break;
            }
            members.add(row);
            next++;
          }
          batch.plan().seal();
          Microbatch part = encoder.encode(batch, members, new int[members.size()], teacher);
          try (NDManager scope = model.getNDManager().newSubManager()) {
            Outputs outputs =
                network.forward(
                    new ParameterStore(scope, false),
                    part.inputs(scope, uploads),
                    Pass.training(Precision.FLOAT32, part.measured(), part.auxiliary()));
            NDArray reading = outputs.auxiliary() == null ? null : outputs.auxiliary().reading();
            if (reading != null) {
              probe.add(members, batch, part.auxiliary(), reading.toFloatArray());
            }
          }
        }
      }
      return probe.report();
    }
  }

  /**
   * マイクロバッチの読みの行を足す。予測と教師は同じ並び（行 × 相手 × 読みの領域の幅）。行はもう一度バッチの同じ位置に書き（同じバイト）、
   * ライターの色の入れ替えで安全度の区分を教師と同じ牌のトークンの順にする。
   */
  private void add(List<Row> members, HostInputs batch, AuxiliaryLabels labels, float[] predictions) {
    int width = heads.readingWidth();
    int tiles = heads.width(ReadingTarget.DANGER);
    for (int index = 0; index < labels.readingRows().length; index++) {
      int row = labels.readingRows()[index];
      writer.write(facts.bind(members.get(row).observation(), 0), batch, row);
      seats.load(facts);
      counts.load(facts);
      int ownDora = 0;
      for (int kind = 0; kind < Tiles.KINDS; kind++) {
        ownDora += counts.hand(kind) * counts.dora(kind);
      }
      ownDora = Math.min(2, ownDora);
      for (int opponent = 0; opponent < heads.opponents(); opponent++) {
        Stance stance = stance(opponent + 1);
        int unit = (index * heads.opponents() + opponent) * width;
        boolean isTenpai = labels.readingValues()[unit + heads.offset(ReadingTarget.TENPAI)] > 0.5f;
        if (isTenpai) {
          SafetyClass.classify(opponent + 1, facts, seats, counts, writer::canonicalTile, safety);
        }
        double tenpaiLogit = predictions[unit + heads.offset(ReadingTarget.TENPAI)];
        tenpai.get(stance).add(tenpaiLogit, isTenpai);
        addShanten(stance, labels.readingValues(), predictions, unit);
        for (int tile = 0; tile < tiles; tile++) {
          int dangerAt = unit + heads.offset(ReadingTarget.DANGER) + tile;
          int pointsAt = unit + heads.offset(ReadingTarget.DANGER_POINTS) + tile;
          boolean ron = labels.readingValues()[dangerAt] > 0.5f;
          double logit = predictions[dangerAt];
          double predictedPoints = predictions[pointsAt] * ReadingTarget.DANGER_POINTS.scale();
          double actualPoints = labels.readingValues()[pointsAt];
          danger.get(stance).add(logit, ron);
          if (isTenpai) {
            int waitAt = unit + heads.offset(ReadingTarget.WAITS) + tile;
            waits.get(stance).add(predictions[waitAt], labels.readingValues()[waitAt] > 0.5f);
            dangerBySafety.get(stance).computeIfAbsent(safety[tile], k -> new Binary()).add(logit, ron);
            dangerIfTenpaiBySafety
                .get(stance)
                .computeIfAbsent(safety[tile], k -> new Points())
                .add(ron ? 1 : 0, Math.min(1, (1 + Math.exp(-tenpaiLogit)) / (1 + Math.exp(-logit))));
          }
          String key = stance + "/" + tileClass(tile);
          dealInCost
              .computeIfAbsent(key, k -> new Points())
              .add(ron ? actualPoints : 0, predictedPoints / (1 + Math.exp(-logit)));
          if (ron) {
            dealInPoints.computeIfAbsent(key, k -> new Points()).add(actualPoints, predictedPoints);
            pointsByOwnDora
                .computeIfAbsent("ownDora" + ownDora + (ownDora == 2 ? "+" : "") + "/" + stance, k -> new Points())
                .add(actualPoints, predictedPoints);
          }
        }
      }
    }
  }

  private void addShanten(Stance stance, float[] truth, float[] predictions, int unit) {
    int offset = unit + heads.offset(ReadingTarget.SHANTEN);
    int best = 0;
    int actual = 0;
    for (int column = 1; column < heads.width(ReadingTarget.SHANTEN); column++) {
      if (predictions[offset + column] > predictions[offset + best]) best = column;
      if (truth[offset + column] > truth[offset + actual]) actual = column;
    }
    long[] counts = shanten.get(stance);
    counts[0]++;
    counts[1] += best == actual ? 1 : 0;
  }

  private Stance stance(int seat) {
    if (facts.riichi(seat) != RiichiState.NONE) return Stance.RIICHI;
    return seats.openMelds(seat) > 0 ? Stance.OPEN : Stance.CLOSED;
  }

  /** 牌のトークンの区分（色の入れ替えで数字は変わらない）。 */
  private TileClass tileClass(int token) {
    int kind = tokens.kind(token);
    if (kind >= Tiles.TON) return TileClass.HONOR;
    int number = kind % 9;
    return number == 0 || number == 8 ? TileClass.TERMINAL : TileClass.MIDDLE;
  }

  private Map<String, Object> report() {
    var report = new LinkedHashMap<String, Object>();
    var byStance = new LinkedHashMap<String, Object>();
    for (Stance stance : Stance.values()) {
      var line = new LinkedHashMap<String, Object>();
      line.put("tenpai", tenpai.get(stance).report());
      long[] counts = shanten.get(stance);
      line.put("shantenAccuracy", (double) counts[1] / counts[0]);
      line.put("danger", danger.get(stance).report());
      line.put("waits", waits.get(stance).report());
      var bySafety = new LinkedHashMap<String, Object>();
      dangerBySafety
          .get(stance)
          .forEach(
              (safetyClass, binary) -> {
                Map<String, Object> cell = binary.report();
                cell.put(
                    "predictedIfTenpai",
                    dangerIfTenpaiBySafety.get(stance).get(safetyClass).report().get("predicted"));
                bySafety.put(safetyClass.name(), cell);
              });
      line.put("tenpaiDangerBySafety", bySafety);
      byStance.put(stance.name(), line);
    }
    report.put("byStance", byStance);
    report.put("dealInPoints", reports(dealInPoints));
    report.put("dealInCostPerTile", reports(dealInCost));
    report.put("dealInPointsByOwnDora", reports(pointsByOwnDora));
    return report;
  }

  private static Map<String, Object> reports(Map<String, Points> points) {
    var result = new LinkedHashMap<String, Object>();
    points.forEach((key, value) -> result.put(key, value.report()));
    return result;
  }
}
