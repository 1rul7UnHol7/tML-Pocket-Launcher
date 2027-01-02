import unittest
from pathlib import Path

from check_feature_boundaries import check_source


class FeatureBoundariesTest(unittest.TestCase):
    def issues(self, layer, code):
        return list(check_source(Path(layer) / "Example.kt", code))

    def test_core_layers_reject_platform_and_reverse_dependencies(self):
        for layer in ("installation/domain", "releases"):
            for code in (
                "import android.content.Context as DeviceContext",
                "import android.*",
                "val sdk = android.os.Build.VERSION.SDK_INT",
                "import app.com.tmlpocket.feature.installation.platform.GameStorage",
                "import app.com.tmlpocket.feature.installation.conversion.MobileUiTextures",
                "import app.com.tmlpocket.feature.launcher.LauncherController",
                "private external fun convert()",
                'System.loadLibrary("converter")',
            ):
                with self.subTest(layer=layer, code=code):
                    self.assertTrue(self.issues(layer, code))

    def test_platform_and_conversion_can_use_android_without_screens(self):
        for layer in ("installation/platform", "installation/conversion"):
            self.assertFalse(self.issues(layer, "import android.content.Context\nimport android.graphics.Bitmap"))
            self.assertTrue(self.issues(layer, "import androidx.compose.ui.Modifier"))
            self.assertTrue(self.issues(layer, "import android.app.Activity"))
            self.assertTrue(self.issues(layer, "import android.app.*"))
            self.assertFalse(self.issues(layer, "import android.app.ActivityManager"))
        self.assertTrue(self.issues("installation/platform", "import app.com.tmlpocket.feature.installation.conversion.TouchDrawings"))

    def test_comments_and_identifiers_are_not_dependencies(self):
        source = '// android.view.View\nval id = "android.content.Context"\n/* android.os.Build */'
        self.assertFalse(self.issues("installation/domain", source))

    def test_unknown_layer_and_unapproved_jni_entry_fail(self):
        self.assertTrue(self.issues("installation", "class Example"))
        self.assertTrue(self.issues("installation/other", "class Example"))
        self.assertTrue(self.issues("installation/conversion", "external fun render()"))

    def test_bridge_and_conversion_use_only_the_approved_native_entry(self):
        bridge = Path("installation/MobileTerrariaConverter.kt")
        prefix = "app.com.tmlpocket.feature.installation."
        self.assertFalse(list(check_source(bridge, f"import {prefix}platform.MobileTerrariaPackage\nexternal fun convertNative()")))
        self.assertTrue(list(check_source(bridge, "import android.content.Context")))
        self.assertFalse(self.issues("installation/conversion", f"import {prefix}MobileTerrariaConverter.convertNative"))
        self.assertTrue(self.issues("installation/platform", f"import {prefix}MobileTerrariaConverter.convertNative"))


if __name__ == "__main__":
    unittest.main()
