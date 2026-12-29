import tempfile
import unittest
from pathlib import Path

from check_source_placement import ANDROID, android_errors, check_tree, source_root_error


class SourcePlacementTest(unittest.TestCase):
    def errors(self, location, code="", source_set="main"):
        relative = Path("app/com/tmlpocket") / location
        path = ANDROID / source_set / "java" / relative
        package = ".".join(relative.parent.parts)
        return list(android_errors(path, f"package {package}\n{code}"))

    def test_rejects_misplaced_sources(self):
        for file in ("Temp.kt", "scripts/checks/ModTest.kt", "android/app/src/main/Temp.kt",
                     "android/app/src/tset/java/app/com/tmlpocket/feature/mods/ModTest.kt",
                     "android/native/perf-rs/crates/stray.rs",
                     "android/native/perf-rs/crates/launcher-ui/source/stray.rs",
                     "tools/menu.cs", "android/app/src/main/java/view.rs", "verify.py"):
            with self.subTest(file=file):
                self.assertTrue(source_root_error(Path(file)))
        for file in ("android/native/perf-rs/crates/launcher-ui/src/state/protocol.rs",
                     "android/native/perf-rs/crates/launcher-ui/build.rs",
                     "android/app/src/androidTest/java/app/com/tmlpocket/feature/mods/ModTest.kt",
                     "scripts/checks/SaveCore/Program.cs", "plugins/BossEffects/Editor.cs"):
            self.assertIsNone(source_root_error(Path(file)))

    def test_sources_require_an_owning_project(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            (root / "MobileLauncher.slnx").write_text("<Solution />")
            crate = Path("android/native/perf-rs/crates/launcher-ui")
            checks = Path("scripts/checks/SaveCore")
            sources = [crate / "src/state.rs", checks / "Program.cs"]
            projects = [crate / "Cargo.toml", checks / "SaveCoreChecks.csproj"]
            for path in sources + projects:
                (root / path).parent.mkdir(parents=True, exist_ok=True)
                (root / path).touch()
            self.assertEqual(2, len(list(check_tree(root, sources))))
            self.assertFalse(list(check_tree(root, sources + projects)))
            for path in projects:
                (root / path).unlink()
            self.assertEqual(2, len(list(check_tree(root, sources + projects))))

    def test_packages_and_test_roots_are_case_sensitive(self):
        path = ANDROID / "main/java/app/com/tmlpocket/core/config/Power.kt"
        self.assertTrue(list(android_errors(path, "package app.com.tmlpocket.core.Config")))
        self.assertTrue(self.errors("core/config/Power.kt", "import org.junit.Test"))
        self.assertTrue(self.errors("core/config/PowerTest.kt"))
        self.assertFalse(self.errors("core/config/PowerTest.kt", "import org.junit.Test", "test"))
        self.assertTrue(self.errors("feature/Utility.kt"))
        self.assertTrue(self.errors("feature/misc/NewButton.kt"))
        self.assertTrue(self.errors("core/config/extra/Settings.kt",
                                    "import app.com.tmlpocket.feature.mods.ModRepository"))

    def test_action_request_and_protocol_ownership(self):
        for file, folder in (("ModActions", "actions"), ("ModRequests", "requests"),
                             ("LauncherStateWriter", "protocol")):
            self.assertTrue(self.errors(f"feature/launcher/ui/{file}.kt"))
            self.assertFalse(self.errors(f"feature/launcher/{folder}/{file}.kt"))
        self.assertTrue(self.errors("feature/launcher/protocol/Encoder.kt", "import android.content.Context"))
        self.assertTrue(self.errors("feature/launcher/requests/StoreRequests.kt",
                                    "import app.com.tmlpocket.feature.launcher.ui.LauncherUi"))

    def test_shared_code_and_runtime_do_not_import_the_launcher(self):
        for folder in ("core/config", "core/runtime", "core/platform", "feature/stores",
                       "feature/settings", "feature/renderers", "feature/game"):
            with self.subTest(folder=folder):
                self.assertTrue(self.errors(folder + "/NewFile.kt",
                                            "import app.com.tmlpocket.feature.launcher.ui.MainActivity"))
        self.assertTrue(self.errors("core/localization/Strings.kt",
                                    "import app.com.tmlpocket.feature.mods.ModRepository"))
        self.assertFalse(self.errors("core/runtime/Resolve.kt", "import app.com.tmlpocket.core.config.DotnetRuntime"))
        self.assertFalse(self.errors("feature/settings/Alias.kt",
                                     'val alias = "app.com.tmlpocket.feature.launcher.ui.MainActivity"'))

    def test_new_two_way_dependencies_are_reported_with_both_files(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            (root / "MobileLauncher.slnx").write_text("<Solution />")
            files = []
            for owner, dependency in (("mods", "files"), ("files", "mods")):
                file = ANDROID / f"main/java/app/com/tmlpocket/feature/{owner}/Owner.kt"
                (root / file).parent.mkdir(parents=True)
                (root / file).write_text(
                    f"package app.com.tmlpocket.feature.{owner}\n"
                    f"import app.com.tmlpocket.feature.{dependency}.Owner"
                )
                files.append(file)
            self.assertFalse(list(check_tree(root, files[:1])))
            errors = list(check_tree(root, files))
            self.assertEqual(1, len(errors))
            for file in files:
                self.assertIn(str(file), errors[0])

    def test_project_and_mirrored_test_directory_must_exist(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            project = Path("managed/MobileLauncher.Example/MobileLauncher.Example.csproj")
            test = ANDROID / "test/java/app/com/tmlpocket/feature/mods/ExampleTest.kt"
            for path in (test, project):
                (root / path).parent.mkdir(parents=True)
            (root / test).write_text("package app.com.tmlpocket.feature.mods")
            (root / project).write_text("<Project />")
            solution = root / "MobileLauncher.slnx"
            solution.write_text("<Solution />")
            self.assertEqual(2, len(list(check_tree(root, [test, project]))))
            solution.write_text(f'<Solution><Project Path="{project.as_posix()}" /></Solution>')
            (root / ANDROID / "main/java/app/com/tmlpocket/feature/mods").mkdir(parents=True)
            self.assertFalse(list(check_tree(root, [test, project])))


if __name__ == "__main__":
    unittest.main()
