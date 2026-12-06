package com.epsilon.prism.learn;

import com.epsilon.agent.observe.Observation;
import com.epsilon.prism.core.AgariOrder;
import com.epsilon.prism.core.DecisionClass;
import com.epsilon.prism.luck.LedgerCorrection;
import com.epsilon.prism.luck.LedgerOutcome;
import com.epsilon.prism.luck.LuckSettlement;
import com.epsilon.prism.rows.Row;
import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.Executors;
import java.util.function.IntFunction;

/**
 * 生徒に渡す教師の作り方。運の精算の補正があれば、行の教師の値を Ỹ = Y − β_c·L にする（{@link LedgerCorrection#values}）。
 * アンカーがあれば、その後で測った手の値を (1 − w)·Ỹ + w·s_アンカー にする（{@link #anchored}）。系譜では、アンカーは学習する
 * ネットワークを凍結した θ_t で、w = 1 − K′、補助のヘッドの項のゲインは K′ にする。refit（replay）は {@link #RAW} を使う。
 *
 * <p>アンカーの s は、学習の前に全ての行の分を計算してホストに置く（{@link AnchorScores}）。符号化のスレッドが行のストアの番号で引いて
 * 混ぜるので、学習のレーンはアンカーを持たない。
 *
 * <p>残りの手を確率で測ったラベル行（{@link Row#thinned}）では、候補の全ての手に教師を入れる（{@link #reweighted}）。確率で測った手は
 * 打った手との差を確率で割り戻し、測らなかった手には打った手の差を入れるので、損失の勾配の期待値は全ての手を測った行と同じになる。
 * 割り戻しはアンカーの s を基準にするので、アンカーの無い教師では測った手だけに教師を入れる。
 *
 * @param correction 運の精算の補正（null なら生の Y を使う）
 * @param anchor 学習に使う全ての行のアンカーの s（null ならアンカーなし）
 * @param anchorWeight アンカーの重み w（[0, 1)。アンカーがなければ 0）
 * @param gain 補助のヘッドの項に掛けるゲイン K′（(0, 1]）
 * @param cohortCorrection 行のストアの番号から、その行に使う運の精算の補正を返す（null なら全ての行に {@code correction} を使う。null を
 *     返した行は生の Y を使う）
 * @param agariOrder 証明できる和了の順序を教師に反映するか（null は {@link AgariOrder.Mode#LEGACY}）
 */
