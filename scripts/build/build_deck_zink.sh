#!/usr/bin/env bash
# Build the matching Linux/glibc Mesa frontends for Deck Pocket's existing Turnip ICD.
set -euo pipefail

archive=$(realpath "${1:?Mesa 26.0.8 tar.xz required}")
patches=$(realpath "${2:?DroidDeck tools/ubuntu/patches/mesa directory required}")
sysroot=$(realpath "${3:?ARM64 development sysroot required}")
output=$(realpath -m "${4:?Output directory required}")
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
cp "$archive" "$work/mesa.tar.xz"
echo "caf1c0061a68e88dfa74967a7e780c0e85d65b6c4e334cd69095a5dc54ad78bc  $work/mesa.tar.xz" | sha256sum -c -
tar -xf "$work/mesa.tar.xz" -C "$work"
cd "$work/mesa-26.0.8"
for number in 0004 0005 0006; do
    patch -p1 --batch --forward < "$patches"/"$number"-zink-*.patch
done

libdir=lib/aarch64-linux-gnu
cat > "$work/arm64.ini" <<EOF
[binaries]
c = 'aarch64-linux-gnu-gcc'
cpp = 'aarch64-linux-gnu-g++'
ar = 'aarch64-linux-gnu-ar'
strip = 'aarch64-linux-gnu-strip'
pkg-config = 'pkg-config'

[properties]
needs_exe_wrapper = true
sys_root = '$sysroot'
pkg_config_libdir = ['$sysroot/usr/$libdir/pkgconfig', '$sysroot/usr/share/pkgconfig']

[built-in options]
c_link_args = ['-Wl,-rpath-link,$sysroot/usr/$libdir']
cpp_link_args = ['-Wl,-rpath-link,$sysroot/usr/$libdir']

[host_machine]
system = 'linux'
cpu_family = 'aarch64'
cpu = 'aarch64'
endian = 'little'
EOF
meson setup out --cross-file "$work/arm64.ini" --prefix=/usr --libdir="$libdir" \
    --buildtype=minsize --strip --wrap-mode=nofallback -Db_ndebug=true \
    -Dplatforms=x11,wayland -Dgallium-drivers=zink -Dvulkan-drivers= \
    -Dllvm=disabled -Dglvnd=enabled -Dglx=dri -Degl=enabled -Dgbm=enabled \
    -Dgallium-va=disabled -Dvideo-codecs= -Dbuild-tests=false
ninja -C out -j "${JOBS:-4}"
DESTDIR="$work/stage" meson install -C out --no-rebuild
cd "$work/stage/usr/$libdir"
mkdir -p "$output"
for entry in libgallium-26.0.8.so libEGL_mesa.so.0.0.0 libGLX_mesa.so.0.0.0 libgbm.so.1.0.0 gbm/dri_gbm.so dri/libdril_dri.so; do
    aarch64-linux-gnu-readelf -h "$entry" | grep -q 'Machine:.*AArch64'
    if aarch64-linux-gnu-readelf -d "$entry" | grep -E 'libLLVM|RPATH|RUNPATH'; then
        echo "Unexpected dependency or search path in $entry" >&2
        exit 1
    fi
    install -Dm755 "$entry" "$output/$entry"
done
