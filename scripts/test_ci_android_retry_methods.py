"""U3 (#988): a failure in a test file the change touches is never replayed."""
import os
import subprocess
import sys
import tempfile
import unittest

SCRIPT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "ci_android_retry_methods.py")
TEST_DIR = os.path.join("app", "src", "androidTest", "java", "nl", "atlas", "gallery")
XML = """<testsuite><testcase classname="nl.atlas.gallery.{cls}" name="m">
<failure>boom</failure></testcase><testcase classname="nl.atlas.gallery.Other" name="ok"/></testsuite>"""


def write(path, text):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as handle:
        handle.write(text)


class RetryEligibility(unittest.TestCase):
    def run_case(self, cls, candidate, baseline):
        with tempfile.TemporaryDirectory() as tmp:
            results, src, base = (os.path.join(tmp, d) for d in ("results", "src", "base"))
            write(os.path.join(results, "TEST-x.xml"), XML.format(cls=cls))
            for root, files in ((src, candidate), (base, baseline)):
                for name, text in files.items():
                    write(os.path.join(root, TEST_DIR, name), text)
            return subprocess.run([sys.executable, SCRIPT, results, src, base],
                                  capture_output=True, text=True)

    def test_unchanged_declaring_file_is_replayable(self):
        body = "class FooJourney\nclass FooDarkTest : FooJourney()\n"
        r = self.run_case("FooDarkTest", {"Foo.kt": body}, {"Foo.kt": body})
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertEqual("nl.atlas.gallery.FooDarkTest#m", r.stdout.strip())

    def test_changed_declaring_file_keeps_the_shard_red(self):
        r = self.run_case("FooDarkTest", {"Foo.kt": "class FooDarkTest // edited\n"},
                          {"Foo.kt": "class FooDarkTest\n"})
        self.assertEqual(1, r.returncode)
        self.assertIn("declared in changed file", r.stderr)
        self.assertEqual("", r.stdout)

    def test_new_or_unlocatable_test_class_keeps_the_shard_red(self):
        r = self.run_case("NewTest", {"New.kt": "class NewTest\n"}, {})
        self.assertIn("declared in new file", r.stderr)
        r = self.run_case("GhostTest", {"Foo.kt": "class Foo\n"}, {"Foo.kt": "class Foo\n"})
        self.assertIn("declaring androidTest file not found", r.stderr)
        self.assertEqual(1, r.returncode)

    def test_two_argument_form_is_unchanged(self):
        with tempfile.TemporaryDirectory() as tmp:
            write(os.path.join(tmp, "TEST-x.xml"), XML.format(cls="Foo"))
            r = subprocess.run([sys.executable, SCRIPT, tmp], capture_output=True, text=True)
        self.assertEqual(0, r.returncode, r.stderr)


if __name__ == "__main__":
    unittest.main()
