# 训练

| 目录 | 内容 |
|---|---|
| `configs/` | u2、u4、起始网络和评测的配置 |
| `local/` | Windows 单机训练脚本 |
| `cloud/` | 在 Vast.ai 或 Modal 上训练的脚本，正式训练用的就是这一套 |
| `eval/` | 牌谱生成和统计工具 |

下文的 `prism` 指 `java -jar epsilon-prism-4p/target/epsilon-prism-4p-1.0-SNAPSHOT-all.jar`，命令都在仓库根目录运行。

## 1. 构建

用 NVIDIA GPU 训练需要 CUDA 版的 jar：按 [BUILDING.md](../BUILDING.md) 用 `-Pcuda,native-cuda` 构建，并设置 `PYTORCH_FLAVOR=cu128`。

训练 u2 要用 `u2` 分支的引擎。配置和起始网络只在 `main` 分支，所以把 u2 检出到旁边的目录构建，再回到本目录运行：

```bash
git worktree add ../epsilon-jpml-u2 u2
(cd ../epsilon-jpml-u2 && ./mvnw -Pcuda,native-cuda -DskipTests -pl epsilon-prism-4p -am package)
```

下文的 `prism-u2` 指 `java -jar ../epsilon-jpml-u2/epsilon-prism-4p/target/epsilon-prism-4p-1.0-SNAPSHOT-all.jar`。

如果学习时报错 `requires the ROCm native kernel build`，说明下载到的 DJL JNI 缺少注意力内核，需要从 [djl-rocm](https://github.com/KoutaChan/djl-rocm) 自行编译。我们用的是 `rocm` 分支的 `7a02afc`。

## 2. 起始网络

主网络从空白开始，但训练需要两个小网络，仓库里已经附带，就是我们训练时用的那两个：

- `starters/grp-jpml-scores`：GRP，用来从局末点数预测终局得点。u2 和 u4 都需要。
- `starters/q-jpml`：局结果网络，用 u2 第 264 到 272 批对局训练。只有 u4 需要。

直接训练可以跳到第 3 步。想自己重新训练它们，可以这样做：

```bash
# 约 33 万个半庄的自对弈，只用来收集对局记录
prism settings create --run runs/bootstrap --settings training/configs/bootstrap.toml
prism train --run runs/bootstrap
prism grp-fit --run runs/bootstrap --train 1..4 --check 5..5 --scores true --out starters/my-grp

# 只有 u4 需要，用 main 分支的 jar；--run 是任何保留了 grp/counts 的训练，前两批不会被使用
prism grp-outcomes --run runs/u2 --cohorts 264..272 --out starters/my-q
```

然后把 `configs/` 里的 `grp` 和 `outcomes` 改成新的路径。

我们收集起始记录时是从 [Epsilon-Prism v760](https://github.com/KoutaChan/Epsilon/releases/tag/epsilon-prism-v760) 的权重出发的，而上面的配置从空白网络出发，所以得到的 GRP 不会和我们的完全相同。要照我们的做法，在 `train` 之前把 v760 的 `m0` 放进 `runs/bootstrap/snapshots/00001/`，再写一个内容为 `{"version": 1}` 的 `policy.json`。

## 3. 训练

```bash
# u4：每次 train 之前先运行 consolidate，它只在到期时才做事
prism settings create --run runs/u4 --settings training/configs/u4.toml
for segment in $(seq 72); do  # 72 × 8 = 576 轮
  prism consolidate --run runs/u4 && prism train --run runs/u4 --stop-after 8 || break
done

# u2
prism-u2 settings create --run runs/u2 --settings training/configs/u2.toml
prism-u2 train --run runs/u2
```

中断后运行同样的 `consolidate` 和 `train` 命令就会继续。多 GPU 时改 `inference.devices` 和 `learner.devices`，例如 `["gpu0", "gpu1"]`，并相应提高 `table.activeGames`，我们用每张卡 8192。

每轮的自对弈半庄数是 Epsilon 的默认值：从 8,192 逐步升到 65,536。每轮发布一个版本，所以第 568 轮结束后得到 v569。

显存只有 8 GB 的 Windows 机器请用 `local/train-loop.ps1`，它每轮重启一次进程，避免显存溢出到内存。它不运行 `consolidate`，所以只适合 u2；先把环境变量 `PRISM_JAR` 设为 u2 的 jar。

## 4. 评测

```bash
prism evaluate --settings training/configs/evaluate.toml --model prism:weights/u4_v569 --table heuristic --out evals/heuristic
```

`evaluate-v760.toml` 用来让两个模型对打。u4_v569 对 u2_v273（对手要写绝对路径，Windows 上写成 `C:/...`）：

```bash
prism evaluate --settings training/configs/evaluate-v760.toml --model prism:weights/u4_v569 --table v760 --out evals/u4-vs-u2 \
  --set 'evaluation.tables.v760.opponent="prism:/path/to/epsilon-jpml/weights/u2_v273"'
```

加上 `--set evaluation.tables.v760.walls=32768`，单席对三席就是 131,072 个半庄。

要和 v760 对打，从上面的发布页下载 v760，在它的 `m0/model.json` 里加上 `"variant": "JPML_4P"`，再把配置里的 `opponent` 改成它的绝对路径。

结果里的 `utility` 乘以 30 就是每半庄的 pt。`eval/playstats.py` 和 `eval/lossstats.py` 从结果目录（`evals/名称/jobs/` 下的子目录）统计和了率、放铳率等数据。在 Windows 上请用 `python -X utf8` 运行它们。`eval/paifu.sh` 让两个模型对打，并生成 tenhou.net/6 牌谱。

## 5. 云端训练

`cloud/` 从 Windows 的 Git Bash 里驱动 Vast.ai：租机器、上传、训练、每分钟取回结果，并在完成或预算用尽时销毁机器。

> **注意：** 监督脚本和熔断脚本作用于整个 Vast.ai 账户，会销毁不属于它们的实例。请使用没有其他任务的账户，并先读完 `supervise.sh` 和 `killswitch.sh` 开头的说明。

1. 安装 `vastai` 命令行并登录，把 SSH 密钥放在 `~/.ssh/id_ed25519_vast`。脚本按 `%APPDATA%\Python\Python312\Scripts\vastai.exe` 查找命令。
2. 准备 `cloud/bundle/`：
   - `prism4p-jpml.jar`：第 1 步构建出的 jar；
   - `grp-jpml-scores/` 和 `q-jpml-S264-272/`：从 `starters/` 复制，后者对应 `starters/q-jpml`；
   - `v760-jpml/`：按第 4 步改好的 v760。
3. 准备 `cloud/native-linux.tgz`：在带 CUDA 12.8 开发镜像的 Linux 机器上，把 `bundle/`、djl-rocm（放在 `djl/`）和本仓库的 `epsilon-prism-kernel`（放在 `kernel/`）放进 `/root/work`，运行 `build-native.sh`。
4. 训练 u2 时，用 `bundle-u2/` 里的文件覆盖 `bundle/` 里的同名文件，并换上 u2 分支的 jar。
5. 把 `supervise.conf.example` 复制为 `supervise.conf`，填好标有 `SET` 的值。
6. 按 `killswitch.sh` 开头的命令注册定时任务，然后运行 `bash supervise.sh`。

`realtest.sh` 会花少量费用在真实机器上检查自动销毁是否有效，建议正式训练前先跑一次。`modal-kit/train.py` 在 Modal 上运行同一套 `bundle/`。`bundle/finetune.sh` 里除 `S`（u2）和 `V4`（u4）以外的选项是早期的对比实验，有些需要没有附带的网络。
