#!/usr/bin/env bash
# paifu.sh MODEL OPPONENT [SEATS] [GAMES] [FIRST_GAME]: plays GAMES (default 1) JPML hanchan with MODEL in SEATS (default 3)
# seats and OPPONENT in the rest, greedy as in evaluation, and writes tenhou.net/6 logs with an HTML launcher each to
# records-out/. A model is a snapshot directory (policy.json and m0/). Walls depend only on the seed in records.toml and
# the game id, so FIRST_GAME picks other games and the same arguments replay the same games. Needs java 21 and python.
model=${1:?model directory} opponent=${2:?opponent directory} seats=${3:-3} games=${4:-1} first=${5:-0}
for dir in "$model" "$opponent"; do [ -s "$dir/policy.json" ] || { echo "no snapshot at $dir"; exit 1; }; done
here=$(cd "$(dirname "$0")" && pwd)
out=records-out/$(basename "$model")x$seats-vs-$(basename "$opponent")-$(date +%m%d-%H%M%S)
mkdir -p "$out"
java -jar "${JAR:-$here/../../epsilon-prism-4p/target/epsilon-prism-4p-1.0-SNAPSHOT-all.jar}" records --settings "${SETTINGS:-$here/records.toml}" \
  --model "prism:$model" --opponent "prism:$opponent" --seats "$seats" --games "$games" --first-game "$first" \
  --out "$out/mjai" > "$out/records.log" 2>&1 || { tail -5 "$out/records.log"; exit 1; }
PYTHONIOENCODING=utf8 python "$here/mjai2tenhou6.py" "$out" "$out"/mjai/*.mjson.gz
