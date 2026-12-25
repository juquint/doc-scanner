---
name: implement
description: "Implement one ticket, or a change agreed in the conversation, up to a reviewed PR. Use before changing code, whenever the work fits in one session."
---

Implement the work described in the spec or ticket, or agreed in the conversation.

If the user passes a ticket reference, fetch it (and its spec, if any) from the issue tracker and state its title before starting. If the reference is ambiguous, ask.

If the change touches files, stored data or background work, do what `docs/agents/failure-cases.md` asks for before coding.

Call the Skill tool with "tdd" where possible, at pre-agreed seams.

Run typechecking regularly, single test files regularly, and the full test suite once at the end.

Once done, commit your work on the PR's branch (see "Implementation and review" and "Branch names" in `CLAUDE.md`).

Then open a PR and follow `docs/agents/review.md` until its review is settled. That review takes the place of one in this session.
