"""Rebuild the API 28+ crypto shim from dotnet/runtime v10.0.16 and the Android NDK."""
import argparse
import hashlib
import os
from pathlib import Path
import platform
import subprocess
import tempfile

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("runtime_source", type=Path)
parser.add_argument("ndk", type=Path)
targets = {"arm64-v8a": "aarch64-linux-android28", "armeabi-v7a": "armv7a-linux-androideabi28"}
parser.add_argument("--abi", choices=targets, default="arm64-v8a")
parser.add_argument("--output-dir", type=Path, help="Directory for the compiled shared library")
args = parser.parse_args()
native = args.runtime_source.resolve() / "src/native"
library = "libSystem.Security.Cryptography.Native.Android.so"
repo = Path(__file__).resolve().parents[2]
output_dir = args.output_dir or (repo / "android/app/src/main/assets/runtime" if args.abi == "arm64-v8a"
                                 else repo / "build" / args.abi / "runtime")
destination = output_dir / library
sources = native / "libs/System.Security.Cryptography.Native.Android"
host = {"Windows": "windows", "Linux": "linux", "Darwin": "darwin"}[platform.system()]
clang = args.ndk.resolve() / f"toolchains/llvm/prebuilt/{host}-x86_64/bin" / ("clang.exe" if os.name == "nt" else "clang")
jni = (sources / "pal_jni.c").read_text(encoding="utf-8")
if hashlib.sha256(jni.encode()).hexdigest() != "318d0b1ae821dd4807e9b776806d6dbe8a8c004cc145a3622d2684600a083248":
    raise ValueError("Expected pal_jni.c from dotnet/runtime v10.0.16")
# Public SNI and handshake-session APIs exist throughout the app's supported API range.
start = jni.index("    g_ConscryptOpenSSLEngineImplClass = GetOptionalClassGRef")
end = jni.index("\n    }", start) + len("\n    }")
with tempfile.TemporaryDirectory() as temporary:
    build = Path(temporary)
    (build / "pal_jni.c").write_text(jni[:start] + jni[end:], encoding="utf-8")
    (build / "pal_config.h").write_text("#define HAVE_BUILTIN_MUL_OVERFLOW 1\n", encoding="ascii")
    files = [p for p in sorted(sources.glob("*.c")) if p.name != "pal_jni.c"]
    subprocess.run([clang, f"--target={targets[args.abi]}", "-shared", "-fPIC", "-O2", "-DNDEBUG",
                    "-DTARGET_ANDROID", "-DTARGET_UNIX", "-fvisibility=hidden", "-Wl,-z,defs", "-Wl,-z,max-page-size=16384",
                    f"-Wl,-soname,{library}", "-Wl,-s", "-I", build, "-I", sources,
                    "-I", native / "libs/Common", "-I", native, *files, build / "pal_jni.c",
                    "-llog", "-o", build / library], check=True)
    destination.parent.mkdir(parents=True, exist_ok=True)
    destination.write_bytes((build / library).read_bytes())
print(destination)
