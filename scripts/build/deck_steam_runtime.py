"""Select guest files for the native Steam client and its tML compatibility tool."""

# The guest shell and Valve helpers use the standalone GNU commands. Package
# their aliases directly so the Rust multicall binary and its locales can go.
APPLETS = frozenset("""
    [ arch base64 basename cat chmod chown cp cut date dd df dirname du echo env
    expr false head id install ln ls md5sum mkdir mkfifo mktemp mv nice nohup
    nproc od paste printenv printf pwd readlink realpath rm rmdir seq sha1sum
    sha256sum sha512sum sleep sort stat stty sync tail tee test timeout touch
    tr true truncate tty uname uniq unlink wc whoami
""".split())
COMMANDS = frozenset("""
    Xwayland awk bash cmp curl dash diff egrep fc-list fc-match fgrep find
    flock getconf getent getopt grep gunzip gzip hostname iconv kill ld.so ldd
    locale lscpu lsof mawk pgrep pidof pkill ps python3 python3.14 sed setsid
    sh tar taskset unzip which which.debianutils xargs xdg-mime xdg-open xdpyinfo
    xkbcomp xprop xrandr xset xz zipinfo zstd
""".split())
SHARED = frozenset("""
    X11 alsa ca-certificates common-licenses dbus-1 doc drirc.d droiddeck
    fontconfig fonts gamescope glib-2.0 glvnd ibus icons libdrm libgcrypt20
    libinput libthai licenses luajit-2.1 mime misc openal terminfo vulkan
    xkeyboard-config-2 zoneinfo
""".split())
CURSORS = frozenset("""
    default arrow left_ptr top_left_arrow pointer hand2 text xterm
""".split())
# Python 3.14 in this distribution builds _socket and select into the interpreter.
# Keep isolated startup, socket, selector and exception reporting support for deck_play.py.
PYTHON_MODULES = frozenset("""
    LICENSE.txt __future__.py _collections_abc.py _colorize.py _opcode_metadata.py
    _py_abc.py _py_warnings.py _sitebuiltins.py _weakrefset.py abc.py annotationlib.py
    ast.py codecs.py collections contextlib.py copyreg.py dis.py enum.py functools.py
    genericpath.py importlib io.py keyword.py linecache.py locale.py opcode.py operator.py
    os.py posixpath.py re reprlib.py selectors.py site.py sitecustomize.py socket.py
    stat.py string struct.py textwrap.py token.py tokenize.py traceback.py types.py
    warnings.py weakref.py zipimport.py
""".split())
FONTS = {
    "NotoSans-Regular.ttf", "NotoSans-Bold.ttf", "NotoSansMono-Regular.ttf",
    "NotoSansSymbols2-Regular.ttf", "DejaVuSans.ttf", "DejaVuSansMono.ttf",
}
# Keep GTK 2 and 3, GDK, libglycin, audio, NSS and the Vulkan loader even
# when they are loaded dynamically by the client rather than by Gamescope.
UNUSED_LIBRARIES = (
    "libVkLayer_INTEL_", "libVkLayer_MESA_overlay", "libVkLayer_MESA_screenshot",
    "libabsl_", "libaccountsservice", "libaom.", "libappstream", "libapt-",
    "libarchive.", "libassuan.", "libaudit.", "libavif.", "libblas.", "libbpf.",
    "libbrotlienc.", "libcolord", "libdav1d.", "libdebconfclient.", "libdrm_amdgpu.",
    "libdb-5.", "libde265.", "libext2fs.", "libfftw", "libflatpak", "libfuse",
    "libfyaml.", "libgav1.", "libgfortran.", "libgirepository", "libgomp.", "libgpgme.",
    "libheif.", "libhwy", "libisl.", "libjxl", "liblapack.", "liblua5.", "liblua.so.",
    "libksba.", "libmagic.", "libmalcontent", "libmpc.", "libmpfr.", "libostree-",
    "libpam", "libpolkit-", "libsemanage.", "libsepol.", "libstemmer.", "libwebrtc-",
    "libwlroots-", "libXaw", "libxmlb.", "libyuv.",
)


