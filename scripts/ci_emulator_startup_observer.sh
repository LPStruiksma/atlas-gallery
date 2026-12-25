#!/usr/bin/env bash
# Opt-in, Linux host only, synthetic CI emulator only (never an owner's device).
# bash scripts/ci_emulator_startup_observer.sh start "$per_job_artifact_dir"
# ... ordinary runner launch and test, unchanged ...
# bash scripts/ci_emulator_startup_observer.sh stop "$per_job_artifact_dir"
# Use a fresh directory for each job; keep it on both success and failure.
# Invoke stop in an always-run cleanup, recording its own status separately
# from the original runner/test exit (do not replace that exit with ours).
# ADB may name an executable; ANDROID_SERIAL selects an explicit emulator,
# otherwise adb -e selects the single emulator (never a physical device).
# No log clearing, unlock, input injection, trace enabling or device mutation.
# Logcat starts with the existing buffers; reconnects can repeat old records
# or lose overwritten records. We keep both, with host timestamps and exits.
# One cheap state poll per second while disconnected, one continuous logcat;
# first connection and every 15s thereafter: bounded dumps and clock pair.
# First snapshot of each connection also attempts an 8s read-only getevent.
# These are observations, not proof of causal keycode identity; a permission
# failure, timeout, buffer wrap or unsupported trace is an evidence gap.
# Full dumps may themselves be expensive on a slow boot; no tight polling.
# Like any adb client, get-state may initialize the host adb daemon if absent;
# this does not launch or unlock a guest. The caller owns the runner daemon.
# No environment dump. Output is for synthetic CI only, not real user data.

set -u
umask 077

if [[ $# != 2 || -z $2 ]]; then
    echo "usage: $0 start|stop OUTPUT_DIRECTORY" >&2
    exit 2
fi
action=$1
case "$action" in
    start) mkdir -p -- "$2" || exit $? ;;
    stop) [[ -d $2 ]] || exit 0 ;;
    worker) [[ -d $2 ]] || exit 2 ;;
    *) echo "unknown action: $action" >&2; exit 2 ;;
esac
out=$(cd -- "$2" && pwd -P) || exit $?
script=$(realpath -- "$0") || exit $?
adb=("${ADB:-adb}")
if [[ -n ${ANDROID_SERIAL:-} ]]; then
    adb+=(-s "$ANDROID_SERIAL")
else
    adb+=(-e)
fi
pidfile="$out/observer.pid"
donefile="$out/observer.stopped"
connection="$out/observer.connection"

now() { date -u +%Y-%m-%dT%H:%M:%S.%NZ; }
record() { printf '%s %s\n' "$(now)" "$*" >> "$out/observer.log"; }

