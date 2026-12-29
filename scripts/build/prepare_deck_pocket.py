"""Stage a local Deck Pocket ARM64 distribution for the optional Steam client."""
import argparse
import hashlib
import io
import lzma
import shutil
import subprocess
import tarfile
import tempfile
from contextlib import contextmanager
from pathlib import Path, PurePosixPath

from deck_steam_runtime import APPLETS, keep_steam_file

ROOT = Path(__file__).resolve().parents[2]
LIBRARIES = (
    "deck_glibc_loader", "droiddeckwayland",
    "ffi", "wayland-server",
)
ASSETS = ("wayland/keymap.xkb", "steam/libddnatv-hook.so", "steam/libdeck_sysv.so",
          "steam/steam-lsof")
LOCALES = ("c.", "en_", "ru_", "es_", "pt_", "zh_")
LIBDIR = "usr/lib/aarch64-linux-gnu"
ICD_DIR = "usr/share/vulkan/icd.d"
GALLIUM = "libgallium-26.0.8.so"
ZINK_LIBRARIES = (GALLIUM, "libGLX_mesa.so.0.0.0", "libEGL_mesa.so.0.0.0",
                  "libgbm.so.1.0.0", "gbm/dri_gbm.so", "dri/libdril_dri.so")


# Keep mobile, virtual and software drivers. Drop each unused desktop ICD as a pair.
DESKTOP_DRIVERS = ("asahi", "intel", "nouveau")
OMITTED_FILES = {
    "usr/bin/7z", "usr/bin/7za", "usr/bin/7zr", "usr/bin/p7zip",
    "usr/bin/strace", "usr/bin/strace-log-merge", "var/lib/dpkg/status-old",
    *(f"{LIBDIR}/libvulkan_{driver}.so" for driver in DESKTOP_DRIVERS),
    *(f"{ICD_DIR}/{driver}_icd.json" for driver in DESKTOP_DRIVERS),
}
OMITTED_TREES = (
    "usr/lib/7zip", "usr/libexec/gcc", "var/cache/debconf", "var/lib/dpkg/info",
    "usr/share/fish", "usr/share/zsh",
)
# DeckGuest exposes /system/fonts to Fontconfig for emoji and additional scripts.
NOTO_FAMILIES = {
    "NotoSans", "NotoSerif", "NotoMono", "NotoSansMono", "NotoSansMath",
    "NotoSansSymbols", "NotoSansSymbols2",
}


def retain_zink(path):
    """The APK supplies the only Vulkan ICD. Keep the Linux loader and replace the Mesa GL stack."""
    if str(path.parent) == ICD_DIR:
        return False
    if not path.is_relative_to(LIBDIR):
        return True
    relative = str(path.relative_to(LIBDIR))
    if relative.startswith("dri/"):
        return relative == "dri/zink_dri.so"
    if relative.startswith("libvulkan_"):
        return False
    return relative not in ZINK_LIBRARIES and not relative.startswith(("libLLVM", "libgallium-"))


def add_zink(archive, directory):
    size = 0
    for entry in ZINK_LIBRARIES:
        path = directory / entry
        if path.is_symlink() or not path.is_file() or not 64 <= path.stat().st_size <= (64 << 20):
            raise ValueError(f"Missing or invalid Mesa library: {entry}")
        data = path.read_bytes()
        if (not data.startswith(b"\x7fELF\x02\x01") or data[16:20] != b"\x03\0\xb7\0"
                or b"libLLVM" in data or (entry == GALLIUM and b"zink" not in data)):
            raise ValueError(f"Expected an ARM64 shared library without LLVM: {entry}")
        info = tarfile.TarInfo(f"./{LIBDIR}/{entry}")
        info.mode = 0o755
        info.size = len(data)
        archive.addfile(info, io.BytesIO(data))
        size += len(data)
    return size


def retain(name):
    path = PurePosixPath(name)
    if path.is_absolute() or ".." in path.parts:
        raise ValueError(f"Unexpected root path {name}")
    if any(part.lower().startswith(("box64", "libbox64", "fex", "libfex"))
           for part in path.parts):
        return False
    if path.parts[:3] == ("usr", "lib", "locale") and len(path.parts) > 3:
        if path.parts[3].lower().startswith(("locale-archive", "c.utf", "c.utf-8")):
            return True
        return path.parts[3].lower().startswith(LOCALES)
    if path.is_relative_to("usr/share/fonts/truetype/noto") and path.suffix == ".ttf":
        return path.stem.split("-")[0] in NOTO_FAMILIES
    if len(path.parts) >= 3 and path.parts[:2] == ("usr", "lib") and path.parts[2].startswith("python3"):
        if "__pycache__" in path.parts or path.parts[3:4] == ("test",):
            return False
    return str(path) not in OMITTED_FILES and not any(path.is_relative_to(tree) for tree in OMITTED_TREES)


