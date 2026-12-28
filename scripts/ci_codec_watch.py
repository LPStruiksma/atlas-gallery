"""#2467: retain device codec history and stop a hosted shard on repeated AVC starvation."""
import re
import signal
import subprocess
import sys

TIMEOUT = re.compile(
    rb"java\.lang\.IllegalStateException: (?:"
    rb"c2\.android\.avc\.encoder gave no input buffer at frame \d+: waited \d+ ms \(limit \d+ ms\)|"
    rb"Timed out waiting for c2\.android\.avc\.encoder input at frame \d+), last dequeueInputBuffer=-1$"
)


def watch(stream, log):
    failed = None
    stalled = set()
    for line in stream:
        log.write(line)
        _, tag, message = line.partition(b" TestRunner:")
        if not tag:
            continue
        message = message.strip()
        if message.startswith(b"failed: "):
            failed = message.removeprefix(b"failed: ")
        elif failed and TIMEOUT.search(message):
            stalled.add(failed)
        elif message.startswith(b"finished: "):
            # Keep the entire second failure trace before ending instrumentation.
            if len(stalled) >= 2:
                names = b", ".join(sorted(stalled))
                print(f"::error::c2.android.avc.encoder input timed out in {names!r}. "
                      f"Stopping emulator suite. Device log: {log.name}", flush=True)
                subprocess.run(["timeout", "15", "adb", "shell", "am", "force-stop", "nl.atlas.gallery"],
                               check=True)
                return 42
            failed = None
    return 0


if __name__ == "__main__":
    # Begin with this suite, even if clearing the device ring buffer failed.
    with open(sys.argv[1], "wb", buffering=0) as log, subprocess.Popen([
        "adb", "logcat", "-T", "1", "-v", "threadtime", "-b", "all", "-s",
        "TestRunner:V", "init:I", "libc:W", "DEBUG:I", "media.swcodec:V", "MediaCodec:V",
        "CCodec:V", "CCodecBufferChannel:V", "Codec2Client:V", "C2SoftAvcEnc:V",
        "C2SoftAvcDec:V", "C2SoftHevcDec:V", "SimpleC2Component:V", "ATLAS_BASELINE:W",
    ], stdout=subprocess.PIPE) as adb:
        signal.signal(signal.SIGTERM, lambda *_: sys.exit(0))
        try:
            status = watch(adb.stdout, log)
            if not status:
                print(f"::warning::Codec logcat ended early (exit {adb.wait()}). See {log.name}")
            sys.exit(status)
        finally:
            adb.terminate()
