import sys, json, gzip, os
C = ("HANDS WINS TSUMO DEAL_INS DEAL_INS_TO_RIICHI RIICHI_HANDS OPEN_HANDS DRAWS TENPAI_AT_DRAW WIN_POINTS DEAL_IN_POINTS NET_POINTS THREAT_DISCARDS THREAT_WITH_SAFE THREAT_CHOSE_SAFE CALL_CHANCES CALLS_TAKEN RIICHI_CHANCES RIICHI_TAKEN NUKIS WINS_EARLY WINS_MID WINS_LATE HAN_EARLY HAN_MID HAN_LATE WIN_POINTS_EARLY WIN_POINTS_MID WIN_POINTS_LATE CHEAP_WINS HIGH_WINS HIGH_DEAL_INS LOSSES_1400 LOSSES_2100 SOLE_NOTENS DEALER_FEEDS DEALER_RIICHI_HANDS CHEAP_CHILD_DEAL_INS OPEN_WINS OPEN_WIN_POINTS YAKUHAI_PON_CHANCES YAKUHAI_PONS YAKUHAI_SECOND_CHANCES YAKUHAI_SECOND_PONS FIRST_CALLS ATOZUKE_CALLS "
     "LOSS_1400_DEAL_INS LOSS_1400_DEALER_DEAL_INS LOSS_1400_DEALER_TSUMOS LOSS_1400_CHILD_TSUMOS LOSS_1400_NOTENS LOSS_1400_SOLE_NOTENS "
     "LOSS_2100_DEAL_INS LOSS_2100_DEALER_DEAL_INS LOSS_2100_DEALER_TSUMOS LOSS_2100_CHILD_TSUMOS LOSS_2100_NOTENS LOSS_2100_SOLE_NOTENS "
     "DEALER_TSUMOS_SUFFERED DISCARDS FED_YAKUHAI_PONS FED_HONOR_PONS FED_CHIS FED_NUMBER_PONS "
     "DEALER_FED_YAKUHAI_PONS DEALER_FED_HONOR_PONS DEALER_FED_CHIS DEALER_FED_NUMBER_PONS "
     "OPEN_DEALER_FED_YAKUHAI_PONS OPEN_DEALER_FED_HONOR_PONS OPEN_DEALER_FED_CHIS OPEN_DEALER_FED_NUMBER_PONS "
     "FOLD_DISCARDS FOLD_CHILD_FEEDS FOLD_DEALER_FEEDS").split()
FEEDS = (("YAKUHAI_PONS", "役牌碰/明杠"), ("HONOR_PONS", "客风碰/明杠"), ("CHIS", "下家吃"), ("NUMBER_PONS", "数牌碰/明杠"))

def loss_report(t, games, level):
    total = t[f"LOSSES_{level}"]; parts = [(k, t[f"LOSS_{level}_{k}"]) for k in ("DEAL_INS", "DEALER_TSUMOS", "CHILD_TSUMOS", "NOTENS")]
    other = total - sum(v for _, v in parts); names = dict(DEAL_INS="放铳", DEALER_TSUMOS="被亲自摸", CHILD_TSUMOS="被子自摸", NOTENS="罚符")
    cells = " ".join(f"{names[k]} {v/games:.3f} ({v/max(1,total):.0%})" for k, v in parts)
    return (f"失点≥{level}: {total/games:.3f}/半庄 (n={total:.0f}) = {cells} 其他 {other/games:.3f} ({other/max(1,total):.0%}); "
            f"其中放铳给亲 {t[f'LOSS_{level}_DEALER_DEAL_INS']/games:.3f} 一人未听 {t[f'LOSS_{level}_SOLE_NOTENS']/games:.3f}")

def feed_report(t, prefix, label):
    d = max(1, t["DISCARDS"]); h = t["HANDS"]; total = sum(t[prefix + k] for k, _ in FEEDS)
    cells = " ".join(f"{name} {t[prefix + k]/d:.2%}" for k, name in FEEDS)
    return f"{label}: 被鸣 {total/d:.2%}/打牌 {total/h:.3f}/局 (n={total:.0f}) = {cells}"
