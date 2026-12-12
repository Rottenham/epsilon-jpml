package com.epsilon.prism.grp;

import com.epsilon.agent.settings.RecordFile;
import com.epsilon.grp.FinalRound;
import com.epsilon.grp.OutcomeNetwork;
import com.epsilon.grp.train.CountFile;
import com.epsilon.grp.train.CountedHands;
import com.epsilon.grp.train.GateCohort;
import com.epsilon.grp.train.GrpInit;
import com.epsilon.grp.train.OutcomeRows;
import com.epsilon.grp.train.OutcomeTrained;
import com.epsilon.grp.train.OutcomeTrainer;
import com.epsilon.grp.train.RecencyWindow;
import com.epsilon.mahjong.rules.Variant;
import java.io.IOException;
import java.nio.file.Path;
import java.util.function.BooleanSupplier;

/**
 * run の外で、局の結果のネットワーク q を run の grp/counts からゼロから学ぶ。形と学び方は学び直し（{@link GrpRefitter}）の q と
 * 同じで、学び方の値は既定値。行は学び直しと同じく、次局が南場の最後の局から先の局末（{@link FinalRound#covers}）だけ。範囲の
 * コホートの重みは一様。初めの {@value RecencyWindow#SKIPPED_COHORTS} コホートは、学び直しと同じく使わない。書いた q は
 * {@code phi.start.outcomes} に渡せるので、最初の項目から LATE と LATE_MERGED のモードで数え上げられる。
 */
public final class OutcomeFit {

  private OutcomeFit() {}

  /**
   * 学んだ q とその要約。
   *
   * @param network 学んだ q（止めたら null）
   * @param first 使った最初のコホート
   * @param last 使った最後のコホート
   * @param games 使った半荘の数
   * @param trainRows 学習の行の数
   * @param stopRows 早期終了用の検証の行の数
   * @param trained 学習の結果
   */
  public record Fitted(
      OutcomeNetwork network,
      int first,
      int last,
      long games,
      int trainRows,
      int stopRows,
      OutcomeTrained trained) {}

  /**
   * コホート {@code first}..{@code last} の数のファイルで q を学ぶ。
   *
   * @param run 数のファイル（grp/counts）を持つ run のディレクトリ
   * @param stop 停止のフラグ（学習の各ステップの前に見る）
   * @throws IllegalArgumentException 範囲に使えるコホートが無いとき、ルールの違う数のファイルが混ざるとき、行が無いとき
   * @throws IOException 数のファイルが読めないとき
   */
  public static Fitted fit(
      Path run, int first, int last, long seed, int threads, BooleanSupplier stop)
      throws IOException {
    RecencyWindow window = RecencyWindow.uniform(last, last - first + 1);
    if (window.cohorts() == 0) {
      throw new IllegalArgumentException(
          "No cohort in "
              + first
              + ".."
              + last
              + " after the first "
              + RecencyWindow.SKIPPED_COHORTS
              + ", which the refits never use");
    }
    GrpFiles files = new GrpFiles(run);
    Variant variant = null;
    OutcomeRows.Builder builder = null;
    long games = 0;
    for (int cohort = window.first(); cohort <= last; cohort++) {
      CountedHands counted = CountFile.read(files.counts(cohort));
      if (variant == null) {
        variant = counted.variant();
        builder = OutcomeRows.builder(variant, window, GateCohort.NEXT, FinalRound::covers);
      } else if (counted.variant() != variant) {
        throw new IllegalArgumentException(
            "Cohort " + cohort + " counts " + counted.variant() + ", not " + variant);
      }
      builder.add(cohort, counted);
      games += counted.games();
    }
    OutcomeRows.Split rows = builder.build();
    if (rows.train().size() == 0 || rows.stop().size() == 0) {
      throw new IllegalArgumentException(
          "No final-round TRAIN or STOP rows in " + games + " counted games of " + window);
    }
    GrpOperations defaults =
        RecordFile.read(GrpOperations.class, "{}", "GRP training defaults").value();
    OutcomeTrained trained =
        OutcomeTrainer.train(
            GrpRefitter.outcomeShape(variant),
            null,
            rows.train(),
            rows.stop(),
            GrpRefitter.rule(defaults, GrpInit.SCRATCH, seed),
            threads,
            stop);
    return new Fitted(
        trained.network(),
        window.first(),
        last,
        games,
        rows.train().size(),
        rows.stop().size(),
        trained);
  }
}
