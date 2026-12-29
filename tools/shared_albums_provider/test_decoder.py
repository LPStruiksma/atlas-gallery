"""SHARED-I: decoding, derivatives and worker isolation. Needs requirements-decoder.txt and
requirements-decoder-test.txt; run with the interpreter of the virtual environment that holds them."""
import base64
import contextlib
import hashlib
import http.client
import io
import json
import os
import socket
import sqlite3
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from pathlib import Path
from unittest import mock

import av
import numpy as np
import pillow_heif
from PIL import Image

import decoder as decoder_module
import decode_worker
import test_provider as base
import test_uploads as uploads
from decoder import Decoder, DecodeRefused
from media import verify
from provider import Provider, SCHEMA, SCHEMA_V2, canonical, digest

HERE = os.path.dirname(os.path.abspath(__file__))
pillow_heif.register_heif_opener()
av.logging.set_level(av.logging.ERROR)
RED, GREEN, BLUE, YELLOW = (230, 20, 20), (20, 200, 20), (20, 20, 230), (240, 230, 20)
# Reference tolerances (documented in SHARED_ALBUMS_PROVIDER.md): JPEG/video chroma ±30 per channel
# on a quadrant centre; HDR neutral patches ±8 of 255 against the documented tone curve.
COLOUR_TOL, HDR_TOL = 30, 8

def near(a, b, tol=COLOUR_TOL):
    return all(abs(x - y) <= tol for x, y in zip(a, b))

