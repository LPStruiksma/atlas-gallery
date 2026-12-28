"""Test-only private pipe control for the merged synthetic provider."""
import json
import pathlib
import sys
import tempfile
import threading

ROOT = pathlib.Path(__file__).resolve().parents[5]
sys.path.insert(0, str(ROOT / "tools" / "shared_albums_provider"))
import provider as service
from provider import Provider, serve


class ObservedProvider(Provider):
    def chunk(self, *args):
        result = super().chunk(*args)
        self.accepted.append(result["chunk"]["offset"])
        return result

    def bump(self, db, album):
        revision = super().bump(db, album)
        self.advances.append(revision)
        return revision


def main():
    now = [1_800_000_000_000]
    with tempfile.TemporaryDirectory(prefix="atlas-shared-adapter-") as temp:
        database = pathlib.Path(temp) / "fixture.sqlite"
        server = None
        thread = None

        accepted = []
        advances = []

        def stop():
            nonlocal server, thread
            if server is not None:
                server.shutdown()
                thread.join()
                server.server_close()
                server = thread = None

        def start():
            nonlocal server, thread
            # Deliberately not a multiple of the Android verification piece.
            provider = ObservedProvider(database, clock=lambda: now[0], chunk_size=1024 * 1024 + 17)
            provider.accepted = accepted
            provider.advances = advances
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
                elif action == "limit":
                    provider.max_item = request["bytes"]
                    send({"ok": True})
                elif action == "stats":
                    with provider.transaction() as db:
                        states = [row[0] for row in db.execute("SELECT state FROM uploads ORDER BY rowid")]
                    send({"offsets": accepted, "advances": len(advances), "states": states})
                elif action == "interrupt":
                    original = service.hash_file

                    def interrupt(*args):
                        service.hash_file = original
                        raise RuntimeError("synthetic interruption after close before commit")

                    service.hash_file = interrupt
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
