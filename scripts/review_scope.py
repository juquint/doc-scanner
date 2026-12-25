"""Tells the reviewer what to review: the whole PR, or what has changed since its last finished review.

Prints the step output `scope` for .github/workflows/review.yml.
"""

import json
import os
import re
import subprocess

REVIEWER = "github-actions[bot]"
TITLE = re.compile(r"# Review of ([0-9a-f]{40})\s")

FIRST = """This is the first review of this PR. There will be at most one more, and that one covers only
the fixes. So look for everything now, in the whole diff, and stop only when every changed file has
been read and the checklist is answered for every changed step."""

LATER = """This PR has been reviewed before, last at {commit}. Review only what has changed since then
(`git diff {commit}..HEAD`) and what those changes affect elsewhere in the code. Leave out what a merge
of the base branch brought in. Check that each fix removes the cause its finding named and creates no
new bug. Do not search the rest of the PR again, but if you come across a **must fix** there, report it
and say that the earlier review missed it. All sub-agents get this scope."""


def last_reviewed(comments):
    """Returns the commit of the newest finished review among the PR's comments, oldest first."""
    for comment in reversed(comments):
        match = TITLE.match(comment["body"])
        if match and comment["user"]["login"] == REVIEWER:
            return match.group(1)
    return None


def scope(commit, has_changes_since):
    """Returns the text for the reviewer. `has_changes_since` says whether the branch builds on a commit."""
    if commit and has_changes_since(commit):
        return LATER.format(commit=commit)
    return FIRST


def has_changes_since(commit):
    """False after a rebase, and if nothing has changed: then only a review of the whole PR makes sense."""
    if subprocess.run(["git", "merge-base", "--is-ancestor", commit, "HEAD"]).returncode != 0:
        return False
    return subprocess.run(["git", "diff", "--quiet", commit, "HEAD"]).returncode != 0


def fetch_comments(repo, number):
    comments = []
    page = 1
    while True:
        path = f"repos/{repo}/issues/{number}/comments?per_page=100&page={page}"
        batch = json.loads(subprocess.run(["gh", "api", path], check=True, capture_output=True, text=True).stdout)
        comments += batch
        if len(batch) < 100:
            return comments
        page += 1


if __name__ == "__main__":
    commit = last_reviewed(fetch_comments(os.environ["REPO"], os.environ["PR"]))
    print(f"scope<<END_OF_SCOPE\n{scope(commit, has_changes_since)}\nEND_OF_SCOPE")
