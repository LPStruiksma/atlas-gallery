"""One verdict per replayed test, read from what the Android runner reports (#988)."""
import unittest

from ci_android_replay_verdicts import verdicts


def status(method, code):
    cls, name = method.split("#")
    return (f"INSTRUMENTATION_STATUS: class={cls}\nINSTRUMENTATION_STATUS: stream=\n{cls}:\n"
            f"INSTRUMENTATION_STATUS: test={name}\nINSTRUMENTATION_STATUS_CODE: {code}\n")


class Verdicts(unittest.TestCase):
    def test_each_method_has_its_own(self):
        capture = status("a.B#c", 1) + status("a.B#c", 0) + status("a.D#e", 1) + status("a.D#e", -2)
        self.assertEqual([("a.D#e", "failure"), ("a.B#c", None)], verdicts(capture, ["a.D#e", "a.B#c"]))

    def test_only_a_finished_test_passes(self):
        capture = status("a.B#c", 1) + "INSTRUMENTATION_RESULT: shortMsg=Process crashed.\nINSTRUMENTATION_CODE: 0\n"
        self.assertEqual([("a.B#c", "did not finish"), ("a.D#e", "did not start")], verdicts(capture, ["a.B#c", "a.D#e"]))

    def test_a_skipped_test_showed_nothing(self):
        capture = status("a.B#c", 1) + status("a.B#c", -4) + status("a.D#e", -3)
        self.assertEqual([("a.B#c", "assumption not met"), ("a.D#e", "ignored")], verdicts(capture, ["a.B#c", "a.D#e"]))

    def test_a_failure_stays_a_failure(self):
        # A failure in a rule's cleanup comes as a second report about the same method.
        capture = status("a.B#c", 1) + status("a.B#c", -2) + status("a.B#c", 0)
        self.assertEqual([("a.B#c", "failure")], verdicts(capture, ["a.B#c"]))

    def test_text_a_test_prints_is_not_a_report(self):
        capture = status("a.B#c", 1) + "log: INSTRUMENTATION_STATUS_CODE: 0\n"
        self.assertEqual([("a.B#c", "did not finish")], verdicts(capture, ["a.B#c"]))


if __name__ == "__main__":
    unittest.main()
