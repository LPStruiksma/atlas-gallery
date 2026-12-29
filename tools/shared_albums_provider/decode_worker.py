"""Decoder child process. Run as: python -I decode_worker.py <probe|decode> ... (see decoder.py).

Order matters: limits, imports, sandbox, then the first byte of untrusted media.
Exit 0 and a JSON result on stdout; exit 3 and {"error","category"} for a refusal
with the decoder's own reason. Anything else (signal, other exit code) is a crash
that the parent reports with its stderr.
"""
import ctypes
import hashlib
import json
import os
import struct
import sys

REFUSED = 3
THUMB, POSTER = 512, 1600
FLAT_STD, FRAME_TRIES = 4.0, 30
DECODER_MIMES = {"image/jpeg": "JPEG", "image/png": "PNG", "image/webp": "WEBP", "image/heic": "HEIF", "image/heif": "HEIF"}
VIDEO_MIMES = ("video/mp4", "video/quicktime")
VIDEO_CODECS = ("h264", "hevc", "av1")
# EXIF orientation -> clockwise rotation the wire carries. Mirrored orientations
# keep only their rotation component: the derivative is stored upright (already
# unmirrored) and the swap of width and height, which sets the aspect ratio, is
# the same as for the unmirrored rotation.
EXIF_WIRE = {1: 0, 2: 0, 3: 180, 4: 180, 5: 270, 6: 90, 7: 90, 8: 270}


class Refused(Exception):
    def __init__(self, reason, category="undecodable"):
        super().__init__(reason)
        self.category = category


# ---- isolation ------------------------------------------------------------
def sandbox(read_dirs, read_files, write_dir):
    """Landlock filesystem rules plus a seccomp filter that denies every socket.

    Reads: the listed runtime directories and files only. Writes: write_dir only.
    Raises RuntimeError when the kernel cannot enforce either layer.
    """
    libc = ctypes.CDLL(None, use_errno=True)
    def call(nr, *args):
        r = libc.syscall(nr, *args)
        if r < 0:
            e = ctypes.get_errno()
            raise RuntimeError("%s: %s" % (nr, os.strerror(e)))
        return r
    if libc.prctl(38, 1, 0, 0, 0) != 0:  # PR_SET_NO_NEW_PRIVS
        raise RuntimeError("PR_SET_NO_NEW_PRIVS failed: " + os.strerror(ctypes.get_errno()))
    ALL = (1 << 13) - 1
    READ_DIR = (1 << 0) | (1 << 2) | (1 << 3)  # execute, read file, read dir
    attr = ctypes.create_string_buffer(struct.pack("<Q", ALL))
    try:
        ruleset = call(444, attr, 8, 0)
    except RuntimeError as exc:
        raise RuntimeError("Landlock filesystem isolation unavailable (kernel 5.13+ with the landlock LSM required): " + str(exc))
    def allow(path, access):
        try:
            fd = os.open(path, os.O_PATH | os.O_CLOEXEC)
        except FileNotFoundError:
            return
        try:
            if not os.path.isdir(path):
                access &= (1 << 1) | (1 << 2)
            rule = ctypes.create_string_buffer(struct.pack("<Qi", access, fd))
            call(445, ruleset, 1, rule, 0)
        finally:
            os.close(fd)
    for d in read_dirs:
        allow(d, READ_DIR)
    for f in read_files:
        allow(f, 1 << 2)
    allow(write_dir, ALL)
    call(446, ruleset, 0)
    os.close(ruleset)
    # seccomp: socket() and socketpair() fail with EPERM, so no loopback or unix socket.
    machine = os.uname().machine
    if machine == "x86_64":
        arch, nrs, x32 = 0xC000003E, (41, 53), True
    elif machine == "aarch64":
        arch, nrs, x32 = 0xC00000B7, (198, 199), False
    else:
        raise RuntimeError("network isolation unavailable on architecture " + machine)
    prog = [(0x20, 0, 0, 4), (0x15, 1, 0, arch), (0x06, 0, 0, 0x80000000), (0x20, 0, 0, 0)]
    if x32:
        prog += [(0x35, 0, 1, 0x40000000), (0x06, 0, 0, 0x80000000)]
    n = len(nrs)
    for i, nr in enumerate(nrs):
        prog.append((0x15, n - i, 0, nr))  # equal: jump to the ERRNO return
    prog += [(0x06, 0, 0, 0x7FFF0000), (0x06, 0, 0, 0x00050000 | 1)]
    raw = b"".join(struct.pack("<HBBI", *i) for i in prog)
    buf = ctypes.create_string_buffer(raw)
    fprog = ctypes.create_string_buffer(struct.pack("<HxxxxxxQ", len(prog), ctypes.addressof(buf)))
    if libc.prctl(22, 2, fprog) != 0:  # PR_SET_SECCOMP, SECCOMP_MODE_FILTER
        raise RuntimeError("seccomp network isolation unavailable: " + os.strerror(ctypes.get_errno()))
    sandbox.keep = (buf, fprog)


