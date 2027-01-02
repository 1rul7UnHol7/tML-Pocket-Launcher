from pathlib import Path
import unittest

from check_source_language import is_source, line_errors, violates


class SourceLanguageTest(unittest.TestCase):
    def test_all_source_roots_including_tests(self):
        for file in ("Tests/Example.cs", "test/Example.kt", "src/lib.rs", "test.cpp", "tool.py",
                     "website/entry.js", "website/index.html", "scripts/verify.ps1", "CMakeLists.txt"):
            self.assertTrue(is_source(Path(file)), file)
        for file in ("android/app/src/main/res/values-zh-rCN/strings.xml", "test/fixtures/zh.json", "README.md"):
            self.assertFalse(is_source(Path(file)), file)
        self.assertTrue(is_source(Path("android/app/src/main/res/values/strings.xml")))

    def test_literals_comments_and_escapes(self):
        for sample in (chr(0x4E2D), "// " + chr(0x20020), "\\" + "u4e2d", "\\" + "u{4E2D}", "\\" + "U00004e2d"):
            self.assertTrue(violates(sample))
        self.assertFalse(violates("English / Español / Português / Русский"))

    def test_patch_only_checks_new_lines(self):
        sample = chr(0x6587)
        failures = list(line_errors(Path("test.patch"), f"-{sample}\n {sample}\n+{sample}"))
        self.assertEqual(1, len(failures))
        self.assertIn(":3:", failures[0])
