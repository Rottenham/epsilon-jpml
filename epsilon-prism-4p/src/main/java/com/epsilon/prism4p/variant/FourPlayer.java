package com.epsilon.prism4p.variant;

import com.epsilon.agent.app.Command;
import com.epsilon.agent.settings.Layer;
import com.epsilon.mahjong.rules.Variant;
import com.epsilon.prism.eval.OpponentRules;
import com.epsilon.prism.input.InputFormat;
import com.epsilon.prism.input.InputSchema;
import com.epsilon.prism.learn.AuxiliaryTargets;
import com.epsilon.prism.learn.TargetWriter;
import com.epsilon.prism.model.AuxiliaryLoss;
import com.epsilon.prism.variant.PrismVariant;
import com.epsilon.prism4p.eval.FourPlayerOpponents;
import java.util.List;

/** 天鳳の四人打ちの PRISM のモジュール。四人打ちだけのコマンドは持たない。連盟の四人打ち（{@link Jpml}）も同じ形で、ルールだけが違う。 */
public class FourPlayer implements PrismVariant {
  private final Variant variant;

  public FourPlayer() {
    this(Variant.TENHOU_4P);
  }

  FourPlayer(Variant variant) {
    this.variant = variant;
  }

  @Override
  public Variant variant() {
    return variant;
  }

  @Override
  public InputFormat input() {
    return InputSchema.of(variant);
  }

  @Override
  public TargetWriter targets(AuxiliaryLoss loss) {
    return new AuxiliaryTargets(loss, variant);
  }

  @Override
  public OpponentRules opponents() {
    return FourPlayerOpponents.RULES;
  }

  @Override
  public List<Class<? extends Command<Record>>> commands() {
    return List.of();
  }

  /** 既定値は天鳳の四人打ちと同じ。 */
  @Override
  public Layer settings() {
    return Layer.resource("prism/variants/TENHOU_4P.toml", "variant " + variant.name());
  }
}