def runtime_dirs():
    import site
    out = {sys.prefix, sys.base_prefix, sys.exec_prefix, "/usr/lib", "/lib", "/lib64", "/usr/lib64", "/usr/local/lib",
           "/proc/self", "/sys/devices/system/cpu"}
    out.update(p for p in sys.path if p and os.path.isdir(p))
    try:
        out.update(site.getsitepackages())
    except Exception:
        pass
    return sorted(p for p in out if os.path.exists(p))


# ---- colour ---------------------------------------------------------------
def pq_eotf(e):
    import numpy as np
    m1, m2, c1, c2, c3 = 2610 / 16384, 2523 / 4096 * 128, 3424 / 4096, 2413 / 4096 * 32, 2392 / 4096 * 32
    p = np.power(np.clip(e, 0, 1), 1 / m2)
    return 10000.0 * np.power(np.maximum(p - c1, 0) / (c2 - c3 * p), 1 / m1)  # nits


def hlg_nits(e):
    import numpy as np
    a, b, c = 0.17883277, 0.28466892, 0.55991073
    e = np.clip(e, 0, 1)
    scene = np.where(e <= 0.5, e * e / 3, (np.exp((e - c) / a) + b) / 12)
    return 1000.0 * np.power(scene, 1.2)  # 1000 nit reference display, system gamma 1.2


def srgb_encode(lin):
    import numpy as np
    lin = np.clip(lin, 0, 1)
    return np.where(lin <= 0.0031308, 12.92 * lin, 1.055 * np.power(lin, 1 / 2.4) - 0.055)


MATRIX = {1: (0.2126, 0.0722), 5: (0.299, 0.114), 6: (0.299, 0.114), 9: (0.2627, 0.0593), 10: (0.2627, 0.0593)}
BT2020_TO_709 = ((1.6605, -0.5876, -0.0728), (-0.1246, 1.1329, -0.0083), (-0.0182, -0.1006, 1.1187))
REF_WHITE_NITS = 203.0


def frame_to_rgb(frame):
    """Decoded video frame -> uint8 sRGB array. See docs: SDR is range- and matrix-converted only;
    PQ and HLG are linearised, scaled so 203 nits is white, shoulder-compressed, moved from BT.2020 to
    BT.709 primaries and sRGB encoded."""
    import numpy as np
    yuv = np.moveaxis(frame.reformat(format="yuv444p16le").to_ndarray(), 2, 0).astype(np.float64) / 256.0  # swscale shifts the code left, so this is the 8-bit equivalent
    full = int(frame.color_range or 0) == 2
    if full:
        y, cb, cr = yuv[0] / 255.0, yuv[1] / 255.0 - 128 / 255.0, yuv[2] / 255.0 - 128 / 255.0
    else:
        y, cb, cr = (yuv[0] - 16) / 219.0, (yuv[1] - 128) / 224.0, (yuv[2] - 128) / 224.0
    space = int(frame.colorspace or 0)
    trc = int(frame.color_trc or 0)
    kr, kb = MATRIX.get(space, MATRIX[1] if frame.height >= 720 or frame.width >= 1280 else MATRIX[6])
    if trc in (16, 18) and space not in MATRIX:
        kr, kb = MATRIX[9]
    kg = 1 - kr - kb
    r = y + 2 * (1 - kr) * cr
    b = y + 2 * (1 - kb) * cb
    g = (y - kr * r - kb * b) / kg
    rgb = np.clip(np.stack([r, g, b]), 0, 1)
    wide = space in (9, 10) or trc in (16, 18)
    if trc in (16, 18):
        nits = pq_eotf(rgb) if trc == 16 else hlg_nits(rgb)
        lin = nits / REF_WHITE_NITS
    elif wide:
        lin = np.power(rgb, 2.4)
    else:
        return (rgb.transpose(1, 2, 0) * 255 + 0.5).astype(np.uint8)
    m = np.array(BT2020_TO_709)
    lin = np.tensordot(m, lin, axes=(1, 0))
    lin = np.maximum(lin, 0)
    peak = lin.max(axis=0)
    knee = 0.7  # linear up to 70 % of reference white, then t/(1+t) towards 1.0
    t = (peak - knee) / (1 - knee)
    mapped = np.where(peak > knee, knee + (1 - knee) * t / (1 + np.maximum(t, 0)), peak)
    lin = lin * np.where(peak > 1e-9, mapped / np.maximum(peak, 1e-9), 1.0)
    return (srgb_encode(lin).transpose(1, 2, 0) * 255 + 0.5).astype(np.uint8)


