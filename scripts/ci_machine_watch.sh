#!/usr/bin/env bash
# #2684: the hosted machine beside the emulator suite. Every 10 s one line in $1: free memory, how long
# programs waited for memory, and the largest processes in MB. When the emulator's process ends, its
# crash follows (signal and the stack of every thread, read from the core file) and the kernel's last
# lines. The core file stays on the machine and is removed. `once` as $2 writes one line.
set -uo pipefail
out="$1"
cores=/var/tmp/emulator-cores
emulator=""
program=""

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

# A crash of this one process leaves its core file in $cores; %s is the signal.
keep_crash() {
  echo "core_pattern was: $(cat /proc/sys/kernel/core_pattern); emulator $1: $program; $(grep -i core /proc/"$1"/limits)"
  sudo -n mkdir -p -m 777 "$cores"
  sudo -n sysctl -w "kernel.core_pattern=$cores/core.%p.signal%s"
  sudo -n prlimit --pid "$1" --core=unlimited:unlimited
}

crash() {
  local core
  core="$(ls -t "$cores/core.$1."* 2>/dev/null | head -1)"
  if [[ -z "$core" ]]; then echo "No core file: the process was not ended by a crash. $(ls -la "$cores" 2>&1)"; return; fi
  ls -la "$core"; du -m "$core"
  command -v gdb > /dev/null || { sudo -n apt-get update -qq && sudo -n apt-get install -y -qq gdb; } > /dev/null 2>&1
  timeout 300 sudo -n gdb -batch -nx -ex 'set pagination off' -ex 'set print frame-arguments none' \
    -ex 'echo \n== the thread that crashed ==\n' -ex 'bt 60' -ex 'info registers' -ex 'x/8i $pc' \
    -ex 'echo \n== every thread ==\n' -ex 'thread apply all bt 30' "$program" "$core" 2>&1 | grep -v '^\[New LWP'
  sudo -n rm -f "$core"
}

while :; do
  line >> "$out"
  [[ "${2:-}" == once ]] && exit 0
  now="$(pgrep -o qemu-system || true)"
  if [[ -n "$emulator" && "$now" != "$emulator" ]]; then
    { echo "===== the emulator's process $emulator ended ====="
      crash "$emulator"
      echo "===== last kernel lines ====="
      sudo -n dmesg -T 2>&1 | tail -80
      echo "===== end of the crash record ====="; } >> "$out" 2>&1
    echo "::warning::The emulator's process ended during the suite; its crash, the machine's memory and the kernel's last lines: $out"
  fi
  if [[ -n "$now" && "$now" != "$emulator" ]]; then
    program="$(readlink -f "/proc/$now/exe")"
    keep_crash "$now" >> "$out" 2>&1
  fi
  emulator="$now"
  sleep 10
done