# Riichi-defence block (prism4p-jpml-calldef.jar, after the yaku columns): 4 tables of 24 hand states, then 1 column:
# hands facing a riichi, of those dealt in to a riichi later, deal-ins to riichi, other deal-ins (state at that discard), deal-ins to riichi while in riichi.
# State = open melds (no ankan; 0/1/2/3+) * 6 + tenpai * 3 + tiles held that are safe against every riichi player (0/1/2+).
STATES = 24; DEFENCE = 4 * STATES + 1
MELDS = ("门前", "副露1", "副露2", "副露3+"); SAFE = ("0张", "1张", "2+张"); OPEN = [1, 2, 3]

def cells(table, melds=range(4), tenpai=(0, 1), safe=range(3)):
    return sum(table[(m * 2 + t) * 3 + k] for m in melds for t in tenpai for k in safe)

def defence_report(t, d):
    h = t["HANDS"]; faced, dealt, ron, dama = (d[i * STATES:(i + 1) * STATES] for i in range(4)); in_riichi = d[4 * STATES]; nf = cells(faced)
    def split(label, **sel):
        f, x = cells(faced, **sel), cells(dealt, **sel)
        return f"{label} {f/max(1,nf):.1%}→铳 {x/max(1,f):.1%}"
    out = [f"受立直(他家立直后自己第一次打牌·自己未立直) {nf/h:.1%}/局 (n={nf:.0f}), 之后放铳给立直 {cells(dealt)/max(1,nf):.1%}  [各状态: 占受立直比例→之后放铳给立直的比例]",
           "  " + " | ".join(split(name, melds=ms) for name, ms in (("门前", [0]), ("副露", OPEN), ("副露1", [1]), ("副露2", [2]), ("副露3+", [3])))]
    for name, ms in (("门前", [0]), ("副露", OPEN)):
        out.append(f"  {name}: " + " | ".join(split(f"安全牌{SAFE[k]}", melds=ms, safe=[k]) for k in range(3)) + " | "
                   + " | ".join(split(label, melds=ms, tenpai=[tp]) for label, tp in (("未听", 0), ("听牌", 1))))
    out.append(f"  每局: 副露且0安全牌 {cells(faced, melds=OPEN, safe=[0])/h:.2%} 副露未听且0安全牌 {cells(faced, melds=OPEN, tenpai=[0], safe=[0])/h:.2%} "
               f"门前0安全牌 {cells(faced, melds=[0], safe=[0])/h:.2%}")
    nr = cells(ron); unknown = t["DEAL_INS_TO_RIICHI"] - nr - in_riichi
    out.append(f"放铳给立直 {t['DEAL_INS_TO_RIICHI']/h:.2%}/局 = 自己未立直 {nr/h:.2%} (门前 {cells(ron, melds=[0])/h:.2%} 副露 {cells(ron, melds=OPEN)/h:.2%}) "
               f"+ 自己立直中 {in_riichi/h:.2%} + 无记录 {unknown:.0f} 次")
    out.append("  放铳时(自己未立直)状态: " + " ".join(f"{MELDS[m]} {cells(ron, melds=[m])/max(1,nr):.0%}" for m in range(4))
               + " | 安全牌 " + " ".join(f"{SAFE[k]} {cells(ron, safe=[k])/max(1,nr):.0%}" for k in range(3))
               + f" | 打后听牌 {cells(ron, tenpai=[1])/max(1,nr):.0%} | 副露未听 {cells(ron, melds=OPEN, tenpai=[0])/max(1,nr):.0%} 副露0安全牌 {cells(ron, melds=OPEN, safe=[0])/max(1,nr):.0%}")
    nd = cells(dama)
    out.append(f"放铳给无立直的和了者(自己未立直) {nd/h:.2%}/局: 门前 {cells(dama, melds=[0])/h:.2%} 副露 {cells(dama, melds=OPEN)/h:.2%}, 打后听牌 {cells(dama, tenpai=[1])/max(1,nd):.0%}")
    return "\n".join(" " * 20 + line for line in out)

