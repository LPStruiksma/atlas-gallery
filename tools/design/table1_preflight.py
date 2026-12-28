#!/usr/bin/env python3
"""Draw TABLE-1 rev 2 offline with Python 3, Fontconfig, librsvg and Cairo."""

import base64
import ctypes as c
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / 'docs/design/table1-preflight'
YEARS = (2016, 2017, 2018, 2019, 2021, 2022, 2024, 2025)
NAMES = ('Ada', 'Ben', 'Mei', 'Piet', 'Rosa', 'Sam')
TITLE = 'Around 25 December'
SPAN = '2016 to 2025, eight years'


def render(svg, path):
    # Use the system renderer directly so the drawing also runs without PyGObject.
    rsvg = c.CDLL('librsvg-2.so.2')
    cairo = c.CDLL('libcairo.so.2')
    for fn in (rsvg.rsvg_handle_new_from_data, cairo.cairo_image_surface_create,
               cairo.cairo_create):
        fn.restype = c.c_void_p
    data = svg.encode()
    handle = c.c_void_p(rsvg.rsvg_handle_new_from_data(data, c.c_size_t(len(data)), None))
    if not handle:
        raise ValueError(f'Invalid SVG for {path}')
    surface = c.c_void_p(cairo.cairo_image_surface_create(0, 1080, 2340))
    context = c.c_void_p(cairo.cairo_create(surface))
    try:
        if not rsvg.rsvg_handle_render_cairo(handle, context):
            raise RuntimeError(f'Could not render {path}')
        status = cairo.cairo_surface_write_to_png(surface, bytes(path))
        if status:
            cairo.cairo_status_to_string.restype = c.c_char_p
            raise OSError(path, cairo.cairo_status_to_string(status))
    finally:
        cairo.cairo_destroy(context)
        cairo.cairo_surface_destroy(surface)
        rsvg.g_object_unref(handle)


class Page:
    def __init__(self, portraits, dark=False):
        self.paper, self.ink, self.muted, self.blue, self.rule = (
            ('#000000', '#F2F3F8', '#9AA0B8', '#8C9BFF', '#24263A') if dark else
            ('#FBFBF8', '#0E1030', '#5A5F7A', '#2639C9', '#E3E4EC'))
        self.parts = [
            '<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" '
            'width="1080" height="2340" viewBox="0 0 384 832">',
            f'<defs><image id="sheet" width="1086" height="1448" '
            f'xlink:href="data:image/png;base64,{portraits}"/></defs>']
        self.rect(0, 0, 384, 832, self.paper)
        self.text(24, 20, '9:41', 13, 600)
        self.parts.append(f'<path fill="{self.ink}" d="M317 19h11V8z M332 11q8-6 16 0l-8 9z"/>')
        self.rect(352, 9, 9, 11, self.ink, 2)
        self.rect(355, 8, 3, 2, self.ink)
        self.rect(133, 822, 118, 4, self.ink, 2)
        self.line('M42 54H23l8-8M23 54l8 8')

    def rect(self, x, y, w, h, color, radius=0):
        self.parts.append(f'<rect x="{x}" y="{y}" width="{w}" height="{h}" '
                          f'rx="{radius}" fill="{color}"/>')

    def line(self, d, color=None):
        self.parts.append(f'<path d="{d}" fill="none" stroke="{color or self.ink}" '
                          'stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>')

    def text(self, x, y, label, size, weight, color=None, center=False, display=False):
        family = 'Funnel Display' if display else 'Funnel Sans'
        tracking = -0.045 * size if display else 0
        anchor = 'middle' if center else 'start'
        self.parts.append(f'<text x="{x}" y="{y}" fill="{color or self.ink}" '
                          f'font-family="{family}" font-size="{size}" font-weight="{weight}" '
                          f'letter-spacing="{tracking}" text-anchor="{anchor}">{label}</text>')

    def clip(self, x, y, w, h, radius=0):
        key = f'clip{len(self.parts)}'
        self.parts.append(f'<clipPath id="{key}">')
        self.rect(x, y, w, h, 'white', radius)
        self.parts.append(f'</clipPath><g clip-path="url(#{key})">')

    def end(self):
        self.parts.append('</g>')

    def photo(self, x, y, row, col, width, height=None, radius=4):
        height = height or width
        self.clip(x, y, width, height, radius)
        # Exclude the seams of the 6 × 8 synthetic sheet. Centre-crop Story covers.
        zoom = height / 173
        self.parts.append(f'<use xlink:href="#sheet" transform="translate({x+width/2} '
                          f'{y+height/2}) scale({zoom}) translate({-181*(col+.5)} {-181*(row+.5)})"/>')
        self.end()

    def navigation(self, large=False):
        blue = '#3448E0' if self.paper == '#000000' else '#2639C9'
        self.rect(32 if large else 54, 694 if large else 748,
                  320 if large else 276, 110 if large else 56, blue, 24)
        if large:
            self.text(192, 734, 'Pictures', 28, 600, 'white', True)
            self.rect(76, 748, 180, 52, 'white', 26)
            self.text(166, 783, 'Collections', 28, 600, blue, True)
            cx = 284
        else:
            self.text(111, 781, 'Pictures', 14, 600, 'white', True)
            self.rect(163, 752, 113, 48, 'white', 24)
            self.text(219, 781, 'Collections', 14, 600, blue, True)
            cx = 302
        self.rect(cx-24, 752, 48, 48, 'white', 24)
        self.parts.append(f'<g transform="translate({cx} 776)">')
        self.line('M5 -2a7 7 0 1 1 -14 0a7 7 0 1 1 14 0M3 3l6 6', blue)
        self.end()

    def save(self, name):
        render(''.join(self.parts) + '</svg>', OUT / f'{name}.png')


