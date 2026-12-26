#!/usr/bin/env bash
# Run by the PrismSupervisor scheduled task every 5 minutes (and at logon): starts supervise.sh, which exits at once
# while another supervisor holds supervisor/lock or the run has finished (supervisor/FINISHED).
cd "$(dirname "$0")" || exit 1
[ -e supervisor/FINISHED ] && exit 0
exec bash "$PWD/supervise.sh" >> supervisor/stderr.log 2>&1