def keep_library(parts):
    name = parts[0]
    if name == "gconv" and len(parts) > 1:
        return parts[1].startswith(("gconv-modules", "UTF-", "ISO8859-", "CP125",
                                    "BIG5", "GB", "libGB.", "EUC-CN."))
    if name == "spa-0.2" and len(parts) > 1:
        return parts[1] in {"support", "alsa", "audioconvert", "audiomixer", "libspa.so"}
    if name in {"blas", "girepository-1.0", "lapack", "libheif", "perl-base",
                "pkgconfig", "sasl2", "security", "tc", "vdpau"} or "printbackends" in parts:
        return False
    return not name.startswith(UNUSED_LIBRARIES)


def keep_resource(parts):
    group = parts[0]
    if group not in SHARED:
        return False
    if group == "doc":
        return len(parts) <= 2 or parts[-1] == "copyright"
    if group == "icons" and len(parts) > 1:
        return (parts[1] == "Adwaita" and
                (len(parts) == 2 or parts[2] in {"index.theme", "cursor.theme"} or
                 (parts[2] == "cursors" and (len(parts) == 3 or parts[-1] in CURSORS))))
    if group == "fonts" and parts[-1].endswith(".ttf"):
        return parts[-1] in FONTS
    if group == "mime":
        return len(parts) <= 2 and parts[-1] != "packages"
    if group == "misc":
        return len(parts) == 1 or parts[-1] == "pci.ids"
    if group == "vulkan":
        return "explicit_layer.d" not in parts
    if group == "gamescope":
        return "looks" not in parts
    return True


def keep_steam_file(path):
    parts = path.parts
    if len(parts) < 2:
        return True
    if parts[0] in {"root", "home", "tmp"}:
        return parts == ("home", "user")
    if parts[0] == "etc":
        if parts[1] == "alternatives" and len(parts) > 2:
            return parts[2] in {"awk", "which", "x-cursor-theme"}
        return not parts[1].startswith("rc") and parts[1] not in {
            "apt", "dpkg", "init.d", "pam.d", "rmt", "security", "systemd",
            "shadow", "shadow-", "gshadow", "gshadow-", "passwd-", "group-", ".pwd.lock",
        }
    if parts[0] == "var":
        return len(parts) == 2 or parts[1:3] in {("lib", "xkb"), ("lib", "dbus"), ("lib", "droiddeck")}
    if parts[0] != "usr":
        return True
    if parts[1] in {"libexec", "games", "include", "src"}:
        return False
    if len(parts) == 2:
        return True
    name = parts[2]
    if parts[1] == "bin":
        return name in COMMANDS or name in APPLETS or (name.startswith("gnu") and name[3:] in APPLETS)
    if parts[1] == "sbin":
        return name in {"ldconfig", "killall5"}
    if parts[1] == "local":
        return name in {"bin", "lib"} and len(parts) == 3
    if parts[1] == "share":
        return keep_resource(parts[2:])
    if parts[1] != "lib":
        return True
    if name == "aarch64-linux-gnu" and len(parts) > 3:
        return keep_library(parts[3:])
    if name == "locale":
        # DeckGuest sets LANG=C.UTF-8 and selects Steam's UI language separately.
        return len(parts) == 3 or parts[3] == "C.utf8"
    if name == "python3.14" and len(parts) > 3:
        if parts[3] == "lib-dynload":
            # Python uses this directory to locate exec_prefix, even with built-in modules.
            return len(parts) == 4
        if parts[3] == "encodings":
            return len(parts) == 4 or parts[4] in {
                "__init__.py", "aliases.py", "ascii.py", "latin_1.py", "utf_8.py", "utf_8_sig.py",
            }
        return parts[3] in PYTHON_MODULES
    return name in {"X11", "aarch64-linux-gnu", "dbus-1.0", "ld-linux-aarch64.so.1",
                    "libVkLayer_FROG_gamescope_wsi_aarch64.so", "os-release", "os-release.distrib",
                    "python3.14", "ssl", "udev", "xorg"}
