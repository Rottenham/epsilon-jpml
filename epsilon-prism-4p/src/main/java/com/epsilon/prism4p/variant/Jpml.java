package com.epsilon.prism4p.variant;

import com.epsilon.mahjong.rules.Variant;

/** 日本プロ麻雀連盟の四人打ちの PRISM のモジュール。入力・ヘッドの形は天鳳の四人打ちと同じなので、天鳳の四人打ちの重みから始められる。 */
public final class Jpml extends FourPlayer {
  public Jpml() {
    super(Variant.JPML_4P);
  }
}
