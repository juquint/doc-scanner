#!/usr/bin/env python3
"""Works out the next version and moves "Unreleased" in CHANGELOG.md under it.

Used by .github/workflows/release.yml. Prints the version, changes CHANGELOG.md and writes the
section's text to the notes file. Without --notes, for a trial, it only prints the version. Git is
only read.
"""
import argparse
import datetime
import pathlib
import re
import subprocess
import sys

UNRELEASED = "## Unreleased"


def next_version(tags, bump):
    released = [
        tuple(map(int, match.groups()))
        for match in (re.fullmatch(r"v(\d+)\.(\d+)\.(\d+)", tag) for tag in tags)
        if match
    ]
    if not released:
        return "1.0.0"
    major, minor, patch = max(released)
    if bump == "major":
        major, minor, patch = major + 1, 0, 0
    elif bump == "minor":
        minor, patch = minor + 1, 0
    else:
        patch += 1
    return f"{major}.{minor}.{patch}"


def release_changelog(changelog, version, date):
    """Returns the changelog with the section renamed, and the section's text."""
    head, found, rest = changelog.partition(UNRELEASED + "\n")
    if not found:
        raise ValueError(f'CHANGELOG.md has no "{UNRELEASED}" section')
    older_at = re.search(r"^## ", rest, re.MULTILINE)
    split = older_at.start() if older_at else len(rest)
    notes, older = rest[:split].strip(), rest[split:]
    if not re.search(r"^- \S", notes, re.MULTILINE):
        raise ValueError('"Unreleased" in CHANGELOG.md has no entries, so there is nothing to release')
    released = f"{head}{UNRELEASED}\n\n## {version} - {date}\n\n{notes}\n"
    return released + (f"\n{older}" if older else ""), notes + "\n"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("bump", choices=["patch", "minor", "major"])
    parser.add_argument("--notes", type=pathlib.Path)
    args = parser.parse_args()

    tags = subprocess.run(
        ["git", "tag", "--list"], check=True, capture_output=True, text=True
    ).stdout.split()
    version = next_version(tags, args.bump)
    if args.notes is None:
        print(version)
        return
    path = pathlib.Path("CHANGELOG.md")
    try:
        changelog, notes = release_changelog(
            path.read_text(encoding="utf-8"), version, datetime.date.today().isoformat()
        )
    except ValueError as error:
        sys.exit(f"::error::{error}")
    path.write_text(changelog, encoding="utf-8")
    args.notes.write_text(notes, encoding="utf-8")
    print(version)


if __name__ == "__main__":
    main()
