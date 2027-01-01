#!/usr/bin/env bash
# games.sh RUN：每个版本发布时累计打完的半庄数（两列：版本、半庄）。
cat "$1"/logs/* | awk 'match($0, /Collected policy=[0-9]+/) {
    policy = substr($0, RSTART + 17, RLENGTH - 17) + 0
    match($0, / games=[0-9]+/); played[policy] += substr($0, RSTART + 7, RLENGTH - 7); if (policy > last) last = policy }
  END { for (p = 0; p <= last; p++) { total += played[p]; printf "%d\t%d\n", p + 1, total } }'
