"""Validate C# owners and project links in the launcher checkout."""
from pathlib import Path
import re
import xml.etree.ElementTree as ET

GAMEPLAY_AREAS = {
    "Configuration", "Controls", "Input", "Integration", "Rendering", "TexturePacks",
    "UI/Common", "UI/Hud", "UI/Menus", "Patches/Shared", "Patches/Vanilla/Chat",
    "Patches/Vanilla/Hud", "Patches/Vanilla/Inventory", "Patches/Vanilla/Map", "Patches/Vanilla/Menus",
}
STORE_OWNERS = {
    "GogSession": "Gog", "SteamCdnPool": "Steam", "SteamSession": "Steam",
    "SteamConnection": "Steam", "SteamCloudService": "CloudSaves", "WorkshopService": "Workshop",
    "TmodConfigInspector": "ModConfigs", "SaveService": "Saves", "StoreFiles": "Storage",
    "TmlResources": "Resources",
}
GAMEPLAY_OWNERS = {
    "MobileJoystickInput": "Input", "MobileTouchContact": "Input", "MobileControlAction": "Controls",
    "MobileControlLayout": "Controls", "MobileMenuSystem": "UI/Menus", "MobileTouchInput": "Input",
    "MobileTouchEditor": "UI/Menus", "MobileTouchToolbar": "UI/Menus", "MobileTouchGestures": "UI/Menus",
    "MobileTouchBindings": "UI/Menus", "MobileTouchProperties": "UI/Menus", "MobileTouchDraft": "UI/Menus",
}
GAMEPLAY_LINKS = {
    "../../external/tML-Pocket-Patches/Runtime/BuiltinPatchSettings.cs",
    "../../external/tML-Pocket-Patches/Mods/*/Gameplay/**/*.cs",
}


def source_errors(path, text):
    project = path.parts[1]
    folder = "/".join(path.parts[2:-1])
    short = path.stem.split(".")[0]
    name = project.removeprefix("MobileLauncher.")
    if path.stem.endswith(("Test", "Tests")) or re.search(r"(?m)^using (?:Xunit|NUnit|Microsoft.VisualStudio.TestTools)\b", text):
        yield "put managed regression tests in scripts/checks/<suite>"
    if re.search(r"TmlAndroidBootstrap|TmlAndroidHost|FnaTemplate", text):
        yield "retired managed namespace"
    expected = ".".join(path.parts[1:-1])
    if name == "Gameplay":
        expected = "MobileJoystick"
        if folder not in GAMEPLAY_AREAS and not (not folder and path.name == "MobileControlsSession.cs"):
            yield "choose a Gameplay area or put a single-mod adapter in the patch repository"
        owner = GAMEPLAY_OWNERS.get(short)
        if owner and owner != folder:
            yield f"{short} belongs in Gameplay/{owner}"
    elif name == "Stores":
        owner = STORE_OWNERS.get(short)
        if owner and owner != folder:
            yield f"{short} belongs in Stores/{owner}"
        elif folder not in STORE_OWNERS.values() and not (not folder and path.name == "Program.cs"):
            yield "put store logic in the owning service directory"
    elif name == "SaveCore":
        if folder in ("Mods", "Players", "Worlds"):
            expected = project
        if re.search(r"(?m)^using\s+(?:static\s+)?(?:Terraria|Microsoft\.Xna|SteamKit2|MobileJoystick)\b", text):
            yield "SaveCore must stay independent of the game and store clients"
    elif name == "Bootstrap":
        if folder not in ("Compatibility", "Platform", "Runtime") and path.name != "GameBootstrap.cs":
            yield "choose Bootstrap/Compatibility, Platform or Runtime"
    elif name not in ("Saves", "Host"):
        yield "register the managed owner in the project placement guide"
    declaration = re.search(r"(?m)^[ \t]*namespace[ \t]+([\w.]+)[ \t]*[;{]", text)
    top_level = not folder and name in ("Stores", "Host") and path.name == "Program.cs"
    if (not declaration and not top_level) or (declaration and declaration[1] != expected):
        yield f"expected namespace {expected}"


def project_errors(path, text):
    name = path.stem
    if path.parent.name != name or len(path.parts) != 3:
        yield "place each managed project under managed/<project>/<project>.csproj"
    xml = ET.fromstring(text)
    links = {node.get("Include") for node in xml.iter("Compile")}
    required_links = {
        "MobileLauncher.Gameplay": GAMEPLAY_LINKS,
        "MobileLauncher.Stores": {"../MobileLauncher.Bootstrap/Runtime/GameAssemblyLookup.cs"},
    }
    if links != required_links.get(name, set()):
        yield "unexpected or missing shared source link"
    refs = {node.get("Include") for node in xml.iter("ProjectReference")}
    allowed = {"../MobileLauncher.Bootstrap/MobileLauncher.Bootstrap.csproj"} if name == "MobileLauncher.Host" else set()
    if refs != allowed:
        yield "unexpected managed dependency. Host references Bootstrap and Stores loads Saves at runtime"
    if name == "MobileLauncher.SaveCore" and xml.find(".//Reference") is not None:
        yield "keep game assembly references out of SaveCore"
