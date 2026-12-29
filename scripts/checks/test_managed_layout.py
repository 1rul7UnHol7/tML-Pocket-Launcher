import unittest
from pathlib import Path

from check_managed_layout import GAMEPLAY_LINKS, project_errors, source_errors
from check_source_placement import source_root_error


class ManagedLayoutTest(unittest.TestCase):
    def errors(self, relative, namespace, code=""):
        path = Path("managed/MobileLauncher." + relative)
        return list(source_errors(path, f"namespace {namespace};\n{code}"))

    def test_gameplay_files_require_the_correct_area_even_when_the_namespace_matches(self):
        for file, area in (("MobileJoystickInput.Analog", "Input"), ("MobileControlLayout", "Controls"),
                           ("MobileTouchInput", "Input"),
                           ("MobileTouchBindings", "UI/Menus")):
            self.assertFalse(self.errors(f"Gameplay/{area}/{file}.cs", "MobileJoystick"))
            self.assertTrue(self.errors(f"Gameplay/Rendering/{file}.cs", "MobileJoystick"))
        self.assertTrue(self.errors("Gameplay/Mods/Panel.cs", "MobileJoystick"))
        self.assertTrue(self.errors("Gameplay/Input/Panel.cs", "MobileLauncher.Gameplay.Input"))
        self.assertTrue(self.errors("Gameplay/Input/PanelTest.cs", "MobileJoystick"))

    def test_stores_and_savecore_ownership(self):
        self.assertTrue(self.errors("Stores/Workshop/SaveService.cs", "MobileLauncher.Stores.Workshop"))
        self.assertTrue(self.errors("Stores/TmodConfigInspector.cs", "MobileLauncher.Stores"))
        self.assertFalse(self.errors("Stores/ModConfigs/TmodConfigInspector.Fields.cs", "MobileLauncher.Stores.ModConfigs"))
        self.assertTrue(self.errors("SaveCore/Players/PlayerReader.cs", "MobileLauncher.SaveCore", "using Terraria;"))
        self.assertFalse(self.errors("SaveCore/Players/PlayerReader.cs", "MobileLauncher.SaveCore"))
        self.assertTrue(self.errors("Bootstrap/Helpers/Misc.cs", "MobileLauncher.Bootstrap.Helpers"))

    def test_executable_project_and_shared_source_contracts(self):
        def check(name, body):
            path = Path(f"managed/MobileLauncher.{name}/MobileLauncher.{name}.csproj")
            return list(project_errors(path, f"<Project><ItemGroup>{body}</ItemGroup></Project>"))
        links = "".join(f'<Compile Include="{link}" />' for link in GAMEPLAY_LINKS)
        self.assertFalse(check("Gameplay", links))
        self.assertTrue(check("Gameplay", links.replace("/Gameplay/", "/Runtime/")))
        lookup = '<Compile Include="../MobileLauncher.Bootstrap/Runtime/GameAssemblyLookup.cs" />'
        self.assertFalse(check("Stores", lookup))
        self.assertTrue(check("Stores", ""))
        self.assertTrue(check("Stores", lookup.replace("GameAssemblyLookup", "*")))
        self.assertTrue(check("Stores", lookup + '<ProjectReference Include="../MobileLauncher.Saves/MobileLauncher.Saves.csproj" />'))
        self.assertTrue(check("SaveCore", '<Reference Include="Terraria.dll"/>'))
        self.assertFalse(check("Host", '<ProjectReference Include="../MobileLauncher.Bootstrap/MobileLauncher.Bootstrap.csproj" />'))

    def test_repository_owners(self):
        for file in ("scripts/tmp/foo.cpp", "android/native/tmp/a.h", "android/checks/validate.py",
                     "external/Local/Local.cs", "scripts/misc/verify.ps1", "scratch/Test.csproj"):
            self.assertTrue(source_root_error(Path(file)), file)
        for file in ("android/native/src/dotnet/dotnet_launcher.cpp", "scripts/checks/check.csproj",
                     "scripts/design/icons.py", "plugins/BossEffects/package.py"):
            self.assertIsNone(source_root_error(Path(file)), file)
