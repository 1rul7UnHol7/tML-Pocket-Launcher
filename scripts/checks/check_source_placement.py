"""Validate repository source roots and Kotlin ownership, including untracked source files."""
from collections import defaultdict
from pathlib import Path
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

from check_feature_boundaries import NON_CODE, REFERENCE, under
from check_managed_layout import project_errors, source_errors

ROOT = Path(__file__).resolve().parents[2]
ANDROID = Path("android/app/src")
JAVA_SOURCE_SETS = {
    "main", "debug", "release", "test", "testDebug", "testRelease", "androidTest", "androidTestDebug",
}
CRATES = Path("android/native/perf-rs/crates")
APP = "app.com.tmlpocket"
LAUNCHER = APP + ".feature.launcher"
# Keep existing Android host callbacks explicit. Do not permit other platform files to import screens.
HOST_CALLBACKS = {
    "core/platform/AndroidBridge.kt", "feature/game/ControlProperties.kt",
    "feature/game/ControlPropertiesActivity.kt", "feature/game/GameHostActivity.kt",
    "feature/game/GameOverlay.kt", "feature/game/ModReloadOverlay.kt",
}
# JNI callbacks, activity handoff and game overlays still cross these precise boundaries.
EXISTING_PAIRS = {
    ("core.platform", "core.runtime"), ("core.platform", "feature.game"),
    ("core.platform", "feature.launcher"), ("feature.game", "feature.launcher"),
}
SHARED = ("core/config", "core/localization", "core/ui")
MODULES = {
    "core": {"config", "localization", "platform", "runtime", "ui"},
    "feature": {"files", "game", "installation", "launcher", "mods", "patches", "releases",
                "renderers", "settings", "stores"},
}
OWNER = {
    "EngineEffectsConfig": "core/config", "PerfCustomConfig": "core/config",
    "DotnetRuntime": "core/config", "LauncherStrings": "core/localization",
    "LauncherColors": "core/ui", "LauncherSettings": "feature/settings",
    "LauncherAppIcon": "feature/settings", "LauncherStateWriter": "feature/launcher/protocol",
    "RequestRoute": "feature/launcher/requests", "LauncherController": "feature/launcher",
    "MainActivity": "feature/launcher/ui", "RustUiBridge": "feature/launcher/ui",
}


def source_root_error(path):
    parts = path.parts
    if parts[0] == "external":
        if path.suffix in (".cs", ".csproj"):
            return "edit patch sources in their own Git checkout, outside the launcher index"
        return None
    if path.suffix in (".c", ".cc", ".cpp", ".h", ".hpp", ".cmake") and (
        parts[:2] != ("android", "native") or len(parts) < 4 or
        parts[2] not in {"cmake", "dotnethost", "include", "launcher-ui", "mobile-terraria", "src", "turnip"}
    ):
        return "choose the owning native target under android/native"
    if path.suffix in (".ps1", ".py", ".cjs", ".mjs", ".sh") and not (
        (parts[0] == "scripts" and len(parts) > 2 and parts[1] in {"build", "checks", "design", "website"})
        or path.as_posix() == "plugins/BossEffects/package.py"
    ):
        return "place tools in scripts/build, checks, design or website"
    if path.suffix == ".csproj" and not (parts[0] == "managed" or parts[:2] in (
            ("scripts", "checks"), ("scripts", "build"))):
        return "register projects in managed or use the build/checks tool directories"
    if path.suffix == ".cs" and parts[0] == "plugins" and parts[:2] != ("plugins", "BossEffects"):
        return "register the plugin with its packaging script"
    if path.suffix in (".kt", ".java"):
        if (parts[:3] != ANDROID.parts or len(parts) < 7
                or parts[3] not in JAVA_SOURCE_SETS or parts[4] != "java"):
            return "put Android sources in android/app/src/<sourceSet>/java/<package> and JVM tests in src/test/java"
    if path.suffix == ".rs":
        if parts[:4] != CRATES.parts or not (
            parts[5:] == ("build.rs",) or
            (len(parts) >= 7 and parts[5] in ("src", "tests", "benches", "examples"))
        ):
            return "put Rust sources under the owning android/native/perf-rs/crates/<crate>/src or test target"
    if path.suffix == ".cs" and not any(path.is_relative_to(p) for p in (
        "managed", "scripts/checks", "scripts/build", "plugins",
    )):
        return "use the owning managed project, plugin or executable under scripts/checks or scripts/build"
    return None


