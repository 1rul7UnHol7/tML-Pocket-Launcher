"""Exercise the same generated drawing files consumed by Android and the APK check."""
import json
from pathlib import Path
import runpy
import subprocess
import sys
import tempfile
import unittest


CHECKS = Path(__file__).resolve().parent
check_theme_coverage = runpy.run_path(str(CHECKS / 'check-runtime-assets.py'))['check_theme_coverage']


class FargoArtworkTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with tempfile.TemporaryDirectory() as folder:
            output = Path(folder)
            subprocess.run([sys.executable, str(CHECKS.parent / 'build' / 'draw-control-art.py'),
                            str(output / 'touch-drawings.json')], check=True)
            cls.calamity = json.loads((output / 'calamity-drawings.json').read_bytes())
            cls.fargo = json.loads((output / 'fargo-drawings.json').read_bytes())

    def test_complete_theme(self):
        check_theme_coverage(self.calamity, self.fargo)
        self.assertEqual(self.fargo['MobileControls/PhoneGrapplePad'], self.fargo['MobileControls/JoystickBase'])
        self.assertEqual(self.fargo['MobileMenu/CharacterHue'], self.calamity['MobileMenu/CharacterHue'])
        for count in range(4, 13):
            self.assertIn(f'Radial/Focus{count}', self.fargo)

    def test_detect_missing_layer(self):
        broken = self.fargo.copy()
        del broken['Radial/Divider']
        with self.assertRaisesRegex(ValueError, 'Radial/Divider'):
            check_theme_coverage(self.calamity, broken)

    def test_detect_misaligned_grid(self):
        key = 'MobileControls/JoystickPad'
        size, _, ops = self.fargo[key]
        with self.assertRaisesRegex(ValueError, 'geometry mismatch'):
            check_theme_coverage(self.calamity, {**self.fargo, key: [size, [1, 1], ops]})

    def test_detect_lost_selected_state(self):
        broken = {**self.fargo, 'MobileInventory/SlotSelected': self.fargo['MobileInventory/Slot']}
        with self.assertRaisesRegex(ValueError, 'Indistinguishable'):
            check_theme_coverage(self.calamity, broken)
