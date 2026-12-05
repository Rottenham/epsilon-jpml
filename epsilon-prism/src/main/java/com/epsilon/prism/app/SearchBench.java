package com.epsilon.prism.app;

import com.epsilon.agent.observe.Observation;
import com.epsilon.agent.observe.ObservationBatch;
import com.epsilon.agent.observe.ObservationWriter;
import com.epsilon.agent.runtime.EventCacheSettings;
import com.epsilon.agent.runtime.InferenceSettings;
import com.epsilon.agent.runtime.Kernels;
import com.epsilon.agent.runtime.NetworkRuntime;
import com.epsilon.agent.runtime.Precision;
import com.epsilon.grp.Phi;
import com.epsilon.mahjong.engine.Boundary;
import com.epsilon.mahjong.engine.Decisions;
import com.epsilon.mahjong.engine.DrawOrder;
import com.epsilon.mahjong.engine.Engine;
import com.epsilon.mahjong.engine.RuleWorkspace;
import com.epsilon.mahjong.rules.RankUtility;
import com.epsilon.mahjong.rules.RoundOutcome;
import com.epsilon.mahjong.rules.TableState;
import com.epsilon.mahjong.rules.Variant;
import com.epsilon.mahjong.util.SeedMixer;
import com.epsilon.prism.core.Greedy;
import com.epsilon.prism.core.TwinDiscard;
import com.epsilon.prism.policy.NetworkPolicy;
import com.epsilon.prism.policy.PolicyRequest;
import com.epsilon.prism.run.Snapshot;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 対局中の探索の実験。1 席だけが探索で打ち、ほかの 3 席は同じバージョンを貪欲に打つ半荘を、席を回しながら打つ。探索は、判断する席から
 * 見えない牌を並べ直した局面（{@link Engine#resampleHidden}）を {@code worlds} 個作り、s の上位 {@code candidates} 手をそれぞれ局末まで
 * 全席貪欲に打って、局末の Φ（点数のなめらかな関数）の平均が最大の手を選ぶ。同じ局面の候補は同じ牌山で打つので、候補の差に牌の運は
 * 入らない。{@code search=false} なら 4 席とも貪欲に打つ（同じ種の対照）。
 *
 * <p>使い方: {@code java -cp jar com.epsilon.prism.app.SearchBench MODEL GAMES THREADS CANDIDATES WORLDS RIICHI_SWAPS SEED SEARCH GAP}。
 * ルールと効用はモデルの入力形式で決まる。model.json に {@code "variant": "JPML_4P"} のあるモデルは連盟のルールで打ち、最終得点で比べる。
 */
public final class SearchBench {

  private static final long WORLD_SALT = 0x3C6EF372FE94F82BL;

  private record Options(
      Path model,
      int games,
      int threads,
      int candidates,
      int worlds,
      int riichiSwaps,
      long seed,
      boolean search,
      double gap) {}

  /** 1 スレッドの作業領域。 */
  private static final class Worker {
    final RuleWorkspace ws;
    final ObservationWriter writer;
    final ObservationBatch batch;
    final Observation reader;
    final double[] phi;
    long searches;
    long searchNanos;

    Worker(Variant variant) {
      ws = new RuleWorkspace(variant);
      writer = new ObservationWriter(variant);
      batch = new ObservationBatch(variant, 1 << 16);
      reader = new Observation(variant);
      phi = new double[variant.seats()];
    }
  }

  private final Options options;
  private final NetworkPolicy network;

  /** ルールと効用はモデルの入力形式で決まる（連盟の印のあるモデルなら連盟のルールと最終得点）。 */
  private final Variant variant;

  private final int seats;
  private final RankUtility utility;
  private final Phi phi;

  /** 半荘ごとの探索の席の終局の効用。 */
  private double[] finalUtilities;

  private SearchBench(Options options, NetworkPolicy network) {
    this.options = options;
    this.network = network;
    variant = network.format().variant();
    seats = variant.seats();
    utility = network.format().utility();
    phi = Phi.scoreSmooth(variant, utility);
  }

  public static void main(String[] args) throws Exception {
    Options options =
        new Options(
            Path.of(args[0]),
            Integer.parseInt(args[1]),
            Integer.parseInt(args[2]),
            Integer.parseInt(args[3]),
            Integer.parseInt(args[4]),
            Integer.parseInt(args[5]),
            Long.parseLong(args[6]),
            Boolean.parseBoolean(args[7]),
            Double.parseDouble(args[8]));
    InferenceSettings inference =
        new InferenceSettings(
            List.of("gpu0"),
            Precision.BFLOAT16,
            Kernels.NATIVE,
            2048,
            16,
            2,
            4,
            new EventCacheSettings(EventCacheSettings.Mode.OFF, 0, 0.0625));
    try (NetworkRuntime runtime = new NetworkRuntime(inference);
        NetworkPolicy network =
            Snapshot.open(
                options.model(),
                inference.networkDevices().devices(),
                runtime,
                inference.maxBatch(),
                inference.precision(),
                inference.kernels())) {
      new SearchBench(options, network).run();
    }
  }

  private void run() throws InterruptedException {
    int[] ranks = new int[options.games()];
    finalUtilities = new double[options.games()];
    AtomicInteger next = new AtomicInteger();
    AtomicInteger done = new AtomicInteger();
    Worker[] workers = new Worker[options.threads()];
    long start = System.nanoTime();
    ExecutorService pool = Executors.newFixedThreadPool(options.threads());
    for (int thread = 0; thread < options.threads(); thread++) {
      Worker worker = workers[thread] = new Worker(variant);
      pool.execute(
          () -> {
            for (int game = next.getAndIncrement(); game < options.games(); game = next.getAndIncrement()) {
              ranks[game] = playGame(worker, options.seed() + game, game, game % seats);
              int finished = done.incrementAndGet();
              if (finished % 20 == 0 || finished == options.games()) {
                report(ranks, finished, workers, start);
              }
            }
          });
    }
    pool.shutdown();
    if (!pool.awaitTermination(7, TimeUnit.DAYS)) {
      throw new IllegalStateException("The bench did not finish");
    }
  }

  private synchronized void report(int[] ranks, int finished, Worker[] workers, long start) {
    double[] shares = new double[seats];
    double sum = 0;
    double squares = 0;
    double utilitySum = 0;
    double utilitySquares = 0;
    int counted = 0;
    for (int game = 0; game < ranks.length; game++) {
      int rank = ranks[game];
      if (rank > 0) {
        shares[rank - 1]++;
        sum += rank;
        squares += (double) rank * rank;
        utilitySum += finalUtilities[game];
        utilitySquares += finalUtilities[game] * finalUtilities[game];
        counted++;
      }
    }
    double mean = sum / counted;
    double error = Math.sqrt((squares / counted - mean * mean) / counted);
    double meanUtility = utilitySum / counted;
    double utilityError = Math.sqrt((utilitySquares / counted - meanUtility * meanUtility) / counted);
    long searches = Arrays.stream(workers).filter(w -> w != null).mapToLong(w -> w.searches).sum();
    long nanos = Arrays.stream(workers).filter(w -> w != null).mapToLong(w -> w.searchNanos).sum();
    System.out.printf(
        "games=%d meanRank=%.3f+-%.3f meanUtility=%.4f+-%.4f shares=%.3f/%.3f/%.3f/%.3f searches=%d msPerSearch=%.1f elapsed=%.0fs%n",
        finished,
        mean,
        error,
        meanUtility,
        utilityError,
        shares[0] / counted,
        shares[1] / counted,
        shares[2] / counted,
        shares[3] / counted,
        searches,
        searches == 0 ? 0 : nanos / 1e6 / searches,
        (System.nanoTime() - start) / 1e9);
  }

  /**
   * 半荘を 1 つ打ち、探索の席の局ごとの結果（局数・和了・放銃・立直）と最終の点を 1 行に書いて、最終順位（1 始まり、同点は席の番号の
   * 小さい方が上）を返す。
   */
  private int playGame(Worker worker, long seed, int game, int searchSeat) {
    Engine engine = new Engine(variant);
    engine.startGame(seed, DrawOrder.SEAT_STREAMS);
    Boundary boundary = engine.advance(worker.ws);
    int[] choices = new int[seats - 1];
    long decision = 0;
    int hands = 0;
    int wins = 0;
    int dealIns = 0;
    int riichis = 0;
    int searches = 0;
    int eligibles = 0;
    while (true) {
      if (boundary != Boundary.DECISIONS) {
        RoundOutcome outcome = engine.roundEnd().outcome();
        hands++;
        for (int i = 0; i < outcome.winnerCount(); i++) {
          wins += outcome.winner(i) == searchSeat ? 1 : 0;
        }
        dealIns += outcome.loser() == searchSeat ? 1 : 0;
        riichis += (outcome.riichiMask() >> searchSeat & 1);
        if (boundary == Boundary.GAME_END) {
          break;
        }
        boundary = engine.advance(worker.ws);
        continue;
      }
      decision++;
      Decisions decisions = engine.decisions();
      List<PolicyRequest> rows = infer(worker, List.of(engine));
      for (int slot = 0; slot < decisions.size(); slot++) {
        PolicyRequest row = rows.get(slot);
        boolean eligible =
            decisions.size() == 1 && decisions.seat(slot) == searchSeat && row.scores.length > 1;
        boolean searched = options.search() && eligible && topGap(row.scores) < options.gap();
        eligibles += eligible ? 1 : 0;
        searches += searched ? 1 : 0;
        choices[slot] =
            searched
                ? search(worker, engine, searchSeat, row.scores, SeedMixer.indexed(seed, WORLD_SALT, decision))
                : greedy(row);
      }
      boundary = engine.commit(choices, worker.ws);
    }
    TableState table = engine.roundEnd().next();
    double[] finalValues = new double[seats];
    utility.finalValues(table, finalValues);
    finalUtilities[game] = finalValues[searchSeat];
    int rank = 1;
    for (int seat = 0; seat < seats; seat++) {
      if (table.score(seat) > table.score(searchSeat)
          || (table.score(seat) == table.score(searchSeat) && seat < searchSeat)) {
        rank++;
      }
    }
    System.out.printf(
        "game=%d seat=%d rank=%d score=%d utility=%.4f hands=%d wins=%d dealins=%d riichi=%d searches=%d eligible=%d%n",
        game, searchSeat, rank, table.score(searchSeat), finalValues[searchSeat], hands, wins, dealIns, riichis,
        searches, eligibles);
    return rank;
  }

  /** s の最大と 2 番目の差。 */
  private static double topGap(float[] scores) {
    float first = Float.NEGATIVE_INFINITY;
    float second = Float.NEGATIVE_INFINITY;
    for (float score : scores) {
      if (score > first) {
        second = first;
        first = score;
      } else if (score > second) {
        second = score;
      }
    }
    return first - second;
  }

  /**
   * 見えない牌を並べ直した局面ごとに、s の上位の候補を局末まで打ち、Φ の平均が最大の候補の合法手の番号を返す。
   *
   * @param scores 判断する席の合法手ごとの s
   */
  private int search(Worker worker, Engine engine, int seat, float[] scores, long seed) {
    long begin = System.nanoTime();
    Integer[] order = new Integer[scores.length];
    for (int a = 0; a < order.length; a++) order[a] = a;
    Arrays.sort(order, (x, y) -> Float.compare(scores[y], scores[x]));
    int candidates = Math.min(options.candidates(), scores.length);
    List<Engine> rollouts = new ArrayList<>(candidates * options.worlds());
    List<Boundary> boundaries = new ArrayList<>(candidates * options.worlds());
    int[] choices = new int[seats - 1];
    for (int world = 0; world < options.worlds(); world++) {
      Engine resampled = engine.copy();
      resampled.resampleHidden(
          seat, SeedMixer.indexed(seed, WORLD_SALT, world), options.riichiSwaps(), worker.ws);
      for (int k = 0; k < candidates; k++) {
        Engine rollout = resampled.copy();
        choices[0] = order[k];
        boundaries.add(rollout.commit(choices, worker.ws));
        rollouts.add(rollout);
      }
    }
    while (true) {
      List<Engine> active = new ArrayList<>();
      List<Integer> positions = new ArrayList<>();
      for (int i = 0; i < rollouts.size(); i++) {
        if (boundaries.get(i) == Boundary.DECISIONS) {
          active.add(rollouts.get(i));
          positions.add(i);
        }
      }
      if (active.isEmpty()) {
        break;
      }
      List<PolicyRequest> rows = infer(worker, active);
      int row = 0;
      for (int j = 0; j < active.size(); j++) {
        Engine rollout = active.get(j);
        int[] greedyChoices = new int[seats - 1];
        for (int slot = 0; slot < rollout.decisions().size(); slot++) {
          greedyChoices[slot] = greedy(rows.get(row++));
        }
        boundaries.set(positions.get(j), rollout.commit(greedyChoices, worker.ws));
      }
    }
    double[] values = new double[candidates];
    for (int i = 0; i < rollouts.size(); i++) {
      phi.values(rollouts.get(i).roundEnd().next(), worker.phi);
      values[i % candidates] += worker.phi[seat];
    }
    int best = 0;
    for (int k = 1; k < candidates; k++) {
      if (values[k] > values[best]) best = k;
    }
    worker.searches++;
    worker.searchNanos += System.nanoTime() - begin;
    return order[best];
  }

  /** 判断の時点のエンジンの、全ての判断する席の O をまとめて推論し、エンジンと判断の順に要求を返す。 */
  private List<PolicyRequest> infer(Worker worker, List<Engine> engines) {
    worker.batch.clear();
    List<PolicyRequest> rows = new ArrayList<>();
    for (Engine engine : engines) {
      Decisions decisions = engine.decisions();
      for (int slot = 0; slot < decisions.size(); slot++) {
        int index =
            worker.writer.capture(engine.view(decisions.seat(slot)), decisions, slot, worker.batch);
        rows.add(
            new PolicyRequest(
                this, 0, index, null, null, false, 0, worker.batch, index,
                worker.reader.bind(worker.batch, index)));
      }
    }
    for (int from = 0; from < rows.size(); from += network.maxBatch(0)) {
      List<PolicyRequest> chunk = rows.subList(from, Math.min(rows.size(), from + network.maxBatch(0)));
      while (true) {
        var attempt = network.tryAcquireIngress(0);
        if (attempt.acquired()) {
          network.submit(chunk, attempt.ingress()).join();
          break;
        }
        attempt.available().join();
      }
    }
    return rows;
  }

  /** s が最大の手（同点は p0、それも同じなら番号の小さい手）を、同値な打牌の切る方に替えた合法手の番号。 */
  private static int greedy(PolicyRequest row) {
    return TwinDiscard.TSUMOGIRI.play(row.legal(), Greedy.argmax(row.scores, row.prior, row.scores.length));
  }
}