public record Teacher(
    LedgerCorrection correction,
    AnchorScores anchor,
    double anchorWeight,
    float gain,
    IntFunction<LedgerCorrection> cohortCorrection,
    AgariOrder.Mode agariOrder) {

  /**
   * 全ての行に同じ補正を使う教師を作る。和了の順序制約は掛けない。
   *
   * @param correction 運の精算の補正（null なら生の Y を使う）
   * @param anchor 学習に使う全ての行のアンカーの s（null ならアンカーなし）
   * @param anchorWeight アンカーの重み w（[0, 1)。アンカーがなければ 0）
   * @param gain 補助のヘッドの項に掛けるゲイン K′（(0, 1]）
   */
  public Teacher(
      LedgerCorrection correction, AnchorScores anchor, double anchorWeight, float gain) {
    this(correction, anchor, anchorWeight, gain, null, AgariOrder.Mode.LEGACY);
  }

  /**
   * 行ごとの補正を使う教師を作る。和了の順序制約は掛けない。
   *
   * @param correction 運の精算の補正（null なら生の Y を使う）
   * @param anchor 学習に使う全ての行のアンカーの s（null ならアンカーなし）
   * @param anchorWeight アンカーの重み w（[0, 1)。アンカーがなければ 0）
   * @param gain 補助のヘッドの項に掛けるゲイン K′（(0, 1]）
   * @param cohortCorrection 行ごとの運の精算の補正
   */
  public Teacher(
      LedgerCorrection correction,
      AnchorScores anchor,
      double anchorWeight,
      float gain,
      IntFunction<LedgerCorrection> cohortCorrection) {
    this(correction, anchor, anchorWeight, gain, cohortCorrection, AgariOrder.Mode.LEGACY);
  }

  /** 生の Y を使い、アンカーなし、ゲイン 1 の教師（replay の学習に使う）。 */
  public static final Teacher RAW = new Teacher(null, null, 0, 1f);

  /**
   * 値の組み合わせを確かめる。
   *
   * @throws IllegalArgumentException アンカーの重みかゲインが範囲の外のとき、またはアンカーの s がないのにアンカーの重みが正のとき
   */
  public Teacher {
    if (!(anchorWeight >= 0 && anchorWeight < 1)) {
      throw new IllegalArgumentException("anchor weight must be in [0, 1): " + anchorWeight);
    }
    if (anchorWeight > 0 && anchor == null) {
      throw new IllegalArgumentException("an anchor weight needs anchor scores");
    }
    if (!(gain > 0 && gain <= 1)) {
      throw new IllegalArgumentException("gain must be in (0, 1]: " + gain);
    }
    if (agariOrder == null) {
      agariOrder = AgariOrder.Mode.LEGACY;
    }
  }

  /** 和了の順序モードを変えた教師を返す。 */
  public Teacher withAgariOrder(AgariOrder.Mode mode) {
    return new Teacher(correction, anchor, anchorWeight, gain, cohortCorrection, mode);
  }

  /**
   * 行の教師の値を返す。補正した値に、アンカーがあればアンカーの s を混ぜる。補正が無いときや、帳簿が無くて補正しない行では、値は行の
   * 配列そのものになる。そのときは行の配列を書き換えず、新しい配列に混ぜる。補正で新しく作った配列なら、その上に混ぜる。
   *
   * @param row 行
   * @param id 行のストアの番号（アンカーの s を引くのに使う）
   * @param o 行の O（同値な打牌の組を読む。残りの手を確率で測った行で使い、ほかは null でよい）
   * @return 合法手ごとの教師（測らない手は NaN）
   * @throws IllegalArgumentException アンカーの s にこの行がないとき、または手の数が行と違うとき
   * @throws IllegalStateException {@link AgariOrder.Mode#CERTIFIED} で証明結果なしに呼ばれたとき
   */
  float[] values(Row row, int id, Observation o) {
    if (agariOrder == AgariOrder.Mode.CERTIFIED) {
      throw new IllegalStateException("Certified agari order requires a row certification");
    }
    float[] raw = row.values();
    LedgerCorrection selected = cohortCorrection == null ? correction : cohortCorrection.apply(id);
    float[] values = selected == null ? raw : selected.values(row);
    if (row.thinned()) return thinned(row, id, o, values);
    if (!anchored()) return values;
    return anchored(
        values, anchor.scores(id), anchorWeight, values == raw ? new float[raw.length] : values);
  }

  /** {@link #values(Row, int, Observation)} で、O を読まない行の教師を返す。 */
  float[] values(Row row, int id) {
    return values(row, id, (Observation) null);
  }

  /**
   * 行の教師の値を返す。{@link AgariOrder.Mode#CERTIFIED} で証明辺がある行は、終局和了の枝の値を帳簿補正なし（生のラベルそのまま、
   * C_win = 0）にし、アンカーを混ぜた後に証明辺に反していれば星型 DAG へ二乗距離射影を 1 回だけ掛ける。証明辺の無い行は従来と
   * ビット単位で同じ。
   *
   * @param row 行
   * @param id 行のストアの番号（アンカーの s を引くのに使う）
   * @param o 行の O（{@link #values(Row, int, Observation)} と同じ）
   * @param certification その行の和了の証明結果（null は証明辺なしと同じ）
   * @return 合法手ごとの教師（測らない手は NaN）
   * @throws IllegalArgumentException アンカーの s にこの行がないとき、手の数が行と違うとき、または証明辺のある行が残りの手を確率で
   *     測った行のとき
   */
  public float[] values(Row row, int id, Observation o, AgariOrder.Certification certification) {
    float[] raw = row.values();
    LedgerCorrection selected = cohortCorrection == null ? correction : cohortCorrection.apply(id);
    float[] values = selected == null ? raw : selected.values(row);
    if (agariOrder == AgariOrder.Mode.LEGACY || certification == null || !certification.hasEdge()) {
      if (row.thinned()) return thinned(row, id, o, values);
      if (!anchored()) return values;
      return anchored(
          values, anchor.scores(id), anchorWeight, values == raw ? new float[raw.length] : values);
    }
    if (row.thinned()) {
      throw new IllegalArgumentException("A row with a certified win measures every candidate");
    }
    int winAction = certification.action();
    if (!Float.isNaN(raw[winAction])
        && Float.floatToRawIntBits(values[winAction]) != Float.floatToRawIntBits(raw[winAction])) {
      if (values == raw) {
        values = raw.clone();
      }
      values[winAction] = raw[winAction];
    }
    if (anchored()) {
      values =
          anchored(
              values,
              anchor.scores(id),
              anchorWeight,
              values == raw ? new float[raw.length] : values);
    }
    if (AgariOrder.violates(values, winAction, certification.top())) {
      if (values == raw) {
        values = raw.clone();
      }
      AgariOrder.project(values, winAction, certification.top());
    }
    return values;
  }

  /** {@link #values(Row, int, Observation, AgariOrder.Certification)} で、O を読まない行の教師を返す。 */
  public float[] values(Row row, int id, AgariOrder.Certification certification) {
    return values(row, id, null, certification);
  }

  /**
   * 残りの手を確率で測った行の教師を返す。アンカーの s があれば候補の全ての手に教師を入れ（{@link #reweighted}）、無ければ補正した値を
   * そのまま返す（測った手だけに教師が入る）。
   *
   * @param values 補正した Y
   * @throws IllegalArgumentException アンカーの s があるのに行の O が無いとき
   */
  private float[] thinned(Row row, int id, Observation o, float[] values) {
    if (anchor == null) return values;
    if (o == null) {
      throw new IllegalArgumentException("A thinned row needs its observation");
    }
    int[] representatives = new int[values.length];
    for (int a = 0; a < values.length; a++) representatives[a] = o.representative(a);
    return reweighted(
        values,
        anchor.scores(id),
        anchorWeight,
        row.played(),
        row.support(),
        row.propensity(),
        representatives);
  }

  /** 学習に使う主経路の和了判断で、同じアンカーが選んだ対抗手との教師差を記録する。 */
  public static LedgerOutcome auditWins(
      LuckSettlement settlement,
      LedgerOutcome outcome,
      CohortStore store,
      int[] selected,
      AnchorScores anchor)
      throws IOException {
    if (outcome.calibration() == null
        && (outcome.roots() == null || outcome.roots().model() == null)) return outcome;
    int[] finals = winRows(store, selected);
    Row[] read;
    try (var readers = Executors.newFixedThreadPool(2)) {
      read = store.read(finals, readers, 2);
    }
    var scores = anchor == null ? null : Arrays.stream(finals).mapToObj(anchor::scores).toList();
    return settlement.gates(outcome, Arrays.asList(read), scores);
  }

  /** 選んだ行から、主経路の終盤の和了判断を取り出す。 */
  public static int[] winRows(CohortStore store, int[] selected) {
    return Arrays.stream(selected)
        .filter(
            id -> {
              var index = store.index(id);
              return index.source() == Row.Source.MAIN
                  && index.decisionClass() == DecisionClass.FINAL_END;
            })
        .toArray();
  }

  boolean anchored() {
    return anchorWeight > 0;
  }

  /**
   * アンカーを混ぜた目標を書く。測った手（値が NaN でない手）は (1 − w)·Y + w·s_アンカー にし、測らない手は NaN のままにする。
   * 行ごとの定数は損失に効かないので、中心化はしない。手ごとに Y を読んでから書くので、書く先は Y の配列でもよい。
   *
   * @param values 合法手ごとのラベル Y（測らない手は NaN）
   * @param anchor 合法手ごとのアンカーの s
   * @param weight アンカーの重み w
   * @param mixed 合法手ごとの教師を書く先（長さは手の数）
   * @return 書いた配列
   * @throws IllegalArgumentException アンカーの s の手の数が行と違うとき
   */
  static float[] anchored(float[] values, float[] anchor, double weight, float[] mixed) {
    if (anchor.length != values.length) {
      throw new IllegalArgumentException(
          "Anchor scored " + anchor.length + " actions for a row of " + values.length);
    }
    for (int a = 0; a < values.length; a++) {
      mixed[a] =
          Float.isNaN(values[a])
              ? Float.NaN
              : (float) ((1 - weight) * values[a] + weight * anchor[a]);
    }
    return mixed;
  }

  /**
   * 残りの手を確率で測った行の教師を、新しい配列に書いて返す。δ_a = s_a − Y_a、p を打った手、K′ = 1 − w として、
   *
   * <pre>
   * 必ず測る手          T_a = (1 − w)·Y_a + w·s_a           （{@link #anchored} と同じ式）
   * 確率 q で測った手    T_a = s_a − K′·[δ_p + (δ_a − δ_p)/q]
   * 測らなかった手      T_a = s_a − K′·δ_p
   * </pre>
   *
   * 測らなかった手は、同値な打牌の組ごとに代表の手 1 つに教師を入れ、組のほかの手は NaN のままにする。手を測るかは結果に依らない乱数で
   * 決まり、測る確率が q なので、(s_a − T_a) − (s_p − T_p) の期待値は、全ての手を測ったときの K′·(δ_a − δ_p) と同じになる。
   *
   * @param values 合法手ごとの Y（測らない手は NaN）
   * @param anchor 合法手ごとのアンカーの s
   * @param weight アンカーの重み w
   * @param played 打った手の位置
   * @param always 必ず測る手（合法手の位置ごとのビット）
   * @param rest 残りの手を測った確率 q
   * @param representatives 合法手ごとの、同値な打牌の組の代表の位置
   * @return 合法手ごとの教師
   * @throws IllegalArgumentException アンカーの s の手の数が行と違うとき、または打った手に値が無いとき
   */
  static float[] reweighted(
      float[] values,
      float[] anchor,
      double weight,
      int played,
      int always,
      double rest,
      int[] representatives) {
    if (anchor.length != values.length) {
      throw new IllegalArgumentException(
          "Anchor scored " + anchor.length + " actions for a row of " + values.length);
    }
    if (Float.isNaN(values[played])) {
      throw new IllegalArgumentException("The played action " + played + " has no value");
    }
    double gain = 1 - weight;
    double playedError = (double) anchor[played] - values[played];
    float[] mixed = new float[values.length];
    boolean[] measured = new boolean[values.length];
    for (int a = 0; a < values.length; a++) {
      if (Float.isNaN(values[a])) {
        mixed[a] = Float.NaN;
        continue;
      }
      measured[representatives[a]] = true;
      if ((always >>> a & 1) != 0) {
        mixed[a] = (float) ((1 - weight) * values[a] + weight * anchor[a]);
      } else {
        double error = (double) anchor[a] - values[a];
        mixed[a] = (float) (anchor[a] - gain * (playedError + (error - playedError) / rest));
      }
    }
    for (int a = 0; a < values.length; a++) {
      if (representatives[a] == a && !measured[a]) {
        mixed[a] = (float) (anchor[a] - gain * playedError);
      }
    }
    return mixed;
  }
}