def compare_report(a, b):
    """a, b = (totals, defence) of two slots: how the deal-in-to-riichi gap splits by my state at the deal-in."""
    per_hand = lambda side, ms: cells(side[1][2 * STATES:3 * STATES], melds=ms) / side[0]["HANDS"]
    gap = a[0]["DEAL_INS_TO_RIICHI"] / a[0]["HANDS"] - b[0]["DEAL_INS_TO_RIICHI"] / b[0]["HANDS"]
    parts = (("副露手", per_hand(a, OPEN) - per_hand(b, OPEN)), ("门前未立直", per_hand(a, [0]) - per_hand(b, [0])),
             ("自己立直中", a[1][4 * STATES] / a[0]["HANDS"] - b[1][4 * STATES] / b[0]["HANDS"]))
    return f"差(slot0−slot1) 放铳给立直 {gap:+.2%}/局 = " + " + ".join(f"{name} {v:+.2%} ({v/gap if gap else 0:.0%})" for name, v in parts)

# Push block (prism4p-jpml-shanten.jar, after the defence block): 6 tallies of 24 states, at every own discard while facing riichi and not in riichi:
# decisions, pushes (discard not safe against every riichi player), deal-ins to riichi on that discard, then the same three for discards that keep tenpai.
# State = shanten of the 14 tiles (best after a discard; 0/1/2/3+) * 6 + open (no ankan) * 3 + safe tiles held (0/1/2+).
PUSH_COLS = 6 * STATES; SHANTEN = ("听牌", "1向听", "2向听", "3+向听")

def pcells(table, tally, shanten=range(4), opened=(0, 1), safe=range(3)):
    return sum(table[tally * STATES + (n * 2 + o) * 3 + k] for n in shanten for o in opened for k in safe)

def push_report(t, p):
    h = t["HANDS"]
    def cell(label, sums):
        n, pushed, dealt = sums
        return f"{label} {n:>7.0f}" + (f" 推 {pushed/max(1,n):6.1%}" if "有" in label else "") + f" 铳/决策 {dealt/max(1,n):6.2%} ({dealt:.0f})"
    def row(label, tallies=(0, 1, 2), **sel):
        return f"{label:<6} " + " | ".join(cell(name, [pcells(p, i, safe=safe, **sel) for i in tallies]) for name, safe in (("有安全牌", [1, 2]), ("无安全牌", [0])))
    out = [f"面对立直 · 按向听：决策数 / 有安全牌时推牌率 / 每决策放铳率 (放铳次数)  [决策 {pcells(p, 0)/h:.2f}/局, 放铳给立直 {pcells(p, 2)/h:.2%}/局]"]
    for name, opened in (("全部", (0, 1)), ("门前", (0,)), ("副露", (1,))):
        out.append(f" {name}:"); out += ["   " + row(SHANTEN[n], shanten=[n], opened=opened) for n in range(4)]
    out.append(" 听牌决策拆分(全部):")
    out.append("   " + row("听牌·打后仍听", tallies=(3, 4, 5), shanten=[0]))
    broken = lambda safe: [pcells(p, i, shanten=[0], safe=safe) - pcells(p, i + 3, shanten=[0], safe=safe) for i in range(3)]
    out.append("   听牌·打后不听 " + " | ".join(cell(name, broken(safe)) for name, safe in (("有安全牌", [1, 2]), ("无安全牌", [0]))))
    return "\n".join(" " * 20 + line for line in out)

def push_compare(a, b):
    """a, b = (totals, push block): the riichi deal-in gap per hand by (shanten x safe tiles), split into how often the state comes up and the deal-in rate in it."""
    gap = a[0]["DEAL_INS_TO_RIICHI"] / a[0]["HANDS"] - b[0]["DEAL_INS_TO_RIICHI"] / b[0]["HANDS"]; out = []
    for n in range(4):
        for label, safe in (("有安全牌", [1, 2]), ("无安全牌", [0])):
            (da, xa), (db, xb) = ((pcells(side[1], 0, shanten=[n], safe=safe) / side[0]["HANDS"], pcells(side[1], 2, shanten=[n], safe=safe) / side[0]["HANDS"]) for side in (a, b))
            rate_b = xb / max(1e-12, db)
            out.append(f"{SHANTEN[n]}·{label} {xa - xb:+.3%} ({(xa - xb)/gap if gap else 0:+.0%}) = 频率 {(da - db) * rate_b:+.3%} + 同状态铳率 {xa - da * rate_b:+.3%}")
    return f"差(slot0−slot1) 放铳给立直 {gap:+.2%}/局, 按打牌时状态 [每局差 (占差比例) = 状态出现频率的差 + 同状态下铳率的差]:\n" + "\n".join(" " * 22 + line for line in out)