def table(sheet, state):
    p = Page(sheet, state == '02-dark')
    large = state == '04-large'
    scroll = state == '03-scroll'
    short = state == '06-three'
    if large:
        p.text(20, 131, 'Around 25', 64, 700, display=True)
        p.text(20, 203, 'December', 64, 700, display=True)
        p.text(20, 248, '2016 to 2025,', 28, 400, p.muted)
        p.text(20, 282, 'eight years', 28, 400, p.muted)
        rule, top, left, side = 302, 388, 174, 94
    else:
        p.text(20, 108, TITLE, 32, 700, display=True)
        p.text(20, 134, '2016 to 2018, three years' if short else SPAN, 14, 400, p.muted)
        rule, top, left, side = 150, 192, 102, 80 if scroll else 64
    p.rect(20, rule, 344, 1, p.rule)
    dx, dy = (228, 104) if scroll else (0, 0)
    pitch = side + 2
    bottom = 686 if large else 740
    rows = range(3 if short else 8)
    p.clip(0, top, left-4, bottom-top)
    for i in rows:
        y = top + i*pitch - dy
        p.text(20, y+side/2+(21 if large else 11), YEARS[i], 64 if large else 32,
               300, p.blue, display=True)
    p.end()
    for j, name in enumerate(NAMES[:6 if scroll else 4]):
        x = left + j*pitch - dx
        p.clip(left, rule+1, 364-left, top-rule-1)
        if large and j == 0:
            p.text(x+side/2, top-47, 'Ada', 28, 600, center=True)
            p.text(x+side/2, top-15, 'Meer…', 28, 600, center=True)
        else:
            p.text(x+side/2, top-15, name, 28 if large else 14, 600, center=True)
        p.end()
        p.clip(left, top, 364-left, bottom-top)
        for i in rows:
            y = top + i*pitch - dy
            if scroll and ((j == 4 and i < 3) or (j == 5 and i != 5)):
                continue
            if state == '05-cells' and i == 2 and j > 0:
                if j >= 2:
                    p.rect(x, y, side, side, '#F2F3F8', 4)
                if j == 3:
                    p.parts.append(f'<g transform="translate({x+22} {y+22})">')
                    p.line('M2 10V2H18V8L13 12L7 6L2 10Z M2 15L7 11L13 17L18 13V19H2Z', p.muted)
                    p.end()
            else:
                p.photo(x, y, i, j, side)
        p.end()
    p.navigation(large)
    p.save(state)


def stories(sheet):
    p = Page(sheet)
    p.text(20, 120, 'Stories', 52, 700, display=True)
    p.rect(20, 138, 344, 1, p.rule)
    p.text(20, 168, 'Date taken, newest first', 14, 600, p.muted)
    p.line('M182 160l4 4 4-4 M352 155v15l-5-5m5 5l5-5', p.muted)
    p.clip(0, 186, 384, 554)
    cards = [(7, 3, 32, TITLE, SPAN), (6, 0, 8, 'Ada', SPAN),
             (5, 1, 6, 'Ben', '2016 to 2022, six years'),
             (4, 2, 5, 'Mei', '2016 to 2021, five years')]
    for index, (row, col, count, title, caption) in enumerate(cards):
        x, y = 16 + 182*(index % 2), 186 + 282*(index // 2)
        p.photo(x, y, row, col, 170, 220, 18)
        p.clip(x, y, 170, 220, 18)
        p.parts.append('<g opacity="0.57">')
        p.rect(x, y+184, 170, 36, 'black')
        p.end()
        p.text(x+12, y+207, f'{count} moments', 12, 600, 'white')
        p.end()
        p.text(x, y+243, title, 16, 600)
        p.text(x, y+260, caption, 11, 500, p.muted)
    p.end()
    p.navigation()
    p.save('07-stories')


def main():
    fc = c.CDLL('libfontconfig.so.1')
    for family in ('sans', 'display'):
        font = ROOT / f'app/src/main/res/font/funnel_{family}.ttf'
        if not fc.FcConfigAppFontAddFile(None, bytes(font)):
            raise OSError(font)
    sheet = base64.b64encode((OUT / 'source/portraits.png').read_bytes()).decode()
    for state in ('01-light', '02-dark', '03-scroll', '04-large', '05-cells', '06-three'):
        table(sheet, state)
    stories(sheet)


if __name__ == '__main__':
    main()
