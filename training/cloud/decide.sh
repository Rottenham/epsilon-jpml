#!/usr/bin/env bash
# decide.sh VERSION ARM:RESULTS ARM:RESULTS: once both arms have played vs760 and rx3 at VERSION, keep the arm with the
# larger vs760 + rx3 utility (the second arm on a tie), retire the other by writing RETIRE into its results directory
# (its driver then mirrors the run and frees the box) and print the decision. Fails while either result is missing.
version=$1; first=$2; second=$3
R=$(cd "$(dirname "$0")" && pwd)/results
utility() {  # RESULTS ARM TABLE
  grep -h " $2 $3 v$version " "$R/$1/finetune.out" 2>/dev/null | tail -1 | grep -oE 'utility=[-+][0-9.]+' | cut -d= -f2
}
score() {  # ARM:RESULTS
  local arm=${1%%:*} dir=${1#*:} vs rx
  vs=$(utility "$dir" "$arm" vs760); rx=$(utility "$dir" "$arm" rx3)
  [ -n "$vs" ] && [ -n "$rx" ] && python -c "print($vs + $rx)"
}
a=$(score "$first") && b=$(score "$second") || exit 1
if python -c "import sys; sys.exit(0 if $a > $b else 1)"; then keep=$first drop=$second; else keep=$second drop=$first; fi
touch "$R/${drop#*:}/RETIRE"
echo "v$version: ${first%%:*} $a, ${second%%:*} $b -> keep ${keep%%:*}, retire ${drop%%:*}"
