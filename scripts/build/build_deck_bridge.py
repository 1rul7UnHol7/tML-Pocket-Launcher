"""Build both ends of the Deck system Vulkan bridge from one MaliBridge checkout."""
import argparse
import os
from pathlib import Path
import shutil
import subprocess


def build(source, ndk, zig, output):
    source = source.resolve()
    output = output.resolve()
    output.mkdir(parents=True, exist_ok=True)
    suffix = ".exe" if os.name == "nt" else ""
    compiler = next((ndk / "toolchains/llvm/prebuilt").glob(f"*/bin/clang{suffix}"))
    common = ["-O2", "-g0", "-Ithird_party/Vulkan-Headers-1.4.341/include",
              "-Icommon", "-Icommon/gen", "-Wl,-z,max-page-size=16384"]
    shared = ["common/vkb_wire.c", "common/vkb_caps.c", "common/gen/vkb_gen_structs.c"]
    guest = [str(zig.resolve()), "cc", "-target", "aarch64-linux-gnu.2.34"]

    def compile_side(side, flags, name, libs):
        sources = sorted(p.relative_to(source).as_posix() for p in (source / side).glob("*.c"))
        subprocess.run([*flags, *common, f"-I{side}", "-Wl,--no-undefined", "-o", output / name,
                        *sources, *shared, f"common/gen/vkb_gen_{side}.c", "-ldl", *libs],
                       cwd=source, check=True)

    revision = subprocess.check_output(["git", "rev-parse", "--short", "HEAD"], cwd=source, text=True).strip()
    compile_side("server", [compiler.resolve(), "--target=aarch64-linux-android26", "-fPIE", "-pie",
                            f'-DVKB_GIT="{revision}"'],
                 "libvkbridge_server.so", ["-llog", "-lm"])
    compile_side("client", [*guest, "-shared", "-fPIC", "-fvisibility=hidden", "-DVKB_CLIENT",
                            "-Iclient/compat", "-pthread", "-Wl,-z,nodelete",
                            "-Wl,-soname,libvulkan_droidbridge.so"], "libvulkan_droidbridge.so", [])
    subprocess.run([*guest, *common, "-Itests", "tests/smoke.c", "-ldl", "-o", output / "smoke"],
                   cwd=source, check=True)
    for binary in ("libvkbridge_server.so", "libvulkan_droidbridge.so", "smoke"):
        subprocess.run([compiler.with_name(f"llvm-strip{suffix}"), "--strip-unneeded", output / binary],
                       check=True)
    for name in ("LICENSE", "NOTICE"):
        shutil.copyfile(source / name, output / f"MaliBridge-{name}.txt")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("ndk", type=Path)
    parser.add_argument("zig", type=Path)
    parser.add_argument("--output", type=Path, default=Path("build/deck-bridge"))
    args = parser.parse_args()
    build(args.source, args.ndk, args.zig, args.output)
