# Review

`.github/workflows/review.yml` reviews a PR when it is opened or marked ready, and posts the report as a comment. It covers the PRs that CI builds, except those from Dependabot. On any other PR the review never starts, not even through the label, and none is needed. The reviewer sees only the diff, the issue and the PR's comments, not the session that wrote the change.

## From change to merge

1. **Open the PR** once the change is committed and pushed, and the acceptance check has run where `CLAUDE.md` asks for one.
2. **Stay on it** until CI and the review have finished. In a cloud session, subscribe to the PR's activity; locally, use `gh pr checks <n> --watch`. It can stop early, because GitHub lists a job only once those before it are done: CI has finished only when `CI passed` has a result, so run the command again until it does. A failed or incomplete review run is not a review: find the cause and start another. If CI built the PR but no review ran, because the PR first changed only exempt files, start one with the label.
3. **Settle every finding** as described below, and push the fixes together.
4. **Report to the user**: what the review found, what you did about it, and what is theirs to decide. The merge is the user's decision.
5. **Let go of the PR** once it is ready: `CI passed` is green on the newest commit, the review is settled if the PR needs one, and no question to the user is open. Every later message to an idle session stores its whole context again, so finish here:
   1. Do what would otherwise wait for the merge, such as the issue's status and what is still to be checked.
   2. Post a comment on the PR that begins with `Ready at <full commit hash>`. The dispatcher looks for it.
   3. Unsubscribe from the PR and delete your own scheduled check-ins for it. The exception is a PR whose merge leaves work for an agent on its issue: stay subscribed, and go on with that work after the merge.
   4. Ask the user to merge on GitHub. If you have unsubscribed, tell them that you no longer see the PR and that they need to write here if a new review or comment on it needs an answer.

   If you push to the PR again, go back to "Stay on it". If you only settle something new there, repeat this step, and read the newest comments and reviews once more before you post the comment.

## Marks

The reviewer gives each finding one mark. "Realistic", "rare" and "severe" are defined in `failure-cases.md`.

| Mark | Meaning | Outcome |
|---|---|---|
| **must fix** | a missed requirement, a breach of a documented rule, any bug the issue is about, or a realistic bug that the PR causes | fix it in this PR |
| **own issue** | a realistic bug that is older than the PR, or a rare but severe one of any age | open an issue with `needs-triage`, `bug` and `realistic` or `rare`; the PR does not wait for it |
| **rare** | a rare bug that is not severe | add a comment to #73, in the form described there |
| **hint** | everything else, always including code smells | fix it, or leave it with the reason |

If two marks fit, the upper one counts. An **own issue** or **rare** bug that the PR causes is fixed right here instead if the fix is small and stays in one place. Look for an existing issue or comment before adding one. A bug seen only in English is a **hint**, unless it is severe.

Bugs outside the supported setup, unless the issue is about them, get no mark and no number. The report lists them at its end and says which are severe. Whoever settles it files the new ones under #74, as described under "Before publishing" in `issue-tracker.md`. The exception is a severe one that the PR causes: if the fix is small and stays in one place, fix it right here.

## Settling a finding

A finding is a claim, not an instruction. Check it against the code and the issue first, its mark included, then take the first case that fits:

- **It is provably wrong**: reject it and cite the proof: a place in the code, a test, or the issue's text. "Unlikely" or "works as intended" without such proof is not one. For a wrong mark, cite the definition and use the right one.
- **It holds, and what to do is clear**: do what the table says. For a fix in this PR, that means there is one sensible fix and it stays within the issue.
- **Anything else is the user's decision**: you are unsure whether it holds, there are several sensible fixes, the fix goes beyond the issue, or you would leave a **must fix** unfixed. Put the finding in plain words, give the arguments for and against, and recommend one option. Then wait for the answer.

Fix the **cause**, not the path the finding describes:

1. Name the cause in one sentence. Findings that share one get one fix.
2. Search for the same weakness elsewhere, and fix it there too if it lies within the issue.
3. Work through the checklist in `failure-cases.md` for the fix itself. Most late findings so far were created by the fix before.

Post one comment on the PR that lists every finding by its number with its outcome: fixed (commit), own issue (link), rare (link to the comment), rejected (proof), left (reason), mark changed (from, to and why), or decided by the user (decision). The review is **settled** when each finding has an outcome and each new bug outside the supported setup is fixed here or filed under #74. The comment names those too, with the commit or link.

## First and second review

**The first review** looks for everything at once, in the whole diff. A reviewer of its own looks only for bugs, works through the checklist in `failure-cases.md`, and reports rare ones too. For each bug it looks for the same weakness elsewhere.

**The second review** covers what has changed since the last finished review and what that affects. An older **must fix** it comes across is still reported. After a rebase, or if nothing has changed, the whole PR is reviewed again. Start it when the fixes change logic or stored data, or touch more than the places the findings named. Small fixes need none.

**Two reviews are the limit.** After the second, fix only what leaves the logic alone; everything else gets its outcome without a fix here. If a **must fix** of the second holds, or you lowered its mark, stop before fixing it: tell the user what keeps causing these findings, and recommend one way on:

- simplify the change, so that the cause goes away,
- move the case to an issue of its own,
- fix it.

Run a third review only if what you then change brings new logic, or can delete or overwrite PDFs or stored data. Any other correction needs none.

To start a review, add the label `needs-review`. The user can do so at any time. The workflow removes it once the review has ended; if it is still there, for example after a cancelled run, remove it first, because only adding it starts a review. In a cloud session:

`gh api --method POST repos/juquint/doc-scanner/issues/<n>/labels -f "labels[]=needs-review"`
