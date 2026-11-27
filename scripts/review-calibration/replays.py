"""How each setup reviewed the same merged pull requests: Shifting's replays, read from its database without writing."""

import json
from statistics import mean

import records

NEAR_LINES = 3  # as Shifting's replays match a finding to a maintainer comment
QUERIES = (
    "SELECT setting_value FROM app_settings WHERE setting_key LIKE 'workspace.reviewReplays.%'",
    "SELECT run.review_id, run.state, run.created_at, run.ended_at, run.steps_json, run.turn_ids_json FROM agent_review_run run "
    "JOIN agent_review review ON review.id = run.review_id WHERE review.replay_id IS NOT NULL ORDER BY run.ordinal",
    "SELECT turn.id, COALESCE(turn.requested_model, turn.model), turn.effort, turn.elapsed_millis, turn.output_tokens, turn.tool_calls, turn.cost FROM agent_turn turn "
    "JOIN agent_review review ON review.task_id = turn.task_id WHERE review.replay_id IS NOT NULL",
    "SELECT finding.id, finding.review_id, finding.severity, finding.title, finding.anchor_json FROM agent_review_finding finding "
    "JOIN agent_review review ON review.id = finding.review_id WHERE review.replay_id IS NOT NULL AND finding.state != 'WITHDRAWN' "
    "AND finding.origin = 'AUTOMATIC' ORDER BY finding.ordinal",
)


def runs(database):
    """One row per replayed review, the newest replay first: its pull request, setup, minutes, tokens, the findings it
    selected, and which maintainer comments it raised. A comment is raised as Shifting's Replays decide it: a finding on
    the same file and side within a few lines, unless the user marked it otherwise there."""
    stored, run_rows, turn_rows, finding_rows = records.rows(database, *QUERIES)
    latest = {review: row for review, *row in run_rows}  # ordered by ordinal, so the last run of a review stays
    turns = {turn: row for turn, *row in turn_rows}
    findings = {}
    for finding, review, severity, title, anchor in finding_rows:
        findings.setdefault(review, []).append({"id": finding, "severity": severity, "title": title, "anchor": json.loads(anchor) if anchor else None})
    made = []
    for (value,) in stored:
        for replay in json.loads(value)["replays"]:
            for side in replay["sides"]:
                if side["reviewId"] in latest:
                    made.append(run(replay, side, latest[side["reviewId"]], turns, findings.get(side["reviewId"], [])))
    return sorted(made, key=lambda row: row["startedAt"], reverse=True)


def run(replay, side, latest, turns, findings):
    state, created, ended, steps, turn_ids = latest
    used = [turns[turn] for turn in json.loads(turn_ids) if turn in turns]
    validations = [step["validation"] for step in json.loads(steps or "[]") if step.get("validation")]
    chosen = set(validations[-1]["selectedFindingIds"]) if state == "ACCEPTED" and validations else set()
    kept = [finding for finding in findings if finding["id"] in chosen]
    marks = replay.get("marks") or {}
    comments = []
    for comment in replay["comments"]:
        marked = marks.get(f"{comment['id']}:{'with' if side['memory'] else 'without'}")
        comments.append({"id": comment["id"], "path": comment["path"], "line": comment.get("line"), "body": comment["body"], "url": comment["url"],
                         "raised": marked if marked is not None else any(raises(finding["anchor"], comment) for finding in kept)})
    costs = [turn[5] for turn in used]
    return {"replay": replay["id"], "number": replay["number"], "title": replay["title"], "startedAt": replay["createdAt"], "memory": side["memory"],
            "review": side["reviewId"], "setup": f"{used[0][0]} {used[0][1]}" if used else "not known", "state": state,
            "minutes": minutes(created, ended), "investigate": used[0][2] / 60000 if used else None,
            "check": sum(turn[2] for turn in used[1:]) / 60000 if len(used) > 1 else None,
            "outputTokens": sum(turn[3] for turn in used), "tools": sum(turn[4] or 0 for turn in used),
            "cost": None if not costs or None in costs else float(sum(costs)),
            "findings": [{"severity": finding["severity"], "title": finding["title"]} for finding in kept], "comments": comments}


def raises(anchor, comment):
    """Whether a finding sits on the comment's file and side, with lines within NEAR_LINES of the comment's."""
    return (anchor is not None and comment.get("line") is not None and anchor["path"] == comment["path"] and anchor["side"] == comment["side"]
            and anchor["startLine"] - NEAR_LINES <= comment["line"] and (comment.get("startLine") or comment["line"]) <= anchor["endLine"] + NEAR_LINES)


def minutes(start, end):
    return (records.moment(end) - records.moment(start)) / 60 if start and end else None


def by_setup(rows):
    """For each setup, the average of what its finished reviews took and found. Setups compare fairly only on the same pull requests."""
    made = []
    for setup in dict.fromkeys(row["setup"] for row in rows):
        done = [row for row in rows if row["setup"] == setup and row["state"] == "ACCEPTED"]
        if not done:
            continue
        costs = [row["cost"] for row in done if row["cost"] is not None]
        made.append({"setup": setup, "reviews": len(done), "pull requests": len({row["number"] for row in done}),
                     "minutes": mean(row["minutes"] for row in done if row["minutes"] is not None),
                     "investigate": mean(row["investigate"] for row in done if row["investigate"] is not None),
                     "check": mean(row["check"] for row in done if row["check"] is not None) if any(row["check"] is not None for row in done) else None,
                     "output tokens": mean(row["outputTokens"] for row in done), "tool calls": mean(row["tools"] for row in done),
                     "cost": mean(costs) if len(costs) == len(done) else None, "findings": sum(len(row["findings"]) for row in done),
                     "comments raised": f"{sum(comment['raised'] for row in done for comment in row['comments'])} of {sum(len(row['comments']) for row in done)}"})
    return made
