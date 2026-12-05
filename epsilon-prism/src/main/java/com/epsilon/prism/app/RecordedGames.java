package com.epsilon.prism.app;

import com.epsilon.agent.app.Span;
import com.epsilon.agent.settings.SettingsException;
import com.epsilon.grp.train.GameCohort;
import com.epsilon.grp.train.GameRecord;
import com.epsilon.grp.train.GameRecordCodec;
import com.epsilon.mahjong.rules.Variant;
import com.epsilon.prism.grp.GrpFiles;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * run の確定済みのコホートにある半荘の記録（grp/records）。ルールは記録のファイルから読む。
 *
 * @param cohorts 読んだコホート（番号の順）
 * @param games 読んだ半荘（コホートの順）
 */
record RecordedGames(Variant variant, List<Integer> cohorts, List<GameRecord> games) {

  /**
   * @param name エラーメッセージに書く範囲のキーの名前
   * @param span 読むコホートの範囲（null なら記録のある確定済みのコホートの全て）
   * @throws SettingsException 範囲に記録のある確定済みのコホートが無いとき
   * @throws IllegalStateException コホートのルールが揃っていないとき
   */
  static RecordedGames read(Path run, String name, Span span) throws IOException {
    GrpFiles files = new GrpFiles(run);
    List<Integer> cohorts = new ArrayList<>();
    for (int cohort : files.recordedCohorts()) {
      if (files.recorded(cohort)
          && (span == null || (cohort >= span.first() && cohort <= span.last()))) {
        cohorts.add(cohort);
      }
    }
    if (cohorts.isEmpty()) {
      String where = span == null ? "" : " in " + name + " " + span;
      throw new SettingsException(
          List.of("The run " + run + " has no sealed cohort with game records" + where));
    }
    Variant variant = null;
    List<GameRecord> games = new ArrayList<>();
    for (int cohort : cohorts) {
      GameCohort recorded = GameRecordCodec.read(files.records(cohort));
      if (variant == null) {
        variant = recorded.variant();
      } else if (recorded.variant() != variant) {
        throw new IllegalStateException(
            "Variant mismatch: expected "
                + variant
                + " but found "
                + recorded.variant()
                + " in "
                + files.records(cohort));
      }
      games.addAll(recorded.games());
    }
    return new RecordedGames(variant, List.copyOf(cohorts), List.copyOf(games));
  }
}
