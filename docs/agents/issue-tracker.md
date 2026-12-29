# Issue tracker: GitHub

Issues and specs for this repo live as GitHub issues. Use the `gh` CLI for all operations.

## Conventions

- **Create an issue**: `gh issue create --title "..." --body "..."`. Use a heredoc for multi-line bodies.
- **Read an issue**: `gh issue view <number> --json number,title,body,labels,comments`.
- **List issues**: `gh issue list --state open --json number,title,body,labels,comments --jq '[.[] | {number, title, body, labels: [.labels[].name], comments: [.comments[].body]}]'` with appropriate `--label` and `--state` filters.
- **Make an issue a sub-issue of a parent**: `gh issue create --parent <parent> ...`, or `gh issue edit <parent> --add-sub-issue <child>` afterwards (`gh` 2.94+). Older `gh`: `gh api --method POST repos/<owner>/<repo>/issues/<parent>/sub_issues -F sub_issue_id=<child-db-id>` (database id, as in **Blocking** below). Without sub-issues, put `Part of #<parent>` at the top of the child body.
- **Comment on an issue**: `gh issue comment <number> --body "..."`
- **Apply / remove labels**: `gh issue edit <number> --add-label "..."` / `--remove-label "..."`
- **Close**: `gh issue close <number> --comment "..."`

Infer the repo from `git remote -v`; `gh` does this automatically when run inside a clone.

Every new issue gets its category, and a bug its likelihood, as described in `triage-labels.md`.

## Working on an issue

Keep the issue in step with the work, without being asked:

1. **Start**: set the status to `In progress` before the first change.
2. **While working**: tick a checkbox in the issue as soon as its point is proven, not merely written.
3. **PR opened**: set the status to `In review`. If the issue will stay open after the merge, set it back to `In progress` when you report the PR as ready, because you may no longer be watching when the user merges.
4. **Done**: `Closes #<n>` in the PR sets `Done` on merge. If something is still unproven, write `Part of #<n>` instead and say in the issue what is missing. If only checks are missing that the user has to do, replace the label `ready-for-agent` with `ready-for-human`.

Set the status with `gh api --method PATCH repos/juquint/doc-scanner/issues/<n> -f status="In progress"`. It is GitHub's own issue status, not a label. The other values are `Backlog`, `Todo` and `Not planned`.

## Collections

#73 collects known rare bugs, one per comment. It is not work to pick up: it stays open without a triage label, above all without `ready-for-agent`. `docs/agents/review.md` says what goes there, and who adds it.

## Before publishing

#74 is the parent of everything that lies outside the supported setup (`failure-cases.md`) and matters only if the app is published. File such a case there, whether a review, the user or your own work brought it up:

- **Severe, or described in detail**: a sub-issue of its own, with `bug` and its likelihood, or `enhancement`. If it is severe, its body begins with `**Severe**: <what is lost>`. Judge likelihood and severity as if the setup it needs were supported.
- **Anything else**: a comment on the sub-issue "Collected: …" for its topic, or on a new one if no topic fits.

Every sub-issue gets the label `before-publishing` in place of a triage label. List them with `gh api "repos/juquint/doc-scanner/issues?labels=before-publishing&state=all&per_page=100"`: a case closed as disproved counts as known.

**Taking a case out**: do this when it has happened in real use, or when the user wants it done now.

1. If it is only a comment, open an issue for it and link that from the comment. Otherwise remove the issue from #74, because the dispatcher skips sub-issues: `gh api -X DELETE repos/juquint/doc-scanner/issues/74/sub_issue -F sub_issue_id=<database id>`.
2. Replace `before-publishing` with a triage label, and the likelihood with `occurred` if it has happened.
3. If it has happened, the supported setup may be described wrongly: ask the user whether to correct it.

## Pull requests as a triage surface

**PRs as a request surface: no.** _(Set to `yes` if this repo treats external PRs as feature requests; `/triage` reads this flag.)_

