#!/usr/bin/env python3
"""Works out the next version and moves "Unreleased" in CHANGELOG.md under it.

Used by .github/workflows/release.yml. Prints the version, changes CHANGELOG.md and writes the
section's text to the notes file. Without --notes, for a trial, it only checks CHANGELOG.md and prints
the version. Git is only read.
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


def check_format(changelog):
    """Raises a ValueError if CHANGELOG.md has a line that parseChangelog in the app leaves out or fails on."""

    def refuse(number):
        raise ValueError(f"The app cannot show line {number} of CHANGELOG.md: {lines[number - 1]}")

    lines = changelog.splitlines()
    in_version = in_group = False
    # The line of a heading that still needs an entry. Only "Unreleased" may stay empty.
    unfilled = None
    for number, line in enumerate(lines, start=1):
        released = re.fullmatch(r"## \d+\.\d+\.\d+ - (\d{4}-\d{2}-\d{2})", line)
        if line == UNRELEASED or released and is_date(released[1]):
            if unfilled:
                refuse(unfilled)
            in_version, in_group = True, False
            unfilled = number if released else None
        elif in_version and re.fullmatch(r"### \S.*", line):
            if in_group and unfilled:
                refuse(unfilled)
            in_group, unfilled = True, number
        elif in_group and re.match(r"- \S", line):
            unfilled = None
        elif line and (in_version or released):
            refuse(number)
    if unfilled:
        refuse(unfilled)


def is_date(text):
    try:
        datetime.date.fromisoformat(text)
        return True
    except ValueError:
        return False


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
    check_format(changelog)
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
    path = pathlib.Path("CHANGELOG.md")
    changelog = path.read_text(encoding="utf-8")
    try:
        if args.notes is None:
            # A trial shows the changelog too, but needs no entries.
            check_format(changelog)
            print(version)
            return
        changelog, notes = release_changelog(changelog, version, datetime.date.today().isoformat())
    except ValueError as error:
        sys.exit(f"::error::{error}")
    path.write_text(changelog, encoding="utf-8")
    args.notes.write_text(notes, encoding="utf-8")
    print(version)


if __name__ == "__main__":
    main()
