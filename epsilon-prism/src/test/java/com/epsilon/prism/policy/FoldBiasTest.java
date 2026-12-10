package com.epsilon.prism.policy;

import static com.epsilon.mahjong.rules.Variant.TENHOU_4P;

import com.epsilon.agent.facts.SafetyClass;
import com.epsilon.agent.observe.Observation;
import com.epsilon.agent.observe.ObservationBatch;
import com.epsilon.agent.observe.ObservationWriter;
import com.epsilon.mahjong.action.Action;
import com.epsilon.mahjong.engine.Decisions;
import com.epsilon.mahjong.engine.SeatView;
import com.epsilon.mahjong.score.RiichiState;
import com.epsilon.mahjong.shape.HandShape;
import com.epsilon.mahjong.shape.ShapeAnalyzer;
import com.epsilon.mahjong.tile.Tiles;
import com.epsilon.prism.TableWalk;
import com.epsilon.prism.core.AgariOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import org.testng.Assert;
import org.testng.annotations.Test;

/**
 * 弃和の偏り（{@link FoldBias}）: 欠けていれば 0 で s を変えない。エンジンで打った判断ごとに、卓の席から見た値で数え直した偏りと一致し、
 * 他家の立直を受け、自分は立直しておらず、14 枚の向聴が指定の向聴の判断の打牌だけで s を下げる（現物は下げない）。
 */
public class FoldBiasTest {

  private static final float LAMBDA = 0.15f;

  @Test
  public void anAbsentFoldBiasIsOffAndAPresentOneRoundTrips() throws Exception {
    Path file = Files.createTempFile("policy", ".json");
    Files.writeString(file, "{\"version\": 273, \"callBias\": 0.002}");
    PolicyParams absent = PolicyParams.read(file);
    Assert.assertEquals(absent.foldBias(), 0f);
    Assert.assertEquals(absent.foldBiasShanten(), 1);
    Files.writeString(file, "{\"version\": 273, \"foldBias\": 0.15, \"foldBiasShanten\": 2}");
    PolicyParams present = PolicyParams.read(file);
    Assert.assertEquals(present, new PolicyParams(273, AgariOrder.Mode.LEGACY, 0, 0.15f, 2));
    present.write(file);
    Assert.assertEquals(PolicyParams.read(file), present);
    Files.writeString(file, "{\"version\": 273, \"foldBias\": 0.15, \"foldBiasShanten\": 1.5}");
    Assert.expectThrows(java.io.IOException.class, () -> PolicyParams.read(file));
    Files.delete(file);
  }

  @Test
  public void theBiasMatchesARecountFromTheTable() {
    ObservationWriter writer = new ObservationWriter(TENHOU_4P);
    ObservationBatch batch = new ObservationBatch(TENHOU_4P, 1 << 12);
    Observation reader = new Observation(TENHOU_4P);
    long[] seen = new long[4];
    new TableWalk(TENHOU_4P, TableWalk.Policy.GREEDY)
        .run(
            11,
            24,
            (engine, slot) -> {
              Decisions decisions = engine.decisions();
              int n = decisions.legalCount(slot);
              if (n < 2) return;
              int seat = decisions.seat(slot);
              SeatView view = engine.view(seat);
              batch.clear();
              Observation o = reader.bind(batch, writer.capture(view, decisions, slot, batch));
              int[] legal = new int[n];
              float[] scores = new float[n];
              for (int a = 0; a < n; a++) {
                legal[a] = decisions.legal(slot, a);
                scores[a] = 0.01f * a;
              }
              float[] off = scores.clone();
              FoldBias.apply(o, legal, off, 0, 1);
              Assert.assertEquals(off, scores);
              float[] biased = scores.clone();
              FoldBias.apply(o, legal, biased, LAMBDA, 1);
              boolean threatened = false;
              for (int other = 0; other < 4; other++)
                threatened |= other != seat && view.riichi(other) != RiichiState.NONE;
              boolean active =
                  threatened && view.riichi(seat) == RiichiState.NONE && bestShanten(view, seat) == 1;
              boolean changed = false;
              for (int a = 0; a < n; a++) {
                Action action = Action.of(legal[a]);
                boolean discard =
                    action.type() == Action.Type.DAHAI || action.type() == Action.Type.RIICHI_DAHAI;
                double danger = active && discard ? danger(view, seat, action.tile()) : 0;
                Assert.assertEquals(biased[a], scores[a] - LAMBDA * danger, 1e-6, "action " + action);
                Assert.assertTrue(biased[a] <= scores[a]);
                changed |= biased[a] < scores[a];
                if (active && discard && danger == 0) seen[3]++;
              }
              if (threatened) seen[active ? 0 : 1]++;
              if (changed) seen[2]++;
            });
    Assert.assertTrue(
        seen[0] > 0 && seen[1] > 0 && seen[2] > 0 && seen[3] > 0,
        "biased decisions, unbiased decisions facing riichi, lowered decisions, genbutsu discards: "
            + java.util.Arrays.toString(seen));
  }

  private static int bestShanten(SeatView view, int seat) {
    ShapeAnalyzer analyzer = new ShapeAnalyzer(TENHOU_4P);
    int best = 99;
    for (int removed = 0; removed < Tiles.KINDS; removed++) {
      if (view.count(removed) == 0) continue;
      HandShape hand = new HandShape();
      for (int meld = 0; meld < view.meldCount(seat); meld++) hand.addMeld();
      for (int kind = 0; kind < Tiles.KINDS; kind++)
        for (int copy = 0; copy < view.count(kind) - (kind == removed ? 1 : 0); copy++) hand.add(kind);
      best = Math.min(best, analyzer.shanten(hand));
    }
    return Math.min(3, Math.max(0, best));
  }

  private static double danger(SeatView view, int seat, int kind) {
    double sum = 0;
    for (int other = 0; other < 4; other++)
      if (other != seat && view.riichi(other) != RiichiState.NONE)
        sum +=
            SafetyClass.of(
                        kind,
                        view.riverKinds(other),
                        view.riichiSafe(other),
                        each -> 4 - view.visible(each) - view.count(each))
                    .measured
                / 100;
    return sum;
  }
}
