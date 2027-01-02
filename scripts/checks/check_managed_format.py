"""Check all active C# sources, including tools and examples outside the solution."""
from pathlib import Path
import shutil
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[2]
PATCHES = ROOT / "external/tML-Pocket-Patches"


def sources(repo):
    paths = subprocess.check_output(
        ["git", "ls-files", "-z", "--cached", "--others", "--exclude-standard", "--", "*.cs", ".editorconfig",
         "*/.editorconfig"], cwd=repo
    )
    for name in paths.decode().split("\0"):
        path = repo / name
        if name and path.is_file():
            yield path


def main():
    # A folder scan at the launcher root would include unrelated worktrees and downloaded SDKs.
    with tempfile.TemporaryDirectory(prefix="tml-format-") as directory:
        for repo in (ROOT, PATCHES):
            if not (repo / ".git").exists():
                raise SystemExit(f"Missing Git checkout: {repo}")
            count = 0
            for source in sources(repo):
                target = Path(directory) / source.relative_to(ROOT)
                target.parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(source, target)
                count += source.suffix == ".cs"
            if not count:
                raise SystemExit(f"No C# files found in {repo}")
            print(f"Checking {count} C# sources from {repo.name}", flush=True)
        result = subprocess.run(["dotnet", "format", "whitespace", directory, "--folder",
                                 "--verify-no-changes", "--verbosity", "quiet"], cwd=ROOT)
        return result.returncode


if __name__ == "__main__":
    raise SystemExit(main())
