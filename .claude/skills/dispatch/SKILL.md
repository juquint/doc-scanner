---
name: dispatch
description: "Run the dispatcher once: keep its sessions going and start the next ready-for-agent issue. Use when the hourly scheduled task calls it, or the user asks to run the dispatcher."
---

# Dispatch

One session calls this skill every hour, because a new session for each run would lack the session tools. Keep that session small and each run cheap: look nothing up yourself, and leave `RUN.md` and the results to the subagents. Run them in the foreground.

1. **Check**: start the subagent `dispatch-check` with the prompt "Check now." If it answers `IDLE`, repeat its reason in one German sentence and end the run.
2. **Run**: on any other answer, or if that agent type is missing or fails, start one fresh `general-purpose` subagent with the prompt "Read `.claude/skills/dispatch/RUN.md` in /home/user/doc-scanner and follow it to the end yourself."
3. **Report**: repeat its report, and send a push notification if it calls for one.