# Danger block (prism4p-jpml-danger.jar, after the push block), at the same decisions as the push block, per (decision, riichi player):
# 3 tallies of 8 buckets x 17 safety classes (class of the chosen tile, of the safest legal discard by the reference rates, of the chosen tile when that riichi player ronned it),
# then 8 counts of decisions whose chosen tile had a higher reference rate than the safest one. Bucket = shanten (0/1/2/3+) * 2 + open.
CLASSES = [("GENBUTSU", "现物", 0), ("PASSED", "立直后通过", 0), ("KABE", "壁(no-chance)", 4.8), ("ONE_CHANCE", "one-chance", 7.0),
           ("SUJI_19", "筋 1/9", 2.0), ("SUJI_28", "筋 2/8", 4.5), ("SUJI_37", "筋 3/7", 5.0), ("SUJI_456", "双筋 456", 2.8), ("HALF_SUJI_456", "半筋 456", 9.3),
           ("NON_SUJI_19", "无筋 1/9", 9.4), ("NON_SUJI_28", "无筋 2/8", 9.6), ("NON_SUJI_37", "无筋 3/7", 10.5), ("NON_SUJI_456", "无筋 456", 14.4),
           ("HONOR_0", "字牌 见0", 6.8), ("HONOR_1", "字牌 见1", 4.3), ("HONOR_2", "字牌 见2", 1.5), ("HONOR_3", "字牌 见3", 0.1)]
NC = len(CLASSES); CELLS = 8 * NC; DANGER_COLS = 3 * CELLS + 8; REF = [c[2] / 100 for c in CLASSES]
BUCKETS = [(n, o) for n in range(4) for o in range(2)]

def dcells(d, tally, buckets=range(8)):
    """Class histogram of one tally summed over buckets."""
    return [sum(d[tally * CELLS + b * NC + c] for b in buckets) for c in range(NC)]

