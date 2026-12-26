#!/usr/bin/env python3
"""Stops the release unless CI passed on main for the code that is checked out.

Used by .github/workflows/release.yml. CI ignores some files, so a commit can lack a run of its own.
Then the latest run counts, as long as only ignored files have changed since. The list of these files
is read from .github/workflows/ci.yml. With --wait, a run that is still going is waited for.

ci_scope.py uses the same list and comparison in every CI run.
"""
import argparse
import json
import pathlib
import re
import subprocess
import sys
import time

POLL_SECONDS = 15
# GitHub needs a moment to create the run after a merge, and a single request can fail.
POLLS_WITHOUT_RUN = 4
# 20 minutes, so that the message comes before the job's own time limit.
POLLS_WHILE_RUNNING = 80


def ignored_by_ci():
    text = pathlib.Path(".github/workflows/ci.yml").read_text(encoding="utf-8")
    lists = re.findall(r"^\s*paths-ignore: (\[.*\])$", text, re.MULTILINE)
    if len(lists) != 1:
        sys.exit("::error::ci.yml must have exactly one paths-ignore list, on one line.")
    return json.loads(lists[0])


def same_code(commit, ignored):
    """Whether HEAD differs from the commit in nothing but ignored files."""
    result = subprocess.run(
        ["git", "diff", "--quiet", commit, "HEAD", "--", ".", *(f":(exclude,glob){path}" for path in ignored)],
        stderr=subprocess.DEVNULL,
    )
    # Anything but 0 and 1 means that the commit is unknown here, for example newer than the checkout.
    return result.returncode == 0


def require_ci(fetch_runs, wait, sleep=time.sleep):
    ignored = ignored_by_ci()
    polls_without_run = polls_while_running = 0
    while True:
        try:
            runs, problem = fetch_runs(), "CI has not run on main for this code"
        except subprocess.CalledProcessError:
            runs, problem = [], "GitHub did not answer when asked for the CI run"
        run = next((run for run in runs if same_code(run["head_sha"], ignored)), None)
        if run is None:
            polls_without_run += 1
            if polls_without_run > POLLS_WITHOUT_RUN:
                sys.exit(f"::error::{problem}, so nothing is released.")
        elif run["status"] == "completed":
            if run["conclusion"] != "success":
                sys.exit(
                    f"::error::CI did not pass on main ({run['conclusion']}), so nothing is released."
                    f" See {run['html_url']}"
                )
            print(f"CI passed: {run['html_url']}")
            return
        elif not wait:
            print(f"CI is still running: {run['html_url']}")
            return
        else:
            polls_without_run = 0
            polls_while_running += 1
            if polls_while_running > POLLS_WHILE_RUNNING:
                sys.exit(f"::error::CI is still running, so nothing is released. See {run['html_url']}")
        sleep(POLL_SECONDS)


def runs_on_main():
    """The latest runs, newest first. `gh` fills in the repository."""
    output = subprocess.run(
        ["gh", "api", "repos/{owner}/{repo}/actions/workflows/ci.yml/runs?branch=main&event=push&per_page=50"],
        check=True, stdout=subprocess.PIPE, text=True,
    ).stdout
    return json.loads(output)["workflow_runs"]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--wait", action="store_true")
    require_ci(runs_on_main, parser.parse_args().wait)


if __name__ == "__main__":
    main()
