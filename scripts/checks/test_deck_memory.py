"""Verify the ADB memory report using Android process and PSS samples."""
import io
import unittest
from unittest.mock import Mock, patch

import deck_memory as memory


PACKAGE = memory.PACKAGES[0]
SAMPLE = """===PID 42
steamwebhelper
            Graphics:   388036                         388040
           TOTAL PSS:  1297376            TOTAL RSS:  1440096       TOTAL SWAP PSS:      118
"""


class DeckMemoryTest(unittest.TestCase):
    def test_offline_csv_preserves_sample_boundaries_and_rejects_duplicates(self):
        header = "sample,pid,component,pss_kib,graphics_kib\n"
        first = "1,42,Steam,2048,\n"
        second = "2,42,Steam,4096,8\n"
        samples = memory.read_samples(io.StringIO(header + first + second))
        self.assertEqual(samples, [[("42", "Steam", 2048, None)], [("42", "Steam", 4096, 8)]])
        for output in (header, header + first + first):
            with self.assertRaises(ValueError):
                memory.read_samples(io.StringIO(output))

    def test_process_owners(self):
        for name, comm, expected in (
            (PACKAGE, "pocket", "Launcher"),
            (PACKAGE + ":game", "game", "game"),
            (PACKAGE + ":deck", "deck", "deck"),
            ("libvkbridge_server.so", "libvkbridge_ser", "Vulkan bridge"),
            (memory.LOADER, "steam", "Steam"),
            (memory.LOADER, "steamwebhelper", "Steam WebHelper"),
            (memory.LOADER, "gamescope-wl", "Gamescope"),
            (memory.LOADER, "gamescopereaper", "Gamescope"),
            (memory.LOADER, "Xwayland", "Xwayland"),
            (memory.LOADER, "other", "Other Linux processes"),
            ("logcat", "steam", "Other Android processes"),
        ):
            with self.subTest(name=name, comm=comm):
                self.assertEqual(memory.component(PACKAGE, name, comm), expected)

    def test_multiple_helpers_count_pss_once_and_keep_graphics_separate(self):
        processes = {"42": memory.LOADER, "43": memory.LOADER, "44": PACKAGE + ":game"}
        output = SAMPLE + "===PID 43\nsteamwebhelper\nTOTAL PSS: 128\n===PID 44\ngame\nTOTAL PSS: 1024\n"
        rows = memory.parse_sample(PACKAGE, processes, output)
        self.assertEqual(rows[0], ("42", "Steam WebHelper", 1297376, 388036))
        self.assertIsNone(rows[1][3])
        combined = memory.totals(rows)
        self.assertEqual(combined["Steam WebHelper"], 1297504)
        self.assertEqual(combined["Deck + Steam (subtotal)"], 1297504)
        self.assertEqual(combined["TOTAL"], 1298528)
        separate = memory.totals(rows, per_pid=True)
        self.assertEqual(separate["Steam WebHelper [43]"], 128)
        self.assertEqual(separate["TOTAL"], combined["TOTAL"])

    def test_unrelated_shells_are_excluded_from_steam_memory(self):
        names = {"1": PACKAGE + ":game", "2": "sh", "3": "sh", "4": memory.LOADER, "5": "sh"}
        output = "".join(f"===PID {pid}\n{'steam' if pid == '4' else name}\nTOTAL PSS: 12\n"
                         for pid, name in names.items())
        groups = memory.totals(memory.parse_sample(PACKAGE, names, output))
        self.assertEqual(groups["Other Android processes"], 36)
        self.assertEqual(groups["Deck + Steam (subtotal)"], 12)

    def test_missing_or_duplicate_pid_invalidates_sample(self):
        for output in ("", "===PID 42\nsteamwebhelper\nGraphics: 12", SAMPLE * 2):
            with self.subTest(output=output), self.assertRaises(memory.IncompleteSample):
                memory.parse_sample(PACKAGE, {"42": memory.LOADER}, output)

    @patch("deck_memory.time.sleep")
    def test_changed_process_list_is_resampled_and_other_uids_are_excluded(self, sleep):
        listing = f"UID PID PPID NAME\n100 42 1 {memory.LOADER}\n200 50 1 {PACKAGE}\n"
        changed = listing + "100 43 1 logcat\n"
        shell = Mock(side_effect=[listing, SAMPLE, changed, listing, SAMPLE, listing])
        rows = memory.stable_sample(shell, PACKAGE, "100")
        self.assertEqual(len(rows), 1)
        self.assertIn("for p in 42;", shell.call_args_list[1].args[0])
        sleep.assert_called_once()

    @patch("deck_memory.time.sleep")
    def test_incomplete_data_never_returns_partial_totals(self, sleep):
        shell = Mock(side_effect=[f"100 42 1 {memory.LOADER}", "===PID 42\n"] * 3)
        with self.assertRaises(memory.IncompleteSample):
            memory.stable_sample(shell, PACKAGE, "100")
        self.assertEqual(sleep.call_count, 2)


if __name__ == "__main__":
    unittest.main()
