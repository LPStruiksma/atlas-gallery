"""Render intrinsic-size board SVGs with the system librsvg and Cairo libraries."""
import ctypes as c
import os
import sys
from xml.etree import ElementTree

svg = c.CDLL("librsvg-2.so.2")
ptr = c.c_void_p


def bind(name, result, *args):
    fn = getattr(svg, name)
    fn.restype, fn.argtypes = result, args
    return fn


load = bind("rsvg_handle_new_from_file", ptr, c.c_char_p, ptr)
surface = bind("cairo_image_surface_create", ptr, c.c_int, c.c_int, c.c_int)
context = bind("cairo_create", ptr, ptr)
render = bind("rsvg_handle_render_cairo", c.c_int, ptr, ptr)
save = bind("cairo_surface_write_to_png", c.c_int, ptr, c.c_char_p)
destroy = bind("cairo_destroy", None, ptr)
release = bind("cairo_surface_destroy", None, ptr)
unref = bind("g_object_unref", None, ptr)

for path in sys.argv[1:]:
    root = ElementTree.parse(path).getroot()
    handle = load(os.fsencode(path), None)
    if not handle:
        raise ValueError(f"Cannot load {path}")
    image = surface(1, int(root.attrib["width"]), int(root.attrib["height"]))  # RGB24
    cr = context(image)
    if not render(handle, cr):
        raise ValueError(f"Cannot render {path}")
    status = save(image, os.fsencode(path[:-4] + ".png"))
    if status:
        raise OSError(f"Cairo PNG status {status} for {path}")
    destroy(cr)
    release(image)
    unref(handle)