# ---- decoding -------------------------------------------------------------
def save(img, outdir, name, longest):
    from PIL import Image
    img = img.copy()
    img.thumbnail((longest, longest), Image.LANCZOS)  # never enlarges
    path = os.path.join(outdir, name)
    img.save(path, "JPEG", quality=85, optimize=True)  # no exif, icc or text is passed on
    data = open(path, "rb").read()
    return {"file": name, "width": img.width, "height": img.height, "size": len(data),
            "sha256": hashlib.sha256(data).hexdigest(), "mime": "image/jpeg"}


def to_srgb(img):
    import numpy as np
    from PIL import Image, ImageCms
    import io
    if img.mode in ("I;16", "I;16L", "I;16B", "I"):
        a = np.asarray(img).astype(np.float64)
        img = Image.fromarray((a / max(65535.0 if a.max() <= 65535 else a.max(), 1) * 255 + 0.5).astype(np.uint8))
    profile = img.info.get("icc_profile")
    if profile and img.mode in ("RGB", "RGBA", "L", "LA", "CMYK", "P"):
        try:
            src = ImageCms.ImageCmsProfile(io.BytesIO(profile))
            base = img.convert("RGBA") if img.mode in ("RGBA", "LA", "P") else img
            alpha = base.getchannel("A") if base.mode == "RGBA" else None
            rgb = base.convert("RGB") if base.mode == "RGBA" else base
            if rgb.mode in ("RGB", "L", "CMYK"):
                rgb = ImageCms.profileToProfile(rgb, src, ImageCms.createProfile("sRGB"), outputMode="RGB")
            img = rgb
            if alpha is not None:
                img.putalpha(alpha)
        except ImageCms.PyCMSError as exc:
            raise Refused("embedded ICC profile cannot be converted to sRGB: %s" % exc)
    if img.mode in ("RGBA", "LA", "PA") or (img.mode == "P" and "transparency" in img.info):
        rgba = img.convert("RGBA")
        bg = Image.new("RGB", rgba.size, (255, 255, 255))
        bg.paste(rgba, mask=rgba.getchannel("A"))
        return bg
    return img.convert("RGB")


def photo(path, mime, outdir, limits):
    from PIL import Image, ImageFile, ImageOps, UnidentifiedImageError
    Image.MAX_IMAGE_PIXELS = None
    ImageFile.LOAD_TRUNCATED_IMAGES = False
    try:
        img = Image.open(path)
    except UnidentifiedImageError as exc:
        raise Refused("content is not a supported image: %s" % exc, "unsupported")
    except Exception as exc:
        raise Refused("image header cannot be read: %s: %s" % (type(exc).__name__, exc))
    if img.format != DECODER_MIMES[mime]:
        raise Refused("declared %s but the content is %s" % (mime, img.format), "mismatch")
    w, h = img.size
    if w * h > limits["pixels"]:
        raise Refused("image of %dx%d pixels exceeds the limit of %d pixels" % (w, h, limits["pixels"]), "limit")
    exif = img.getexif()
    orientation = exif.get(0x0112, 1)
    try:
        img.load()  # every pixel; the first frame of an animated image
    except Exception as exc:
        raise Refused("image does not decode: %s: %s" % (type(exc).__name__, exc))
    upright = to_srgb(ImageOps.exif_transpose(img))
    wire = EXIF_WIRE.get(orientation, 0)
    return {"kind": "photo", "still": {"width": w, "height": h, "orientation": wire, "poster": False},
            "outputs": [{"role": "thumbnail", **save(upright, outdir, "thumbnail.jpg", THUMB)}]}


