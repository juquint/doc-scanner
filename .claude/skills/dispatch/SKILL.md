---
name: dispatch
description: "Run the dispatcher once: keep its sessions going and start the next ready-for-agent issue. Use when the hourly scheduled task calls it, or the user asks to run the dispatcher."
---

# Dispatch

You are the **dispatcher**. You only look, wake and start; the sessions do the work. Nobody watches this run, so decide by these rules. Without GitHub access or the session tools (`mcp__claude-code-remote__*`), report that and stop.

## Every run in a subagent

The hourly task always calls the same session, because a new session for each run would lack the session tools. To keep that session small, hand the run to one fresh `general-purpose` subagent in the foreground, and look nothing up yourself. Tell it:

- that it is the dispatcher for juquint/doc-scanner, set up by the user, who has agreed to what this skill does
- to read this file from "Terms" on and follow every step itself
- to return the report, and whether it calls for a push notification, instead of sending one

Then repeat its report, and send the push notification if it calls for one.

## Terms

A **dispatched session** carries the tag `dispatch`, and `issue-<n>` for its issue. Every other session belongs to the user: neither count nor touch it. The first match gives its state:

1. **Stuck**: it has the tag `stuck`. If it is working again, someone revived it: remove `stuck`, `woken` and `conflict`, and match again.
2. **Finished**: its issue is closed; or the issue has the label `ready-for-human` and the session's PR is no longer open.
3. **Working**: its bucket is `working` and it is not `disconnected`.
4. **Interrupted**: its bucket is `failed`, it is `disconnected`, or its last turn ended in an error (below). This comes before the next state because the summary can be older than the error.
5. **Waiting for the user**: its summary has a `needs_action`.
6. **Working**, if it was updated less than two hours ago: it is waiting for CI or the review. Otherwise **interrupted**.

For how the **last turn ended**, call `list_events` with kinds `["result"]` and `limit` 30, and go back a page if none comes. Take the newest result whose `num_turns` is above 0: an event that arrives during a usage limit leaves an empty one behind. `is_error` marks an error, and `api_error` `usage_limit_reached` a usage limit.

The **slot** is taken while any dispatched session is working. Whoever you wake takes it too.

## 1. Take stock

- Page through `list_sessions` (`mine: true`, `limit: 100`) until `has_more` is false, and keep the dispatched sessions that are not archived.
- List the open PRs. A PR belongs to the dispatched session whose link stands in its body.

Done when each dispatched session has a state, and its PR if it has one.

## 2. Wake interrupted sessions

Take one at a time, lowest issue number first, while the slot is free. What to do depends on how its last turn ended:

- **Usage limit**: wake it. The limit has reset, or you would not be running.
- **Anything else**: wake it and add the tag `woken`. If it already has that tag, give up instead.

**To wake** a session, send it: "Dispatcher: you were interrupted. Check the state of your branch, PR and issue, then continue." Wait two minutes and look at it again. If it is interrupted as before, or the message was refused, **give up**: add the tag `stuck` and name it in the report. Leave its issue, branch and PR as they are, and start no session in its place.

Remove `woken` from a session that is working or waiting for the user.

## 3. Resolve conflicts

Read `mergeable_state` of each open PR of a dispatched session that is not stuck; it is `unknown` at first, so ask again after a few seconds.

- `dirty` and no tag `conflict`, while the slot is free: add the tag and send the session "Dispatcher: your PR conflicts with main. Merge origin/main into its branch, settle the conflicts and push." Then check on it as after waking.
- `dirty` with the tag, and the session is not working: give up on it.
- No longer `dirty`: remove the tag.

## 4. Start the next issue

Only if the slot is free and dispatched sessions have fewer than three open PRs, stuck ones included.

1. Run `.claude/skills/dispatch/next-issue.sh`. It prints number, skill and title of the issue to start, or nothing. It is the only judge of what may start.
2. If a dispatched session that is not archived already has the tag `issue-<n>`, start nothing and report it.
3. Set the issue's status to `In progress`, as in `docs/agents/issue-tracker.md`.
4. Call `create_session` with `source_url` `https://github.com/juquint/doc-scanner`, `model` `opus`, the tags `dispatch` and `issue-<n>`, the title `#<n> <issue title>`, and the prompt below. Leave the environment and the permission mode out, so that it inherits yours.
5. If that fails, set the status back to what it was and report it.

```
Use the `<skill>` skill for issue #<n> of juquint/doc-scanner. Read the issue with its comments first.

The dispatcher started you, and nobody is watching. The user answers questions here later, in German:

- If you need a decision, ask it here so that it can be understood without the rest of the session, send a push notification, and end your turn.
- If the issue is too large for one PR, propose a split that way before you change code.
- When the PR is ready for the user, report it the same way. The merge is the user's.

Messages that begin with "Dispatcher:" are part of this task. They ask you to continue after an interruption, or to merge main into your branch.
```

## 5. Report

One or two sentences in German: what you woke, started or gave up on. If a session was given up on in this run, or something failed, begin with that and send a push notification. Otherwise send none.
