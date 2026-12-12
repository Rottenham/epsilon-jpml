package com.epsilon.prism.app;

import com.epsilon.agent.app.Context;
import com.epsilon.agent.app.Exit;
import com.epsilon.agent.app.Named;
import com.epsilon.agent.app.Outcome;
import com.epsilon.agent.app.Span;
import com.epsilon.agent.settings.Key;
import com.epsilon.agent.settings.Presence;
import com.epsilon.agent.settings.Range;
import com.epsilon.agent.settings.SettingsException;
import com.epsilon.grp.GrpCheckpoint;
import com.epsilon.grp.train.TrainingEnding;
import com.epsilon.prism.grp.OutcomeFit;
import com.epsilon.prism.settings.PrismSettings;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * run の数のファイルで局の結果のネットワーク q をゼロから学び、checkpoint を書く（{@link OutcomeFit}）。書いた q は
 * {@code phi.start.outcomes} に渡す。
 *
 * @param run 数のファイル（grp/counts）を持つ run のディレクトリ
 * @param cohorts 学習に使うコホートの範囲（初めの 2 コホートは使わない）
 * @param out 書く checkpoint のディレクトリ（まだ無いこと）
 * @param threads torch の演算スレッドの数
 * @param seed 並べ替えと重みの初期値に使う乱数の種
 */
@Named(
    value = "grp-outcomes",
    doc = "Train an outcome network from scratch on a run's counted hands, for phi.start.outcomes")
public record GrpOutcomeFit(
    @Key(doc = "Run directory with grp/counts", presence = Presence.REQUIRED) Path run,
    @Key(doc = "Cohorts to train on (a..b; the first two cohorts are never used)", presence = Presence.REQUIRED)
        String cohorts,
    @Key(doc = "Outcome network directory to write (must not exist yet)", presence = Presence.REQUIRED)
        Path out,
    @Key(doc = "Torch op threads", value = "4") @Range(min = 1) int threads,
    @Key(doc = "Random seed for shuffling and for the initial weights", value = "1") long seed)
    implements PrismCommand {

  public GrpOutcomeFit {
    Span.of("cohorts", cohorts);
  }

  @Override
  public Outcome run(Context<PrismSettings> context) throws Exception {
    context.requireNoLayers();
    if (Files.exists(out)) {
      throw new SettingsException(List.of("The output checkpoint " + out + " already exists"));
    }
    Span span = Span.of("cohorts", cohorts);
    OutcomeFit.Fitted fitted =
        OutcomeFit.fit(run, span.first(), span.last(), seed, threads, context.signals()::requested);
    if (fitted.trained().ending() == TrainingEnding.STOPPED) {
      return new Outcome(Exit.STOPPED, "stopped before the outcome network was trained");
    }
    GrpCheckpoint.write(fitted.network(), out);
    return Outcome.ok(
        String.format(
            Locale.ROOT,
            "q on cohorts %d..%d: %d games, %d rows, %d stop rows, %d half-epochs, stop NLL %.4f",
            fitted.first(),
            fitted.last(),
            fitted.games(),
            fitted.trainRows(),
            fitted.stopRows(),
            fitted.trained().halfEpochs(),
            fitted.trained().stopNll()));
  }
}
