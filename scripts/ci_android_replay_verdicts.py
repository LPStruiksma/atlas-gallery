#!/usr/bin/env python3
"""Say for each replayed test whether its second try passed (#988).

    ci_android_replay_verdicts.py CAPTURE Class#method...

CAPTURE is the output of `am instrument -r`. Prints one line per method, in the given order:
`Class#method pass`, or `Class#method fail <why>`. A method passes only when the runner itself
reported it as finished without a failure; one that never started, never finished or was skipped
did not show that it can pass. Always exits 0 when CAPTURE can be read.
"""
import sys

ENDED = {"0": None, "-1": "error", "-2": "failure", "-3": "ignored", "-4": "assumption not met"}
STARTED = "1"


def verdicts(capture, methods):
    status, found = {}, {}
    for line in capture.splitlines():
        line = line.rstrip("\r")
        if line.startswith("INSTRUMENTATION_STATUS: "):
            key, _, value = line[len("INSTRUMENTATION_STATUS: "):].partition("=")
            status[key] = value
        elif line.startswith("INSTRUMENTATION_STATUS_CODE: "):
            code = line.rpartition(" ")[2]
            method = f"{status.get('class')}#{status.get('test')}"
            status = {}
            if code == STARTED:
                found.setdefault(method, "did not finish")
            elif found.get(method) in (None, "did not finish"):
                # The first failure stays, whatever the runner still says about this method.
                found[method] = ENDED.get(code, f"status code {code}")
    return [(m, found.get(m, "did not start")) for m in methods]


def main(argv):
    with open(argv[1], encoding="utf-8", errors="replace") as handle:
        for method, why in verdicts(handle.read(), argv[2:]):
            print(f"{method} fail {why}" if why else f"{method} pass")


if __name__ == "__main__":
    main(sys.argv)
