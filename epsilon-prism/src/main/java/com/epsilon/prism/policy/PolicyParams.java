package com.epsilon.prism.policy;

import com.epsilon.prism.core.AgariOrder;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/**
 * 方策のバージョンごとの係数（policy.json）。ネットワークの出力 s(o, a) から σ を作る方法は、貪欲の 1 つだけ（s の argmax。同点は
 * p0 で決める。{@link GreedyAnswer}）。推論で証明できる和了の順序クランプを掛けるかもここで記録する（欠けていれば {@link
 * AgariOrder.Mode#LEGACY}、未知のモードは例外）。
 *
 * <p>{@code callBias} は評価だけのための係数で、学習は書かない。打つときに鳴き（チー・ポン・大明槓）の s から引き（{@link
 * GreedyAnswer#biasCalls}）、同じ重みで鳴きを控えた打ち手を作る。欠けていれば 0 で、打ち方は変わらない。{@code foldBias} も評価だけの
 * 係数で、他家の立直を受けた {@code foldBiasShanten} 向聴の手で、打牌の s から λ × 危険度を引く（{@link FoldBias}）。欠けていれば 0 で
 * 打ち方は変わらず、{@code foldBiasShanten} の既定は 1。
 *
 * @param version 方策のバージョン。反復番号と同じ
 * @param agariOrder 推論時の和了順序クランプのモード。CERTIFIED は順位だけで決まる効用のモデルでだけ使える（連盟のモデルは
 *     点で決まるので、設定の検証で拒む）
 * @param callBias 鳴きの s から引く値（0 以上。s と同じ単位）
 * @param foldBias 打牌の s から引く、危険度（放銃の確率）あたりの値 λ（0 以上。s と同じ単位）
 * @param foldBiasShanten foldBias を掛ける 14 枚の向聴（0〜3。3 は 3 以上）
 */
public record PolicyParams(
    int version, AgariOrder.Mode agariOrder, float callBias, float foldBias, int foldBiasShanten) {
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

  public PolicyParams {
    Objects.requireNonNull(agariOrder, "agariOrder");
    if (!(callBias >= 0 && Float.isFinite(callBias))) {
      throw new IllegalArgumentException("callBias must be finite and at least 0: " + callBias);
    }
    if (!(foldBias >= 0 && Float.isFinite(foldBias)) || foldBiasShanten < 0 || foldBiasShanten > 3) {
      throw new IllegalArgumentException("Invalid foldBias " + foldBias + " at shanten " + foldBiasShanten);
    }
  }

  public PolicyParams(int version, AgariOrder.Mode agariOrder, float callBias) {
    this(version, agariOrder, callBias, 0, 1);
  }

  public PolicyParams(int version, AgariOrder.Mode agariOrder) {
    this(version, agariOrder, 0);
  }

  public PolicyParams(int version) {
    this(version, AgariOrder.Mode.LEGACY);
  }

  public static PolicyParams of(int version) {
    return new PolicyParams(version, AgariOrder.Mode.LEGACY);
  }

  public static PolicyParams of(int version, AgariOrder.Mode agariOrder) {
    return new PolicyParams(version, agariOrder);
  }

  /**
   * policy.json を読む。{@code agariOrder} が欠けていれば {@link AgariOrder.Mode#LEGACY}、未知の値は例外。{@code callBias} が欠けていれば
   * 0。{@code foldBias} が欠けていれば 0、{@code foldBiasShanten} が欠けていれば 1。
   */
  public static PolicyParams read(Path file) throws IOException {
    JsonElement root;
    try {
      root = JsonParser.parseString(Files.readString(file));
    } catch (JsonParseException invalid) {
      throw new IOException("Invalid policy parameters " + file, invalid);
    }
    if (root == null || !root.isJsonObject()) {
      throw new IOException("Invalid policy parameters " + file);
    }
    JsonObject object = root.getAsJsonObject();
    JsonElement versionElement = object.get("version");
    if (versionElement == null
        || !versionElement.isJsonPrimitive()
        || !versionElement.getAsJsonPrimitive().isNumber()) {
      throw new IOException("Invalid policy parameters " + file);
    }
    int version;
    try {
      double numeric = versionElement.getAsDouble();
      version = versionElement.getAsInt();
      if (numeric != version || version < 1) {
        throw new IOException("Invalid policy parameters " + file);
      }
    } catch (NumberFormatException invalid) {
      throw new IOException("Invalid policy parameters " + file, invalid);
    }
    AgariOrder.Mode mode = AgariOrder.Mode.LEGACY;
    if (object.has("agariOrder")) {
      JsonElement modeElement = object.get("agariOrder");
      if (!modeElement.isJsonPrimitive() || !modeElement.getAsJsonPrimitive().isString()) {
        throw new IOException("Invalid agariOrder in " + file);
      }
      String name = modeElement.getAsString();
      try {
        mode = AgariOrder.Mode.valueOf(name);
      } catch (IllegalArgumentException unknown) {
        throw new IOException("Unknown agariOrder mode " + name + " in " + file, unknown);
      }
    }
    float callBias = number(object, "callBias", 0, file);
    float foldBias = number(object, "foldBias", 0, file);
    float foldBiasShanten = number(object, "foldBiasShanten", 1, file);
    if (!(callBias >= 0 && Float.isFinite(callBias))
        || !(foldBias >= 0 && Float.isFinite(foldBias))
        || foldBiasShanten != (int) foldBiasShanten
        || foldBiasShanten < 0
        || foldBiasShanten > 3) {
      throw new IOException("Invalid callBias, foldBias or foldBiasShanten in " + file);
    }
    return new PolicyParams(version, mode, callBias, foldBias, (int) foldBiasShanten);
  }

  /** 数の項目を読む。欠けていれば {@code absent}、数でなければ例外。 */
  private static float number(JsonObject object, String name, float absent, Path file)
      throws IOException {
    JsonElement element = object.get(name);
    if (element == null) {
      return absent;
    }
    if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
      throw new IOException("Invalid " + name + " in " + file);
    }
    return element.getAsFloat();
  }

  /** policy.json を書く。{@link AgariOrder.Mode#LEGACY} で callBias と foldBias が 0 なら従来と同じ形式（version のみ）で書く。 */
  public void write(Path file) throws IOException {
    JsonObject object = new JsonObject();
    object.add("version", new JsonPrimitive(version));
    if (agariOrder != AgariOrder.Mode.LEGACY) {
      object.add("agariOrder", new JsonPrimitive(agariOrder.name()));
    }
    if (callBias != 0) {
      object.add("callBias", new JsonPrimitive(callBias));
    }
    if (foldBias != 0) {
      object.add("foldBias", new JsonPrimitive(foldBias));
      object.add("foldBiasShanten", new JsonPrimitive(foldBiasShanten));
    }
    Files.writeString(file, GSON.toJson(object));
  }
}
