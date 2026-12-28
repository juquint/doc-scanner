# Triage Labels

The skills speak in terms of five canonical triage roles. This file maps those roles to the actual label strings used in this repo's issue tracker.

| Label in mattpocock/skills | Label in our tracker | Meaning                                  |
| -------------------------- | -------------------- | ---------------------------------------- |
| `needs-triage`             | `needs-triage`       | Maintainer needs to evaluate this issue  |
| `needs-info`               | `needs-info`         | Waiting on reporter for more information |
| `ready-for-agent`          | `ready-for-agent`    | Fully specified, ready for an AFK agent  |
| `ready-for-human`          | `ready-for-human`    | Requires human work, or the user's check |
| `wontfix`                  | `wontfix`            | Will not be actioned                     |

`ready-for-agent` starts work: the dispatcher (skill `dispatch`) picks up such an issue by itself, 15 minutes after it was labelled at the earliest, unless it is a sub-issue. For a spec, label the parent issue only once its tickets and their blockers are in place.

## Category and likelihood

Set these when you create an issue, next to its triage label. An issue outside the supported setup gets `before-publishing` instead of a triage label: see "Before publishing" in `issue-tracker.md`.

- **Every issue** gets `bug` (something is broken) or `enhancement` (new feature or improvement).
- **Every bug** also gets exactly one of these:

| Label       | Meaning                                                                    |
| ----------- | -------------------------------------------------------------------------- |
| `occurred`  | It has happened in real use. A test or an acceptance check does not count. |
| `realistic` | Only found so far, for example by a review, and realistic                  |
| `rare`      | Only found so far, and rare                                                |

"Realistic" and "rare" are defined in `failure-cases.md`. When the user reports a bug from real use that already has an issue, open or closed, replace its label with `occurred`, and reopen it if it is closed. If it has the label `before-publishing`, or is only a comment below #74, also take it out as described under "Before publishing" in `issue-tracker.md`.

#73, #74 and the sub-issues "Collected: …" get neither category nor likelihood.

## Priority

The dispatcher starts `ready-for-agent` issues in this order: those labelled `prio-1`, then `prio-2`, then those with neither. Within each group, bugs labelled `rare` come last, after features too; otherwise the lowest number comes first. `prio-1` also puts a single issue first. Priorities are the user's decision: set one only when they ask for it.

## Using the table

When a skill mentions a role (e.g. "apply the AFK-ready triage label"), use the corresponding label string from this table.

Edit the "Label in our tracker" column to match whatever vocabulary you actually use.
