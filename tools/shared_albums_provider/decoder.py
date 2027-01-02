"""Server-side media decoding in an isolated child process. Optional: provider.py never imports this."""
import json
import os
import signal
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
WORKER = os.path.join(HERE, "decode_worker.py")
# Reservation bound per item before decoding: a 512 px JPEG, plus a 1600 px one for video.
THUMB_BOUND, POSTER_BOUND = 1 << 20, 4 << 20


class DecodeRefused(Exception):
    """The contribution is refused. `reason` carries the decoder's own words; `terminal` is False for
    resource or worker failures that a retry could pass."""
    def __init__(self, reason, category="undecodable", terminal=True):
        super().__init__(reason)
        self.reason, self.category, self.terminal = reason, category, terminal


class Decoder:
    """Constructing one proves the worker can import its codecs and establish isolation; it raises the
    original error otherwise. There is no structure-only fallback."""
    def __init__(self, timeout=60.0, cpu_seconds=60, memory=4 << 30, max_output=32 << 20, max_pixels=80_000_000):
        self.timeout, self.cpu_seconds, self.memory = timeout, cpu_seconds, memory
        self.max_output, self.max_pixels = max_output, max_pixels
        with tempfile.TemporaryDirectory(prefix="decoder-probe-") as out:
            code, out_text, err = self.run("probe", [out], out)
            if code != 0:
                raise RuntimeError("decoder worker cannot start (%s): %s" % (self.describe(code), err.strip() or out_text.strip()))

    @staticmethod
    def describe(code):
        return "killed by signal %s" % signal.Signals(-code).name if code < 0 else "exit code %d" % code

    def bound(self, mime):
        return THUMB_BOUND + (POSTER_BOUND if mime.startswith("video/") else 0)

    def run(self, mode, args, outdir):
        argv = [sys.executable, "-I", WORKER, mode, str(self.cpu_seconds), str(self.memory), str(self.max_output),
                str(self.max_pixels), *args]
        with open(os.path.join(outdir, ".stdout"), "w+b") as o, open(os.path.join(outdir, ".stderr"), "w+b") as e:
            proc = subprocess.Popen(argv, stdin=subprocess.DEVNULL, stdout=o, stderr=e, env={}, shell=False,
                                    close_fds=True, cwd="/", start_new_session=True)
            try:
                code = proc.wait(self.timeout)
            except subprocess.TimeoutExpired:
                os.killpg(proc.pid, signal.SIGKILL)
                proc.wait()
                code = "timeout"
            o.seek(0), e.seek(0)
            out, err = o.read().decode("utf-8", "replace"), e.read().decode("utf-8", "replace")
        for n in (".stdout", ".stderr"):
            os.unlink(os.path.join(outdir, n))
        if code == "timeout":
            raise DecodeRefused("decoder worker exceeded the wall time of %s s and was killed; stderr: %s" % (self.timeout, err),
                                "timeout", terminal=False)
        return code, out, err

    def decode(self, path, mime, outdir, label=""):
        """Decode `path` into the disposable `outdir`. Returns {"kind","still","outputs"}."""
        code, out, err = self.run("decode", [path, mime, outdir], outdir)
        who = (label + ": ") if label else ""
        if code == 0:
            try:
                return json.loads(out)
            except ValueError as exc:
                raise DecodeRefused("%sdecoder worker returned unreadable output (%s): %r" % (who, exc, out), "worker", False)
        if code == 3:
            info = json.loads(out)
            raise DecodeRefused(who + info["error"], info["category"])
        reason = "%sdecoder worker failed (%s); stderr: %s" % (who, self.describe(code), err)
        limit = code in (-signal.SIGXCPU, -signal.SIGXFSZ, -signal.SIGKILL, -signal.SIGSEGV, -signal.SIGABRT) or code == 1
        raise DecodeRefused(reason, "worker", terminal=False if limit else True)
