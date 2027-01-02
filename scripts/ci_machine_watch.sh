#!/usr/bin/env bash
# #2684: the hosted machine beside the emulator suite. Every 10 s one line in $1: free memory, how long
# programs waited for memory, and the largest processes in MB. When the emulator's process ends, the
# kernel's last lines follow (out of memory and crashes stand there and nowhere else).
# Reads only; `once` as $2 writes one line.
set -uo pipefail
out="$1"
emulator=""

largest() {
  ps -eo rss=,pid=,comm=,args= --sort=-rss | head -7 | awk '{
    name = $3
    if (match($0, /GradleDaemon|KotlinCompileDaemon|GradleWorkerMain|GradleWrapperMain|GradleMain/)) name = substr($0, RSTART, RLENGTH)
    printf " %s:%s=%d", name, $2, $1 / 1024 }'
}

line() {
  printf '%s' "$(date -u +%H:%M:%S)"
  awk '/^(MemAvailable|AnonPages|Shmem|SwapFree):/ { printf " %s%d", $1, $2 / 1024 }' /proc/meminfo
  awk '/^(some|full)/ { split($2, a, "="); printf " stall_%s=%s", $1, a[2] }' /proc/pressure/memory 2>/dev/null
  printf ' load=%s disk=%s |' "$(cut -d' ' -f1 /proc/loadavg)" "$(df -m --output=avail . | tail -1 | tr -d ' ')"
  largest
  echo
}

while :; do
  line >> "$out"
  [[ "${2:-}" == once ]] && exit 0
  now="$(pgrep -o qemu-system || true)"
  if [[ -n "$emulator" && "$now" != "$emulator" ]]; then
    { echo "===== the emulator's process $emulator ended, last kernel lines ====="
      sudo -n dmesg -T 2>&1 | tail -80; } >> "$out"
    echo "::warning::The emulator's process ended during the suite; the machine's memory and the kernel's last lines: $out"
  fi
  emulator="$now"
  sleep 10
done
