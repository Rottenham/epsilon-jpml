package com.epsilon.prism.app;

import com.epsilon.agent.app.Context;
import com.epsilon.agent.app.Exit;
import com.epsilon.agent.app.Named;
import com.epsilon.agent.app.Outcome;
import com.epsilon.agent.app.Span;
import com.epsilon.agent.settings.Key;
import com.epsilon.agent.settings.Presence;
import com.epsilon.agent.settings.Range;
import com.epsilon.agent.settings.RecordFile;
import com.epsilon.agent.settings.SettingsException;
import com.epsilon.grp.GrpCheckpoint;
import com.epsilon.grp.GrpOutcomes;
import com.epsilon.grp.GrpShape;
import com.epsilon.grp.GrpState;
import com.epsilon.grp.Phi;
import com.epsilon.grp.train.GameRecord;
import com.epsilon.grp.train.GateCohort;
import com.epsilon.grp.train.GrpInit;
import com.epsilon.grp.train.GrpRows;
import com.epsilon.grp.train.GrpTrained;
import com.epsilon.grp.train.GrpTrainer;
import com.epsilon.grp.train.LogGames;
import com.epsilon.grp.train.RecencyWindow;
import com.epsilon.grp.train.TrainingEnding;
import com.epsilon.mahjong.rules.JpmlScore;
import com.epsilon.mahjong.rules.RankUtility;
import com.epsilon.mahjong.rules.Variant;
import com.epsilon.prism.grp.GrpOperations;
import com.epsilon.prism.grp.GrpRefitter;
import com.epsilon.prism.settings.PrismSettings;
import com.epsilon.prism.variant.PrismVariant;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * run の半荘の記録で GRP をゼロから学習し、checkpoint を書く。形と学び方は自分の GRP の学び直し（{@link GrpRefitter}）と同じで、
 * 学び方の値は既定値。学習に使わなかった確かめのコホートでは、局末ごとに
 * 3 つの Φ（局末の点を最終の点とみなす SCORE_RANK、点数のなめらかな関数 SCORE_SMOOTH、学習した GRP）を、その半荘の実際の最終の効用と
 * 比べる。誤差は 1 席・1 局末あたりの二乗誤差の平方根で、次局ごとと全体に出す。JPML では得点（効用 × 30）、ほかのルールでは効用の単位。
 * SCORE_SMOOTH と GRP の二乗誤差の差の標準誤差は、半荘を単位に求める（同じ半荘の局末は独立でないため）。
 *
 * @param run 半荘の記録を持つ run のディレクトリ
 * @param train 学習に使うコホートの範囲
 * @param check 比べるコホートの範囲（学習の範囲と重ならないこと）
 * @param out 書く checkpoint のディレクトリ（まだ無いこと）
 * @param threads torch の演算スレッドの数
 * @param seed 並べ替えと重みの初期値に使う乱数の種
 * @param scores true なら点の頭（{@link GrpShape#scores}）を持つ GRP を学ぶ
 */
@Named(
    value = "grp-fit",
    doc =
        "Train a GRP from scratch on a run's game records and compare its Φ with the score-only Φ"
            + " on held-out cohorts")
public record GrpFit(
    @Key(doc = "Run directory with game records", presence = Presence.REQUIRED) Path run,
    @Key(doc = "Cohorts to train on (a..b)", presence = Presence.REQUIRED) String train,
    @Key(doc = "Held-out cohorts to compare on (a..b)", presence = Presence.REQUIRED) String check,
    @Key(doc = "GRP checkpoint directory to write (must not exist yet)", presence = Presence.REQUIRED)
        Path out,
    @Key(doc = "Torch op threads", value = "1") @Range(min = 1) int threads,
    @Key(doc = "Random seed for shuffling and for the initial weights", value = "1") long seed,
    @Key(doc = "Also learn a head for the expected final scores", value = "false") boolean scores)
    implements PrismCommand {

  private static final String[] NAMES = {"SCORE_RANK", "SCORE_SMOOTH", "GRP"};

  public GrpFit {
    Span trained = Span.of("train", train);
    Span checked = Span.of("check", check);
    if (trained.first() <= checked.last() && checked.first() <= trained.last()) {
      throw new IllegalArgumentException("--train " + train + " overlaps --check " + check);
    }
  }

  @Override
  public Outcome run(Context<PrismSettings> context) throws Exception {
    context.requireNoLayers();
    if (Files.exists(out)) {
      throw new SettingsException(List.of("The output checkpoint " + out + " already exists"));
    }
    RecordedGames training = RecordedGames.read(run, "train", Span.of("train", train));
    RecordedGames held = RecordedGames.read(run, "check", Span.of("check", check));
    Variant variant = training.variant();
    if (held.variant() != variant) {
      throw new IllegalStateException("Train is " + variant + " but check is " + held.variant());
    }
    GrpOperations defaults =
        RecordFile.read(GrpOperations.class, "{}", "GRP training defaults").value();
    GrpRows.Split rows =
        GrpRows.builder(variant, RecencyWindow.uniform(LogGames.COHORT, 1), GateCohort.NEXT)
            .add(LogGames.COHORT, training.games())
            .build();
    GrpShape base = GrpRefitter.shape(variant);
    GrpTrained trained =
        GrpTrainer.train(
            new GrpShape(variant, base.fields(), base.hidden(), base.phaseHeads(), scores),
            null,
            rows.train(),
            rows.stop(),
            GrpRefitter.rule(defaults, GrpInit.SCRATCH, seed),
            threads,
            context.signals()::requested);
    if (trained.ending() == TrainingEnding.STOPPED) {
      return new Outcome(Exit.STOPPED, "stopped before the GRP was trained");
    }
    GrpCheckpoint.write(trained.network(), out);
    RankUtility utility = PrismVariant.of(variant).input().utility();
    List<Phi> phis =
        List.of(
            Phi.scoreRank(variant, utility),
            Phi.scoreSmooth(variant, utility),
            Phi.of(trained.network(), utility));
    Comparison comparison = Comparison.of(variant, utility, phis, held.games());
    double unit = utility == RankUtility.JPML ? JpmlScore.POINTS_PER_UTILITY : 1;
    PrintStream print = context.out();
    print.printf(
        Locale.ROOT,
        "trained on %d games (%d rows, %d stop rows): stop NLL %.4f (uniform %.4f)%n",
        training.games().size(),
        rows.train().size(),
        rows.stop().size(),
        trained.stopNll(),
        Math.log(GrpOutcomes.of(variant).count()));
    for (int round = 0; round < comparison.hands.length; round++) {
      if (comparison.hands[round] > 0) {
        print.printf(
            Locale.ROOT,
            "next round %2d: %7d seat-hands%s%n",
            round,
            comparison.hands[round],
            errors(comparison.squares[round], comparison.hands[round], unit));
      }
    }
    long seatHands = comparison.seatHands();
    double gain = comparison.gainMean() * unit * unit;
    double gainError = comparison.gainError() * unit * unit;
    print.printf(
        Locale.ROOT,
        "all %d held-out games, %d seat-hands:%s; SCORE_SMOOTH - GRP squared error %.3f ± %.3f%n",
        held.games().size(),
        seatHands,
        errors(comparison.total, seatHands, unit),
        gain,
        gainError);
    return Outcome.ok(
        String.format(
            Locale.ROOT,
            "variant=%s stopNll=%.4f smoothMinusGrp=%.4f±%.4f",
            variant,
            trained.stopNll(),
            gain,
            gainError));
  }

  private static String errors(double[] squares, long count, double unit) {
    StringBuilder text = new StringBuilder();
    for (int index = 0; index < NAMES.length; index++) {
      text.append(
          String.format(
              Locale.ROOT, " %s %.3f", NAMES[index], Math.sqrt(squares[index] / count) * unit));
    }
    return text.toString();
  }

  /**
   * 確かめの半荘での二乗誤差の和。
   *
   * @param squares 次局ごと・Φ ごとの二乗誤差の和（[次局][Φ]）
   * @param hands 次局ごとの席・局末の数
   * @param total Φ ごとの二乗誤差の和
   * @param gains 半荘ごとの、SCORE_SMOOTH と GRP の二乗誤差の差の和
   * @param counts 半荘ごとの席・局末の数
   */
  private record Comparison(
      double[][] squares, long[] hands, double[] total, double[] gains, long[] counts) {

    static Comparison of(
        Variant variant, RankUtility utility, List<Phi> phis, List<GameRecord> games) {
      int seats = variant.seats();
      double[][] squares = new double[variant.finalRound() + 1][phis.size()];
      long[] hands = new long[squares.length];
      double[] total = new double[phis.size()];
      double[] gains = new double[games.size()];
      long[] counts = new long[games.size()];
      double[] realized = new double[seats];
      double[] predicted = new double[seats];
      double[] square = new double[phis.size()];
      for (int game = 0; game < games.size(); game++) {
        GameRecord record = games.get(game);
        utility.finalValues(variant, record.finalScores(), realized);
        for (GrpState state : record.handEnds()) {
          for (int index = 0; index < phis.size(); index++) {
            phis.get(index).values(state, predicted);
            square[index] = 0;
            for (int seat = 0; seat < seats; seat++) {
              double error = predicted[seat] - realized[seat];
              square[index] += error * error;
            }
            squares[state.round()][index] += square[index];
            total[index] += square[index];
          }
          hands[state.round()] += seats;
          gains[game] += square[1] - square[2];
          counts[game] += seats;
        }
      }
      return new Comparison(squares, hands, total, gains, counts);
    }

    long seatHands() {
      long sum = 0;
      for (long count : counts) sum += count;
      return sum;
    }

    /** 席・局末あたりの差の平均（比の推定量）。 */
    double gainMean() {
      double sum = 0;
      for (double gain : gains) sum += gain;
      return sum / seatHands();
    }

    /** 半荘を単位にした、差の平均の標準誤差。 */
    double gainError() {
      double mean = gainMean();
      double variance = 0;
      for (int game = 0; game < gains.length; game++) {
        double residual = gains[game] - counts[game] * mean;
        variance += residual * residual;
      }
      return Math.sqrt(variance * gains.length / (gains.length - 1.0)) / seatHands();
    }
  }
}
