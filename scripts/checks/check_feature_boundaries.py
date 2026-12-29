"""Check direct Kotlin dependencies at the launcher installation and release boundaries."""
from pathlib import Path
import re
import sys

FEATURES = Path(__file__).resolve().parents[2] / "android/app/src/main/java/app/com/tmlpocket/feature"
INSTALL = "app.com.tmlpocket.feature.installation"
RELEASES = "app.com.tmlpocket.feature.releases"
BRIDGE = "MobileTerrariaConverter.kt"

# Scan fully qualified uses as well as imports. A package name in a log, comment or
# saved identifier is data. Preserve newlines so diagnostics point to source lines.
NON_CODE = re.compile(r'//[^\n]*|/\*.*?\*/|""".*?"""|"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\'', re.S)
REFERENCE = re.compile(
    r"\b(?:androidx?|app\.com\.tmlpocket)(?:\.(?:\w+|\*))+"
    r"|\bexternal\s+fun\b|\bSystem\.load(?:Library)?\b"
)
UI = ("android.app.Activity", "android.view", "android.widget", "android.webkit",
      "androidx.activity", "androidx.compose", "androidx.fragment")


def under(name, package):
    return name == package or name.startswith(package + ".")


def violation(layer, name):
    if layer in ("domain", "releases"):
        own = INSTALL + ".domain" if layer == "domain" else RELEASES
        if not under(name, own):
            return "must stay independent of Android, JNI and other app layers"
    elif layer == "bridge":
        if name not in ("external fun", INSTALL + ".platform.MobileTerrariaPackage"):
            return "the JNI entry point may only use the conversion callback"
    elif name == "android.app.*" or any(under(name, ui) for ui in UI):
        return "UI access belongs in the launcher"
    elif name in ("System.load", "System.loadLibrary"):
        return "load native libraries through the platform helper in conversion"
    elif name == "external fun":
        return "native declarations belong in the JNI entry point"
    elif under(name, "app.com.tmlpocket"):
        if under(name, INSTALL + ".domain") or under(name, INSTALL + ".platform") or name == "app.com.tmlpocket.R":
            return None
        if layer == "platform" and name == "app.com.tmlpocket.feature.mods.ModRepository":
            return None
        if layer == "conversion" and (under(name, INSTALL + ".conversion") or name in (
            INSTALL + ".MobileTerrariaConverter.convertNative", "app.com.tmlpocket.core.platform.loadNativeLibrary"
        )):
            return None
        return "unexpected cross-layer dependency"
    return None


def check_source(relative, text):
    if relative.parts[0] == "releases":
        layer = "releases"
    elif relative.as_posix() == "installation/" + BRIDGE:
        layer = "bridge"
    elif len(relative.parts) >= 3 and relative.parts[1] in ("domain", "platform", "conversion"):
        layer = relative.parts[1]
    else:
        yield f"{relative}: place installation code in domain, platform or conversion"
        return
    code = NON_CODE.sub(lambda m: " " + "\n" * m[0].count("\n"), text)
    code = re.sub(r"(?m)^[ \t]*package[ \t]+[\w.]+", "", code)
    for match in REFERENCE.finditer(code):
        name = " ".join(match[0].split())
        reason = violation(layer, name)
        if reason:
            line = code.count("\n", 0, match.start()) + 1
            yield f"{relative}:{line}: {name} ({layer} {reason})"


def main():
    errors = []
    for directory in ("installation", "releases"):
        files = sorted((FEATURES / directory).rglob("*.kt"))
        if not files:
            errors.append(f"Missing Kotlin sources in {directory}")
        for path in files:
            errors.extend(check_source(path.relative_to(FEATURES), path.read_text(encoding="utf-8")))
    if not (FEATURES / "installation" / BRIDGE).is_file():
        errors.append("Missing PE converter JNI entry point")
    for message in errors:
        print(message, file=sys.stderr)
    return int(bool(errors))


if __name__ == "__main__":
    sys.exit(main())
