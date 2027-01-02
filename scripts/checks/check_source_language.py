"""Keep program text in English and translated content in locale resources."""
from pathlib import Path
import re
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
PATCHES = ROOT / "external/tML-Pocket-Patches"
SOURCE = frozenset("""
    .kt .kts .java .cs .csproj .slnx .props .targets .rs .c .cc .cpp .cxx .h .hh .hpp .hxx .m .mm
    .frag .vert .glsl .hlsl .py .ps1 .psm1 .bat .cmd .sh .bash .cmake .gradle .toml .pro .ts .tsx
    .js .jsx .mjs .cjs .html .htm .css .scss .vue .xml .yml .yaml .patch .diff
""".split())
HAN_RANGES = ((0x3400, 0x4DBF), (0x4E00, 0x9FFF), (0xF900, 0xFAFF),
              (0x20000, 0x2FA1F), (0x30000, 0x323AF))
HAN = re.compile("[" + "".join(chr(start) + "-" + chr(end) for start, end in HAN_RANGES) + "]")
ESCAPED = re.compile(r"\\(?:u([a-fA-F0-9]{4})|U([a-fA-F0-9]{8})|u\{([a-fA-F0-9]{1,6})\})")


def is_source(path):
    if path.match("android/app/src/main/res/values-*/strings.xml"):
        return False
    return path.suffix.lower() in SOURCE or path.name in {"CMakeLists.txt", "Makefile", "gradlew", "Dockerfile"}


def violates(line):
    if HAN.search(line):
        return True
    for match in ESCAPED.finditer(line):
        value = int(next(part for part in match.groups() if part), 16)
        if value <= 0x10FFFF and HAN.fullmatch(chr(value)):
            return True
    return False


def line_errors(path, text):
    patch = path.suffix.lower() in {".patch", ".diff"}
    for number, line in enumerate(text.splitlines(), 1):
        if patch and not line.startswith("+"):
            continue  # Removed upstream lines and context must still match the original.
        if violates(line):
            yield f"{path}:{number}: move localized text to i18n data or a test fixture"


def check_repository(root):
    paths = subprocess.check_output(
        ["git", "ls-files", "-z", "--cached", "--others", "--exclude-standard"], cwd=root
    ).decode().split("\0")
    count = 0
    failures = []
    for name in sorted(set(paths)):
        path = Path(name)
        file = root / path
        if not name or not file.is_file() or not is_source(path):
            continue
        count += 1
        try:
            failures.extend(line_errors(path, file.read_text(encoding="utf-8-sig")))
        except UnicodeError:
            failures.append(f"{path}: expected UTF-8 source")
    for failure in failures:
        print(f"{root.name}/{failure}", file=sys.stderr)
    print(f"{root.name}: checked {count} source files, {len(failures)} language violations")
    return len(failures)


if __name__ == "__main__":
    errors = check_repository(ROOT)
    if (PATCHES / ".git").exists():
        errors += check_repository(PATCHES)
    sys.exit(bool(errors))
