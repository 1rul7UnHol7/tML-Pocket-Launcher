"""Exercise the Deck compatibility tool without starting Steam or a game."""
import io
import os
from pathlib import Path, PurePosixPath
import shutil
import subprocess
import sys
import tarfile
import tempfile
import unittest
from unittest.mock import mock_open, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "build"))
import deck_play
import build_deck_bridge as bridge
import prepare_deck_pocket as pack


class DeckPocketTest(unittest.TestCase):
    def test_bridge_patch_leaves_checkout_untouched_and_rejects_drift(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            original = root / "server/server_memory.c"
            original.parent.mkdir()
            original.write_bytes(b"unrelated version\n")
            work = root / "work"
            work.mkdir()
            with self.assertRaisesRegex(RuntimeError, "Cannot apply the Steam AHB patch"):
                bridge.steam_memory_source(root, work)
            self.assertEqual(original.read_bytes(), b"unrelated version\n")

    def test_only_main_webhelper_gets_graphics_arguments(self):
        bash = shutil.which("bash")
        if os.name == "nt":
            bash = Path(shutil.which("git")).parents[1] / "bin/bash.exe"
        if not bash or not Path(bash).is_file():
            self.skipTest("Bash unavailable")
        wrapper = Path(pack.__file__).with_name("deck_taskset.sh")
        helper = "/usr/bin/bash" if os.name == "nt" else str(bash)
        env = dict(os.environ, DD_STEAM_WEBHELPER=helper, VKBRIDGE_HIDE_EXTS="VK_OTHER")

        def invoke(*args):
            cmd = [bash, wrapper, "1", helper, "-c", 'printf "%s\\n" "$VKBRIDGE_HIDE_EXTS" "$@"', "helper", *args]
            return subprocess.check_output(cmd, text=True, env=env).splitlines()

        main = invoke("argument with spaces")
        self.assertEqual(main[0].split(","), [
            "VK_OTHER", "VK_KHR_imageless_framebuffer", "VK_EXT_extended_dynamic_state",
            "VK_EXT_extended_dynamic_state2", "VK_EXT_vertex_input_dynamic_state",
        ])
        self.assertEqual(main[1], "argument with spaces")
        self.assertEqual(main.count("--use-angle=vulkan"), 1)
        self.assertEqual(invoke("--type=renderer", "arg"), ["VK_OTHER", "--type=renderer", "arg"])

    def test_tool_accepts_only_tml_and_forwards_no_arguments(self):
        with (
            patch("builtins.open", mock_open(read_data="session")),
            patch.object(deck_play.socket, "AF_UNIX", 1, create=True),
            patch.object(deck_play.socket, "socket") as create,
        ):
            peer = create.return_value.__enter__.return_value
            peer.recv.return_value = b"A"
            args = ["waitforexitandrun", "--", "/game/start-tModLoader.sh", "-config", "ignored"]
            self.assertEqual(deck_play.main(args, {"SteamAppId": "1281930"}), 0)
            peer.connect.assert_called_once_with("\0tml-play-session")
            peer.sendall.assert_called_once_with(b"TML1 1281930 session\n")
            peer.recv.return_value = b""
            self.assertNotEqual(deck_play.main(["run", "dotnet", "tModLoader.dll"], {"SteamAppId": "1281930"}), 0)

    def test_unsupported_verb_server_and_other_games_do_not_connect(self):
        with patch.object(deck_play.socket, "socket") as create:
            for args, app_id in [
                (["run", "tModLoader.dll"], "105600"),
                (["run", "tModLoader.dll", "-server"], "1281930"),
                (["run", "other.sh"], "1281930"),
                (["install", "start-tModLoader.sh"], "1281930"),
                ([], "1281930"),
            ]:
                self.assertNotEqual(deck_play.main(args, {"SteamAppId": app_id}), 0)
            create.assert_not_called()

    def test_steamworks_requires_the_android_sdk(self):
        with tempfile.TemporaryDirectory() as root:
            src = Path(root) / "desktop.so"
            src.write_bytes(b"not an Android Steam API")
            with self.assertRaises(ValueError):
                pack.install_steam_api(src, Path(root))
            self.assertFalse((Path(root) / "libsteam_api.so").exists())

    def test_apk_staging_never_reads_or_copies_runtime_parts(self):
        with tempfile.TemporaryDirectory() as tmp, patch.object(pack, "ROOT", Path(tmp)):
            deck = Path(tmp) / "deck"
            main = deck / "app/src/main"
            runner = deck / "app/build/intermediates/stripped_native_libs/debug/out/arm64-v8a/libddexec.so"
            for path in [runner, deck / "LICENSE",
                         *(main / "assets" / name for name in pack.ASSETS),
                         *(main / f"jniLibs/arm64-v8a/lib{name}.so" for name in pack.LIBRARIES)]:
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_bytes(b"fixture")
            bridge = Path(tmp) / "build/deck-bridge"
            bridge.mkdir(parents=True)
            for name in pack.BRIDGE_NOTICES:
                (bridge / name).write_bytes(b"notice")
            header = b"\x7fELF\x02\x01" + bytes(10) + b"\x03\0\xb7\0"
            for name, marker in zip(pack.BRIDGE_LIBS, (b"/system/bin/linker64", b"vk_icdGetInstanceProcAddr")):
                (bridge / name).write_bytes(header + marker)
            output = Path(tmp) / "build/deck-pocket-zink/assets"
            (output / "steam").mkdir(parents=True)
            (output / "steam/gamescope.tar.xz").write_bytes(b"legacy")
            with patch.object(pack, "repack") as repack:
                pack.prepare(deck)
                repack.assert_not_called()
            libs = {p.name for p in (output.parent / "jniLibs/arm64-v8a").iterdir()}
            self.assertTrue(set(pack.BRIDGE_LIBS) <= libs)
            self.assertFalse(libs & {"libdeck_turnip.so", "libdeck_drm.so", "libgamescope_android.so"})
            (bridge / pack.BRIDGE_LIBS[0]).write_bytes(b"broken")
            with self.assertRaisesRegex(ValueError, "Vulkan bridge"):
                pack.prepare(deck)
            files = {p.relative_to(output).as_posix() for p in output.rglob("*") if p.is_file()}
            self.assertEqual(files, {*pack.ASSETS, *(f"steam/{name}" for name in pack.BRIDGE_NOTICES),
                                     "steam/taskset", "steam/Deck-Pocket-LICENSE.txt", "steam/tool/launch",
                                     "steam/tool/compatibilitytool.vdf", "steam/tool/toolmanifest.vdf"})
            wrapper = (output / "steam/taskset").read_bytes()
            self.assertIn(b"--use-gl=angle --use-angle=vulkan", wrapper)
            self.assertIn(b"--disable-gl-extensions=GL_EXT_multisampled_render_to_texture", wrapper)
            self.assertIn(b"VK_KHR_imageless_framebuffer", wrapper)
            self.assertIn(b"--disable-angle-features=supportsImagelessFramebuffer", wrapper)
            for retired in (b"\r", b"kgsl", b"libdeck_drm", b"turnip", b"--use-angle=gl",
                            b"KOPPER", b"--disable-gpu-compositing", b"--disable-gpu-rasterization", b"--enable-logging"):
                self.assertNotIn(retired, wrapper)
            self.assertFalse((Path(tmp) / "build/deck-delivery").exists())

    def test_runtime_download_is_never_staged_as_an_apk_asset(self):
        with tempfile.TemporaryDirectory() as tmp, patch.object(pack, "ROOT", Path(tmp)):
            deck = Path(tmp) / "deck"
            parts = deck / "app/src/main/assets/runtime"
            parts.mkdir(parents=True)
            (parts / "gamescope-000.pack").write_bytes(b"part")
            with patch.object(pack, "repack", side_effect=lambda _, out, zink: out.write_bytes(b"abc")):
                archive = pack.prepare_download(deck, Path(tmp))
                self.assertEqual(archive, Path(tmp) / "build/deck-delivery/gamescope-ba7816bf8f01cfea.tar.xz")
                self.assertEqual(archive.read_bytes(), b"abc")
                self.assertFalse((Path(tmp) / "build/deck-pocket-zink").exists())
                archive.write_bytes(b"existing")
                with self.assertRaises(ValueError):
                    pack.prepare_download(deck, Path(tmp))
                self.assertEqual(archive.read_bytes(), b"existing")

    def test_runtime_selection(self):
        for name in ("usr/bin/box64", "usr/bin/FEXServer", "usr/bin/FEXInterpreter", "usr/bin/FEXLoader", "usr/share/fex-emu/foo", "usr/libexec/gcc/cc1"):
            self.assertFalse(pack.retain(name))
        for name in ("usr/bin/Xwayland", "usr/bin/python3", "usr/lib/locale/zh_CN.utf8/LC_TIME",
                     "usr/lib/locale/pt_BR.utf8/LC_TIME", "usr/lib/locale/C.utf8/LC_CTYPE"):
            self.assertTrue(pack.retain(name))
        for unsafe in ("/usr/bin", "usr/../etc"):
            with self.assertRaises(ValueError):
                pack.retain(unsafe)
        for entry in (*pack.ASSETS, *pack.LIBRARIES):
            self.assertNotRegex(entry.lower(), "box64|fex|linux-x86")

    def test_tool_is_packaged_with_unix_shebang(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            pack.install_tool(root)
            self.assertTrue((root / "launch").read_bytes().startswith(b"#!/usr/bin/python3 -I\n"))
            self.assertIn("tml-pocket-arm64", (root / "compatibilitytool.vdf").read_text())
            self.assertIn("/launch %verb%", (root / "toolmanifest.vdf").read_text())

    def test_driver_libraries_and_manifests_stay_in_sync(self):
        for driver in ("intel", "asahi", "nouveau", "freedreno", "panfrost", "powervr_mesa",
                       "radeon", "lvp", "virtio", "broadcom"):
            keep = driver not in ("intel", "asahi", "nouveau")
            self.assertEqual(pack.retain(f"./usr/share/vulkan/icd.d/{driver}_icd.json"), keep)
            self.assertEqual(pack.retain(f"usr/lib/aarch64-linux-gnu/libvulkan_{driver}.so"), keep)
        for library in ("libgallium.so", "libLLVM.so.21.1", "libvulkan.so.1"):
            self.assertTrue(pack.retain(f"usr/lib/aarch64-linux-gnu/{library}"))

    def test_runtime_omits_build_and_cache_files_but_keeps_fallbacks(self):
        for name in ("./usr/lib/7zip/7z.so", "usr/bin/7z", "usr/bin/strace", "var/cache/debconf/config.dat",
                     "var/lib/dpkg/info/bash.list", "usr/lib/python3.14/test/test_socket.py",
                     "usr/lib/python3.14/__pycache__/socket.cpython-314.pyc",
                     "usr/share/fonts/truetype/noto/NotoColorEmoji.ttf"):
            self.assertFalse(pack.retain(name), name)
        for name in ("usr/lib/python3.14/socket.py", "usr/lib/python3.14/encodings/utf_8.py",
                     "var/lib/dpkg/status", "usr/share/doc/7zip/copyright", "usr/share/common-licenses/GPL-3",
                     "usr/share/fonts/truetype/noto/NotoSans-Regular.ttf",
                     "usr/share/fonts/truetype/noto/NotoSansSymbols2-Regular.ttf",
                     "usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"):
            self.assertTrue(pack.retain(name), name)

    def test_zink_keeps_loader_but_excludes_guest_drivers(self):
        for entry in ("libLLVM.so.21.1", "libLLVM-21.so", "libgallium-26.0.8-1ubuntu0.3+droiddeck1.so",
                      "libvulkan_radeon.so", "libvulkan_lvp.so", "libvulkan_panfrost.so", "libvulkan_freedreno.so",
                      "dri/radeonsi_drv_video.so", "dri/kgsl_dri.so", *pack.ZINK_LIBRARIES):
            path = PurePosixPath(pack.LIBDIR, entry)
            self.assertTrue(pack.retain(str(path)), entry)
            self.assertFalse(pack.retain_zink(path), entry)
        for driver in ("lvp", "radeon", "virtio", "panfrost", "powervr_mesa", "broadcom", "gfxstream_vk"):
            self.assertFalse(pack.retain_zink(PurePosixPath(pack.ICD_DIR, driver + "_icd.json")))
        for entry in ("libvulkan.so.1", "libGLX_mesa.so.0",
                      "libEGL_mesa.so.0", "libgbm.so.1", "dri/zink_dri.so"):
            self.assertTrue(pack.retain_zink(PurePosixPath(pack.LIBDIR, entry)), entry)
        self.assertFalse(pack.retain_zink(PurePosixPath(pack.ICD_DIR, "freedreno_icd.json")))
        self.assertTrue(pack.retain_zink(PurePosixPath("usr/share/doc/mesa-libgallium/copyright")))

    def test_zink_build_requires_a_complete_arm64_set_without_llvm(self):
        header = b"\x7fELF\x02\x01" + bytes(10) + b"\x03\0\xb7\0" + bytes(44)
        with tempfile.TemporaryDirectory() as tmp, tarfile.open(fileobj=io.BytesIO(), mode="w") as tar:
            root = Path(tmp)
            for data in (None, b"truncated", header.replace(b"\xb7", b"\x3e") + b"zink",
                         header + b"zink libLLVM.so.21.1", header):
                if data is not None:
                    (root / pack.GALLIUM).write_bytes(data)
                with self.assertRaises(ValueError):
                    pack.add_zink(tar, root)
            (root / pack.GALLIUM).write_bytes(header + b"zink")
            with self.assertRaisesRegex(ValueError, "libGLX_mesa"):
                pack.add_zink(tar, root)

    def test_download_omits_desktop_payload(self):
        for name in (
            "etc/shadow", "etc/gshadow-", "etc/passwd-", "root/.profile", "home/user/.config", "tmp/data",
            "usr/bin/apt", "usr/bin/flatpak", "usr/sbin/mkfs", "usr/bin/perl5.40.1",
            "usr/lib/python3.14/http/server.py", "usr/lib/python3.14/lib-dynload/_sqlite3.so",
            "usr/games/gamescope", "usr/local/bin/gamescope", "usr/bin/coreutils",
            "usr/share/coreutils/locales/cat/fr.ftl", "usr/share/doc/bash/changelog.gz",
            "usr/lib/file/magic.mgc", "usr/share/icons/Adwaita/cursors/zoom-in",
            "usr/lib/locale/en_CA.utf8/LC_TIME", "usr/libexec/glycin-loaders/2+/glycin-heif",
            "usr/share/glycin-loaders/2+/conf.d/glycin-heif.conf",
            f"{pack.LIBDIR}/liblapack.so.3", f"{pack.LIBDIR}/libapt-pkg.so.7.0",
            f"{pack.LIBDIR}/libVkLayer_MESA_overlay.so",
            "usr/share/vulkan/explicit_layer.d/VkLayer_MESA_overlay.json",
        ):
            member = tarfile.TarInfo("./" + name)
            self.assertFalse(pack.select_member(member), name)

    def test_steam_profile_keeps_client_and_handoff_dependencies(self):
        for name in (
            "usr/bin/bash", "usr/bin/sh", "usr/bin/taskset", "usr/bin/lsof", "usr/bin/gnuenv",
            "usr/bin/gnudirname", "usr/bin/Xwayland", "usr/bin/xkbcomp", "etc/passwd", "etc/group",
            "usr/bin/python3", "usr/bin/python3.14", "usr/lib/python3.14/socket.py",
            "usr/lib/python3.14/selectors.py", "usr/lib/python3.14/encodings/utf_8.py",
            "usr/lib/python3.14/encodings/ascii.py", "usr/lib/python3.14/LICENSE.txt",
            "usr/lib/python3.14/lib-dynload",
            "usr/lib/locale/C.utf8/LC_CTYPE", "usr/share/fonts/truetype/noto/NotoSans-Bold.ttf",
            "usr/share/icons/Adwaita/cursors/left_ptr", "usr/share/X11/xkb", "etc/ssl/certs",
            "usr/share/common-licenses/GPL-3", "usr/share/doc/bash/copyright",
            "usr/share/licenses/dd-turnip/NOTICE", "usr/share/gamescope/scripts",
            f"{pack.LIBDIR}/libgtk-x11-2.0.so.0", f"{pack.LIBDIR}/libgtk-3.so.0",
            f"{pack.LIBDIR}/libglycin-2.so.0", f"{pack.LIBDIR}/libnss3.so",
            f"{pack.LIBDIR}/libvulkan.so.1", f"{pack.LIBDIR}/dri/zink_dri.so",
        ):
            self.assertTrue(pack.select_member(tarfile.TarInfo("./" + name)), name)
        with self.assertRaises(ValueError):
            pack.select_member(tarfile.TarInfo("usr/bin/../../etc/passwd"))

    def test_steam_applets_target_their_standalone_gnu_binaries(self):
        for name in pack.APPLETS:
            member = tarfile.TarInfo("./usr/bin/" + name)
            member.type = tarfile.SYMTYPE
            member.linkname = "../lib/cargo/bin/coreutils/" + name
            self.assertTrue(pack.select_member(member))
            self.assertEqual(member.linkname, "gnu" + name)
            self.assertTrue(pack.select_member(tarfile.TarInfo("usr/bin/" + member.linkname)))