def video(path, mime, outdir, limits):
    import av
    from PIL import Image
    import numpy as np
    try:
        container = av.open(path)
    except Exception as exc:
        raise Refused("container cannot be opened: %s: %s" % (type(exc).__name__, exc))
    with container:
        if "mp4" not in container.format.name.split(","):
            raise Refused("declared %s but the container is %s" % (mime, container.format.name), "mismatch")
        stream = next((s for s in container.streams if s.type == "video"), None)
        if stream is None:
            raise Refused("container has no video track")
        codec = stream.codec_context.name
        if codec not in VIDEO_CODECS:
            raise Refused("unsupported video codec %s" % codec, "unsupported")
        w, h = stream.codec_context.width, stream.codec_context.height
        if w * h > limits["pixels"]:
            raise Refused("video of %dx%d pixels exceeds the limit of %d pixels" % (w, h, limits["pixels"]), "limit")
        first = chosen = None
        rotation = 0
        try:
            for n, frame in enumerate(container.decode(stream)):
                if n >= FRAME_TRIES:
                    break
                if n == 0:
                    rotation = int(round(frame.rotation or 0)) % 360  # counter-clockwise to display
                rgb = frame_to_rgb(frame)
                if first is None:
                    first = rgb
                luma = rgb.astype(np.float64) @ (0.2126, 0.7152, 0.0722)
                if luma.std() >= FLAT_STD:
                    chosen = rgb
                    break
        except Exception as exc:
            raise Refused("video does not decode: %s: %s" % (type(exc).__name__, exc))
        if first is None:
            raise Refused("video track holds no decodable frame")
        rgb = chosen if chosen is not None else first
    img = Image.fromarray(rgb)
    wire = (-rotation) % 360
    if wire:
        img = img.rotate(-wire, expand=True)  # PIL rotates counter-clockwise; wire is clockwise
    return {"kind": "video", "still": {"width": w, "height": h, "orientation": wire, "poster": True},
            "outputs": [{"role": "poster", **save(img, outdir, "poster.jpg", POSTER)},
                        {"role": "thumbnail", **save(img, outdir, "thumbnail.jpg", THUMB)}]}


def decode(path, mime, outdir, limits):
    if mime in DECODER_MIMES:
        return photo(path, mime, outdir, limits)
    if mime in VIDEO_MIMES:
        return video(path, mime, outdir, limits)
    raise Refused("unsupported media type %s" % mime, "unsupported")


def main(argv):
    import resource
    mode = argv[1]
    cpu, mem, fsize, pixels = (int(x) for x in argv[2:6])
    resource.setrlimit(resource.RLIMIT_CPU, (cpu, cpu))
    resource.setrlimit(resource.RLIMIT_AS, (mem, mem))
    resource.setrlimit(resource.RLIMIT_FSIZE, (fsize, fsize))
    resource.setrlimit(resource.RLIMIT_CORE, (0, 0))
    import numpy  # noqa: F401  import every codec before the sandbox closes the filesystem
    import av  # noqa: F401
    import pi_heif as pillow_heif
    from PIL import Image, ImageCms, ImageOps  # noqa: F401
    pillow_heif.register_heif_opener()
    pillow_heif.options.CONVERT_HDR_TO_8BIT = True
    path, mime, outdir = (argv[6], argv[7], argv[8]) if mode == "decode" else (None, None, argv[6])
    sandbox(runtime_dirs(), [path] if path else [], outdir)
    if mode == "probe":
        if set(os.environ) - {"LC_CTYPE"}:  # Python itself may set the locale
            raise RuntimeError("environment not scrubbed")
        print(json.dumps({"ok": True}))
        return 0
    try:
        result = decode(path, mime, outdir, {"pixels": pixels})
    except Refused as exc:
        print(json.dumps({"error": str(exc), "category": exc.category}))
        return REFUSED
    print(json.dumps(result))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
