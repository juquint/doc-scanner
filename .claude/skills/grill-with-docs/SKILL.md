---
name: grill-with-docs
description: A relentless interview to sharpen a plan or design, which also creates docs (ADR's and glossary) as we go.
disable-model-invocation: true
---

Call the Skill tool twice, for "grilling" and "domain-modeling".

When the grilling is done and leads to a change, end by recommending exactly one next step, with a short reason:

- **Fits in this session**: a short issue with the goal, the decisions and the requirements, then the `implement` skill, right here. If an issue exists already, add them there. The automatic review sees only the diff and the issue, so a decision that is missing there looks like a mistake.
- **Larger**: `to-spec`, then `to-tickets`, then `implement-spec`.

Start it once the user agrees.
