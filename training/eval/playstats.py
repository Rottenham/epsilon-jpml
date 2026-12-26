import sys, json
C = "HANDS WINS TSUMO DEAL_INS DEAL_INS_TO_RIICHI RIICHI_HANDS OPEN_HANDS DRAWS TENPAI_AT_DRAW WIN_POINTS DEAL_IN_POINTS NET_POINTS THREAT_DISCARDS THREAT_WITH_SAFE THREAT_CHOSE_SAFE CALL_CHANCES CALLS_TAKEN RIICHI_CHANCES RIICHI_TAKEN NUKIS WINS_EARLY WINS_MID WINS_LATE HAN_EARLY HAN_MID HAN_LATE WIN_POINTS_EARLY WIN_POINTS_MID WIN_POINTS_LATE CHEAP_WINS HIGH_WINS HIGH_DEAL_INS LOSSES_1400 LOSSES_2100 SOLE_NOTENS DEALER_FEEDS DEALER_RIICHI_HANDS CHEAP_CHILD_DEAL_INS OPEN_WINS OPEN_WIN_POINTS YAKUHAI_PON_CHANCES YAKUHAI_PONS YAKUHAI_SECOND_CHANCES YAKUHAI_SECOND_PONS FIRST_CALLS ATOZUKE_CALLS".split()
YAKU = 42  # ScoringYaku values: games.tsv has the counts, then all-win yaku and open-win yaku per slot
for job in sys.argv[1:]:
    tot = [[0]*len(C) for _ in range(2)]; seats = [0, 0]
    for line in open(f"{job}/games.tsv"):
        f = line.rstrip("\n").split("\t"); mask = f[2]; width = (len(f) - 9) // 2; names = C[:width - 2 * YAKU]
        seats[0] += mask.count("0"); seats[1] += mask.count("1")
        for s in range(2):
            base = 9 + width * s
            for i in range(len(names)): tot[s][i] += float(f[base + i])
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