# Linux /proc stat: strip the parenthesized comm (which can contain spaces
# and parentheses); remaining fields start at field 3. Start time is field
# 22, process group field 5. Refuse to signal a reused PID or a foreign group.
proc_info() {
    local stat
    local -a fields
    [[ $1 =~ ^[1-9][0-9]*$ ]] || return 1
    IFS= read -r stat < "/proc/$1/stat" || return 1
    read -r -a fields <<< "${stat##*) }"
    (( ${#fields[@]} >= 20 )) || return 1
    printf '%s %s %s\n' "${fields[19]}" "${fields[2]}" "${fields[0]}"
}
identity_matches() {
    local info start pgid state
    info=$(proc_info "$1" 2>/dev/null) || return 1
    read -r start pgid state <<< "$info"
    [[ $start == "$2" && $pgid == "$1" && $state != Z ]]
}
read_identity() {
    read -r worker_pid worker_start < "$pidfile" || return 1
    [[ $worker_pid =~ ^[1-9][0-9]*$ && $worker_start =~ ^[0-9]+$ ]]
}

capture_loop() {
    local stopping=0 rc state attempt=0 child info status completed
    trap 'stopping=1' TERM INT HUP
    record "logcat supervisor pid=$BASHPID"
    while (( ! stopping )); do
        # Keep stdout AND stderr even on unsuccessful polls.
        timeout --foreground -k 1s 3s "${adb[@]}" get-state > "$out/adb-state.current" 2>> "$out/adb-state.stderr"
        rc=$?
        printf 'host=%s exit=%s\n' "$(now)" "$rc" >> "$out/adb-state.stdout"
        cat "$out/adb-state.current" >> "$out/adb-state.stdout"
        state=$(cat "$out/adb-state.current")
        rm -f -- "$out/adb-state.current"
        record "adb get-state exit=$rc"
        (( stopping )) && break
        if [[ $rc != 0 || $state != device ]]; then
            record "gap: adb unavailable; get-state exit=$rc stdout=$state"
            sleep 1
            continue
        fi
        (( attempt += 1 ))
        record "logcat begin attempt=$attempt (buffered plus live)"
        # Bash 5.2 loses a background child's status when a trapped TERM
        # interrupts the wait builtin: the SIGCHLD handler reaps the child, but
        # the job stays "Running" and the next wait returns 127 (CI) or -1
        # (seen locally), never the real exit. See #1430 for the raw records.
        # So adb runs as the FOREGROUND command of a small wrapper, whose
        # no-op trap is deferred until adb really ends (Bash never interrupts
        # a foreground wait) and whose children get default signal handling.
        # The wrapper writes adb's exact status, then exits with it.
        status="$out/logcat.exit.$attempt"
        rm -f -- "$status" "$status.tmp"
        # A stop that came since the last check would leave a capture that
        # never hears it: the signal went out before that process existed.
        if (( stopping )); then
            record "stop arrived before logcat attempt=$attempt started"
            break
        fi
        (
            trap ':' TERM INT HUP
            "${adb[@]}" logcat -b all -v threadtime >> "$out/logcat.raw" 2>> "$out/logcat.stderr"
            adb_rc=$?
            # stop repeats its TERM: it must not end the mv below.
            trap '' TERM INT HUP
            printf '%s\n' "$adb_rc" > "$status.tmp" && mv -- "$status.tmp" "$status"
            exit "$adb_rc"
        ) &
        child=$!
        info=$(proc_info "$child" 2>/dev/null) || info="process already exited before identity read"
        record "adb logcat wrapper pid=$child proc(start,group,state)=$info"
        printf '%s\n' "$attempt" > "$connection.tmp"
        mv -- "$connection.tmp" "$connection"
        # Each raw wait result is kept (wait errors go to worker.stderr). The
        # adb exit comes only from the wrapper's status file, never from a
        # wait code: after an interrupted wait those can be 127 or -1 for a
        # child that already ended. Wait again only while the wrapper lives;
        # stop's bounded deadline (then group KILL) ends a hung wrapper.
        while :; do
            completed=''
            wait -p completed "$child"
            rc=$?
            record "logcat wait exit=$rc attempt=$attempt pid=$child completed=${completed:-none} stopping=$stopping"
            [[ -f $status ]] && break
            # No subshell here: a TERM that lands in one ends it, and an empty
            # answer must not read as "the wrapper is gone".
            [[ -d /proc/$child ]] || break
            info=''
            read -r info 2>/dev/null < "/proc/$child/stat"
            [[ ${info##*) } == Z* ]] && break
            # Wrapper still running: an interrupted wait, or Bash lost track.
            [[ $rc == 127 || $rc == -1 || $rc == 255 ]] && sleep 0.1
        done
        rm -f -- "$connection"
        if [[ -f $status ]] && read -r rc < "$status" && [[ $rc =~ ^[0-9]+$ ]]; then
            record "logcat exit=$rc attempt=$attempt pid=$child"
        else
            record "gap: logcat exit unavailable attempt=$attempt pid=$child; last wait exit=$rc; status file: $(cat -- "$status" 2>&1)"
        fi
        rm -f -- "$status"
        if (( ! stopping )); then
            record "gap: logcat ended; reconnect may repeat or miss buffered records"
            sleep 1
        fi
    done
    rm -f -- "$connection"
    record "logcat supervisor exit=0"
}

observe() {
    local limit=$1 rc
    shift
    printf 'host=%s adb %s\n' "$(now)" "$*"
    timeout --foreground -k 1s "$limit" "${adb[@]}" "$@"
    rc=$?
    printf 'host=%s exit=%s\n' "$(now)" "$rc"
    if (( rc != 0 )); then
        printf 'observation gap or bounded end: exit=%s (raw output above)\n' "$rc"
    fi
}

snapshot_loop() {
    local stopping=0 seen='' generation='' count=0 rc next=0 first
    trap 'stopping=1' TERM INT HUP
    record "snapshot supervisor pid=$BASHPID"
    while (( ! stopping )); do
        generation=''
        if [[ -f $connection ]]; then
            read -r generation < "$connection" 2>/dev/null || generation=''
        fi
        if [[ -n $generation ]] && { [[ $seen != "$generation" ]] || (( SECONDS >= next )); }; then
            first=0
            [[ $seen != "$generation" ]] && first=1
            seen=$generation
            (( count += 1 ))
            {
                printf 'snapshot=%s connection=%s\n' "$count" "$generation"
                printf 'host_before=%s\n' "$(now)"
                timeout --foreground -k 1s 3s "${adb[@]}" shell date -u +%s.%N
                rc=$?
                printf 'host_after=%s guest_clock_exit=%s\n' "$(now)" "$rc"
                if (( ! stopping )); then observe 3s shell dumpsys window; fi
                if (( ! stopping )); then observe 3s shell dumpsys input; fi
                if (( ! stopping )); then observe 3s shell dumpsys window policy; fi
                if (( ! stopping )); then observe 3s shell dumpsys activity lastanr; fi
                if (( ! stopping )); then
                    observe 3s shell ls -ld /data/anr /sys/kernel/tracing/trace /sys/kernel/debug/tracing/trace
                fi
                if (( first && ! stopping )); then
                    observe 8s shell getevent -lt
                fi
                printf 'snapshot_end=%s interrupted=%s\n' "$(now)" "$stopping"
            } >> "$out/snapshot-$count.log" 2>&1
            next=$(( SECONDS + 15 ))
        fi
        (( stopping )) || sleep 1
    done
    record "snapshot supervisor exit=0"
}

# Until the process is gone, by /proc only. A `wait` without a pid never comes
# back once Bash has lost a child's exit (127 above): the job stays "Running" and
# wait spins on it until stop's deadline (#1740, seen in run 51718042253).
ended() {
    local stat
    [[ -n $1 ]] || return 0
    while IFS= read -r stat 2>/dev/null < "/proc/$1/stat" && [[ ${stat##*) } != Z* ]]; do
        sleep 0.1
    done
}

worker() {
    local info start pgid state stopping=0 rc log_rc snap_rc
    # Not local: the EXIT trap runs after this function has returned.
    log_pid='' snap_pid=''
    info=$(proc_info "$$") || return 1
    read -r start pgid state <<< "$info"
    if [[ $pgid != "$$" ]]; then
        record "worker not isolated: pid=$$ pgid=$pgid"
        return 1
    fi
    trap 'stopping=1' TERM INT HUP
    # Even on an unexpected shell exit, signal only this isolated group.
    trap 'rc=$?; trap "" TERM INT HUP; kill -TERM -- "-$$" 2>> "$out/observer.log" || :; ended "$log_pid"; ended "$snap_pid"; record "worker exit=$rc"; printf "%s\n" "$rc" > "$donefile"' EXIT
    record "worker begin pid=$$ start=$start pgid=$pgid"
    : > "$out/logcat.raw"
    : > "$out/logcat.stderr"
    : > "$out/adb-state.stdout"
    : > "$out/adb-state.stderr"
    capture_loop &
    log_pid=$!
    snapshot_loop &
    snap_pid=$!
    printf '%s %s\n' "$$" "$start" > "$pidfile.tmp"
    mv -- "$pidfile.tmp" "$pidfile"
    wait -n "$log_pid" "$snap_pid"
    rc=$?
    # stop repeats its TERM; the two waits below return the real exits.
    trap '' TERM INT HUP
    if (( ! stopping )); then
        record "gap: observer supervisor ended unexpectedly exit=$rc"
        # Stop the sibling if a supervisor fails. No unrelated process group.
        kill -TERM -- "-$$"
    fi
    wait "$log_pid"
    log_rc=$?
    wait "$snap_pid"
    snap_rc=$?
    record "supervisors exit logcat=$log_rc snapshot=$snap_rc"
    if (( stopping && rc == 143 )); then return 0; fi
    return "$rc"
}

# Why a stop failed must be readable where it failed: the caller may delete the
# directory, and a test does. The whole record stays in observer.log.
fail_stop() {
    {
        echo "observer stop failed; observer.log from the stop request on:"
        awk '/ stop requested pid=| stop: /{found=1} found' "$out/observer.log"
    } >&2
    exit 1
}
# Every process of the owned group with its state and signal masks: which one
# still ran, and whether it had a TERM pending, blocked, ignored or caught.
record_group() {
    record "processes of group $1 (pid ppid pgid stat seconds wchan pending blocked ignored caught command):"
    ps -e -ww -o pid=,ppid=,pgid=,stat=,etimes=,wchan:24=,pending=,blocked=,ignored=,caught=,args= |
        awk -v group="$1" '$3 == group' >> "$out/observer.log" 2>&1
}

case "$action" in
    worker)
        worker
        exit $?
        ;;
    start)
        # One observer per fresh job directory, including after stop.
        # Atomic reservation prevents a second start from overwriting identity.
        if ! mkdir -- "$out/.observer-started" 2>> "$out/observer.log"; then
            record "start refused: output directory already reserved"
            exit 1
        fi
        record "start requested"
        # No inherited terminal, stdin, stdout or stderr across CI steps.
        nohup setsid bash "$script" worker "$out" </dev/null >> "$out/worker.stdout" 2>> "$out/worker.stderr" &
        launch_pid=$!
        launch_info=$(proc_info "$launch_pid" 2>/dev/null) || launch_info=''
        read -r launch_start _ _ <<< "$launch_info"
        for ((i=0; i<50; i++)); do
            if [[ -f $pidfile ]] && read_identity && identity_matches "$worker_pid" "$worker_start"; then
                record "start acknowledged pid=$worker_pid start=$worker_start"
                exit 0
            fi
            sleep 0.1
        done
        record "start failed: no live worker identity; launch pid=$launch_pid proc=$launch_info"
        if [[ -n $launch_start ]] && identity_matches "$launch_pid" "$launch_start"; then
            kill -TERM -- "-$launch_pid" 2>> "$out/observer.log" || :
        fi
        exit 1
        ;;
    stop)
        if [[ -f $donefile ]]; then
            record "already stopped; worker exit=$(cat "$donefile")"
            exit 0
        fi
        if [[ ! -f $pidfile ]]; then
            record "stop: no worker identity (not started or start failed)"
            exit 0
        fi
        if ! read_identity || ! identity_matches "$worker_pid" "$worker_start"; then
            record "stop: identity mismatch or worker vanished; saved=$(cat "$pidfile"); no signal sent"
            fail_stop
        fi
        record "stop requested pid=$worker_pid start=$worker_start"
        if ! kill -TERM -- "-$worker_pid" 2>> "$out/observer.log"; then
            [[ -f $donefile ]] && exit 0
            fail_stop
        fi
        # One TERM is not enough (#1740). A process that is being started while
        # the signal goes out can miss it, and Bash can take the signal just
        # before it goes to wait and then wait on. The group then lives until
        # the deadline. So the TERM is repeated every second. The handlers
        # here only set a flag or are set to ignore once the end has begun.
        for ((i=0; i<100; i++)); do
            if ! identity_matches "$worker_pid" "$worker_start"; then
                if [[ -f $donefile ]]; then exit 0; fi
                record "gap: worker exited without terminal record"
                fail_stop
            fi
            if (( i > 0 && i % 10 == 0 )); then
                record "still running after $(( i / 10 )) s; TERM again"
                kill -TERM -- "-$worker_pid" 2>> "$out/observer.log" || :
            fi
            sleep 0.1
        done
        # Bounded cleanup, never signal a group whose leader no longer matches.
        if identity_matches "$worker_pid" "$worker_start"; then
            record "gap: stop deadline exceeded; sending KILL to owned group pid=$worker_pid"
            record_group "$worker_pid"
            kill -KILL -- "-$worker_pid" 2>> "$out/observer.log" || :
            record "forced worker termination; individual exits unavailable"
        fi
        fail_stop
        ;;
esac
