package com.epsilon.prism.train.rank;

import com.epsilon.grp.GrpCheckpoint;
import com.epsilon.grp.GrpNetwork;
import com.epsilon.grp.GrpOutcomes;
import com.epsilon.grp.GrpWorkspace;
import com.epsilon.grp.train.GameRecord;
import com.epsilon.mahjong.rules.TableState;
import com.epsilon.mahjong.rules.Variant;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** いくつかの局末のモデルの確率を平均した見込み。重みは全てのスレッドで共有する。 */
public final class GrpEnsemble implements FinalRanks {

  private final List<GrpNetwork> networks;
  private final Variant variant;
  private final ThreadLocal<Work> work;

  /** 1 スレッド分の作業領域。使い終えた見込みと一緒に捨てられるよう、見込みを指さない。 */
  private static final class Work {
    final List<GrpWorkspace> workspaces;
    final GrpOutcomes outcomes;
    final double[] probabilities;
    final double[] ranks;
    final double[] scores;
    final double[] values;

    Work(List<GrpNetwork> networks, Variant variant) {
      workspaces = networks.stream().map(network -> GrpWorkspace.of(network.shape())).toList();
      outcomes = GrpOutcomes.of(variant);
      probabilities = new double[outcomes.count()];
      int seats = variant.seats();
      ranks = new double[seats * seats];
      scores = new double[seats];
      values = new double[seats];
    }
  }

  public GrpEnsemble(List<GrpNetwork> networks) {
    this.networks = List.copyOf(networks);
    Variant rules = networks.getFirst().variant();
    variant = rules;
    List<GrpNetwork> shared = this.networks;
    work = ThreadLocal.withInitial(() -> new Work(shared, rules));
  }

  /** directory の中にある、モデルごとのチェックポイントを全て読む。 */
  public static GrpEnsemble read(Path directory, Variant variant) throws IOException {
    var networks = new ArrayList<GrpNetwork>();
    try (var children = Files.list(directory)) {
      for (Path path : children.filter(Files::isDirectory).sorted().toList()) {
        GrpNetwork network = GrpCheckpoint.read(path);
        if (network.variant() != variant) {
          throw new IOException("Expected a trained rank model of " + variant + " in " + path);
        }
        networks.add(network);
      }
    }
    if (networks.isEmpty()) throw new IOException("There is no rank model in " + directory);
    return new GrpEnsemble(networks);
  }

  /** モデルごとのチェックポイントを、directory の中に書く。 */
  public void write(Path directory) throws IOException {
    for (int k = 0; k < networks.size(); k++) {
      GrpCheckpoint.write(networks.get(k), directory.resolve(Integer.toString(k)));
    }
  }

  public List<GrpNetwork> networks() {
    return networks;
  }

  @Override
  public double[] ranks(TableState next) {
    Work work = this.work.get();
    var result = new double[work.ranks.length];
    var mean = new double[work.values.length];
    for (int k = 0; k < networks.size(); k++) {
      networks.get(k).permutations(next, work.workspaces.get(k), work.probabilities);
      work.outcomes.marginals(work.probabilities, next.dealer(), work.ranks);
      for (int i = 0; i < result.length; i++) result[i] += work.ranks[i] / networks.size();
      if (variant != Variant.JPML_4P) continue;
      networks.get(k).expectedScores(work.workspaces.get(k), work.scores);
      work.outcomes.jpmlUtility(work.probabilities, next.dealer(), work.scores, work.values);
      for (int i = 0; i < mean.length; i++) mean[i] += work.values[i] / networks.size();
    }
    return variant == Variant.JPML_4P ? FinalRanks.withValues(result, mean) : result;
  }

  /** 半荘の途中の局末ごとに、実際の結果に付けた確率の対数を取り、符号を替えて足した物。 */
  double loss(GameRecord game) {
    Work work = this.work.get();
    double sum = 0;
    for (int end = 0; end < game.handEnds().size(); end++) {
      double probability = 0;
      for (int k = 0; k < networks.size(); k++) {
        networks
            .get(k)
            .permutations(game.handEnds().get(end), work.workspaces.get(k), work.probabilities);
        probability += work.probabilities[game.realizedOutcome(end)] / networks.size();
      }
      sum -= Math.log(probability);
    }
    return sum;
  }
}
