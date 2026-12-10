package com.epsilon.prism.settings;

import com.epsilon.agent.settings.InvalidSetting;
import com.epsilon.agent.settings.Key;
import com.epsilon.agent.settings.Presence;
import com.epsilon.mahjong.rules.RankUtility;
import com.epsilon.mahjong.rules.Variant;
import java.util.Objects;

/**
 * run のセクション。どのキーも、run の途中では変えられない。
 *
 * @param variant ルール（四人打ちか三人打ちか）。そのルールの PRISM のモジュールが jar に無ければ、設定を読み込めない
 * @param seed 牌山、抽選、ネットワークの初期値に使う乱数の種
 * @param utility 局末の値 Φ と評価の卓が最終順位に付ける効用。連盟のルールと {@link RankUtility#JPML} は組でしか選べない
 */
public record RunSettings(
    @Key(doc = "ルール（四人打ちか三人打ちか）", presence = Presence.REQUIRED) Variant variant,
    @Key(doc = "牌山、抽選、ネットワークの初期値に使う乱数の種", presence = Presence.REQUIRED) long seed,
    @Key(doc = "局末の値 Φ と評価の卓が最終順位に付ける効用", value = "TENHOU") RankUtility utility) {

  public RunSettings {
    Objects.requireNonNull(variant, "variant");
    Objects.requireNonNull(utility, "utility");
    if ((variant == Variant.JPML_4P) != (utility == RankUtility.JPML)) {
      throw new InvalidSetting("utility", "JPML_4P plays for the JPML utility and only JPML_4P does");
    }
  }
}
