"""SHARED-G: resumable uploads and ranged media, over real loopback HTTP."""
import contextlib
import hashlib
import http.client
import io
import json
import os
import socket
import sqlite3
import struct
import tempfile
import threading
import time
import tracemalloc
import unittest
import zlib
from pathlib import Path
from unittest import mock

import provider as provider_module
from media import verify, verify_file
from provider import Provider, serve, SCHEMA, digest
import test_provider as base
from test_provider import Client, png, mp4

MiB = 1 << 20

class Raw:
    """Fixed bytes with the same read interface as the generated Video."""
    def __init__(self, data, mime="image/png"):
        self.data, self.mime, self.length = data, mime, len(data)
    def read(self, offset, n):
        return self.data[offset:offset+n]
    def sha(self):
        return hashlib.sha256(self.data).hexdigest()

class Video:
    """A structurally valid MP4 whose mdat body is generated on demand, never held whole."""
    BLOCK = bytes(range(251))
    mime = "video/mp4"
    def __init__(self, body=1000, seed=0):
        self.head = mp4()[:-23] + struct.pack(">I4s", 8+body, b"mdat")
        self.body, self.seed = body, seed
        self.length = len(self.head) + body
    def read(self, offset, n):
        n = max(0, min(n, self.length-offset))
        out = self.head[offset:offset+n]
        if len(out) < n:
            first = max(0, offset-len(self.head))
            need = n-len(out)
            start = (first+self.seed) % 251
            out += (self.BLOCK*(need//251+2))[start:start+need]
        return out
    def sha(self):
        value, pos = hashlib.sha256(), 0
        while pos < self.length:
            value.update(self.read(pos, MiB))
            pos += MiB
        return value.hexdigest()

def jpeg(scan=3, exif=False, tail=b"", eoi=True, extra=b""):
    def seg(marker, body):
        return b"\xff"+bytes([marker])+struct.pack(">H", len(body)+2)+body
    app1 = b""
    if exif:
        tiff = b"II*\0"+struct.pack("<IH", 8, 1)+struct.pack("<HHIHH", 274, 3, 1, 6, 0)+b"\0\0\0\0"
        app1 = seg(0xe1, b"Exif\0\0"+tiff)
    data = (b"\xff\xd8"+app1+seg(0xc0, b"\x08\x00\x01\x00\x01\x01\x01\x11\x00")
            + seg(0xda, b"\x01\x01\x00\x00\x3f\x00") + b"\x55"*scan + b"\xff\x00\x44\xff\xd0\x33"+extra)
    return data+(b"\xff\xd9" if eoi else b"")+tail

class UploadTest(base.ProviderTest):
    options = {"chunk_size": 4096, "piece": 1000}
    def setUp(self):
        super().setUp()
        self.seq = 0
    # --- helpers ---
    def raw(self, client, method, path, body=None, ctype=None, headers=None):
        conn = http.client.HTTPConnection("127.0.0.1", self.server.server_port, timeout=20)
        try:
            h = {"Authorization": "Bearer "+client.token, **(headers or {})}
            if ctype:
                h["Content-Type"] = ctype
            conn.request(method, "/v1/"+path, body, h)
            response = conn.getresponse()
            return response.status, dict(response.getheaders()), response.read()
        finally:
            conn.close()
    def manifest(self, blobs):
        return [{"ref": "r%d" % i, "mime": b.mime, "length": b.length, "sha256": b.sha()} for i, b in enumerate(blobs)]
    def reserve(self, client, album, blobs, key=None, rev=None, manifest=None):
        return client.request("uploads", {"album": album, "operation": key or self.key(),
            "expectedRevision": rev or self.rev(album), "manifest": manifest or self.manifest(blobs)})
    def chunk(self, client, up, blobs, index, offset, data=None, sha=None):
        blob = blobs[min(index, len(blobs)-1)]
        n = min(up["chunkSize"], blob.length-offset)
        data = blob.read(offset, n) if data is None else data
        query = "item=%d&offset=%d&length=%d&sha256=%s" % (index, offset, len(data), sha or hashlib.sha256(data).hexdigest())
        status, _, body = self.raw(client, "POST", "uploads/%s/chunk?%s" % (up["id"], query), data, "application/octet-stream")
        return status, json.loads(body)
    def offsets(self, up, blobs):
        return [(i, o) for i, b in enumerate(blobs) for o in range(0, b.length, up["chunkSize"])]
    def push(self, client, up, blobs, skip=()):
        for i, o in self.offsets(up, blobs):
            if (i, o) not in skip:
                self.ok(self.chunk(client, up, blobs, i, o))
    def status(self, client, up):
        return client.request("uploads/"+up["id"])
    def finalize(self, client, up):
        return client.request("uploads/%s/finalize" % up["id"], {})
    def cancel(self, client, up):
        return client.request("uploads/%s/cancel" % up["id"], {})
    def begin(self, client, album, blobs, **kw):
        return self.ok(self.reserve(client, album, blobs, **kw))["upload"]
    def media_path(self, album, item):
        return "albums/%s/%s/media/%s" % (album["id"], album["incarnation"], item)
    def read_item(self, client, album, item, headers=None):
        return self.raw(client, "GET", self.media_path(album, item), headers=headers)
    def whole(self, blob):
        return blob.read(0, blob.length)
    def used(self):
        with contextlib.closing(self.provider.connect()) as db:
            return self.provider.used(db)
    def stage(self, up):
        with contextlib.closing(self.provider.connect()) as db:
            return db.execute("SELECT stage FROM uploads WHERE id=?", (up["id"],)).fetchone()[0]
    def staged(self):
        return os.listdir(self.provider.files+"/stage")
    def member(self):
        album = self.create()
        self.join(album, self.b)
        return album
    def upload_all(self, client, album, blobs):
        up = self.begin(client, album, blobs)
        self.push(client, up, blobs)
        result = self.ok(self.finalize(client, up))
        return up, result["outcome"]
    def video(self, body=10000, seed=0):
        return Video(body, seed)
    def reason(self, response, code):
        status, result = response
        self.assertEqual(status, code, result)
        return result["diagnostic"]["reason"]
    # --- resume, restart ---
    def test_resume_after_dropped_connection(self):
        album, blobs = self.member(), [self.video(9000)]
        up = self.begin(self.b, album, blobs)
        self.ok(self.chunk(self.b, up, blobs, 0, 0))
        data = blobs[0].read(4096, 4096)
        query = "item=0&offset=4096&length=4096&sha256="+hashlib.sha256(data).hexdigest()
        with socket.create_connection(("127.0.0.1", self.server.server_port)) as s:
            s.sendall(("POST /v1/uploads/%s/chunk?%s HTTP/1.1\r\nHost: x\r\nAuthorization: Bearer %s\r\n"
                       "Content-Type: application/octet-stream\r\nContent-Length: 4096\r\n\r\n" % (up["id"], query, self.b.token)).encode()+data[:1500])
        time.sleep(.3)
        self.assertEqual(self.ok(self.status(self.b, up))["upload"]["items"][0]["received"], [[0, 4096]])
        self.push(self.b, up, blobs)
        outcome = self.ok(self.finalize(self.b, up))["outcome"]
        status, _, body = self.read_item(self.b, album, outcome["items"][0])
        self.assertEqual((status, body), (200, self.whole(blobs[0])))
    def test_restart_between_chunks_before_commit_and_after_commit(self):
        album, blobs = self.member(), [self.video(9000)]
        up = self.begin(self.b, album, blobs)
        self.ok(self.chunk(self.b, up, blobs, 0, 0))
        self.restart()
        self.assertEqual(self.ok(self.status(self.b, up))["upload"]["items"][0]["received"], [[0, 4096]])
        self.push(self.b, up, blobs, skip={(0, 0)})
        # Crash inside finalize after the upload closed, before anything committed.
        stderr = io.StringIO()
        with mock.patch.object(provider_module, "hash_file", side_effect=RuntimeError("crash")), contextlib.redirect_stderr(stderr):
            with self.assertRaises(Exception):
                self.finalize(self.b, up)
        self.assertEqual(self.snap(self.a, album)["providerTotal"], 0)
        self.restart()
        self.assertEqual(self.ok(self.status(self.b, up))["upload"]["state"], "CLOSED")
        self.reason(self.chunk(self.b, up, blobs, 0, 0), 409)
        outcome = self.ok(self.finalize(self.b, up))["outcome"]
        self.restart()
        self.assertEqual(self.snap(self.a, album)["providerTotal"], 1)
        self.assertEqual(self.read_item(self.a, album, outcome["items"][0])[2], self.whole(blobs[0]))
        self.assertIn("committed", self.reason(self.finalize(self.b, up), 409))
        self.assertEqual(self.snap(self.a, album)["providerTotal"], 1)
        self.assertEqual(self.staged(), [])
    def test_crash_between_commit_and_cleanup_leaves_only_sweepable_staging(self):
        album, blobs = self.member(), [self.video(5000)]
        up = self.begin(self.b, album, blobs)
        self.push(self.b, up, blobs)
        with mock.patch.object(provider_module.shutil, "rmtree", side_effect=OSError("crash")), contextlib.redirect_stderr(io.StringIO()):
            self.finalize(self.b, up)
        self.assertEqual(len(self.staged()), 1)
        self.restart()
        self.assertEqual(self.staged(), [])
        self.assertEqual(self.snap(self.a, album)["providerTotal"], 1)
    # --- chunks ---
    def test_duplicate_chunk(self):
        album, blobs = self.member(), [self.video(9000)]
        up = self.begin(self.b, album, blobs)
        first = self.ok(self.chunk(self.b, up, blobs, 0, 0))["chunk"]
        second = self.ok(self.chunk(self.b, up, blobs, 0, 0))["chunk"]
        self.assertEqual((first["duplicate"], second["duplicate"]), (False, True))
        with contextlib.closing(self.provider.connect()) as db:
            self.assertEqual(db.execute("SELECT count(*) FROM chunks").fetchone()[0], 1)
    def test_conflicting_chunk(self):
        album, blobs = self.member(), [self.video(9000)]
        up = self.begin(self.b, album, blobs)
        self.ok(self.chunk(self.b, up, blobs, 0, 0))
        other = bytes(reversed(blobs[0].read(0, 4096)))
        self.assertIn("different digest", self.reason(self.chunk(self.b, up, blobs, 0, 0, data=other), 409))
        self.assertIn("does not match", self.reason(self.chunk(self.b, up, blobs, 0, 0, sha="0"*64), 400))
        self.assertEqual(self.ok(self.status(self.b, up))["upload"]["items"][0]["received"], [[0, 4096]])
    def test_out_of_range_chunk(self):
        album, blobs = self.member(), [self.video(9000)]
        up = self.begin(self.b, album, blobs)
        size = blobs[0].length
        data = blobs[0].read(0, 4096)
        self.assertIn("outside item range", self.reason(self.chunk(self.b, up, blobs, 0, 4096*4, data=data), 400))
        self.assertIn("chunk grid", self.reason(self.chunk(self.b, up, blobs, 0, 100, data=data), 400))
        self.assertIn("chunk length must be", self.reason(self.chunk(self.b, up, blobs, 0, 0, data=data[:100]), 400))
        self.assertIn("outside manifest", self.reason(self.chunk(self.b, up, blobs, 5, 0, data=data), 400))
        last = (size-1)//4096*4096
        self.assertIn("chunk length must be", self.reason(self.chunk(self.b, up, blobs, 0, last, data=data), 400))
        self.assertEqual(self.ok(self.status(self.b, up))["upload"]["items"][0]["received"], [])
    def test_refused_chunk_at_the_default_size_says_why(self):
        self.options = {}
        self.restart()
        album, blobs = self.member(), [self.video(2*8*MiB)]
        first = blobs[0].read(0, 8*MiB)
        sha = hashlib.sha256(first).hexdigest()
        up = self.begin(self.b, album, blobs)
        self.assertEqual(up["chunkSize"], 8*MiB)
        def send(client, offset=0, ctype="application/octet-stream", headers=None, data=first):
            query = "item=0&offset=%d&length=%d&sha256=%s" % (offset, len(data), sha)
            status, _, body = self.raw(client, "POST", "uploads/%s/chunk?%s" % (up["id"], query), data, ctype, headers)
            return status, json.loads(body)
        with contextlib.redirect_stderr(io.StringIO()):
            for _ in range(5):
                self.assertIn("chunk grid", self.reason(send(self.b, offset=5), 400))
                self.reason(send(self.c), 403)
                self.reason(send(self.b, headers={"Authorization": "Bearer "+"x"*43}), 401)
                self.assertIn("octet-stream required", self.reason(send(self.b, ctype="application/json"), 400))
                self.assertIn("chunk size", self.reason(send(self.b, data=first+b"x"), 413))
            self.assertFalse(self.ok(send(self.b))["chunk"]["duplicate"])
            self.now += 24*60*60*1000
            for _ in range(5):
                self.assertIn("expired", self.reason(send(self.b), 410))
    def test_failed_deletion_of_a_removed_item_is_reported_and_retried(self):
        album, blobs = self.member(), [self.video(5000)]
        _, outcome = self.upload_all(self.b, album, blobs)
        name = os.listdir(self.provider.files+"/items")[0]
        stderr = io.StringIO()
        with mock.patch.object(provider_module.os, "unlink", side_effect=PermissionError(13, "not allowed")), contextlib.redirect_stderr(stderr):
            self.ok(self.send(self.b, "REMOVE_OWN_ITEM", album, self.rev(album), payload={"target": outcome["items"][0]}))
        records = [json.loads(line) for line in stderr.getvalue().splitlines()]
        self.assertEqual([r["path"] for r in records], [self.provider.files+"/items/"+name])
        self.assertIn("PermissionError: [Errno 13] not allowed", records[0]["reason"])
        self.assertIn("Traceback", records[0]["trace"])
        self.assertEqual(os.listdir(self.provider.files+"/items"), [name])
        quiet = io.StringIO()
        with contextlib.redirect_stderr(quiet):
            self.provider.sweep()
        self.assertEqual((os.listdir(self.provider.files+"/items"), quiet.getvalue()), ([], ""))
    def test_failed_sweep_and_staging_cleanup_are_reported(self):
        album, blobs = self.member(), [self.video(5000)]
        up = self.begin(self.b, album, blobs)
        self.push(self.b, up, blobs)
        stage = self.stage(up)
        def refuse(*_, **__):
            raise PermissionError(13, "not allowed")
        stderr = io.StringIO()
        with mock.patch.object(provider_module.os, "unlink", refuse), contextlib.redirect_stderr(stderr):
            outcome = self.ok(self.finalize(self.b, up))["outcome"]
        self.assertIn(stage, stderr.getvalue())
        self.assertIn("PermissionError: [Errno 13] not allowed", stderr.getvalue())
        self.assertEqual(self.staged(), [stage])
        stderr = io.StringIO()
        with mock.patch.object(self.provider, "sweep_orphans", side_effect=sqlite3.OperationalError("disk I/O error")), contextlib.redirect_stderr(stderr):
            self.ok(self.send(self.b, "REMOVE_OWN_ITEM", album, self.rev(album), payload={"target": outcome["items"][0]}))
        self.assertIn("cleanup failed: OperationalError: disk I/O error", stderr.getvalue())
        self.provider.sweep()
        self.assertEqual(self.staged(), [])
    def test_gap_at_finalize(self):
        album, blobs = self.member(), [self.video(9000)]
        up = self.begin(self.b, album, blobs)
        self.push(self.b, up, blobs, skip={(0, 4096)})
        self.assertIn("gap at finalize: item 0 (r0) is missing bytes from offset 4096", self.reason(self.finalize(self.b, up), 409))
        self.ok(self.chunk(self.b, up, blobs, 0, 4096))
        self.ok(self.finalize(self.b, up))
    def test_wrong_whole_content_hash(self):
        album, blobs = self.member(), [self.video(9000)]
        wrong = [{**self.manifest(blobs)[0], "sha256": "ab"*32}]
        up = self.begin(self.b, album, blobs, manifest=wrong)
        self.push(self.b, up, blobs)
        self.assertIn("whole-content SHA-256 mismatch", self.reason(self.finalize(self.b, up), 400))
        self.assertEqual(self.snap(self.a, album)["providerTotal"], 0)
    def test_bad_structure_at_finalize_keeps_nothing_visible(self):
        album, blobs = self.member(), [Raw(self.whole(self.video(900))[:-5], "video/mp4")]
        up = self.begin(self.b, album, blobs)
        self.push(self.b, up, blobs)
        self.assertIn("MP4 box outside payload", self.reason(self.finalize(self.b, up), 400))
        self.assertEqual(self.snap(self.a, album)["providerTotal"], 0)
    def test_item_limit_names_its_reason(self):
        self.options = {"chunk_size": 4096, "max_item": 5000}
        self.restart()
        album = self.member()
        self.assertIn("per-item limit of 5000", self.reason(self.reserve(self.b, album, [self.video(9000)]), 413))
    # --- revision, takeover, receipts ---
    def test_stale_revision_at_finalize(self):
        album, blobs = self.member(), [self.video(9000)]
        up = self.begin(self.b, album, blobs)
        self.push(self.b, up, blobs)
        self.ok(self.send(self.a, "INVITE", album, self.rev(album), {"target": "ref-x", "inviteRole": "VIEWER"}))
        self.assertIn("stale", self.reason(self.finalize(self.b, up), 409))
        self.assertEqual(self.snap(self.a, album)["providerTotal"], 0)
        self.assertEqual(self.ok(self.status(self.b, up))["upload"]["state"], "CLOSED")
    def test_stale_finalize_new_operation_success_zero_chunks_resent(self):
        album, blobs = self.member(), [self.video(9000), Raw(png())]
        up = self.begin(self.b, album, blobs)
        self.push(self.b, up, blobs)
        self.ok(self.send(self.a, "INVITE", album, self.rev(album), {"target": "ref-x", "inviteRole": "VIEWER"}))
        self.reason(self.finalize(self.b, up), 409)
        before = self.used()
        with mock.patch.object(provider_module, "hash_file", side_effect=AssertionError("rechecked")):
            second = self.begin(self.b, album, blobs)
            self.assertNotEqual(second["id"], up["id"])
            self.assertTrue(second["verified"])
            self.assertEqual([i["received"] for i in second["items"]], [[[0, b.length]] for b in blobs])
            self.assertEqual(self.used(), before)
            outcome = self.ok(self.finalize(self.b, second))["outcome"]
        self.assertEqual(self.ok(self.status(self.b, up))["upload"]["state"], "TAKEN_OVER")
        self.assertEqual(self.read_item(self.a, album, outcome["items"][0])[2], self.whole(blobs[0]))
        self.assertEqual(self.snap(self.a, album)["providerTotal"], 2)
        self.assertEqual(self.staged(), [])
        self.assertEqual(self.used(), sum(b.length for b in blobs))
    def test_identical_reservation_again(self):
        album, blobs = self.member(), [self.video(9000)]
        key, rev = self.key(), self.rev(album)
        first = self.begin(self.b, album, blobs, key=key, rev=rev)
        self.ok(self.chunk(self.b, first, blobs, 0, 0))
        again = self.begin(self.b, album, blobs, key=key, rev=rev)
        self.assertEqual(again["id"], first["id"])
        self.assertEqual(again["items"][0]["received"], [[0, 4096]])
        self.assertEqual(self.used(), blobs[0].length)
    def test_another_manifest_under_the_key(self):
        album, blobs = self.member(), [self.video(9000)]
        key, rev = self.key(), self.rev(album)
        self.begin(self.b, album, blobs, key=key, rev=rev)
        self.assertIn("different manifest", self.reason(self.reserve(self.b, album, [self.video(9001)], key=key, rev=rev), 409))
        self.assertIn("different manifest", self.reason(self.reserve(self.b, album, blobs, key=key, rev="other-revision"), 409))
    def test_key_used_for_base64_cancelled_or_expired(self):
        album, blobs = self.member(), [self.video(9000)]
        key = self.key()
        self.ok(self.b.request("command", self.contribution(self.b, album, key=key)))
        reasons = [self.reason(self.reserve(self.b, album, blobs, key=key), 409)]
        up = self.begin(self.b, album, blobs, key="cancelled-key")
        self.ok(self.cancel(self.b, up))
        reasons.append(self.reason(self.reserve(self.b, album, blobs, key="cancelled-key", rev=up["expectedRevision"]), 409))
        again = self.begin(self.b, album, blobs, key="expired-key")
        self.now += 24*3600*1000
        reasons.append(self.reason(self.reserve(self.b, album, blobs, key="expired-key", rev=again["expectedRevision"]), 409))
        self.assertIn("base64", reasons[0])
        self.assertIn("cancelled", reasons[1])
        self.assertIn("expired", reasons[2])
    def test_receipt_binds_manifest_without_bytes(self):
        album, blobs = self.member(), [self.video(9000)]
        up, outcome = self.upload_all(self.b, album, blobs)
        command = {"kind": "CONTRIBUTE", "album": album, "operation": up["operation"], "expectedRevision": up["expectedRevision"],
                   "payload": {"selected": ["r0"]}, "upload": {"manifest": self.manifest(blobs)}}
        revision = self.rev(album)
        self.assertEqual(self.ok(self.b.request("receipt", {"command": command, "revision": revision}))["outcome"], outcome)
        self.assertEqual(self.rev(album), revision)
        self.assertEqual(self.snap(self.a, album)["providerTotal"], 1)
        other = {**command, "upload": {"manifest": self.manifest([self.video(9001)])}}
        self.denied(self.b.request("receipt", {"command": other, "revision": revision}), 409)
        self.assertEqual(self.reason(self.b.request("command", command), 400),
                         "a resumable contribution is reserved and finalized through /v1/uploads")
    # --- authority ---
    def test_every_step_reauthenticates_and_id_alone_grants_nothing(self):
        album, blobs = self.member(), [self.video(9000)]
        up = self.begin(self.b, album, blobs)
        self.join(album, self.c)
        self.assertIn("upload unavailable", self.reason(self.status(self.c, up), 403))
        self.assertIn("upload unavailable", self.reason(self.chunk(self.c, up, blobs, 0, 0), 403))
        self.assertIn("upload unavailable", self.reason(self.finalize(self.c, up), 403))
        self.assertIn("upload unavailable", self.reason(self.cancel(self.c, up), 403))
        self.ok(self.send(self.a, "REMOVE_MEMBER", album, self.rev(album), {"target": "carol"}))
        self.ok(self.chunk(self.b, up, blobs, 0, 0))
        self.ok(self.b.request("signout", {}))
        for call in (lambda: self.reserve(self.b, album, blobs), lambda: self.chunk(self.b, up, blobs, 0, 4096),
                     lambda: self.status(self.b, up), lambda: self.finalize(self.b, up), lambda: self.cancel(self.b, up)):
            self.reason(call(), 401)
    def test_member_removed_mid_upload(self):
        album, blobs = self.member(), [self.video(9000)]
        up = self.begin(self.b, album, blobs)
        self.ok(self.chunk(self.b, up, blobs, 0, 0))
        self.ok(self.send(self.a, "REMOVE_MEMBER", album, self.rev(album), {"target": "bob"}))
        for call in (lambda: self.chunk(self.b, up, blobs, 0, 4096), lambda: self.status(self.b, up),
                     lambda: self.finalize(self.b, up), lambda: self.cancel(self.b, up),
                     lambda: self.reserve(self.b, album, blobs, rev=self.rev(album))):
            self.reason(call(), 403)
        self.assertEqual(self.snap(self.a, album)["providerTotal"], 0)
    def test_downgraded_member_is_stopped(self):
        album, blobs = self.member(), [self.video(9000)]
        up = self.begin(self.b, album, blobs)
        with contextlib.closing(sqlite3.connect(self.path, isolation_level=None)) as db:
            db.execute("UPDATE members SET role='VIEWER' WHERE principal='bob'")
        self.assertIn("role does not permit", self.reason(self.chunk(self.b, up, blobs, 0, 0), 403))
        self.provider.sweep()
        self.assertEqual(self.staged(), [])
    def test_cancel_under_new_generation(self):
        album, blobs = self.member(), [self.video(9000)]
        up = self.begin(self.b, album, blobs)
        self.ok(self.chunk(self.b, up, blobs, 0, 0))
        self.b = Client(self, self.provider.credential("bob"))
        self.denied(Client(self, "stale-token").request("uploads/"+up["id"]), 401)
        for call in (lambda: self.status(self.b, up), lambda: self.chunk(self.b, up, blobs, 0, 4096), lambda: self.finalize(self.b, up)):
            self.assertIn("earlier credential generation", self.reason(call(), 403))
        self.assertEqual(self.ok(self.cancel(self.b, up))["upload"]["state"], "CANCELLED")
        self.assertEqual((self.staged(), self.used()), ([], 0))
    def test_takeover_after_rotation(self):
        album, blobs = self.member(), [self.video(9000)]
        up = self.begin(self.b, album, blobs)
        self.push(self.b, up, blobs)
        self.b = Client(self, self.provider.credential("bob"))
        second = self.begin(self.b, album, blobs)
        self.assertEqual(second["items"][0]["received"], [[0, blobs[0].length]])
        self.ok(self.finalize(self.b, second))
        self.assertEqual(self.snap(self.a, album)["providerTotal"], 1)
    # --- cleanup and quota ---
    def test_expiry_and_cancel(self):
        album, blobs = self.member(), [self.video(9000)]
        up = self.begin(self.b, album, blobs)
        self.ok(self.chunk(self.b, up, blobs, 0, 0))
        self.assertEqual(self.used(), blobs[0].length)
        with mock.patch.object(provider_module.shutil, "rmtree", side_effect=OSError("disk busy")), contextlib.redirect_stderr(io.StringIO()):
            self.assertIn("disk busy", self.reason(self.cancel(self.b, up), 503))
        self.assertEqual(self.used(), blobs[0].length)   # quota returns only after the bytes are gone
        self.provider.sweep()
        self.assertEqual((self.used(), self.staged()), (0, []))
        self.assertEqual(self.ok(self.status(self.b, up))["upload"]["state"], "CANCELLED")
        again = self.begin(self.b, album, blobs)
        self.ok(self.chunk(self.b, again, blobs, 0, 0))
        self.now += 24*3600*1000-1
        self.ok(self.chunk(self.b, again, blobs, 0, 4096))
        self.now += 1
        self.assertEqual(self.reason(self.chunk(self.b, again, blobs, 0, 8192), 410), "upload expired")
        self.assertEqual(self.reason(self.finalize(self.b, again), 410), "upload expired")
        self.assertEqual(len(self.staged()), 1)
        self.provider.sweep()
        self.assertEqual((self.used(), self.staged()), (0, []))
        self.assertEqual(self.ok(self.status(self.b, again))["upload"]["state"], "EXPIRED")
    def test_two_uploads_racing_for_the_last_quota(self):
        a, b = self.video(9000, 1), self.video(9000, 2)
        self.options = {"chunk_size": 4096, "max_stored": a.length+10}
        self.restart()
        album = self.member()
        results = self.race([lambda: self.reserve(self.a, album, [a]), lambda: self.reserve(self.b, album, [b])])
        self.assertEqual(sorted(r[0] for r in results), [200, 413])
        self.assertIn("storage limit of %d" % (a.length+10), [r for r in results if r[0] == 413][0][1]["diagnostic"]["reason"])
    def test_base64_contribute_and_reservation_race_for_the_last_quota(self):
        blob, small = self.video(9000), png()
        self.options = {"chunk_size": 4096, "max_stored": blob.length+len(small)-1}
        self.restart()
        album = self.member()
        other = self.create()
        d = self.contribution(self.a, album)
        results = self.race([lambda: self.a.request("command", d), lambda: self.reserve(self.a, other, [blob])])
        self.assertEqual(sorted(r[0] for r in results), [200, 413])
    def test_staging_freed_after_removal_close_and_revoke(self):
        for how in ("remove", "close", "revoke"):
            with self.subTest(how):
                album, blobs = self.member(), [self.video(9000)]
                up = self.begin(self.b, album, blobs)
                self.ok(self.chunk(self.b, up, blobs, 0, 0))
                self.assertEqual(len(self.staged()), 1)
                if how == "remove":
                    self.ok(self.send(self.a, "REMOVE_MEMBER", album, self.rev(album), {"target": "bob"}))
                elif how == "close":
                    self.ok(self.send(self.a, "CLOSE", album, self.rev(album)))
                else:
                    self.provider.revoke("bob")
                self.assertEqual(self.used(), blobs[0].length)
                self.provider.sweep()
                self.assertEqual((self.used(), self.staged()), (0, []))
                with contextlib.closing(self.provider.connect()) as db:
                    self.assertEqual(db.execute("SELECT state FROM uploads WHERE id=?", (up["id"],)).fetchone()[0], "ENDED")
                self.b = Client(self, self.provider.credential("bob"))
    # --- streamed, ranged reads ---
    def test_ranges(self):
        album = self.member()
        blobs = [self.video(20000), Raw(png())]
        _, outcome = self.upload_all(self.b, album, blobs)
        item, data = outcome["items"][0], self.whole(blobs[0])
        n = len(data)
        for header, first, last in (("bytes=0-99", 0, 99), ("bytes=5000-5999", 5000, 5999), ("bytes=-100", n-100, n-1),
                                    ("bytes=%d-" % (n-50), n-50, n-1), ("bytes=%d-99999999" % (n-5), n-5, n-1),
                                    ("bytes=%d-%d" % (n-1, n-1), n-1, n-1)):
            status, heads, body = self.read_item(self.a, album, item, {"Range": header})
            self.assertEqual((status, body), (206, data[first:last+1]), header)
            self.assertEqual(heads["Content-Range"], "bytes %d-%d/%d" % (first, last, n))
            self.assertEqual(heads["Accept-Ranges"], "bytes")
        for header in ("bytes=%d-" % n, "bytes=%d-%d" % (n+10, n+20), "bytes=-0"):
            status, heads, body = self.read_item(self.a, album, item, {"Range": header})
            self.assertEqual((status, heads["Content-Range"]), (416, "bytes */%d" % n), header)
        status, heads, body = self.read_item(self.a, album, item)
        self.assertEqual((status, body, heads["Content-Length"]), (200, data, str(n)))
        # Several ranges or a malformed header are ignored: the whole item.
        for header in ("bytes=0-1,5-6", "items=0-1", "bytes=9-3"):
            self.assertEqual(self.read_item(self.a, album, item, {"Range": header})[0], 200)
        # Legacy base64 items answer ranges too.
        self.ok(self.b.request("command", self.contribution(self.b, album)))
        legacy = [i["id"] for i in self.snap(self.a, album)["items"] if i["id"] not in outcome["items"]][0]
        status, heads, body = self.read_item(self.a, album, legacy, {"Range": "bytes=1-4"})
        self.assertEqual((status, body, heads["Content-Range"]), (206, png()[1:5], "bytes 1-4/%d" % len(png())))
    def test_range_after_revocation(self):
        album = self.member()
        _, outcome = self.upload_all(self.a, album, [self.video(9000)])
        item = outcome["items"][0]
        self.assertEqual(self.read_item(self.b, album, item, {"Range": "bytes=0-9"})[0], 206)
        self.ok(self.send(self.a, "REMOVE_MEMBER", album, self.rev(album), {"target": "bob"}))
        self.assertEqual(self.read_item(self.b, album, item, {"Range": "bytes=0-9"})[0], 403)
        self.provider.revoke("alice")
        self.assertEqual(self.read_item(self.a, album, item, {"Range": "bytes=0-9"})[0], 401)
    def test_item_removed_halfway_through_a_stream(self):
        album, blobs = self.member(), [self.video(12*MiB)]
        self.options = {"chunk_size": MiB}
        self.restart()
        _, outcome = self.upload_all(self.a, album, blobs)
        item = outcome["items"][0]
        conn = http.client.HTTPConnection("127.0.0.1", self.server.server_port, timeout=20)
        conn.connect()
        conn.sock.setsockopt(socket.SOL_SOCKET, socket.SO_RCVBUF, 65536)
        conn.request("GET", "/v1/"+self.media_path(album, item), headers={"Authorization": "Bearer "+self.a.token})
        response = conn.getresponse()
        got = response.read(MiB)
        self.assertEqual(got, blobs[0].read(0, MiB))
        stderr = io.StringIO()
        with contextlib.redirect_stderr(stderr):
            self.ok(self.send(self.a, "REMOVE_OWN_ITEM", album, self.rev(album), {"target": item}))
            with self.assertRaises(http.client.IncompleteRead) as caught:
                response.read()
            time.sleep(.2)
        got += caught.exception.partial
        conn.close()
        self.assertLess(len(got), blobs[0].length)
        self.assertEqual(got, blobs[0].read(0, len(got)))
        self.assertIn("media unavailable", stderr.getvalue())
    def test_second_member_snapshot_answers_during_slow_read_and_large_finalize(self):
        self.options = {"chunk_size": MiB}
        self.restart()
        album = self.member()
        _, outcome = self.upload_all(self.a, album, [self.video(8*MiB)])
        big = [self.video(10*MiB, 3)]
        up = self.begin(self.a, album, big)
        self.push(self.a, up, big)
        conn = http.client.HTTPConnection("127.0.0.1", self.server.server_port, timeout=20)
        conn.connect()
        conn.sock.setsockopt(socket.SOL_SOCKET, socket.SO_RCVBUF, 65536)
        conn.request("GET", "/v1/"+self.media_path(album, outcome["items"][0]), headers={"Authorization": "Bearer "+self.a.token})
        response = conn.getresponse()
        response.read(1000)   # the server is now blocked mid-stream on a slow reader
        done = {}
        worker = threading.Thread(target=lambda: done.update(result=self.finalize(self.a, up)))
        worker.start()
        slowest = 0
        while worker.is_alive():
            began = time.monotonic()
            self.snap(self.b, album)
            slowest = max(slowest, time.monotonic()-began)
        worker.join()
        self.assertEqual(done["result"][0], 200)
        self.assertLess(slowest, 2)
        self.assertEqual(len(response.read()), 8*MiB+len(self.video(0).head)-1000)
        conn.close()
    def test_memory_peak_of_a_large_upload(self):
        self.options = {"chunk_size": MiB}
        self.restart()
        album, blobs = self.member(), [self.video(17*MiB)]
        tracemalloc.start()
        try:
            up = self.begin(self.b, album, blobs)
            self.push(self.b, up, blobs)
            outcome = self.ok(self.finalize(self.b, up))["outcome"]
            status, heads, body = self.read_item(self.b, album, outcome["items"][0], {"Range": "bytes=%d-%d" % (blobs[0].length-100, blobs[0].length-1)})
            peak = tracemalloc.get_traced_memory()[1]
        finally:
            tracemalloc.stop()
        self.assertGreater(blobs[0].length, 16*MiB)
        self.assertEqual((status, body), (206, blobs[0].read(blobs[0].length-100, 100)))
        self.assertLess(peak, blobs[0].length//2, peak)
    # --- schema and validators ---
    def test_v1_database_upgrade(self):
        path = Path(self.tmp.name)/"v1.sqlite"
        with contextlib.closing(sqlite3.connect(path, isolation_level=None)) as db:
            db.executescript(SCHEMA)
            db.execute("INSERT INTO principals VALUES ('zoe',1,?)", (digest("legacy-token"),))
            db.execute("INSERT INTO albums VALUES ('"+"a"*32+"','"+"b"*32+"','Old','rev1')")
            db.execute("INSERT INTO members VALUES ('"+"a"*32+"','zoe','OWNER')")
            db.execute("INSERT INTO items VALUES ('"+"c"*32+"','"+"a"*32+"','zoe','image/png',?,5,NULL)", (png(),))
        self.stop()
        self.provider = Provider(path, clock=lambda: self.now)
        self.start()
        with contextlib.closing(sqlite3.connect(path)) as db:
            self.assertEqual(db.execute("PRAGMA user_version").fetchone()[0], 2)
        old = Client(self, "legacy-token")
        status, heads, body = self.raw(old, "GET", "albums/%s/%s/media/%s" % ("a"*32, "b"*32, "c"*32), headers={"Range": "bytes=0-7"})
        self.assertEqual((status, body), (206, png()[:8]))
        self.assertEqual(self.ok(old.request("albums/%s/%s" % ("a"*32, "b"*32)))["snapshot"]["providerTotal"], 1)
        with contextlib.closing(sqlite3.connect(path, isolation_level=None)) as db:
            db.execute("PRAGMA user_version=3")
        with self.assertRaises(RuntimeError):
            Provider(path)
    def test_same_media_through_both_validators(self):
        cases = [(png(), "image/png"), (png()[:-1], "image/png"), (png()+b"x", "image/png"), (png(100000, 1), "image/png"),
                 (bytearray(png()), "image/png"), (mp4(), "video/mp4"), (mp4()[:-1], "video/mp4"), (mp4()+b"\0\0", "video/mp4"),
                 (self.whole(self.video(5000)), "video/mp4"), (self.whole(self.video(5000))[:300], "video/mp4"),
                 (b"", "image/png"), (b"x", "text/plain"), (png(), "video/mp4")]
        flipped = bytearray(png())
        flipped[20] ^= 1
        cases.append((bytes(flipped), "image/png"))
        crossing = 0
        for scan in range(0, 40):
            good = jpeg(scan)
            cases += [(good, "image/jpeg"), (jpeg(scan, exif=True), "image/jpeg"), (jpeg(scan, tail=b"x"), "image/jpeg"),
                      (jpeg(scan, eoi=False), "image/jpeg"), (jpeg(scan, extra=b"\xff\x01"), "image/jpeg")]
        for data, mime in cases:
            data = bytes(data)
            path = Path(self.tmp.name)/"media.bin"
            path.write_bytes(data)
            expected = self.outcome(lambda: verify(data, mime))
            for piece in (1, 3, 16, 100, 4096):
                self.assertEqual(self.outcome(lambda: verify_file(path, mime, piece=piece)), expected, (mime, len(data), piece))
        # A marker whose 0xff ends one piece and whose code byte starts the next.
        for piece in (16, 17, 32):
            for scan in range(0, 2*piece):
                data = jpeg(scan, exif=True)
                path = Path(self.tmp.name)/"media.bin"
                path.write_bytes(data)
                at = [i for i in range(len(data)-1) if data[i] == 0xff and data[i+1] in (0xd9, 0xd0, 0x00)]
                crossing += any((i+1) % piece == 0 for i in at)
                self.assertEqual(self.outcome(lambda: verify_file(path, "image/jpeg", piece=piece)), self.outcome(lambda: verify(data, "image/jpeg")))
        self.assertGreater(crossing, 10)
        self.assertEqual(verify(jpeg(3, exif=True), "image/jpeg"), {"width": 1, "height": 1, "orientation": 90, "poster": False})
    @staticmethod
    def outcome(call):
        try:
            return ("ok", call())
        except ValueError as exc:
            return ("error", str(exc))

for _name in dir(base.ProviderTest):
    if _name.startswith("test_"):
        setattr(UploadTest, _name, None)   # the inherited SHARED-C cases run once, from test_provider
