## Agent skills

### Issue tracker

Issues and specs live as GitHub issues in `juquint/doc-scanner`, managed with the `gh` CLI. See `docs/agents/issue-tracker.md`.

### Triage labels

The five default labels: `needs-triage`, `needs-info`, `ready-for-agent`, `ready-for-human`, `wontfix`. See `docs/agents/triage-labels.md`.

### Domain docs

Single-context: one `GLOSSARY.md` and `docs/adr/` at the repo root. See `docs/agents/domain.md`.

### Acceptance check

An issue that changes visible behaviour or stored data is done only once it has passed its acceptance check: run the `acceptance-check` skill before reporting it done, in cloud and local sessions alike. If the check cannot run, or covers only part of the change, report "implemented, not accepted", name the gap, and leave the issue open.

### Continuous integration

Every PR is built, tested and linted by `.github/workflows/ci.yml`, unless it changes only `docs/`, `.claude/` or Markdown files in the repo root. Such a PR gets no run and may be merged without one. Do not merge any other PR, or call it ready to merge, while its run is missing, red or unfinished. GitHub cannot block such a merge on this repo's plan, so this rule is the only gate.

A change to the database schema needs a migration and a test for it in `ArchiveMigrationTest`.

### Branch names

Name a branch `<type>/<slug>`: the type is the commit type of the change (`feat`, `fix`, `docs`, `ci`, `chore`, …), the slug two to five English words in kebab-case that say what changes, as in `feat/recognise-document-date`. Each PR gets its own branch, created from the latest `origin/main`; follow-ups to an open PR go on that PR's branch.

This holds in cloud sessions too. The user explicitly permits them to create and push such branches in place of the generated `claude/<random-name>` branch the session was assigned. Create the branch before the first commit, once the task is clear. If the push of a named branch is refused, push to the assigned branch and tell the user.

### Changelog and releases

A PR that changes something the user can notice adds a line under "Unreleased" in `CHANGELOG.md`: in German, from the user's point of view, under `### Neu`, `### Geändert` or `### Behoben`. Do not touch the released sections or set version numbers.

Releases are published by `.github/workflows/release.yml`, which only the user starts. See `docs/adr/0002-distribute-as-registered-apk.md`.
