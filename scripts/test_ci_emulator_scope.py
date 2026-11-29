import unittest

from ci_emulator_scope import decide

SOURCES = {
    "app/src/main/java/nl/atlas/gallery/featuremedia/Keys.kt": "package x\nfun key() = 1\n",
    "app/src/main/java/nl/atlas/gallery/Screen.kt": "import androidx.compose.runtime.Composable\n@Composable fun S() {}\n",
}


def reader(path):
    return SOURCES.get(path)


class EmulatorScopeTest(unittest.TestCase):
    def test_docs_only_skips(self):
        ui, _ = decide(["docs/testing/EMULATOR_TESTS.md", "README.md", "changelog.d/x.md"], reader)
        self.assertFalse(ui)

    def test_jvm_only_source_and_tests_skip(self):
        ui, _ = decide(["app/src/main/java/nl/atlas/gallery/featuremedia/Keys.kt",
                        "app/src/test/java/nl/atlas/gallery/KeysTest.kt"], reader)
        self.assertFalse(ui)

    def test_compose_source_runs(self):
        ui, _ = decide(["app/src/main/java/nl/atlas/gallery/Screen.kt"], reader)
        self.assertTrue(ui)

    def test_resources_manifest_gradle_androidtest_and_assets_run(self):
        for path in ("app/src/main/res/values/strings.xml", "app/src/main/AndroidManifest.xml",
                     "app/build.gradle.kts", "gradle/libs.versions.toml",
                     "app/src/androidTest/java/nl/atlas/gallery/XTest.kt",
                     "app/src/main/assets/models/blazepose/SOURCE.md",
                     "scripts/ci_ui_evidence.sh", ".github/workflows/build-apk.yml"):
            with self.subTest(path=path):
                self.assertTrue(decide([path], reader)[0])

    def test_deleted_or_unknown_source_runs(self):
        self.assertTrue(decide(["app/src/main/java/nl/atlas/gallery/Gone.kt"], reader)[0])

    def test_no_paths_runs(self):
        self.assertTrue(decide([], reader)[0])

    def test_one_ui_path_among_jvm_paths_runs(self):
        ui, _ = decide(["app/src/test/java/A.kt", "app/src/main/res/layout/a.xml"], reader)
        self.assertTrue(ui)


if __name__ == "__main__":
    unittest.main()
