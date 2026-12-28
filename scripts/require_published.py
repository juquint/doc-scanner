#!/usr/bin/env python3
"""Stops the release while an earlier one is tagged but still a draft.

Used by .github/workflows/release.yml. A run can end between the push of the tag and "Publish release".
The draft is complete then and only has to be published. A draft without a tag is what a run leaves that
failed before the push. It does not matter.
"""
import json
import subprocess
import sys


def require_published(fetch_releases):
    try:
        releases = fetch_releases()
    except subprocess.CalledProcessError:
        sys.exit("::error::GitHub did not answer when asked for the releases. Start the workflow again.")
    tags = subprocess.run(["git", "tag", "--list"], check=True, capture_output=True, text=True).stdout.split()
    for release in releases:
        if release["draft"] and release["tag_name"] in tags:
            sys.exit(
                f"::error::{release['tag_name']} is finished, but its release is still a draft."
                " Publish it by hand on the Releases page. Start this workflow again only for a further release."
            )


def latest_releases():
    """Newest first. GitHub shows drafts only to a token that may write. `gh` fills in the repository."""
    output = subprocess.run(
        ["gh", "api", "repos/{owner}/{repo}/releases?per_page=100"],
        check=True, stdout=subprocess.PIPE, text=True,
    ).stdout
    return json.loads(output)


if __name__ == "__main__":
    require_published(latest_releases)
