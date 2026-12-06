"""Reject any submitted or untracked change outside data/ and backend/worker-app/."""
import argparse
from pathlib import Path
import subprocess


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", default="origin/develop",
                        help="Review baseline (fetch origin first; defaults to origin/develop)")
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[2]
    def git(*parts):
        return subprocess.check_output(["git", "-c", f"safe.directory={root.as_posix()}", *parts], cwd=root).decode().splitlines()
    paths = set(git("diff", "--name-only", args.base, "--")) | set(git("ls-files", "--others", "--exclude-standard"))
    forbidden = sorted(path for path in paths if not path.startswith(("data/", "backend/worker-app/")))
    if forbidden:
        raise SystemExit("OUT OF SCOPE:\n" + "\n".join(forbidden))
    print(f"PASS: {len(paths)} changed paths; backend changes are restricted to backend/worker-app/")


if __name__ == "__main__":
    main()
