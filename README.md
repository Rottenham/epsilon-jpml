> [!NOTE]
> 这是 [KoutaChan/Epsilon](https://github.com/KoutaChan/Epsilon) 的修改版，2027 年 1 月在 Epsilon-Prism 4P v4.0 上加入了日本职业麻将联盟（JPML）公式规。改动和训练脚本见 [`jpml/README.md`](jpml/README.md)。本分支的模型还在训练，权重未发布；已发布的 u2、u4 权重在 `main` 分支。
>
> *A modified version of Epsilon: support for the JPML official rules on top of Epsilon-Prism 4P v4.0 (January 2027). See [`jpml/README.md`](jpml/README.md) for the changes and the training scripts. The model of this branch is still training and its weights are not released; the u2 and u4 weights are in the `main` branch.*

<div align="center">

# Epsilon

**Riichi Mahjong AI**

牌譜からの学習、AI同士の対局、RiichiLabでの対戦、牌譜解析に対応。

[![Java 21](https://img.shields.io/badge/Java-21-ED8B00?logo=openjdk&logoColor=white)](https://openjdk.org/projects/jdk/21/)
[![DJL / PyTorch](https://img.shields.io/badge/DJL-PyTorch-EE4C2C?logo=pytorch&logoColor=white)](https://djl.ai/)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)

[概要](#概要) · [シリーズ](#epsilon-シリーズ) · [ライセンス](#ライセンス)

</div>

> [!IMPORTANT]
> Epsilon-Picoは削除されました。 Epsilon-Nano, Epsilon は最小限のメンテナンスで維持されます。

## 概要

Epsilonは、JavaとDJL / PyTorchを使ったリーチ麻雀AIです。牌譜からの学習と自己対戦による追加学習に対応したEpsilon-Nano・Epsilonと、自己対戦だけで育てる四人打ち・三人打ちのEpsilon-Prismの3系列で、学習・評価・対局を実行できます。

## Epsilon シリーズ

| モデル                                           |                 パラメーター数 |
|-----------------------------------------------|------------------------:|
| Epsilon-Nano (Outdated)                       |   **4,725,700**（約4.73M） |
| Epsilon (Outdated)                            | **10,699,636**（約10.70M） |
| [Epsilon-Prism (v2)](epsilon-prism/README.md) |   **1,939,604**（約1.94M） |
| [Epsilon-Prism (v3)](epsilon-prism/README.md) |   **4,885,999**（約4.89M） |
| [Epsilon-Prism (v4)](epsilon-prism/README.md) |   **9,404,472**（約9.40M） |

- [Epsilon AI レビュアー](epsilon-reviewer/README.md)：牌譜をAIで解析し、行動の候補を確認できます。

## ライセンス

[GNU General Public License v3.0](LICENSE)で公開しています。Nyanten・ShantenNumberなど、第三者のコードとライセンスについては[LICENSES](LICENSES/README.md)を参照してください。

<div align="center">

[Epsilon-Prism](epsilon-prism/README.md) · [Epsilon AI レビュアー](epsilon-reviewer/README.md)

</div>
