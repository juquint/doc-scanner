#!/usr/bin/env bash
# Prints the issue to start next as "<number> TAB <skill> TAB <title>", or nothing if none can start.
# Issues labelled prio-1 come first, then prio-2, then the rest; within each, rare bugs last, then the lowest number.
set -euo pipefail

REPO=juquint/doc-scanner
MIN_LABEL_AGE=900 # seconds; to-tickets needs a while to publish a spec with its tickets and blockers

# Fetches every page: `gh api --paginate` can stop after the first one in cloud sessions.
fetch_all() {
  local page=1 batch
  while :; do
    batch=$(gh api -X GET "$1" -F per_page=100 -F page="$page")
    jq -c '.[]' <<< "$batch"
    [ "$(jq length <<< "$batch")" -eq 100 ] || break
    page=$((page + 1))
  done
}

issues=$(fetch_all "repos/$REPO/issues?state=open&labels=ready-for-agent")

candidates=$(jq -rs '
  def priority: [.labels[].name] | if index("prio-1") then 1 elif index("prio-2") then 2 else 3 end;
  def is_rare: any(.labels[]; .name == "rare");
  map(select(
    .pull_request == null
    and .parent_issue_url == null
    and (.status.name // "Backlog" | IN("Backlog", "Todo"))
    and .issue_dependencies_summary.blocked_by == 0))
  | sort_by([priority, is_rare, .number])[]
  | [.number, (if .sub_issues_summary.total > 0 then "implement-spec" else "implement" end), .title]
  | @tsv' <<< "$issues")

while IFS=$'\t' read -r number skill title; do
  [ -n "$number" ] || continue
  events=$(fetch_all "repos/$REPO/issues/$number/events")
  age=$(jq -rs '
    map(select(.event == "labeled" and .label.name == "ready-for-agent").created_at) | max
    | if . then now - fromdate | floor else 0 end' <<< "$events")
  if [ "$age" -ge "$MIN_LABEL_AGE" ]; then
    printf '%s\t%s\t%s\n' "$number" "$skill" "$title"
    exit 0
  fi
done <<< "$candidates"
