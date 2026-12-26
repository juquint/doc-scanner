#!/usr/bin/env python3
"""Tells ci.yml whether there is anything to build and test, as `code=true` or `code=false`.

A PR that changes only files CI ignores has nothing to test, but it still needs a result, because the
check "CI passed" is required on main. In doubt the answer is true.
"""
import os

from require_ci import ignored_by_ci, same_code


def has_code(event):
    # A push to main that changes only ignored files does not start CI in the first place.
    # For a PR, GitHub checks out a merge commit, whose first parent is the target branch.
    return event != "pull_request" or not same_code("HEAD^1", ignored_by_ci())


if __name__ == "__main__":
    print(f"code={str(has_code(os.environ['GITHUB_EVENT_NAME'])).lower()}")