class Parts(io.RawIOBase):
    def __init__(self, paths):
        self.paths = iter(paths)
        self.current = None

    def readable(self):
        return True

    def readinto(self, data):
        while True:
            if self.current is None:
                path = next(self.paths, None)
                if not path:
                    return 0
                self.current = path.open("rb")
            count = self.current.readinto(data)
            if count:
                return count
            self.current.close()
            self.current = None

    def close(self):
        if self.current:
            self.current.close()
        super().close()


def select_member(member):
    if not retain(member.name) or not (member.isfile() or member.isdir() or member.issym()):
        return False
    path = PurePosixPath(member.name)
    if not retain_zink(path) or not keep_steam_file(path):
        return False
    if member.issym() and path.parts[:2] == ("usr", "bin") and path.name in APPLETS:
        member.linkname = "gnu" + path.name
    return True


@contextmanager
def compressed_runtime(output):
    # The ARM64 branch filter improves compression without increasing the decoder dictionary.
    xz = shutil.which("xz")
    if not xz and (git := shutil.which("git")):
        xz = Path(git).resolve().parents[1] / "mingw64/bin/xz.exe"
    if not xz or not Path(xz).is_file():
        raise FileNotFoundError("Add XZ Utils with --arm64 support to PATH")
    command = [str(xz), "-T1", "--arm64", "--lzma2=preset=9e,dict=2MiB", "-c"]
    with output.open("wb") as packed, subprocess.Popen(command, stdin=subprocess.PIPE, stdout=packed) as proc:
        with proc.stdin as stream:
            yield stream
        if proc.wait():
            raise subprocess.CalledProcessError(proc.returncode, command)


def repack(parts, output, zink):
    required = {"usr/bin/Xwayland", "usr/bin/bash", "usr/bin/python3", "usr/bin/gnuenv",
                "usr/bin/gnudirname", "usr/bin/lsof", "usr/bin/taskset", "usr/bin/xkbcomp",
                "etc/passwd", "etc/group", "usr/lib/locale/C.utf8/LC_CTYPE",
                f"{LIBDIR}/libc.so.6", f"{LIBDIR}/libvulkan.so.1",
                "usr/share/fonts/truetype/noto/NotoSans-Regular.ttf"}
    size = 0
    required.update(f"usr/bin/{prefix}{name}" for name in APPLETS for prefix in ("", "gnu"))
    required.update({"usr/bin/python3.14", "usr/lib/python3.14/socket.py",
                     "usr/lib/python3.14/lib-dynload", "usr/lib/python3.14/encodings/utf_8.py"})
    required.update(f"{LIBDIR}/{name}" for name in (
        "libGLX_mesa.so.0", "libEGL_mesa.so.0", "libgbm.so.1", "dri/zink_dri.so"))
    with Parts(parts) as chunks, lzma.open(chunks) as src, compressed_runtime(output) as dest:
        with tarfile.open(fileobj=src, mode="r|", bufsize=131072) as old, \
             tarfile.open(fileobj=dest, mode="w|", bufsize=131072) as new:
            for member in old:
                if not select_member(member):
                    continue
                path = PurePosixPath(member.name)
                required.discard(str(path))
                member.mtime = member.uid = member.gid = 0
                member.uname = member.gname = ""
                member.pax_headers = {}
                size += member.size
                new.addfile(member, old.extractfile(member) if member.isfile() else None)
            size += add_zink(new, zink)
        while src.read(131072):
            pass
    if required:
        raise ValueError(f"Incomplete Gamescope root: {sorted(required)}")
    print(f"Runtime: {size / 2**20:.2f} MiB expanded, {output.stat().st_size / 2**20:.2f} MiB packed")


def install_tool(tool):
    tool.mkdir(parents=True, exist_ok=True)
    (tool / "launch").write_bytes(Path(__file__).with_name("deck_play.py").read_bytes().replace(b"\r\n", b"\n"))
    (tool / "toolmanifest.vdf").write_text(
        '"manifest" { "version" "2" "commandline" "/launch %verb%" "use_tool_subprocess_reaper" "1" }',
        encoding="ascii")
    (tool / "compatibilitytool.vdf").write_text(
        '"compatibilitytools" { "compat_tools" { "tml-pocket-arm64" { "install_path" "." '
        '"display_name" "tML Pocket ARM64" "from_oslist" "linux" "to_oslist" "linux" } } }',
        encoding="ascii")


