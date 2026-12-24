# Review

`.github/workflows/review.yml` reviews a PR when it is opened or marked ready, and posts the report as a comment. It covers the same PRs as CI, except those from Dependabot. On any other PR the review never starts, not even through the label, and none is needed. The reviewer sees only the diff and the issue, not the session that wrote the change.

## From change to merge

1. **Open the PR** once the change is committed and pushed, and the acceptance check has run where `CLAUDE.md` asks for one.
2. **Stay on it** until CI and the review have finished. In a cloud session, subscribe to the PR's activity; locally, use `gh pr checks <n> --watch`. A failed review run is not a review: find the cause and start another. If CI ran but no review did, because the PR first changed only exempt files, start one with the label.
3. **Settle every finding** as described below, and push the fixes together.
4. **Report to the user**: what the review found, what you did about it, and what is theirs to decide. The merge is the user's decision.

## Settling a finding

A finding is a claim, not an instruction. Check it against the code and the issue first, then take the first case that fits:

- **It holds, the fix is clear and stays within the issue**: fix it. A **hint** may instead be left as it is, with the reason.
- **It is provably wrong**: reject it and cite the proof: a place in the code, a test, or the issue's text. "Unlikely" or "works as intended" without such proof is not one.
- **Anything else is the user's decision**: you are unsure whether it holds, there are several sensible fixes, the fix goes beyond the issue, or you would leave a **must fix** unfixed. Put the finding in plain words, give the arguments for and against, and recommend one option. Then wait for the answer.

Post one comment on the PR that lists every finding by its number with its outcome: fixed (commit), rejected (proof), left (reason), or decided by the user (decision). The review is **settled** when each finding has an outcome.

## Starting another review

Add the label `needs-review`. The workflow removes it once the review has ended; if it is still there, for example after a cancelled run, remove it first, because only adding it starts a review. In a cloud session:

`gh api --method POST repos/juquint/doc-scanner/issues/<n>/labels -f "labels[]=needs-review"`

Do so when the fixes change logic or stored data, or touch more than the places the findings named. Small fixes need no second review. The user can add the label at any time.