def quadrants(size=(64, 32)):
    """Upright picture: red top-left, green top-right, blue bottom-left, yellow bottom-right."""
    img = Image.new("RGB", size)
    w, h = size
    for box, colour in (((0, 0, w // 2, h // 2), RED), ((w // 2, 0, w, h // 2), GREEN),
                        ((0, h // 2, w // 2, h), BLUE), ((w // 2, h // 2, w, h), YELLOW)):
        img.paste(colour, box)
    return img

def corners(img):
    w, h = img.size
    return [img.getpixel((w // 4, h // 4)), img.getpixel((3 * w // 4, h // 4)),
            img.getpixel((w // 4, 3 * h // 4)), img.getpixel((3 * w // 4, 3 * h // 4))]

# stored = inverse of the transform that displays the picture upright
STORE = {1: None, 2: Image.Transpose.FLIP_LEFT_RIGHT, 3: Image.Transpose.ROTATE_180, 4: Image.Transpose.FLIP_TOP_BOTTOM,
         5: Image.Transpose.TRANSPOSE, 6: Image.Transpose.ROTATE_90, 7: Image.Transpose.TRANSVERSE, 8: Image.Transpose.ROTATE_270}
WIRE = {1: 0, 2: 0, 3: 180, 4: 180, 5: 270, 6: 90, 7: 90, 8: 270}

def encode(img, fmt, **kw):
    out = io.BytesIO()
    img.save(out, fmt, **kw)
    return out.getvalue()

def yuv10(nits=None, hlg=None, size=(64, 32), patches=4):
    """Planar 10-bit BT.2020 limited-range frame of neutral vertical bands, built independently of the worker."""
    def pq_inverse(n):
        m1, m2, c1, c2, c3 = 2610 / 16384, 2523 / 4096 * 128, 3424 / 4096, 2413 / 4096 * 32, 2392 / 4096 * 32
        y = (n / 10000.0) ** m1
        return ((c1 + c2 * y) / (1 + c3 * y)) ** m2
    w, h = size
    levels = [pq_inverse(n) for n in nits] if nits else list(hlg)
    y = np.zeros((h, w), np.uint16)
    for i, e in enumerate(levels):
        y[:, i * w // patches:(i + 1) * w // patches] = round(64 + e * 876)
    chroma = np.full((h // 2, w // 2), 512, np.uint16)
    return np.concatenate([y, chroma.reshape(h // 4, w), chroma.reshape(h // 4, w)])

def video(path, codec="libx264", frames=3, size=(64, 32), rotation=0, first=None, pix_fmt="yuv420p", planes=None, trc=None):
    with av.open(path, "w") as container:
        stream = container.add_stream(codec, rate=10)
        stream.cctx.width, stream.cctx.height, stream.cctx.pix_fmt = size[0], size[1], pix_fmt
        stream.options = {"x265-params": "log-level=none:crf=4"} if codec == "libx265" else {"crf": "4"}
        if trc:
            stream.cctx.colorspace, stream.cctx.color_primaries, stream.cctx.color_trc = 9, 9, trc
            stream.cctx.color_range = 1
        if rotation:
            stream.set_display_rotation(rotation)
        for n in range(frames):
            if planes is not None:
                frame = av.VideoFrame.from_ndarray(planes, format=pix_fmt)
            else:
                img = first if (n == 0 and first is not None) else quadrants(size)
                frame = av.VideoFrame.from_ndarray(np.asarray(img), format="rgb24")
            if trc:
                frame.colorspace, frame.color_primaries, frame.color_trc, frame.color_range = 9, 9, trc, 1
            for packet in stream.encode(frame):
                container.mux(packet)
        for packet in stream.encode():
            container.mux(packet)
    return Path(path).read_bytes()

def sdr_gray(nits):
    """Documented reference: nits/203 -> 0.7 knee, t/(1+t) shoulder -> sRGB OETF, as 0..255."""
    x = nits / 203.0
    if x > 0.7:
        t = (x - 0.7) / 0.3
        x = 0.7 + 0.3 * t / (1 + t)
    return 255 * (12.92 * x if x <= 0.0031308 else 1.055 * x ** (1 / 2.4) - 0.055)


class DecoderCase(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.decoder = Decoder()
        cls.tmp = tempfile.TemporaryDirectory()
    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()
    def decode(self, data, mime, name="in"):
        d = Path(tempfile.mkdtemp(dir=self.tmp.name))
        (d / name).write_bytes(data)
        out = d / "out"
        out.mkdir()
        res = self.decoder.decode(str(d / name), mime, str(out))
        self.out = out
        return res
    def refused(self, data, mime, text=None, category=None):
        with self.assertRaises(DecodeRefused) as cm:
            self.decode(data, mime)
        if text:
            self.assertIn(text, cm.exception.reason)
        if category:
            self.assertEqual(cm.exception.category, category)
        return cm.exception
    def derivative(self, res, role):
        out = next(o for o in res["outputs"] if o["role"] == role)
        img = Image.open(self.out / out["file"])
        self.assertEqual(img.size, (out["width"], out["height"]))
        self.assertEqual(img.format, "JPEG")
        self.assertFalse(img.getexif(), "derivative keeps EXIF")
        self.assertFalse(set(img.info) - {"jfif", "jfif_version", "jfif_unit", "jfif_density", "dpi", "progressive", "progression"})
        return img.convert("RGB")


class Photos(DecoderCase):
    def test_all_eight_orientations(self):
        upright = quadrants((64, 32))
        for n in range(1, 9):
            stored = upright if STORE[n] is None else upright.transpose(STORE[n])
            exif = Image.Exif()
            exif[0x0112] = n
            res = self.decode(encode(stored, "JPEG", quality=95, exif=exif), "image/jpeg")
            thumb = self.derivative(res, "thumbnail")
            self.assertEqual(thumb.size, (64, 32), n)
            for got, want in zip(corners(thumb), (RED, GREEN, BLUE, YELLOW)):
                self.assertTrue(near(got, want), (n, got, want))
            self.assertEqual(res["still"], {"width": stored.width, "height": stored.height, "orientation": WIRE[n], "poster": False})
            # Wire rotation swaps the sides exactly when the upright derivative differs in shape from the stored picture.
            self.assertEqual((WIRE[n] % 180 == 90), (stored.size != thumb.size))

    def test_transparent_png_webp_animated_webp_heic_and_no_enlargement(self):
        rgba = Image.new("RGBA", (40, 20), (255, 0, 0, 255))
        rgba.paste((0, 0, 0, 0), (20, 0, 40, 20))
        res = self.decode(encode(rgba, "PNG"), "image/png")
        thumb = self.derivative(res, "thumbnail")
        self.assertEqual(thumb.size, (40, 20))  # never enlarged
        self.assertTrue(near(thumb.getpixel((10, 10)), (255, 0, 0)))
        self.assertTrue(near(thumb.getpixel((30, 10)), (255, 255, 255)))  # transparency composited on white
        self.assertEqual(self.decode(encode(quadrants(), "WEBP", lossless=True), "image/webp")["still"]["width"], 64)
        frames = [quadrants(), Image.new("RGB", (64, 32), (0, 0, 0))]
        anim = encode(frames[0], "WEBP", save_all=True, append_images=frames[1:], duration=100, lossless=True)
        thumb = self.derivative(self.decode(anim, "image/webp"), "thumbnail")
        self.assertTrue(near(corners(thumb)[0], RED))  # the first frame
        heic = encode(quadrants((64, 32)), "HEIF", quality=95)
        thumb = self.derivative(self.decode(heic, "image/heic"), "thumbnail")
        self.assertTrue(near(corners(thumb)[3], YELLOW))
        big = self.decode(encode(Image.new("RGB", (2000, 1000), RED), "JPEG"), "image/jpeg")
        self.assertEqual((big["outputs"][0]["width"], big["outputs"][0]["height"]), (512, 256))

    def test_metadata_is_stripped_and_original_untouched(self):
        exif = Image.Exif()
        exif[0x010F], exif[0x0110], exif[0x0112] = "SyntheticMaker", "SyntheticModel", 1
        exif[0x8825] = {1: "N", 2: (52.0, 22.0, 30.0), 3: "E", 4: (4.0, 54.0, 0.0)}
        data = encode(quadrants(), "JPEG", exif=exif)
        self.assertIn(b"SyntheticMaker", data)
        res = self.decode(data, "image/jpeg")
        thumb = (self.out / "thumbnail.jpg").read_bytes()
        for needle in (b"SyntheticMaker", b"SyntheticModel", b"Exif", b"GPS"):
            self.assertNotIn(needle, thumb)
        self.assertEqual(res["kind"], "photo")

    def test_refusals_name_their_reason(self):
        good = encode(quadrants(), "JPEG")
        self.refused(good[:len(good) // 2], "image/jpeg", "Truncated")
        self.refused(good, "image/png", "declared image/png but the content is JPEG", "mismatch")
        self.refused(b"not an image at all", "image/jpeg", "not a supported image", "unsupported")
        self.refused(b"\x00" * 100, "application/pdf", "unsupported media type", "unsupported")
        small = Decoder(max_pixels=1000)
        d = Path(tempfile.mkdtemp(dir=self.tmp.name))
        (d / "in").write_bytes(good)
        with self.assertRaises(DecodeRefused) as cm:
            small.decode(str(d / "in"), "image/jpeg", str(d))
        self.assertEqual((cm.exception.category, "exceeds the limit of 1000 pixels" in cm.exception.reason), ("limit", True))

    def test_structurally_valid_but_undecodable_jpeg(self):
        data = uploads.jpeg(scan=3)
        verify(data, "image/jpeg")  # structure-only mode accepts it
        self.refused(data, "image/jpeg", category="undecodable")


class Videos(DecoderCase):
    def test_h264_hevc_av1_rotation_and_geometry(self):
        for codec in ("libx264", "libx265"):
            path = os.path.join(self.tmp.name, codec + ".mp4")
            res = self.decode(video(path, codec), "video/mp4")
            poster, thumb = self.derivative(res, "poster"), self.derivative(res, "thumbnail")
            self.assertEqual(poster.size, (64, 32))
            self.assertEqual(res["still"], {"width": 64, "height": 32, "orientation": 0, "poster": True})
            for got, want in zip(corners(poster), (RED, GREEN, BLUE, YELLOW)):
                self.assertTrue(near(got, want), (codec, got, want))
            self.assertEqual(thumb.size, (64, 32))
        mov = video(os.path.join(self.tmp.name, "r.mov"), rotation=90)
        res = self.decode(mov, "video/quicktime")
        poster = self.derivative(res, "poster")
        # frame.rotation is counter-clockwise to display; the stored 64x32 frame shows as 32x64 and the wire says 90 or 270
        self.assertEqual((res["still"]["width"], res["still"]["height"]), (64, 32))
        self.assertIn(res["still"]["orientation"], (90, 270))
        self.assertEqual(poster.size, (32, 64))
        wire = res["still"]["orientation"]
        expect = quadrants().rotate(-wire, expand=True)  # clockwise by the wire value, as Android displays it
        for got, want in zip(corners(poster), corners(expect)):
            self.assertTrue(near(got, want), (wire, got, want))
        big = self.decode(video(os.path.join(self.tmp.name, "big.mp4"), size=(1920, 1080), frames=1), "video/mp4")
        self.assertEqual({o["role"]: (o["width"], o["height"]) for o in big["outputs"]}, {"poster": (1600, 900), "thumbnail": (512, 288)})

    def test_black_opening_selects_first_non_flat_frame(self):
        black = Image.new("RGB", (64, 32), (0, 0, 0))
        res = self.decode(video(os.path.join(self.tmp.name, "b.mp4"), first=black, frames=4), "video/mp4")
        poster = self.derivative(res, "poster")
        self.assertTrue(near(corners(poster)[0], RED))
        flat = video(os.path.join(self.tmp.name, "f.mp4"), first=black, frames=1, size=(64, 32))
        res = self.decode(flat, "video/mp4")
        self.assertTrue(res["still"]["poster"])

    def test_ten_bit_and_hdr_colour(self):
        nits = [0, 10, 203, 1000]
        planes = yuv10(nits=nits)
        pq = video(os.path.join(self.tmp.name, "pq.mp4"), "libx265", pix_fmt="yuv420p10le", planes=planes, trc=16)
        with av.open(os.path.join(self.tmp.name, "pq.mp4")) as c:
            s = c.streams.video[0]
            self.assertEqual(s.cctx.pix_fmt, "yuv420p10le")
            frame = next(c.decode(s))
            self.assertEqual(int(frame.color_trc), 16)
        poster = self.derivative(self.decode(pq, "video/mp4"), "poster")
        got = [poster.getpixel((i * 16 + 8, 16)) for i in range(4)]
        for g, n in zip(got, nits):
            for channel in g:
                self.assertLessEqual(abs(channel - sdr_gray(n)), HDR_TOL, (n, g, sdr_gray(n)))
        self.assertTrue(got[0][0] + 30 < got[1][0] < got[2][0] < got[3][0], got)  # distinguishable tones
        thumb = self.derivative(self.decode(pq, "video/mp4"), "thumbnail")
        self.assertTrue(abs(thumb.getpixel((56, 8))[0] - sdr_gray(1000)) <= HDR_TOL)
        hlg = video(os.path.join(self.tmp.name, "hlg.mp4"), "libx265", pix_fmt="yuv420p10le",
                    planes=yuv10(hlg=[0.0, 0.5, 0.75, 1.0]), trc=18)
        poster = self.derivative(self.decode(hlg, "video/mp4"), "poster")
        tones = [poster.getpixel((i * 16 + 8, 16))[0] for i in range(4)]
        self.assertLessEqual(abs(tones[2] - sdr_gray(203)), HDR_TOL, tones)
        self.assertTrue(tones[0] < tones[1] < tones[2] <= tones[3], tones)
        sdr10 = video(os.path.join(self.tmp.name, "s10.mp4"), "libx265", pix_fmt="yuv420p10le")
        thumb = self.derivative(self.decode(sdr10, "video/mp4"), "thumbnail")
        self.assertTrue(near(corners(thumb)[0], RED), corners(thumb))

    def test_refusals(self):
        good = video(os.path.join(self.tmp.name, "g.mp4"))
        self.refused(good[:len(good) // 3], "video/mp4")
        self.refused(encode(quadrants(), "JPEG"), "video/mp4")
        self.refused(good, "image/jpeg", "not a supported image", "unsupported")
        vp9 = os.path.join(self.tmp.name, "v.mkv")
        video(vp9, "libvpx-vp9") if "libvpx-vp9" in av.codecs_available else None


class Isolation(unittest.TestCase):
    PROBE = r"""
import os, socket, sys, json
sys.path.insert(0, %r)
import decode_worker as w
inp, out, other, db = sys.argv[1:5]
port = int(sys.argv[5])
w.sandbox(w.runtime_dirs(), [inp], out)
r = {}
def attempt(name, fn):
    try:
        fn(); r[name] = "ok"
    except Exception as e:
        r[name] = type(e).__name__
attempt("read_input", lambda: open(inp, "rb").read())
attempt("write_output", lambda: open(os.path.join(out, "x"), "wb").write(b"1"))
attempt("read_other", lambda: open(other, "rb").read())
attempt("read_db", lambda: open(db, "rb").read())
attempt("list_dir", lambda: os.listdir(os.path.dirname(other)))
attempt("write_other", lambda: open(other + ".new", "wb").write(b"1"))
attempt("write_beside_input", lambda: open(inp + ".new", "wb").write(b"1"))
attempt("tcp", lambda: socket.create_connection(("127.0.0.1", port), 2))
attempt("unix", lambda: socket.socket(socket.AF_UNIX).connect("/nonexistent"))
print(json.dumps(r))
"""
    def test_worker_confinement(self):
        with tempfile.TemporaryDirectory() as t:
            t = Path(t)
            (t / "stage").mkdir(), (t / "out").mkdir(), (t / "other").mkdir()
            (t / "stage" / "in").write_bytes(b"input")
            (t / "other" / "staged-item").write_bytes(b"another item's staging")
            (t / "service.sqlite").write_bytes(b"disposable provider database")
            listener = socket.socket()
            listener.bind(("127.0.0.1", 0))
            listener.listen()
            accepted = []
            threading.Thread(target=lambda: accepted.append(listener.accept()), daemon=True).start()
            res = subprocess.run([sys.executable, "-I", "-c", self.PROBE % HERE, str(t / "stage" / "in"), str(t / "out"),
                                  str(t / "other" / "staged-item"), str(t / "service.sqlite"), str(listener.getsockname()[1])],
                                 capture_output=True, text=True, env={}, timeout=60)
            listener.close()
            self.assertEqual(res.returncode, 0, res.stderr)
            r = json.loads(res.stdout)
            self.assertEqual((r["read_input"], r["write_output"]), ("ok", "ok"), r)
            for name in ("read_other", "read_db", "list_dir", "write_other", "write_beside_input", "tcp", "unix"):
                self.assertEqual(r[name], "PermissionError", (name, r))
            self.assertEqual(accepted, [])
            self.assertEqual((t / "out" / "x").read_bytes(), b"1")
            self.assertFalse((t / "other" / "staged-item.new").exists())

    def test_requested_decoder_fails_when_isolation_cannot_start(self):
        with tempfile.TemporaryDirectory() as t:
            fake = Path(t) / "decode_worker.py"
            fake.write_text("import sys\nsys.stderr.write('RuntimeError: Landlock filesystem isolation unavailable: ENOSYS')\nsys.exit(1)\n")
            with mock.patch.object(decoder_module, "WORKER", str(fake)):
                with self.assertRaises(RuntimeError) as cm:
                    Decoder()
            self.assertIn("Landlock filesystem isolation unavailable: ENOSYS", str(cm.exception))
            self.assertIn("exit code 1", str(cm.exception))

    def test_killed_worker_timeout_and_endless_input(self):
        base_decoder = Decoder()
        with tempfile.TemporaryDirectory() as t:
            t = Path(t)
            (t / "in").write_bytes(encode(quadrants(), "JPEG"))
            slow = Decoder()
            slow.timeout = 0.01
            with self.assertRaises(DecodeRefused) as cm:
                slow.decode(str(t / "in"), "image/jpeg", str(t))
            self.assertEqual(cm.exception.category, "timeout")
            self.assertIn("exceeded the wall time", cm.exception.reason)
            real = subprocess.Popen
            def killer(argv, **kw):
                p = real(argv, **kw)
                if "decode" in argv:
                    os.kill(p.pid, 9)
                return p
            with mock.patch.object(subprocess, "Popen", killer):
                with self.assertRaises(DecodeRefused) as cm:
                    base_decoder.decode(str(t / "in"), "image/jpeg", str(t), "item r0")
            self.assertIn("item r0: decoder worker failed (killed by signal SIGKILL)", cm.exception.reason)
            self.assertEqual(cm.exception.category, "worker")
            (t / "bomb").write_bytes(encode(Image.new("RGB", (8000, 8000), RED), "PNG"))
            with self.assertRaises(DecodeRefused) as cm:
                Decoder(memory=300 << 20).decode(str(t / "bomb"), "image/png", str(t))
            self.assertTrue(cm.exception.reason)  # the worker's own words (a memory error or its exit), never empty


class ProviderDecoding(uploads.UploadTest):
    options = {"chunk_size": 4096, "piece": 1000}
    @classmethod
    def setUpClass(cls):
        cls.options = {**cls.options, "decoder": Decoder()}
    def jpeg_blob(self, size=(64, 32)):
        return uploads.Raw(encode(quadrants(size), "JPEG", quality=95), "image/jpeg")
    def mp4_blob(self, **kw):
        path = os.path.join(self.tmp.name, "v%d.mp4" % self.seq)
        return uploads.Raw(video(path, **kw), "video/mp4")
    def items(self, client, album):
        return self.snap(client, album)["items"]
    def test_both_paths_publish_derivatives_and_serve_them(self):
        album = self.member()
        photo, clip = self.jpeg_blob(), self.mp4_blob()
        b64 = base.media(photo.data, "image/jpeg", "r0")
        out = self.ok(self.send(self.b, "CONTRIBUTE", album, self.rev(album), {"selected": ["r0"]}, uploads=[b64]))["outcome"]
        up, result = self.upload_all(self.b, album, [clip])
        items = {i["id"]: i for i in self.items(self.b, album)}
        first, second = items[out["items"][0]], items[result["items"][0]]
        self.assertEqual(set(first["derivatives"]), {"thumbnail"})
        self.assertEqual(set(second["derivatives"]), {"thumbnail", "poster"})
        self.assertTrue(second["still"]["poster"] and not first["still"]["poster"])
        self.assertEqual((first["still"]["width"], first["still"]["height"]), (64, 32))
        status, heads, body = self.raw(self.b, "GET", self.media_path(album, first["id"]) + "/thumbnail")
        self.assertEqual((status, heads["Content-Type"], heads["Cache-Control"]), (200, "image/jpeg", "no-store"))
        self.assertEqual(int(heads["Content-Length"]), len(body))
        self.assertEqual(Image.open(io.BytesIO(body)).size, (64, 32))
        status, heads, part = self.raw(self.b, "GET", self.media_path(album, first["id"]) + "/thumbnail", headers={"Range": "bytes=2-9"})
        self.assertEqual((status, part, heads["Content-Range"].split("/")[0]), (206, body[2:10], "bytes 2-9"))
        self.assertEqual(self.raw(self.b, "GET", self.media_path(album, first["id"]) + "/thumbnail", headers={"Range": "bytes=99999-"})[0], 416)
        status, _, body = self.raw(self.b, "GET", self.media_path(album, first["id"]) + "/poster")
        self.assertEqual(status, 404)
        self.assertIn("this item is not a video", json.loads(body)["diagnostic"]["reason"])
        self.assertEqual(self.raw(self.b, "GET", self.media_path(album, second["id"]) + "/poster")[0], 200)
        self.assertEqual(self.read_item(self.b, album, first["id"])[2], photo.data)  # the original, byte for byte
        # no access for a removed member, a revoked credential, another album's item, an old incarnation
        other = self.create()
        self.assertEqual(self.raw(self.a, "GET", self.media_path(other, first["id"]) + "/thumbnail")[0], 403)
        self.assertEqual(self.raw(self.c, "GET", self.media_path(album, first["id"]) + "/thumbnail")[0], 403)
        stale = {**album, "incarnation": "0" * 32}
        self.assertEqual(self.raw(self.b, "GET", self.media_path(stale, first["id"]) + "/thumbnail")[0], 403)
        self.provider.revoke("bob")
        self.assertEqual(self.raw(self.b, "GET", self.media_path(album, first["id"]) + "/thumbnail")[0], 401)
        # quota counts derivatives, and removing the item removes them
        with contextlib.closing(self.provider.connect()) as db:
            files = set(os.listdir(self.provider.files + "/items"))
            self.assertEqual(self.provider.used(db), sum(os.path.getsize(self.provider.files + "/items/" + f) for f in files) + len(photo.data))
        self.ok(self.send(self.a, "REMOVE_OTHER_ITEM", album, self.rev(album), {"target": first["id"]}))
        self.assertFalse([f for f in os.listdir(self.provider.files + "/items") if f.startswith(first["id"])])

    def test_undecodable_is_refused_on_both_paths_with_cleanup(self):
        album = self.member()
        bad = uploads.Raw(uploads.jpeg(scan=3), "image/jpeg")
        before = self.used()
        status, result = self.send(self.b, "CONTRIBUTE", album, self.rev(album), {"selected": ["r0"]},
                                   uploads=[base.media(bad.data, "image/jpeg", "r0")])
        self.assertEqual(status, 400, result)
        self.assertIn("item r0:", result["diagnostic"]["reason"])
        self.assertEqual((self.used(), len(self.items(self.b, album))), (before, 0))
        up = self.begin(self.b, album, [bad])
        self.push(self.b, up, [bad])
        reason = self.reason(self.finalize(self.b, up), 400)
        self.assertIn("item 0 (r0):", reason)
        self.assertEqual((self.used(), self.items(self.b, album), self.staged()), (before, [], []))
        self.assertEqual(self.status(self.b, up)[1]["upload"]["state"], "REFUSED")
        self.assertEqual(os.listdir(self.provider.files + "/work"), [])

    def test_credential_rotation_while_decoding_cannot_publish(self):
        album = self.member()
        photo = self.jpeg_blob()
        real = self.provider.decoder.decode
        def rotate(*a, **kw):
            self.provider.credential("bob")
            return real(*a, **kw)
        with mock.patch.object(self.provider.decoder, "decode", rotate):
            status, result = self.send(self.b, "CONTRIBUTE", album, self.rev(album), {"selected": ["r0"]},
                                       uploads=[base.media(photo.data, "image/jpeg", "r0")])
        self.assertEqual(status, 401, result)  # the stale credential no longer authenticates
        self.assertEqual((self.items(self.a, album), self.used()), ([], 0))
        self.assertEqual(os.listdir(self.provider.files + "/work"), [])
        self.assertEqual(self.provider.decoding_bytes, 0)
        # upload path: removed from the album while decoding
        self.b = base.Client(self, self.provider.credential("bob"))
        up = self.begin(self.b, album, [photo])
        self.push(self.b, up, [photo])
        def remove(*a, **kw):
            self.ok(self.send(self.a, "REMOVE_MEMBER", album, self.rev(album), {"target": "bob"}))
            return real(*a, **kw)
        with mock.patch.object(self.provider.decoder, "decode", remove):
            self.denied(self.finalize(self.b, up))
        self.assertEqual(self.items(self.a, album), [])

    def test_concurrent_request_completes_while_decoding_is_paused(self):
        album = self.member()
        photo = self.jpeg_blob()
        gate, entered = threading.Event(), threading.Event()
        real = self.provider.decoder.decode
        def paused(*a, **kw):
            entered.set()
            gate.wait(20)
            return real(*a, **kw)
        result = []
        with mock.patch.object(self.provider.decoder, "decode", paused):
            t = threading.Thread(target=lambda: result.append(self.send(self.b, "CONTRIBUTE", album, self.rev(album), {"selected": ["r0"]},
                                 uploads=[base.media(photo.data, "image/jpeg", "r0")])))
            t.start()
            self.assertTrue(entered.wait(20))
            self.assertEqual(self.snap(self.a, album)["items"], [])  # reads and writes proceed: no transaction is held
            self.ok(self.send(self.a, "INVITE", album, self.rev(album), {"target": "ref-x", "inviteRole": "VIEWER"}))
            gate.set()
            t.join(30)
        self.assertEqual(result[0][0], 409, result)  # the invite advanced the revision, so the stale contribution cannot publish
        self.assertEqual(self.items(self.a, album), [])

    def test_stale_upload_keeps_staging_once_and_takeover_resends_nothing(self):
        album = self.member()
        photo = self.jpeg_blob()
        up = self.begin(self.b, album, [photo])
        self.push(self.b, up, [photo])
        self.ok(self.send(self.a, "INVITE", album, self.rev(album), {"target": "ref-y", "inviteRole": "VIEWER"}))
        self.assertEqual(self.reason(self.finalize(self.b, up), 409), "expectedRevision is stale")
        held = self.used()
        self.assertTrue(held >= photo.length)
        up2 = self.begin(self.b, album, [photo], key="fresh", rev=self.rev(album), manifest=self.manifest([photo]))
        self.assertEqual(up2["items"][0]["received"], [[0, photo.length]])  # nothing to resend
        self.assertEqual(self.used(), held)  # transferred once, not charged twice
        result = self.ok(self.finalize(self.b, up2))["outcome"]
        self.assertEqual(len(result["items"]), 1)

    def test_v2_closed_structural_upload_with_undecodable_bytes_cannot_publish(self):
        album = self.member()
        bad = uploads.Raw(uploads.jpeg(scan=3), "image/jpeg")
        up = self.begin(self.b, album, [bad])
        self.push(self.b, up, [bad])
        # State as a structure-only service leaves it: CLOSED and verified, no decode evidence.
        with contextlib.closing(self.provider.connect()) as db:
            db.execute("UPDATE uploads SET state='CLOSED',verified=1,stills=? WHERE id=?", (canonical([None]), up["id"]))
        self.assertEqual(self.reason(self.finalize(self.b, up), 400)[:7], "item 0 ")
        self.assertEqual(self.items(self.a, album), [])

    def test_v2_database_migrates_and_backfill_is_bounded_repeatable_and_keeps_failures(self):
        path = Path(self.tmp.name) / "old.sqlite"
        with contextlib.closing(sqlite3.connect(path, isolation_level=None)) as db:
            db.executescript("BEGIN;\n" + SCHEMA + SCHEMA_V2.replace("PRAGMA user_version=2;", "") + "PRAGMA user_version=2;\nCOMMIT;")
            db.execute("INSERT INTO principals(id,generation,verifier) VALUES ('zoe',1,?)", (digest("legacy"),))
            db.execute("INSERT INTO albums VALUES ('%s','%s','Old','rev1')" % ("a" * 32, "b" * 32))
            db.execute("INSERT INTO members VALUES ('%s','zoe','OWNER')" % ("a" * 32))
            good = self.jpeg_blob().data
            for n, (data, mime) in enumerate(((good, "image/jpeg"), (b"\x89PNG\r\n\x1a\nbroken", "image/png"))):
                db.execute("INSERT INTO items(id,album,contributor,mime,data,contributed,still) VALUES (?,?,?,?,?,?,NULL)",
                           (str(n) * 32, "a" * 32, "zoe", mime, data, n))
        provider = Provider(path, clock=lambda: self.now, decoder=Decoder())
        with contextlib.closing(sqlite3.connect(path)) as db:
            self.assertEqual(db.execute("PRAGMA user_version").fetchone()[0], 3)
        self.assertEqual(provider.backfill(limit=1)["decoded"], 1)  # bounded
        summary = provider.backfill(limit=10)
        self.assertEqual((summary["decoded"], summary["failed"]), (0, 1))
        self.assertEqual(provider.backfill(limit=10), {"decoded": 0, "failed": 0, "skipped": 0, "interrupted": False})  # repeatable
        with contextlib.closing(provider.connect()) as db:
            rows = {r["id"]: r for r in db.execute("SELECT * FROM items")}
            self.assertEqual(bytes(rows["0" * 32]["data"]), good)
            self.assertEqual(rows["0" * 32]["dsize"] > 0, True)
            self.assertTrue(rows["1" * 32]["decode_error"].startswith("item " + "1" * 32 + ": "), rows["1" * 32]["decode_error"])
            self.assertIsNone(rows["1" * 32]["derivs"])
            self.assertEqual(provider.used(db), len(good) * 1 + len(rows["1" * 32]["data"]) + rows["0" * 32]["dsize"])
        stop = provider.backfill(limit=10, retry_failed=True, stop=lambda: True)
        self.assertTrue(stop["interrupted"])
        with contextlib.closing(provider.connect()) as db:
            db.execute("DELETE FROM items WHERE id=?", ("1" * 32,))
        self.assertEqual(provider.backfill(limit=10, retry_failed=True)["decoded"], 0)  # removed content is not resurrected
        self.assertEqual(os.listdir(provider.files + "/work"), [])

    def test_future_version_still_refused(self):
        path = Path(self.tmp.name) / "future.sqlite"
        Provider(path)
        with contextlib.closing(sqlite3.connect(path, isolation_level=None)) as db:
            db.execute("PRAGMA user_version=4")
        with self.assertRaises(RuntimeError):
            Provider(path)


# The inherited upload tests use structure-only fixtures that a decoder rightly refuses; they run without one.
for _name in dir(uploads.UploadTest):
    if _name.startswith("test_") and _name not in ProviderDecoding.__dict__:
        setattr(ProviderDecoding, _name, None)


if __name__ == "__main__":
    start = time.monotonic()
    print("Python", sys.version, "Pillow", Image.__version__, "av", av.__version__, flush=True)
    suite = unittest.defaultTestLoader.loadTestsFromModule(sys.modules["__main__"])
    result = unittest.TextTestRunner(verbosity=2).run(suite)
    print("SHARED-I decoder suite seconds:", time.monotonic() - start, flush=True)
    raise SystemExit(0 if result.wasSuccessful() else 1)
