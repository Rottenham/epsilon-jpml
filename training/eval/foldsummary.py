"""Slot 0 minus slot 1 per hand (2100+ per hanchan) with a wall-clustered SE: python foldsummary.py <job dir>..."""
import sys, json, gzip, os, math
from collections import defaultdict
from lossstats import C
KEYS = ("WINS", "DEAL_INS", "DEAL_INS_TO_RIICHI", "LOSSES_2100", "HIGH_DEAL_INS")
for job in sys.argv[1:]:
    walls = defaultdict(lambda: [[0.0] * (len(KEYS) + 2) for _ in range(2)])
    path = f"{job}/games.tsv"
    for line in (open(path) if os.path.exists(path) else gzip.open(path + ".gz", "rt")):
        f = line.rstrip("\n").split("\t"); width = (len(f) - 9) // 2; w = walls[f[0]]
        for s in range(2):
            base = 9 + width * s
            w[s][0] += float(f[base + C.index("HANDS")]); w[s][1] += f[2].count(str(s))
            for i, k in enumerate(KEYS): w[s][2 + i] += float(f[base + C.index(k)])
    result = json.load(open(f"{job}/result.json")); u = result["utility"]
    print(f"== {job}  utility {u['mean']:+.4f} ± {u['error']:.4f} (slot0 − slot1; {len(walls)} walls)")
    for i, k in enumerate(KEYS):
        per = 1 if k == "LOSSES_2100" else 0  # per hanchan instead of per hand
        rate = lambda s, w: w[s][2 + i] / w[s][per]
        tot = [sum(w[s][2 + i] for w in walls.values()) / sum(w[s][per] for w in walls.values()) for s in range(2)]
        d = [rate(0, w) - rate(1, w) for w in walls.values()]; m = sum(d) / len(d)
        se = math.sqrt(sum((x - m) ** 2 for x in d) / (len(d) - 1) / len(d))
        unit = "/半庄" if per else "/局"
        print(f"  {k:<20} {tot[0]:.4f} vs {tot[1]:.4f}{unit}  diff {tot[0] - tot[1]:+.4f} ± {se:.4f}")
