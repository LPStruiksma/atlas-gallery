"""Offline preflight safety checks; run with python -m unittest discover."""

import base64
import hashlib
from pathlib import Path
import tempfile
import unittest

from render_frames import inspect_svg


class RenderFramesTests(unittest.TestCase):
    def inspect(self, image_href="", viewbox="0 0 1080 2340"):
        image = f'<image href="{image_href}" width="200" height="200"/>' if image_href else ""
        xml = ('<svg xmlns="http://www.w3.org/2000/svg" width="1080" '
               f'height="2340" viewBox="{viewbox}">{image}</svg>')
        with tempfile.TemporaryDirectory() as work:
            path = Path(work) / "fixture.svg"
            path.write_text(xml, encoding="utf-8")
            return inspect_svg(path)

    def test_self_contained_image_accepted_and_hashed(self):
        png = base64.b64decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVQIHWP4z8DwHwAFgAI/ScL/nwAAAABJRU5ErkJggg=="
        )
        href = "data:image/png;base64," + base64.b64encode(png).decode("ascii")
        self.assertEqual(self.inspect(href), [hashlib.sha256(png).hexdigest()])

    def test_network_image_refused_before_render(self):
        with self.assertRaisesRegex(ValueError, "non-embedded image source"):
            self.inspect("https://images.unsplash.com/test.jpg")

    def test_local_file_refused(self):
        with self.assertRaisesRegex(ValueError, "non-embedded image source"):
            self.inspect("file:///tmp/unverified.jpg")

    def test_invalid_embedded_base64_refused(self):
        with self.assertRaisesRegex(ValueError, "invalid embedded image"):
            self.inspect("data:image/png;base64,abc")

    def test_wrong_viewport_refused(self):
        with self.assertRaisesRegex(ValueError, "expected SVG viewBox"):
            self.inspect(viewbox="0 0 500 500")

    def test_nonphoto_state_can_have_no_image(self):
        self.assertEqual(self.inspect(), [])


if __name__ == "__main__":
    unittest.main()