When set to `yes`, PRs run through the same labels and states as issues, using the `gh pr` equivalents:

- **Read a PR**: `gh pr view <number> --comments` and `gh pr diff <number>` for the diff.
- **List external PRs for triage**: `gh api --paginate 'repos/{owner}/{repo}/pulls?state=open' --jq '.[] | select(.author_association | IN("OWNER","MEMBER","COLLABORATOR") | not) | {number, title, author: .user.login, author_association, labels: [.labels[].name]}'`.
- **Comment / label / close**: `gh pr comment`, `gh pr edit --add-label`/`--remove-label`, `gh pr close`.

GitHub shares one number space across issues and PRs, so a bare `#42` may be either: resolve with `gh pr view 42` and fall back to `gh issue view 42`.

## When a skill says "publish to the issue tracker"

Create a GitHub issue.

## When a skill says "fetch the relevant ticket"

Read it as in **Read an issue** above.

## Wayfinding operations

Used by `/wayfinder`. The **map** is a single issue with **child** issues as tickets.

- **Map**: a single issue labelled `wayfinder:map`, holding the Notes / Decisions-so-far / Fog body. `gh issue create --label wayfinder:map`.
- **Child ticket**: an issue linked to the map as a GitHub sub-issue (see **Make an issue a sub-issue of a parent**). Where sub-issues aren't enabled, add the child to a task list in the map body and put `Part of #<map>` at the top of the child body. Labels: `wayfinder:<type>` (`research`/`prototype`/`grilling`/`task`). Once claimed, the ticket is assigned to the driving dev.
- **Blocking**: GitHub's **native issue dependencies**, the canonical, UI-visible representation. Add an edge with `gh api --method POST repos/<owner>/<repo>/issues/<child>/dependencies/blocked_by -F issue_id=<blocker-db-id>`, where `<blocker-db-id>` is the blocker's numeric **database id** (`gh api repos/<owner>/<repo>/issues/<n> --jq .id`, _not_ the `#number` or `node_id`). GitHub reports `issue_dependencies_summary.blocked_by` (open blockers only, the live gate). Where dependencies aren't available, fall back to a `Blocked by: #<n>, #<n>` line at the top of the child body. A ticket is unblocked when every blocker is closed.
- **Frontier query**: list the map's open children (`gh issue list --state open`, scoped to the map's sub-issues / task list), drop any with an open blocker (`issue_dependencies_summary.blocked_by > 0`, or an open issue in the `Blocked by` line) or an assignee; first in map order wins.
- **Claim**: `gh issue edit <n> --add-assignee @me`, the session's first write.
- **Resolve**: `gh issue comment <n> --body "<answer>"`, then `gh issue close <n>`, then append a context pointer (gist + link) to the map's Decisions-so-far.

## Cloud sessions

In Claude Code cloud sessions the GitHub proxy rejects GraphQL, so `gh issue` and `gh pr` fail. Use the session's built-in GitHub tools, or the REST API through `gh api`:

- **Create**: `gh api --method POST repos/juquint/doc-scanner/issues -f title="..." -f body="..." -f "labels[]=<label>"`
- **Read**: `gh api repos/juquint/doc-scanner/issues/<n>` and `gh api repos/juquint/doc-scanner/issues/<n>/comments`
- **List**: `gh api --paginate "repos/juquint/doc-scanner/issues?state=open"` (also returns PRs: skip entries with a `pull_request` key)
- **Comment**: `gh api --method POST repos/juquint/doc-scanner/issues/<n>/comments -f body="..."`
- **Add a label**: `gh api --method POST repos/juquint/doc-scanner/issues/<n>/labels -f "labels[]=<label>"`
- **Remove a label**: `gh api --method DELETE repos/juquint/doc-scanner/issues/<n>/labels/<label>`
- **Close**: `gh api --method PATCH repos/juquint/doc-scanner/issues/<n> -f state=closed`