def android_errors(path, text, edges=None):
    source_set = path.parts[3]
    relative = Path(*path.parts[5:])
    code = NON_CODE.sub(lambda m: " " + "\n" * m[0].count("\n"), text)
    declared = re.search(r"(?m)^[ \t]*package[ \t]+([\w.]+)", code)
    if not declared or declared[1] != ".".join(relative.parent.parts):
        yield "package must match its directory exactly, including case"
        return
    if "com.example.fnatemplate" in text:
        yield "remove the template namespace"
    if not under(declared[1], APP):
        if path.suffix == ".kt" and not under(declared[1], "dev.tmod.studio"):
            yield "put launcher Kotlin under app.com.tmlpocket or Studio code under dev.tmod.studio"
        return
    local = Path(*relative.parts[3:])
    folder = local.parent.as_posix()
    if len(local.parts) < 3 or local.parts[1] not in MODULES.get(local.parts[0], set()):
        yield "choose a registered core or feature owner in skills/project-source-placement/SKILL.md"
        return
    is_test = source_set.startswith(("test", "androidTest"))
    stem = local.stem.removesuffix("Test") if is_test else local.stem
    expected = OWNER.get(stem)
    if local.parts[:2] == ("feature", "launcher") and stem.endswith(("Actions", "Action")):
        expected = "feature/launcher/actions"
    if local.parts[:2] == ("feature", "launcher") and stem.endswith("Requests"):
        expected = "feature/launcher/requests"
    if expected and folder != expected:
        yield f"{stem} belongs under {expected}"
    if is_test:
        return
    if re.search(r"(?m)^\s*import\s+(?:org\.junit|kotlin\.test)\.", code) or local.stem.endswith("Test"):
        yield "move tests to src/test/java or src/androidTest/java using the same package"
    code = code[:declared.start()] + code[declared.end():]
    owner = "/".join(local.parts[:2])
    package = "/".join(local.parts[:3])
    for match in REFERENCE.finditer(code):
        name = match[0]
        if edges is not None and under(name, APP):
            target = name.split(".")[3:5]
            if len(target) == 2 and target[1] in MODULES.get(target[0], set()):
                edges[(owner.replace("/", "."), ".".join(target))].add(path)
        if owner in SHARED and under(name, APP + ".feature"):
            yield f"{folder} must not depend on {name}"
        if under(name, LAUNCHER) and not under(declared[1], LAUNCHER) and local.as_posix() not in HOST_CALLBACKS:
            yield f"{name} creates a reverse dependency on the launcher"
        if package == "feature/launcher/requests" and any(under(name, p) for p in (
            LAUNCHER + ".ui", LAUNCHER + ".actions", "android.app.Activity", "androidx.compose",
        )):
            yield f"background requests cannot depend on {name}"
        if package == "feature/launcher/protocol" and (
            under(name, "android") or under(name, "androidx") or
            (under(name, APP) and not under(name, LAUNCHER + ".protocol"))
        ):
            yield f"keep wire encoding independent of {name}"


def check_tree(root, files):
    edges = defaultdict(set)
    projects = {p.attrib["Path"] for p in ET.parse(root / "MobileLauncher.slnx").iter("Project")}
    # A deleted or ignored manifest cannot build new code in a fresh checkout.
    files = [path for path in files if (root / path).is_file()]
    managed_roots = {path.parent for path in files if path.suffix == ".csproj"}
    crate_roots = {path.parent for path in files if path.name == "Cargo.toml"}
    for path in files:
        file = root / path
        problem = source_root_error(path)
        if problem:
            yield f"{path}: {problem}"
        elif path.suffix in (".kt", ".java") and path.is_relative_to(ANDROID):
            for message in android_errors(path, file.read_text(encoding="utf-8-sig"), edges):
                yield f"{path}: {message}"
            if path.parts[3] in ("test", "androidTest") and path.name.endswith(("Test.kt", "Test.java")):
                owner = root / ANDROID / "main" / Path(*path.parts[4:-1])
                if not owner.is_dir():
                    yield f"{path}: mirror an existing production package under src/main/java"
        elif path.suffix == ".rs" and path.is_relative_to(CRATES):
            if Path(*path.parts[:5]) not in crate_roots:
                yield f"{path}: no Cargo.toml in the owning crate"
        elif path.suffix == ".cs" and path.parts[0] in ("managed", "scripts"):
            if not any(parent in managed_roots for parent in path.parents):
                yield f"{path}: place source under its owning .csproj"
            if path.parts[0] == "managed":
                for message in source_errors(path, file.read_text(encoding="utf-8-sig")):
                    yield f"{path}: {message}"
        elif path.suffix == ".csproj" and path.parts[0] == "managed":
            if path.as_posix() not in projects:
                yield f"{path}: register the managed project in MobileLauncher.slnx"
            for message in project_errors(path, file.read_text(encoding="utf-8-sig")):
                yield f"{path}: {message}"
    for (left, right), sources in sorted(edges.items()):
        reverse = edges.get((right, left))
        if left < right and reverse and (left, right) not in EXISTING_PAIRS:
            yield f"New two-way dependency {left} <-> {right} in {min(sources)} and {min(reverse)}"


def main():
    files = subprocess.check_output(
        ["git", "ls-files", "-z", "--cached", "--others", "--exclude-standard"], cwd=ROOT
    ).decode("utf-8").split("\0")
    errors = list(check_tree(ROOT, (Path(p) for p in files if p)))
    for message in errors:
        print(message, file=sys.stderr)
    return int(bool(errors))


if __name__ == "__main__":
    sys.exit(main())
