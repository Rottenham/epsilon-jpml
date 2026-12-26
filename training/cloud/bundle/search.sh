#!/usr/bin/env bash
# Decision-time search bench (SearchBench) on the model's rules: the same seeds played greedily and with one searching
# seat per configuration, so the games pair up by index. CONFIGS lists GAP:WORLDS pairs (comma separated);
# SEARCH_MODEL is a checkpoint directory under /root/work; GAMES, THREADS and CANDIDATES tune the run. Progress goes
# to search.out.
set -uo pipefail
cd /root/work && source env.sh
say() { echo "$(date +%H:%M:%S) $*" >> search.out; }
model=/root/work/${SEARCH_MODEL:-ref-E7}
configs=${CONFIGS:-0.05:16}
bench() {  # NAME SEARCH GAP WORLDS
  java -cp prism4p-linux.jar com.epsilon.prism.app.SearchBench "$model" "${GAMES:-96}" "${THREADS:-48}" \
    "${CANDIDATES:-3}" "$4" 200 1 "$2" "$3" > "search-$1.log" 2>&1 || say "$1 FAILED"
  say "$1 $(grep -h 'games=' "search-$1.log" | tail -1 | cut -c1-200)"
}
bench greedy false 0 1
for config in ${configs//,/ }; do
  bench "gap${config%%:*}-worlds${config#*:}" true "${config%%:*}" "${config#*:}"
done
