#!/bin/bash
# PROBE ONLY (#1740): the static job's own test command, over and over, until an observer does not stop.
set -u
mkdir -p /tmp/hangs; bash --version | head -1; uname -r; nproc
end=$(( SECONDS + 1320 )); n=0; bad=0
while (( SECONDS < end )); do
  n=$((n+1)); s=$SECONDS
  node --test test/additive-regressions/*.mjs > /tmp/pass.txt 2>&1
  f=$(grep -c "^not ok\|^✖" /tmp/pass.txt)
  echo "pass $n: $((SECONDS-s)) s, failures $f, load $(cut -d' ' -f1-3 /proc/loadavg)"
  # Then only the observer's tests, six files at once, beside the rest of one pass.
  for k in 1 2 3; do
    ( node --test test/additive-regressions/*.mjs > /dev/null 2>&1 & w=$!
      seq 1 12 | xargs -P 3 -I{} node --test test/additive-regressions/emulator-startup-observer.mjs > /tmp/obs.txt 2>&1; wait $w )
    grep -E "duration_ms: 1[0-9]{4}|Command failed" /tmp/obs.txt | head
  done
  for d in /tmp/atlas-observer-*; do
    [[ -f "$d/job output/hang.txt" ]] || continue
    bad=$((bad+1)); echo "::group::HANG $d"; cat "$d/mode"; echo; cat "$d/job output/hang.txt"; tail -40 "$d/job output/observer.log"; cat "$d/job output/worker.stderr"; echo "::endgroup::"
    mv "$d" "/tmp/hangs/$bad"
  done
  (( bad >= 4 )) && break
done
echo "passes=$n hangs=$bad"