def danger_tables(t2, p2, d2, labels, model):
    """t2/p2/d2 = per-slot totals, push blocks, danger blocks; model = {estimator: per-slot list of 8 bucket dicts} or {}."""
    chosen = [sum(x) for x in zip(*(dcells(d, 0) for d in d2))]; ronned = [sum(x) for x in zip(*(dcells(d, 2) for d in d2))]
    emp = [r / c if c else ref for r, c, ref in zip(ronned, chosen, REF)]
    out = ["面对立直 · 按安全度分类的实测铳率（本次评测，两槽合计，每个(决策, 立直者)一对）  [类别 n 铳 实测率 | 参考率(reading-probe) | 各槽选牌占比]"]
    shares = [dcells(d, 0) for d in d2]
    for c, (_, name, _ref) in enumerate(CLASSES):
        out.append(f"  {name:<12} {chosen[c]:>8.0f} {ronned[c]:>6.0f} {emp[c]:7.2%} | {REF[c]:6.1%} | " + " ".join(f"{shares[s][c]/max(1,sum(shares[s])):6.1%}" for s in range(2)))
    out.append(f"  合计         {sum(chosen):>8.0f} {sum(ronned):>6.0f} {sum(ronned)/max(1,sum(chosen)):7.2%}")
    own = {s: next((k for k in model if k.split("\\")[-2 if k.endswith("m0") else -1].replace("/", "") in labels[s]), None) for s in range(2)} if model else {}
    out.append("面对立直 · 按向听 · 危险度  [决策数 | 实际铳/决策 | 选牌危险度 / 最安全牌 / 多余危险度（实测表）| 多余危险度>0 的决策比例(参考表) | 选牌/多余（参考表）"
               + (" | 模型估计: " + " ; ".join(f"{name_of(k)} 选牌/多余" for k in model) if model else "") + "]")
    def row(label, s, buckets):
        d, p = d2[s], p2[s]
        n = sum(pcells(p, 0, shanten=[b // 2], opened=(b % 2,)) for b in buckets); dealt = sum(pcells(p, 2, shanten=[b // 2], opened=(b % 2,)) for b in buckets)
        ch, sf = dcells(d, 0, buckets), dcells(d, 1, buckets); excess = sum(d[3 * CELLS + b] for b in buckets); m = max(1, n)
        mean = lambda hist, rates: sum(h * r for h, r in zip(hist, rates)) / m
        line = (f"{label:<10} {n:>7.0f} | {dealt/m:6.2%} | {mean(ch, emp):6.2%} / {mean(sf, emp):6.2%} / {mean(ch, emp) - mean(sf, emp):6.2%} | {excess/m:6.1%} | "
                f"{mean(ch, REF):6.2%} / {mean(ch, REF) - mean(sf, REF):6.2%}")
        for k, slots in model.items():
            cells = [slots[str(s)][b] for b in buckets]; mn = max(1, sum(c["decisions"] for c in cells))
            line += f" | {sum(c['chosen'] for c in cells)/mn:6.2%} / {sum(c['chosen'] - c['safest'] for c in cells)/mn:6.2%}"
        return line
    for s in range(2):
        out.append(f" {labels[s]}" + (f"  (自身模型估计 = {name_of(own[s])})" if own.get(s) else ""))
        out.append("   " + row("全部", s, range(8)))
        for name, opened in (("门前", 0), ("副露", 1)):
            for n in range(4): out.append("   " + row(f"{name}·{SHANTEN[n]}", s, [n * 2 + opened]))
    if model:
        out.append("校准（模型打分的子集：前若干牌山）: 每(决策,立直者)对 预测铳率 vs 实际被该立直者荣和; 每决策 实际铳 vs 模型选牌危险度")
        for k, slots in model.items():
            for s in range(2):
                cells = slots[str(s)]; pairs = max(1, sum(c["pairs"] for c in cells)); n = max(1, sum(c["decisions"] for c in cells))
                out.append(f"  {name_of(k):<26} {labels[s]:<30} 决策 {n:>7} 对 {pairs:>7}: 预测 {sum(c['pairPredicted'] for c in cells)/pairs:6.2%} 实际 {sum(c['pairRonned'] for c in cells)/pairs:6.2%} | "
                           f"每决策 实际铳 {sum(c['dealtIn'] for c in cells)/n:6.2%} 模型选牌危险度 {sum(c['chosen'] for c in cells)/n:6.2%} 最安全 {sum(c['safest'] for c in cells)/n:6.2%}")
    return "\n".join(" " * 20 + line for line in out)

def name_of(key):
    parts = [x for x in key.replace("\\", "/").split("/") if x]
    return "/".join(parts[-2:]) if parts else key

def load_model(job):
    for path in (f"{job}/danger-score.json", f"{job}/../../danger-score.json"):
        if os.path.exists(path): return json.load(open(path))
    return {}

HIGH = [c for c, (key, _, _) in enumerate(CLASSES) if key.startswith(("HALF_SUJI", "NON_SUJI"))]

def class_shares(d2, labels):
    """Share of genbutsu/passed and of high-risk (half-suji / no-suji) chosen tiles per (decision, riichi player), by shanten."""
    out = ["面对立直 · 选牌类别占比（每(决策,立直者)一对）: 现物/通过 | 高危(半筋/无筋)"]
    for s in range(2):
        cells = []
        for n in range(4):
            hist = dcells(d2[s], 0, [n * 2, n * 2 + 1]); total = max(1, sum(hist))
            cells.append(f"{SHANTEN[n]} {(hist[0] + hist[1])/total:5.1%} | {sum(hist[c] for c in HIGH)/total:5.1%}")
        out.append(f"  {labels[s]:<30} " + "   ".join(cells))
    return "\n".join(" " * 20 + line for line in out)

# Joint block (prism4p-jpml-foldbias.jar, after the danger block), at the same decisions: 2 tallies (decisions, deal-ins to riichi on that discard)
# of 4 shanten x 4 risk groups of the safest legal discard x 4 risk groups of the chosen tile. A tile's group is the worst over the riichi players:
# 0 genbutsu/passed, 1 low (suji 1/9, kabe, honor seen 2-3), 2 medium (suji 2/8 3/7, double suji, honor seen 0-1, one-chance), 3 high (half-suji, no-suji).
RISKS = ("现物", "低", "中", "高"); JOINT_CELLS = 4 * 4 * 4; JOINT_COLS = 2 * JOINT_CELLS

def joint_table(j2, labels):
    out = ["面对立直 · 有现物时打出各危险类的比例  [按向听 × 可打的最安全类: 决策数 | 打出 现物/低/中/高 | 铳/决策 | 打高危时的铳率]"]
    for s in range(2):
        out.append(f" {labels[s]}")
        for n in range(4):
            for least in range(4):
                base = (n * 4 + least) * 4; dec = j2[s][base:base + 4]; dealt = j2[s][JOINT_CELLS + base:JOINT_CELLS + base + 4]; m = max(1, sum(dec))
                if least > 0 and sum(dec) == 0: continue
                out.append(f"   {SHANTEN[n]:<5} 最安全={RISKS[least]} {sum(dec):>8.0f} | " + " ".join(f"{RISKS[c]} {dec[c]/m:5.1%}" for c in range(4))
                           + f" | {sum(dealt)/m:6.2%} | {dealt[3]/max(1, dec[3]):6.2%}")
    return "\n".join(" " * 20 + line for line in out)

YAKU = 42  # ScoringYaku values: games.tsv has the counts, then all-win yaku and open-win yaku per slot
if __name__ == "__main__":
    for job in sys.argv[1:]:
        tot = [[0]*len(C) for _ in range(2)]; seats = [0, 0]; dfs = [[0]*DEFENCE for _ in range(2)]; pss = [[0]*PUSH_COLS for _ in range(2)]; dgs = [[0]*DANGER_COLS for _ in range(2)]; jts = [[0]*JOINT_COLS for _ in range(2)]
        path = f"{job}/games.tsv"
        for line in (open(path) if os.path.exists(path) else gzip.open(path + ".gz", "rt")):
            f = line.rstrip("\n").split("\t"); mask = f[2]; width = (len(f) - 9) // 2
            extra = max(0, width - 2 * YAKU - len(C)); has_defence = extra >= DEFENCE; has_push = extra >= DEFENCE + PUSH_COLS; has_danger = extra >= DEFENCE + PUSH_COLS + DANGER_COLS; has_joint = extra >= DEFENCE + PUSH_COLS + DANGER_COLS + JOINT_COLS
            counts = width - 2 * YAKU - extra; names = C[:counts]
            seats[0] += mask.count("0"); seats[1] += mask.count("1")
            for s in range(2):
                base = 9 + width * s
                for i in range(len(names)): tot[s][i] += float(f[base + i])
                for i in range(DEFENCE if has_defence else 0): dfs[s][i] += float(f[base + counts + 2 * YAKU + i])
                for i in range(PUSH_COLS if has_push else 0): pss[s][i] += float(f[base + counts + 2 * YAKU + DEFENCE + i])
                for i in range(DANGER_COLS if has_danger else 0): dgs[s][i] += float(f[base + counts + 2 * YAKU + DEFENCE + PUSH_COLS + i])
                for i in range(JOINT_COLS if has_joint else 0): jts[s][i] += float(f[base + counts + 2 * YAKU + DEFENCE + PUSH_COLS + DANGER_COLS + i])
        labels = [x["label"] for x in json.load(open(f"{job}/result.json"))["slots"]]
        print("==", job)
        for s in range(2):
            t = dict(zip(names, tot[s])); h = t["HANDS"]
            print(f"{labels[s]:>18}: 局/半庄 {h/seats[s]:.2f} 和了 {t['WINS']/h:.1%} 放铳 {t['DEAL_INS']/h:.1%} 立直 {t['RIICHI_HANDS']/h:.1%} 副露 {t['OPEN_HANDS']/h:.1%} "
                  f"平均和了 {t['WIN_POINTS']/t['WINS']:.0f} 平均放铳 {t['DEAL_IN_POINTS']/t['DEAL_INS']:.0f} 放铳给立直 {t['DEAL_INS_TO_RIICHI']/t['DEAL_INS']:.0%} "
                  f"流局听牌 {t['TENPAI_AT_DRAW']/t['DRAWS']:.1%} 大牌铳 {t['HIGH_DEAL_INS']/h:.2%} 失点≥2100 {t['LOSSES_2100']/seats[s]:.2f}/半庄 "
                  f"现物率 {t['THREAT_CHOSE_SAFE']/t['THREAT_WITH_SAFE']:.1%} 鸣牌接受 {t['CALLS_TAKEN']/t['CALL_CHANCES']:.1%} 立直接受 {t['RIICHI_TAKEN']/t['RIICHI_CHANCES']:.1%} 净得点/局 {t['NET_POINTS']/h:+.0f}")
            if 'ATOZUKE_CALLS' in t:
                print(f"{'':>18}  鸣役牌率 {t['YAKUHAI_PONS']/t['YAKUHAI_PON_CHANCES']:.1%} (n={t['YAKUHAI_PON_CHANCES']:.0f}) 二鸣役牌率 {t['YAKUHAI_SECOND_PONS']/t['YAKUHAI_PON_CHANCES']:.2%} (第一张不碰后再碰 {t['YAKUHAI_SECOND_PONS']/max(1,t['YAKUHAI_SECOND_CHANCES']):.1%} of {t['YAKUHAI_SECOND_CHANCES']:.0f}) "
                      f"单役牌后付率 {t['ATOZUKE_CALLS']/t['FIRST_CALLS']:.1%}/副露 (n={t['FIRST_CALLS']:.0f}) {t['ATOZUKE_CALLS']/h:.1%}/局")
            if 'FOLD_DEALER_FEEDS' in t:
                g = seats[s]; pad = " " * 20
                print(pad + loss_report(t, g, 2100)); print(pad + loss_report(t, g, 1400))
                print(pad + f"大牌铳(子荣和换算≥5200) {t['HIGH_DEAL_INS']:.0f} 次 = {t['HIGH_DEAL_INS']/h:.2%}/局 {t['HIGH_DEAL_INS']/g:.3f}/半庄; "
                      f"作为子被亲自摸 {t['DEALER_TSUMOS_SUFFERED']:.0f} 次 = {t['DEALER_TSUMOS_SUFFERED']/g:.3f}/半庄; 一人未听 {t['SOLE_NOTENS']:.0f} 次 = {t['SOLE_NOTENS']/g:.3f}/半庄")
                print(pad + f"打牌 {t['DISCARDS']:.0f} ({t['DISCARDS']/h:.1f}/局)  " + feed_report(t, "FED_", "全部"))
                print(pad + feed_report(t, "DEALER_FED_", "亲鸣") + f" [核对 亲鸣总数 {t['DEALER_FEEDS']:.0f}]")
                print(pad + feed_report(t, "OPEN_DEALER_FED_", "已副露的亲再鸣"))
                fd = max(1, t['FOLD_DISCARDS'])
                print(pad + f"弃和打牌(他家立直·自己未立直·打全立直者现物) {t['FOLD_DISCARDS']:.0f} ({t['FOLD_DISCARDS']/t['DISCARDS']:.1%} of 打牌): "
                      f"被子鸣 {t['FOLD_CHILD_FEEDS']/fd:.2%} (n={t['FOLD_CHILD_FEEDS']:.0f}) 被亲鸣 {t['FOLD_DEALER_FEEDS']/fd:.2%} (n={t['FOLD_DEALER_FEEDS']:.0f})")
            if has_defence: print(defence_report(t, dfs[s]))
            if has_push: print(push_report(t, pss[s]))
        if has_defence: print(" " * 20 + compare_report(*((dict(zip(names, tot[s])), dfs[s]) for s in range(2))))
        if has_danger: print(danger_tables([dict(zip(names, tot[s])) for s in range(2)], pss, dgs, labels, load_model(job))); print(class_shares(dgs, labels))
        if has_joint: print(joint_table(jts, labels))
        if has_push: print(" " * 20 + push_compare(*((dict(zip(names, tot[s])), pss[s]) for s in range(2))))
