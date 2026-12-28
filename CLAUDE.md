## Agent skills

### Issue tracker

Issues and specs live as GitHub issues in `juquint/doc-scanner`, managed with the `gh` CLI. See `docs/agents/issue-tracker.md`.

### Triage labels

The five default labels: `needs-triage`, `needs-info`, `ready-for-agent`, `ready-for-human`, `wontfix`. `ready-for-agent` makes the dispatcher start the issue without the user. Every issue also gets `bug` or `enhancement`, and every bug `occurred`, `realistic` or `rare`. See `docs/agents/triage-labels.md`.

### Domain docs

Single-context: one `GLOSSARY.md` and `docs/adr/` at the repo root. See `docs/agents/domain.md`.

### Supported setup

Judge bugs, findings, priorities and acceptance criteria by how the app's two users use it: see "Supported setup" in `docs/agents/failure-cases.md`. What lies outside is not dropped but filed under #74, for the day the app is published: see "Before publishing" in `docs/agents/issue-tracker.md`.

### Acceptance check

An issue that changes visible behaviour or stored data is done only once it has passed its acceptance check: run the `acceptance-check` skill before reporting it done, in cloud and local sessions alike. If the check cannot run, or covers only part of the change, report "implemented, not accepted", name the gap, and leave the issue open.

### Screen readers

Support for screen readers such as TalkBack waits until the app is to be published; #143 collects what is due then. Until then, specs, acceptance criteria, acceptance checks and review findings cover only what is seen and touched. Labels that already exist stay, because tests find elements by them.

### Implementation and review

Make every change through the `implement` skill, or `implement-spec` for a spec with several tickets, even when nothing was grilled or specified before. The exception is a change to exempt files only (see "Continuous integration"): it needs neither these skills nor a review.

One issue gets one PR. Everything for that issue goes there, including small follow-ups and fixes from the review.

- An issue too large to review in one PR: propose to the user how to split it into sub-issues, each with its own PR.
- A spec built with `implement-spec`: one PR for the spec and all its tickets.
- An issue still open after its PR was merged: the rest gets a new PR.
- A change without an issue: one PR, like an issue.

These skills end with a PR that you open yourself; the user permits that here, in cloud sessions too, without being asked again. Every PR that changes more than exempt files, except those from Dependabot, gets an automatic review. Do not merge such a PR, or call it ready to merge, before a review has finished and every finding is settled. Read `docs/agents/review.md` before opening the PR and before acting on a finding.

### Continuous integration

Every PR is built, tested and linted by `.github/workflows/ci.yml`, unless it changes only exempt files: `docs/`, `.claude/` and Markdown files in the repo root. For such a PR the run skips the build and passes within a minute.

Do not merge a PR, or call it ready to merge, while the check `CI passed` is missing, red or unfinished. The ruleset for `main` requires this check, so GitHub blocks such a merge, and any direct push of a commit without it. Do not work around it. GitHub does not check the review, so for that the rule above is the only gate.

A change to the database schema needs a migration and a test for it in `ArchiveMigrationTest`.

### Branch names

Name a branch `<type>/<slug>`: the type is the commit type of the change (`feat`, `fix`, `docs`, `ci`, `chore`, …), the slug two to five English words in kebab-case that say what changes, as in `feat/recognise-document-date`. Each PR gets its own branch, created from the latest `origin/main`; follow-ups to an open PR go on that PR's branch.

This holds in cloud sessions too. The user explicitly permits them to create and push such branches in place of the generated `claude/<random-name>` branch the session was assigned. Create the branch before the first commit, once the task is clear. If the push of a named branch is refused, push to the assigned branch and tell the user.

### Changelog and releases

A PR that changes something the user can notice adds a line under "Unreleased" in `CHANGELOG.md`: in German, from the user's point of view, under `### Neu`, `### Geändert` or `### Behoben`. The app shows the file itself, so keep each entry on one line and without Markdown formatting. Do not touch the released sections or set version numbers.

Releases are published by `.github/workflows/release.yml`, which only the user starts. See `docs/adr/0002-distribute-as-registered-apk.md`.
