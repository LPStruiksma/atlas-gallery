#!/usr/bin/env bash
# Installed as adb for the emulator runner's boot-time MENU press (#1110).
adb="$ANDROID_HOME/platform-tools/adb"
if [[ $# != 6 || $1 != -s || ! $2 =~ ^emulator-[0-9]+$ ||
      $3 != shell || $4 != input || $5 != keyevent || $6 != 82 ]]; then
  exec "$adb" "$@"
fi

limit=90
SECONDS=0
last='no successful dumpsys window read'
launcher='mCurrentFocus=Window\{[^ ]+ u[0-9]+ com\.android\.launcher3/'
while (( (remaining = limit - SECONDS) > 0 )); do
  # Match the startup observer's 3s probe budget. Leave stdin for MENU.
  (( remaining > 3 )) && remaining=3
  if dump=$(timeout -s KILL "$remaining" "$adb" -s "$2" shell dumpsys window </dev/null); then
    focus=$(grep -E '^[[:space:]]*mCurrentFocus=' <<< "$dump")
    last=${focus:-$dump}
    [[ $focus =~ $launcher ]] && break
  else
    printf 'adb -s %s shell dumpsys window exit=%s\n%s\n' "$2" "$?" "$dump" >&2
  fi
  (( SECONDS < limit )) && sleep 0.5
done

if (( SECONDS >= limit )); then
  printf 'MENU timed out on %s, sending anyway. Last window state: %s\n' "$2" "$last" >&2
fi
printf 'MENU waited %ss for launcher focus on %s\n' "$SECONDS" "$2" >&2
rm -f -- "$ANDROID_HOME/cmdline-tools/latest/bin/adb"
exec "$adb" "$@"
