"""estimate.py JOB_DIR ARM TARGET BASELINE_DPS BASELINE_GPH [ITERATION STEP ROWS ROWS_PER_SECOND]

Prints how far the job is from version TARGET, from its local mirror (settings, log) and, while it trains, the box's
live numbers (the iteration and step in progress, rows written by the open collect and their rate):
  GAMES PERCENT DPS SECONDS MEASURED
GAMES: games of the open iteration; PERCENT: share of its collect done (-); DPS: collect decisions/s the rows rate stands
for (-); SECONDS: time left to TARGET; MEASURED: 1 when SECONDS rests on this run's own speed, 0 on the baseline alone.
"""
import json, os, re, sys

DEFAULT_COHORTS = [{"from": 1, "games": 8192}, {"from": 9, "games": 16384}, {"from": 17, "games": 32768},
                   {"from": 25, "games": 65536}]  # Epsilon's ScheduleSettings default
COLLECT_SHARE = 0.7  # of an iteration's time (run Z: collect 573 s of 797 s)
DECISIONS_PER_ROW, ROWS_PER_GAME = 79, 95  # run Z's first collect, until this run's log has its own

job, arm, target, baseline_dps, baseline_gph, *live = sys.argv[1:]
target, baseline_dps, baseline_gph = int(target), float(baseline_dps), float(baseline_gph)
run = os.path.join(job, "runs", arm)


def read(path):
    try:
        return open(path, encoding="utf-8", errors="replace").read()
    except OSError:
        return ""


settings = [json.loads(line) for line in read(os.path.join(run, "settings.jsonl")).splitlines() if line.strip()]
cohorts = (settings[-1].get("settings", {}).get("schedule", {}).get("cohorts") if settings else None) or DEFAULT_COHORTS
games_of = lambda t: ([c["games"] for c in cohorts if c["from"] <= t] or [cohorts[0]["games"]])[-1]
snapshots = [int(s) for s in os.listdir(os.path.join(run, "snapshots"))] if os.path.isdir(os.path.join(run, "snapshots")) else []
log = read(os.path.join(job, f"{arm}.log"))
collects = re.findall(r"collect ([0-9.]+)s ([0-9]+) model decisions/s .*? games=([0-9]+) .*? rows=([0-9]+)", log)
seconds, rate, games, rows = map(float, collects[-1]) if collects else (0, 0, 0, 0)
if rows and games:
    DECISIONS_PER_ROW, ROWS_PER_GAME = seconds * rate / rows, rows / games
published = re.findall(r"published version [0-9]+ .*? in ([0-9.]+)s games=([0-9]+)", log)
seconds_per_game, measured = 3600 / baseline_gph, 0
if published and float(published[-1][1]):
    seconds_per_game, measured = float(published[-1][0]) / float(published[-1][1]), 1

t, step, rows, rows_rate = (live + ["", "", "", ""])[:4]
t = int(t) if t.isdigit() else max(snapshots, default=1)
games = games_of(t)
percent = dps = "-"
done = 0.0
if step == "COLLECT" and rows.isdigit():
    share = min(1.0, int(rows) / max(1.0, games * ROWS_PER_GAME))
    percent, done = f"{share * 100:.0f}", share * COLLECT_SHARE
    if rows_rate:
        dps = float(rows_rate) * DECISIONS_PER_ROW
        if not measured and dps > 0:
            seconds_per_game, measured = 3600 / baseline_gph * baseline_dps / dps, 1
        dps = f"{dps:.0f}"
elif step in ("LEARN", "PUBLISH"):
    done = COLLECT_SHARE
left = sum(games_of(i) for i in range(t, target)) - done * games
print(games, percent, dps, round(max(0.0, left) * seconds_per_game), measured)
