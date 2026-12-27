# Epsilon-JPML

日本职业麻将联盟（JPML）公式规的麻将 AI：从空白网络开始，只靠自对弈训练。本仓库包含引擎、训练代码，以及 u2、u4 两代最终模型的权重。

*A riichi mahjong AI for the JPML (日本プロ麻雀連盟) official rules, trained from scratch by self-play alone. This repository holds the engine, the training code and the final weights of both generations, u2 and u4.*

本项目是 [KoutaChan/Epsilon](https://github.com/KoutaChan/Epsilon) 的修改版。PRISM 训练方法、网络结构和引擎主体都来自 Epsilon；我们从 2026 年 12 月起加入了 JPML 规则和相应的训练改动。上游的说明保留在[本页下方](#epsilon)。

## 模型

| 模型 | 网络 | 参数量 | 自对弈半庄数 | 代码 | 权重 |
|---|---|---|---|---|---|
| u4_v569 | PRISM v4 | 约 396 万 | 约 3,611 万 | `main` 分支 | [`weights/u4_v569`](weights/u4_v569) |
| u2_v273 | PRISM v2 | 约 194 万 | 约 1,671 万 | `u2` 分支 | [`weights/u2_v273`](weights/u2_v273) |

一席 u4_v569 对三席 u2_v273，共 131,072 个半庄：平均每半庄 +0.44 pt，平均顺位 2.4715。每 1,000 点素点计 1 pt，再加上按浮人数决定的顺位点。

## 我们改了什么

- JPML 规则：没有一发、里宝牌、杠宝牌和赤宝牌；没有途中流局、击飞和和了止；头跳；四杠子包牌；按浮人数计算顺位点。
- 训练目标、GRP、南四局精确枚举和评测统计都支持 JPML 的得点。
- 新增命令 `grp-outcomes`、`reading-probe` 和 `danger-score`。
- [`training/`](training/README.md)：两次训练的配置、云端训练脚本和评测工具。

完整改动见 `git log --author=Rottenham`。

## 快速开始

需要 JDK 21。构建时要从 GitHub Packages 下载 DJL，请先在 `~/.m2/settings.xml` 里为 `github` 配置一个有 `read:packages` 权限的令牌。

```bash
./mvnw -DskipTests -pl epsilon-prism-4p -am package
export PYTORCH_FLAVOR=cpu
java -jar epsilon-prism-4p/target/epsilon-prism-4p-1.0-SNAPSHOT-all.jar evaluate \
  --settings training/configs/evaluate.toml --model prism:weights/u4_v569 --table heuristic --out evals/quick \
  --set evaluation.tables.heuristic.walls=2 --set table.activeGames=8 \
  --set 'inference.devices=["cpu"]' --set inference.precision=FLOAT32 --set inference.kernels=EAGER \
  --set 'learner.devices=["cpu"]' --set learner.precision=FLOAT32
```

这条命令用 CPU 让模型和规则机器人打 8 个半庄。GPU 构建见 [BUILDING.md](BUILDING.md)，训练见 [training/README.md](training/README.md)。

## 许可证

代码以 [GPL-3.0](LICENSE) 发布。`weights/` 和 `starters/` 里的模型权重以 [MIT](weights/LICENSE) 发布。第三方代码的许可证见 [LICENSES](LICENSES/README.md)。

---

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
| [Epsilon-Prism (v4)](epsilon-prism/README.md) |   **3,957,228**（約3.96M） |

- [Epsilon AI レビュアー](epsilon-reviewer/README.md)：牌譜をAIで解析し、行動の候補を確認できます。

## ライセンス

[GNU General Public License v3.0](LICENSE)で公開しています。Nyanten・ShantenNumberなど、第三者のコードとライセンスについては[LICENSES](LICENSES/README.md)を参照してください。

<div align="center">

[Epsilon-Prism](epsilon-prism/README.md) · [Epsilon AI レビュアー](epsilon-reviewer/README.md)

</div>