def install_steam_api(source, target):
    """Use the developer-supplied Android Steamworks redistributable, never the game's x64 library."""
    payload = source.read_bytes()
    if hashlib.sha256(payload).hexdigest() != "ee573a79ad0bf0fa4e6530fa35a4e2911e9f473141a7580b83a3d79fd1679646":
        raise ValueError("Expected the tested Android ARM64 Steamworks 1.64 redistributable")
    (target / "libsteam_api.so").write_bytes(payload)


def prepare_download(deck, zink):
    parts = sorted((deck / "app/src/main/assets/runtime").glob("gamescope-*.pack"))
    if not parts or any(p.name != f"gamescope-{i:03}.pack" for i, p in enumerate(parts)):
        raise ValueError("Expected consecutive Gamescope runtime parts")
    out = ROOT / "build/deck-delivery"
    out.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=out) as tmp:
        archive = Path(tmp) / "runtime.tar.xz"
        repack(parts, archive, zink)
        with archive.open("rb") as fp:
            digest = hashlib.file_digest(fp, "sha256").hexdigest()
        target = out / f"gamescope-{digest[:16]}.tar.xz"
        if target.exists():
            with target.open("rb") as fp:
                if hashlib.file_digest(fp, "sha256").hexdigest() != digest:
                    raise ValueError("Existing download has a different digest")
        else:
            archive.replace(target)
        print(f"{target.name} {target.stat().st_size} bytes SHA256 {digest}")
        return target


BRIDGE_LIBS = ("libvkbridge_server.so", "libvulkan_droidbridge.so")
BRIDGE_NOTICES = ("MaliBridge-LICENSE.txt", "MaliBridge-NOTICE.txt")


def stage_bridge(source, stage, lib):
    for name in BRIDGE_LIBS:
        data = (source / name).read_bytes()
        if (not data.startswith(b"\x7fELF\x02\x01") or data[16:20] != b"\x03\0\xb7\0"
                or (b"/system/bin/linker64" if name == BRIDGE_LIBS[0] else b"vk_icdGetInstanceProcAddr") not in data):
            raise ValueError(f"Invalid ARM64 Vulkan bridge component: {name}")
        shutil.copyfile(source / name, stage / lib / name)
    for name in BRIDGE_NOTICES:
        shutil.copyfile(source / name, stage / "assets/steam" / name)


def prepare(deck, steam_api=None):
    main = deck / "app/src/main"
    assets = main / "assets"
    out = ROOT / "build/deck-pocket-zink"
    out.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=out) as tmp:
        stage = Path(tmp)
        for name in ASSETS:
            dest = stage / "assets" / name
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(assets / name, dest)
        install_tool(stage / "assets/steam/tool")
        wrapper = Path(__file__).with_name("deck_taskset.sh").read_text(encoding="ascii")
        (stage / "assets/steam/taskset").write_text(wrapper, encoding="ascii", newline="\n")
        lib = Path("jniLibs/arm64-v8a")
        (stage / lib).mkdir(parents=True)
        stage_bridge(ROOT / "build/deck-bridge", stage, lib)
        if steam_api:
            install_steam_api(steam_api, stage / lib)
        for name in LIBRARIES:
            filename = lib / f"lib{name}.so"
            shutil.copyfile(main / filename, stage / filename)
        binaries = deck / "app/build/intermediates/stripped_native_libs"
        runner = next(iter(sorted(binaries.glob("*/**/arm64-v8a/libddexec.so"))), None)
        if not runner:
            raise ValueError("Build the local Deck Pocket ARM64 app first (missing libddexec.so)")
        shutil.copyfile(runner, stage / lib / runner.name)
        shutil.copyfile(deck / "LICENSE", stage / "assets/steam/Deck-Pocket-LICENSE.txt")
        for folder in ("assets", "jniLibs"):
            target = out / folder
            if target.exists():
                if target.resolve().parent != out.resolve():
                    raise ValueError("Unexpected generated output directory")
                shutil.rmtree(target)
            (stage / folder).replace(target)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("deck", type=Path)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--zink", type=Path, help="Only build the separate downloadable runtime using Zink Mesa libraries")
    mode.add_argument("--steam-api", type=Path, help="Android ARM64 Steamworks SDK libsteam_api.so")
    args = parser.parse_args()
    if args.zink:
        prepare_download(args.deck, args.zink)
    else:
        prepare(args.deck, args.steam_api)
