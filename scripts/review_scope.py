"""Tells the reviewer what to review: the whole PR, or what has changed since its last finished review.

Prints the step outputs `scope`, `fixed_point` and `diff` for .github/workflows/review.yml.
"""

import json
import os
import re
import subprocess

REVIEWER = "github-actions[bot]"
TITLE = re.compile(r"# Review of ([0-9a-f]{40})\s")

EVERYTHING = """So look for everything now, in the whole diff, and stop only when every changed file has
been read and the checklist is answered for every changed step."""

FIRST = f"""This is the first review of this PR. A second one will cover only the fixes. {EVERYTHING}"""

AGAIN = f"""This PR has been reviewed before, but what has changed since cannot be told apart: the branch
was rebased, or nothing has changed. {EVERYTHING}"""

LATER = """This PR has been reviewed before, last at {commit}. Review only what has changed since then and
what those changes affect elsewhere in the code. Check that each fix removes the cause its finding named
and creates no new bug. Do not search the rest of the PR again, but if you come across a **must fix**
there, report it and say that the earlier review missed it.

The diff also contains what a merge of the base branch brought in. The PR's own commits are those that
`git log {commit}..HEAD --not {base}` lists; take the commit list from there. Leave out what came with a
merge of the base branch, but not how it settled conflicts: `git show --remerge-diff <merge>` shows that."""


def last_reviewed(comments):
    """Returns the commit of the newest finished review among the PR's comments, oldest first."""
    for comment in reversed(comments):
        match = TITLE.match(comment["body"])
        if match and comment["user"]["login"] == REVIEWER:
            return match.group(1)
    return None


def builds_on(commit):
    """Whether HEAD contains this commit and differs from it. It does not contain it after a rebase."""
    ancestor = subprocess.run(["git", "merge-base", "--is-ancestor", commit, "HEAD"], stderr=subprocess.DEVNULL)
    return ancestor.returncode == 0 and subprocess.run(["git", "diff", "--quiet", commit, "HEAD"]).returncode != 0


def outputs(base, reviewed):
    """Returns the step outputs for a PR against `base`, last reviewed at the commit `reviewed` or never."""
    if reviewed and builds_on(reviewed):
        return {
            "scope": LATER.format(commit=reviewed, base=base),
            "fixed_point": reviewed,
            "diff": f"git diff {reviewed}..HEAD",
        }
    return {
        "scope": AGAIN if reviewed else FIRST,
        "fixed_point": base,
        "diff": f"git diff {base}...HEAD",
    }


def fetch_comments(repo, number):
    comments = []
    page = 1
    while True:
        path = f"repos/{repo}/issues/{number}/comments?per_page=100&page={page}"
        batch = json.loads(subprocess.run(["gh", "api", path], check=True, stdout=subprocess.PIPE, text=True).stdout)
        comments += batch
        if len(batch) < 100:
            return comments
        page += 1


if __name__ == "__main__":
    reviewed = last_reviewed(fetch_comments(os.environ["REPO"], os.environ["PR"]))
    for name, value in outputs(os.environ["BASE"], reviewed).items():
        print(f"{name}<<END_OF_OUTPUT\n{value}\nEND_OF_OUTPUT")
