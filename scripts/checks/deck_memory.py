"""Rank the PSS of a running debug launcher and its Steam subprocesses via ADB."""
import argparse
import csv
from collections import Counter
import re
import statistics
import subprocess
import time


PACKAGES = ("app.com.tmlpocket.firstframe", "app.com.tmlpocket")
LOADER = "libdeck_glibc_loader.so"
DECK_COMPONENTS = {"deck", "Steam", "Steam WebHelper", "Xwayland", "Vulkan bridge", "Gamescope", "Other Linux processes"}


class IncompleteSample(RuntimeError):
    """The process list changed or Android did not return a full measurement."""


def component(package, name, comm):
    if name == package:
        return "Launcher"
    if name.startswith(package + ":"):
        return name.split(":", 1)[1]
    if name == "libvkbridge_server.so":
        return "Vulkan bridge"
    if name == LOADER:
        return {
            "steam": "Steam",
            "steamwebhelper": "Steam WebHelper",
            "Xwayland": "Xwayland",
            "gamescope-wl": "Gamescope",
            "gamescopereaper": "Gamescope",
        }.get(comm, "Other Linux processes")
    return "Other Android processes"


def parse_sample(package, processes, output):
    rows = []
    for block in output.split("===PID ")[1:]:
        pid, _, body = block.partition("\n")
        pss = re.search(r"TOTAL PSS:\s*(\d+)", body)
        if pid not in processes or not pss:
            continue
        graphics = re.search(r"Graphics:\s*(\d+)", body)
        comm = body.splitlines()[0].strip()
        rows.append((pid, component(package, processes[pid], comm),
                     int(pss[1]), int(graphics[1]) if graphics else None))
    if not rows or len(rows) != len(processes) or {row[0] for row in rows} != set(processes):
        raise IncompleteSample("Missing process data. Wait for a stable screen and retry.")
    return rows


def list_processes(shell, uid):
    processes = {}
    parents = {}
    for line in shell("ps -A -o UID,PID,PPID,NAME").splitlines():
        parts = line.split(maxsplit=3)
        if len(parts) == 4 and parts[0] == uid and parts[1].isdigit() and parts[2].isdigit():
            processes[parts[1]] = parts[3]
            parents[parts[1]] = parts[2]
    return processes, parents


def snapshot(shell, package, uid):
    processes, parents = list_processes(shell, uid)
    if not processes:
        raise RuntimeError("Open the launcher before sampling.")
    command = (
        f"for p in {' '.join(processes)}; do echo ===PID $p; "
        f"run-as {package} cat /proc/$p/comm || continue; "
        "dumpsys meminfo --local $p | grep -E 'TOTAL PSS:|Graphics:'; done; true"
    )
    rows = parse_sample(package, processes, shell(command))
    if list_processes(shell, uid) != (processes, parents):
        raise IncompleteSample("Process list changed. Wait for a stable screen and retry.")
    return rows


def stable_sample(shell, package, uid):
    for attempt in range(3):
        try:
            return snapshot(shell, package, uid)
        except IncompleteSample:
            if attempt == 2:
                raise
            time.sleep(0.5)


def totals(rows, per_pid=False):
    result = Counter()
    for pid, group, pss, _ in rows:
        result[f"{group} [{pid}]" if per_pid else group] += pss
        result["TOTAL"] += pss
        if group in DECK_COMPONENTS:
            result["Deck + Steam (subtotal)"] += pss
    return result


def collect(args):
    adb = ["adb"] + (["-s", args.serial] if args.serial else [])

    def shell(command):
        return subprocess.check_output(adb + ["shell", command], timeout=60, text=True, encoding="utf-8",
                                       errors="replace")

    uid = shell(f"run-as {args.package} id -u").strip()
    if not uid.isdigit():
        raise RuntimeError("The selected package must be a debuggable build.")
    samples = []
    for index in range(args.samples):
        if index:
            time.sleep(args.interval)
        samples.append(stable_sample(shell, args.package, uid))
    if args.csv:
        with open(args.csv, "x", encoding="utf-8", newline="") as stream:
            writer = csv.writer(stream)
            writer.writerow(["sample", "pid", "component", "pss_kib", "graphics_kib"])
            for number, rows in enumerate(samples, 1):
                writer.writerows((number, *row) for row in rows)
    return samples


def read_samples(stream):
    samples = {}
    for row in csv.DictReader(stream):
        rows = samples.setdefault(row["sample"], {})
        pid = row["pid"]
        if pid in rows:
            raise ValueError("Duplicate process in CSV sample.")
        graphics = row["graphics_kib"]
        rows[pid] = (pid, row["component"], int(row["pss_kib"]), int(graphics) if graphics else None)
    if not samples:
        raise ValueError("No samples found in CSV.")
    return [list(rows.values()) for rows in samples.values()]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--package", choices=PACKAGES, default=PACKAGES[0])
    parser.add_argument("--serial")
    parser.add_argument("--per-pid", action="store_true", help="Show each process separately.")
    parser.add_argument("--samples", type=int, default=3)
    parser.add_argument("--interval", type=float, default=2)
    files = parser.add_mutually_exclusive_group()
    files.add_argument("--csv", help="Write per-process samples to a new CSV file.")
    files.add_argument("--read-csv", help="Rank a previously recorded CSV without connecting to a device.")
    args = parser.parse_args()
    if args.samples < 1 or args.interval < 0:
        parser.error("Use a positive sample count and nonnegative interval.")
    try:
        if args.read_csv:
            with open(args.read_csv, encoding="utf-8-sig", newline="") as stream:
                samples = read_samples(stream)
        else:
            samples = collect(args)
    except (OSError, KeyError, ValueError, RuntimeError, subprocess.SubprocessError) as error:
        parser.error(str(error))
    groups = [totals(rows, args.per_pid) for rows in samples]
    names = set().union(*groups)
    values = {name: [group[name] / 1024 for group in groups] for name in names}
    print(f"{'Component':32} {'Median MiB':>11} {'Min':>9} {'Max':>9}")
    for name in sorted(names, key=lambda n: statistics.median(values[n]), reverse=True):
        series = values[name]
        print(f"{name:32} {statistics.median(series):11.1f} {min(series):9.1f} {max(series):9.1f}")


if __name__ == "__main__":
    main()
