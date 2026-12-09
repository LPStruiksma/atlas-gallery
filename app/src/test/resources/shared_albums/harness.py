"""Test-only private pipe control for the merged synthetic provider."""
import json
import pathlib
import sys
import tempfile
import threading

ROOT = pathlib.Path(__file__).resolve().parents[5]
sys.path.insert(0, str(ROOT / "tools" / "shared_albums_provider"))
from provider import Provider, serve


def main():
    now = [1_800_000_000_000]
    with tempfile.TemporaryDirectory(prefix="atlas-shared-adapter-") as temp:
        database = pathlib.Path(temp) / "fixture.sqlite"
        server = None
        thread = None

        def stop():
            nonlocal server, thread
            if server is not None:
                server.shutdown()
                thread.join()
                server.server_close()
                server = thread = None

        def start():
            nonlocal server, thread
            provider = Provider(database, clock=lambda: now[0])
            server = serve(provider)
            thread = threading.Thread(target=server.serve_forever, daemon=True)
            thread.start()
            return provider

        def send(value):
            # Only the parent test process reads this private pipe.
            print(json.dumps(value), flush=True)

        try:
            provider = start()
            send({"port": server.server_port})
            for line in sys.stdin:
                request = json.loads(line)
                action = request["action"]
                if action == "credential":
                    send({"token": provider.credential(request["identity"])})
                elif action == "revoke":
                    provider.revoke(request["identity"])
                    send({"ok": True})
                elif action == "advance":
                    now[0] += request["milliseconds"]
                    send({"ok": True})
                elif action == "restart":
                    stop()
                    provider = start()
                    send({"port": server.server_port})
                elif action == "stop":
                    send({"ok": True})
                    break
                else:
                    raise ValueError("Unknown harness control action")
        finally:
            stop()


if __name__ == "__main__":
    main()
