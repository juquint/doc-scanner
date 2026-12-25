# Review

`.github/workflows/review.yml` reviews a PR when it is opened or marked ready, and posts the report as a comment. It covers the same PRs as CI, except those from Dependabot. On any other PR the review never starts, not even through the label, and none is needed. The reviewer sees only the diff, the issue and the PR's comments, not the session that wrote the change.

## From change to merge

1. **Open the PR** once the change is committed and pushed, and the acceptance check has run where `CLAUDE.md` asks for one.
2. **Stay on it** until CI and the review have finished. In a cloud session, subscribe to the PR's activity; locally, use `gh pr checks <n> --watch`. A failed or incomplete review run is not a review: find the cause and start another. If CI ran but no review did, because the PR first changed only exempt files, start one with the label.
3. **Settle every finding** as described below, and push the fixes together.
4. **Report to the user**: what the review found, what you did about it, and what is theirs to decide. The merge is the user's decision.

## Marks

The reviewer gives each finding one mark. "Realistic", "rare" and "severe" are defined in `failure-cases.md`.

| Mark | Meaning | Outcome |
|---|---|---|
| **must fix** | a missed requirement, a breach of a documented rule, or a realistic bug that the PR causes or its issue is about | fix it in this PR |
| **follow-up** | any other realistic bug that is older than the PR, or a rare but severe bug of any age | open an issue with `needs-triage`; the PR does not wait for it |
| **rare** | a rare bug that is not severe | add a comment to #73, in the form described there |
| **hint** | everything else, always including code smells | fix it, or leave it with the reason |

A **follow-up** or **rare** bug that the PR causes is fixed right here instead if the fix is small and stays in one place. Look for an existing issue or comment before adding one.

## Settling a finding

A finding is a claim, not an instruction. Check it against the code and the issue first, its mark included, then take the first case that fits:

- **It is provably wrong**: reject it and cite the proof: a place in the code, a test, or the issue's text. "Unlikely" or "works as intended" without such proof is not one. For a wrong mark, cite the definition and use the right one.
- **It holds, and its outcome in the table is clear**: do that.
- **Anything else is the user's decision**: you are unsure whether it holds, there are several sensible fixes, the fix goes beyond the issue, or you would leave a **must fix** unfixed. Put the finding in plain words, give the arguments for and against, and recommend one option. Then wait for the answer.

Fix the **cause**, not the path the finding describes:

1. Name the cause in one sentence. Findings that share one get one fix.
2. Search for the same weakness elsewhere, and fix it there too if it lies within the issue.
3. Work through the checklist in `failure-cases.md` for the fix itself. Most late findings so far were created by the fix before.

Post one comment on the PR that lists every finding by its number with its outcome: fixed (commit), follow-up (issue), rare (link to the comment), rejected (proof), left (reason), or decided by the user (decision). The review is **settled** when each finding has an outcome.

## The second review

Start it when the fixes change logic or stored data, or touch more than the places the findings named. Small fixes need none. It covers what has changed since the last finished review and what that affects.

**Two reviews are the limit.** Once the second is settled without a **must fix**, the PR is done; fix only hints that leave the logic alone. If the second still has a **must fix**, stop before fixing it: tell the user what keeps causing these findings, and recommend one way on:

- simplify the change, so that the cause goes away,
- move the case to an issue of its own,
- fix it and run one more review.

To start a review, add the label `needs-review`. The user can do so at any time. The workflow removes it once the review has ended; if it is still there, for example after a cancelled run, remove it first, because only adding it starts a review. In a cloud session:

`gh api --method POST repos/juquint/doc-scanner/issues/<n>/labels -f "labels[]=needs-review"`
