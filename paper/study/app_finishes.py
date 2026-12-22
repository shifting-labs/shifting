#!/usr/bin/env python3
"""Read the finishes of the app's agent tasks as finish records, for the replay and the labels.

    python3 study/app_finishes.py --self-test
    python3 study/app_finishes.py --data DIR --repo OWNER/NAME [--repo OWNER/NAME ...] [--freeze TIME] > finishes.jsonl

DIR is the app's data folder, or a copy of it, holding shifting.db and agent-runtime/<task>/events.jsonl. The
database opens read-only, and only the columns in READABLE can be read, so sign-ins and keys stay out of reach.

A finish is the end of a turn that completed, or an agent's pause to ask approval (the paper's Terms). A turn and the
turns the app runs after it for the same request, such as publishing its pull request, make one finish, as the app
shows one result for them. A finish that ended before --freeze is in the development set ("dev"), one at or after it
in set A ("A"). Each record also holds the app's live reads of the finish. Like the replay, this file stops when a
line of the app's code it copies has changed (MIRRORED).
"""

import argparse
import json
import re
import sqlite3
import sys
import tempfile
from datetime import datetime, timedelta, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import replay  # noqa: E402

NOTICES = replay.APP + "notices/"
SPI = "backend/agent-spi/src/main/java/io/github/shiftinglabs/shifting/agent/spi/"
PUSH, CLOSE = "push_task_branch", "close_task_pull_request"
REPORTED = 400  # bytes of the agent's report on a card's line
READ_FIRST = re.compile(r"^(?:Private (?:local review comment|learning discussion|review finding|shared talk)|Notes from the Assistant) [^ \t\n\x0b\f\r]+\.\n.*?\n\nUser comment:\n", re.S)
PARENTS = ("parent_user_turn_id", "privacy_repair_parent_user_turn_id", "refinement_parent_user_turn_id")
OUTPUT = 2000  # characters of a command's output kept for the labelers; the read sees no output
SETTLED = "DEVELOPMENT_AUTOMATION_UPDATED"  # the lifecycle line written as a request's automation settles or stops
TURN = ("id", "created_at", "ended_at", "development_origin_kind", "development_result", *PARENTS, "lane_id", "maximum_runtime_millis")
ENTITY = "backend/persistence-sqlite/src/main/java/io/github/shiftinglabs/shifting/persistence/sqlite/entity/"

READABLE = {
    "agent_task": {"id", "interactive", "repository_owner", "repository_name", "title", "generated_branch", "lane_id"},
    "agent_turn": {"task_id", "state", *TURN},
    "agent_review": {"task_id"},
    "agent_approval": {"id", "task_id", "turn_id", "requested_at", "resolved_at", "outcome", "authorization_json", "answers_json"},
    "assistant_assessment": {"task_id", "notice_id", "state", "value"},
    "pull_request_task": {"id", "repo", "number"},
    "pull_requests": {"id", "repo", "number", "head_ref", "draft", "created_at", "merged_at", "closed_at"},
    "pr_timeline": {"pr_id", "event", "timestamp"},
}

MIRRORED = {
    NOTICES + "AppNotice.java": ['return "“" + ContextText.lineExcerpt(title, 80) + "”: " + message;'],
    NOTICES + "AppNoticeService.java": [
        "private static final int REPORTED = 400;",
        "Optional<String> said = report.map(text -> lineExcerpt(text, REPORTED));",
        'return Optional.of(standing.orElseThrow() + ". " + said.orElseThrow());',
        "return standing.or(() -> said);",
        "reported(delivered.map(AppNoticeService::standing), ResultDigestService.workReport(turn, turns)))",
        '.orElse("The latest response is ready to read.");',
        'String name = "PR #" + pullRequest.number();',
        'return name + " " + pullRequest.state();',
        'return (pullRequest.draft() ? "Draft " + name : name) + checks;',
        "lineExcerpt(task.title(), 160), pullRequest, pullRequestTitle, branch, changes, lineExcerpt(message, 280), repository(task), task.laneId().value(),",
        "Optional<AgentTurn> published = report.filter(turn -> turn.state() == TurnState.COMPLETED && !task.developmentDeliveryPending() && origin(turn, CREATE_DRAFT_PR)",
        "&& turn.developmentResult().filter(DevelopmentResultReport::readyForDelivery).isPresent()",
        "if (held.filter(this::waitingForAnswer).isPresent()) {",
        "return report.asks() && report.question().filter(question -> answered(turn.taskId(), turn.id(), question.text())).isEmpty();",
    ],
    NOTICES + "ResultDigestService.java": [
        "if (turn.developmentResult().filter(DevelopmentResultReport::readyForDelivery).isEmpty()) {",
        "return turn.developmentOrigin().map(DevelopmentTurnOrigin::parentUserTurnId).flatMap(turns::find).flatMap(ResultDigestService::said).or(() -> own);",
        "return turn.developmentResult().flatMap(DevelopmentResultReport::message).filter(text -> !text.isBlank());",
    ],
    replay.CONTEXT: ['return prefix(text, maximumBytes - 3) + "…";', "return excerpt(oneLine(text), maximumBytes);"],
    SPI + "DevelopmentResultReport.java": [
        "return !readyForDelivery && (question.isPresent() || message.filter(text -> text.contains(TaskPublicationBridge.PUSH_TOOL_NAME)",
        "|| text.contains(TaskPublicationBridge.CLOSE_TOOL_NAME)).isPresent());",
    ],
    SPI + "TaskPublicationBridge.java": [f'public static final String PUSH_TOOL_NAME = "{PUSH}";', f'public static final String CLOSE_TOOL_NAME = "{CLOSE}";'],
    replay.AGENT + "AgentApproval.java": [
        ".anyMatch(answer -> !answer.getValue().isBlank() && questionKey(answer.getKey()).equalsIgnoreCase(prompt));",
        r'return text.strip().replaceAll("\\s+", " ").replaceFirst("[?？]$", "").stripTrailing();',
    ],
    replay.AGENT + "SentWords.java": [
        'private static final String USER_COMMENT = "User comment:";',
        r'"^(?:Private (?:local review comment|learning discussion|review finding|shared talk)|Notes from the Assistant) \\S+\\.\\n.*?\\n\\n"',
        r'+ USER_COMMENT + "\\n", Pattern.DOTALL);',
    ],
    replay.FOLLOWING: ["AgentLaneId lane = settings.flatMap(AgentTurnSettings::laneId).orElse(task.laneId());"],
    ENTITY + "AgentTurnEntity.java": ["Optional.ofNullable(settings).filter(value -> value.maximumRuntimeMillis() != null).map(AgentTurnSettingsColumns::toDomain),"],
    ENTITY + "AgentTurnSettingsColumns.java": ["Optional.ofNullable(laneId).map(AgentLaneId::new)"],
}


def changed(root=replay.REPOSITORY):
    gone = []
    for name, lines in MIRRORED.items():
        source = (root / name).read_text(encoding="utf-8")
        gone += [f"{name}: {line}" for line in lines if line not in source]
    return gone


def connect(path):
    """The database, read-only, refusing every column READABLE does not name."""
    con = sqlite3.connect(f"file:{path}?mode=ro", uri=True)

    def guard(action, table, column, database, trigger):
        if action == sqlite3.SQLITE_READ and column not in READABLE.get(table, ()):
            return sqlite3.SQLITE_DENY
        return sqlite3.SQLITE_OK

    con.set_authorizer(guard)
    return con


def when(value):
    """A stored time in UTC: ISO 8601 with up to nanoseconds and any offset, or a number since 1970: seconds, as a
    read's JSON keeps them, or milliseconds, as the database's columns do."""
    if value is None or value == "":
        return None
    if isinstance(value, (int, float)) or str(value).isdigit():
        number = float(value)
        return datetime.fromtimestamp(number if abs(number) < 1e11 else number / 1000, timezone.utc)  # 1e11 s is in 5138; 1e11 ms in 1973
    found = re.fullmatch(r"(\d{4}-\d\d-\d\d)[T ](\d\d:\d\d:\d\d)(?:\.(\d+))?(Z|[+-]\d\d:?\d\d)?", value.strip())
    if not found:
        raise ValueError(f"not a time: {value!r}")
    stamp = datetime.fromisoformat(f"{found[1]}T{found[2]}.{(found[3] or '0')[:6].ljust(6, '0')}")
    zone = found[4] or "Z"
    if zone != "Z":
        stamp -= (1 if zone[0] == "+" else -1) * timedelta(hours=int(zone[1:3]), minutes=int(zone[-2:]))
    return stamp.replace(tzinfo=timezone.utc)


def iso(stamp):
    return stamp.strftime("%Y-%m-%dT%H:%M:%S.%fZ")


# The app's words for a finish

def excerpt(text, most):
    """ContextText.excerpt: at most `most` UTF-8 bytes, a cut one ending in an ellipsis that counts toward them."""
    data = text.encode("utf-8", "surrogatepass")
    return text if len(data) <= most else data[:most - 3].decode("utf-8", "ignore") + "…"


def line_excerpt(text, most):
    return excerpt(replay.one_line(text), most)


def ready(turn):
    return bool(turn["result"] and turn["result"].get("readyForDelivery"))


def asks(result):
    """DevelopmentResultReport.asks: a report not ready that asks a question, or asks to push or close."""
    message = result.get("message") or ""
    return not result.get("readyForDelivery") and (result.get("question") is not None or PUSH in message or CLOSE in message)


def answered(con, turn):
    """AgentApproval.answers: whether the developer already answered the report's question on one of the turn's cards. ponytail: a
    subagent's card counts too, which the app leaves out; telling them apart takes the request, which this file does not read."""
    key = lambda text: replay.strip_trailing(re.sub("[?？]$", "", replay.one_line(text))).lower()
    question = (turn["result"].get("question") or {}).get("text")
    cards = con.execute("select answers_json from agent_approval where turn_id = ? and answers_json is not null", (turn["id"],))
    return question is not None and any(not replay.blank(answer) and key(asked) == key(question) for (raw,) in cards for asked, answer in json.loads(raw).items())


def said(turn):
    message = (turn["result"] or {}).get("message")
    return None if message is None or replay.blank(message) else message


def work_report(turn, turns):
    """ResultDigestService.workReport: the agent's own report; for a turn that published the work, its request's."""
    own = said(turn)
    if not ready(turn):
        return own
    parent = turns.get(next((turn[name] for name in PARENTS if turn[name]), None))
    return (said(parent) if parent else None) or own


def standing(pr):
    """AppNoticeService.standing, with the checks unknown, which the app writes as nothing."""
    name = f"PR #{pr['number']}"
    if pr["state"] in ("merged", "closed"):
        return f"{name} {pr['state']}"
    return ("Draft " + name) if pr["draft"] else name


def card_line(title, pr, report):
    """The line of a finished turn's card: AppNoticeService.finished's message, as notice() cuts it and the title,
    joined by AppNotice.summaryLine."""
    stand = standing(pr) if pr else None
    told = line_excerpt(report, REPORTED) if report else None
    message = f"{stand}. {told}" if stand and told else stand or told or "The latest response is ready to read."
    return "“" + line_excerpt(line_excerpt(title, 160), 80) + "”: " + line_excerpt(message, 280)


def pull_request_at(con, task, branch, at):
    """The task's pull request as TaskPullRequestOwnership.linkedPullRequest finds it, as it stood at `at`: the one
    assigned to the task, else the newest open one on the task's branch, else the newest merged one there; a closed one
    is never linked. Whether it was a draft comes from its timeline. Whether it merged cleanly, its checks and its
    reviews at that time are not kept, so they are unknown."""
    assigned = con.execute("select repo, number from pull_request_task where id = ?", (task,)).fetchone()
    columns = "select id, repo, number, draft, created_at, merged_at, closed_at from pull_requests where "
    rows = con.execute(columns + "repo = ? and number = ?", assigned) if assigned else con.execute(columns + "head_ref = ?", (branch,)) if branch else ()
    found = []
    for row in rows:
        if when(row[4]) and when(row[4]) > at:
            continue  # not opened yet
        merged, closed = when(row[5]), when(row[6])
        found.append((row, "merged" if merged and merged <= at else "closed" if closed and closed <= at else "open"))
    if not assigned:
        newest = lambda state: sorted((one for one in found if one[1] == state), key=lambda one: one[0][2])[-1:]
        found = newest("open") or newest("merged")
    if not found:
        return None
    row, state = found[0]
    changes = sorted((when(stamp), event) for event, stamp in con.execute(
        "select event, timestamp from pr_timeline where pr_id = ? and event in ('ready_for_review', 'convert_to_draft')", (row[0],)))
    earlier = [event for stamp, event in changes if stamp <= at]
    draft = earlier[-1] == "convert_to_draft" if earlier else changes[0][1] == "ready_for_review" if changes else bool(row[3])
    return {"repo": row[1], "number": row[2], "state": state, "draft": state == "open" and draft}


def facts(pr):
    """The pull request as the replay gives it to the read."""
    if not pr:
        return None
    state = "open as a draft" if pr["draft"] else pr["state"]
    return {"repo": pr["repo"], "number": pr["number"], "state": state, "mergeable": None, "checks": None, "review": None, "requested_reviewers": None}


# The task's history

def simplify(event, size):
    """One line of the task's log as a finish record's event: what the read and the labelers use, and its size."""
    kind, payload = event["type"], event.get("payload") or {}
    out = {"seq": event["sequence"], "at": event["occurredAt"], "turn": event.get("turnId"), "bytes": size}
    if kind == "user_message":
        return {**out, "type": "user", "words": READ_FIRST.sub("", payload["text"], count=1)}
    if kind == "assistant_message":
        return {**out, "type": "agent", "text": payload["text"], "phase": payload.get("phase")}
    if kind == "development_result":
        return {**out, "type": "readiness", "ready": payload["readyForDelivery"], "message": payload.get("message")}
    if kind == "command":
        output = payload.get("output")
        return {**out, "type": "command", "argv": payload["argv"], "state": payload["state"], "exit": payload.get("exitCode"),
                "output": None if output is None else output[-OUTPUT:]}
    if kind == "approval_resolved":
        rule = payload.get("authorization")
        rules = [{"ruleId": rule["ruleId"], "ruleName": rule["ruleName"], "ruleVersion": rule["ruleVersion"], "outcome": payload["outcome"],
                  "detail": rule.get("reason") or f"Permission request {payload['approvalId']}"}] if rule else []
        return {**out, "type": "approval", "outcome": payload["outcome"], "rules": rules}
    if kind == "lifecycle":
        return {**out, "type": "lifecycle", "phase": payload["phase"], "message": payload["message"]}
    shown = {name: value for name, value in payload.items() if isinstance(value, (str, bool, int)) and len(str(value)) <= 1000}
    return {**out, "type": kind, **({} if kind == "usage" else shown)}


def task_events(runtime, task):
    """The task's log, oldest first. A last line still being written is left out."""
    path = Path(runtime) / task / "events.jsonl"
    events = []
    for raw in path.read_bytes().split(b"\n") if path.is_file() else ():
        try:
            events.append(simplify(json.loads(raw), len(raw)))
        except ValueError:
            continue
    return events


def upto(events, at):
    return [event for event in events if when(event["at"]) <= at]


def lane(lane_id, maximum_runtime_millis, task_lane):
    """The agent the app runs a turn's read through: the turn's own, when the turn kept its settings, else the task's."""
    return lane_id if maximum_runtime_millis is not None and lane_id else task_lane


def live_reads(con):
    """The app's own reads of each finish, by the card they answered, oldest first."""
    reads = {}
    for task, notice, state, raw in con.execute("select task_id, notice_id, state, value from assistant_assessment"):
        value = json.loads(raw)
        report = value.get("report") or {}
        reads.setdefault((task, notice), []).append({
            "state": state, "at": value.get("at"), "inbox": not value.get("conversationId"), "requested": bool(value.get("requested")),
            "line": value.get("sourceLine"), "delivery": report.get("delivery"), "read": value.get("read")})
    return {key: sorted(found, key=lambda one: when(one["at"]) or datetime.min.replace(tzinfo=timezone.utc)) for key, found in reads.items()}


def title_then(reads, title):
    """The task's title as the card the app first read for the finish showed it, cut as the card cuts it; else today's,
    which a later rename may have changed: the log notes a rename but not the title."""
    for one in reads:
        line = one.get("line") or ""
        if line.startswith("“") and "”: " in line:
            return line[1:line.index("”: ")]
    return title


def finishes(con, runtime, repos, freeze=None):
    """Every finish of the interactive development tasks in `repos`, in time order."""
    live, found = live_reads(con), []
    reviewed = {row[0] for row in con.execute("select task_id from agent_review")}
    for task, owner, short, title, branch, task_lane in con.execute(
            "select id, repository_owner, repository_name, title, generated_branch, lane_id from agent_task where interactive = 1"):
        repo = f"{owner}/{short}"
        if repo not in repos or task in reviewed:
            continue
        every = [dict(zip(("state", *TURN), row)) for row in con.execute(f"select state, {', '.join(TURN)} from agent_turn where task_id = ?", (task,))]
        for turn in every:
            turn["result"] = json.loads(turn["development_result"]) if turn["development_result"] else None
        turns = {turn["id"]: turn for turn in every if turn["state"] == "COMPLETED"}
        starts = sorted(when(turn["created_at"]) for turn in every if not turn["development_origin_kind"])
        events = task_events(runtime, task)
        settles = [when(event["at"]) for event in events if event["type"] == "lifecycle" and event.get("phase") == SETTLED]
        base = {"task": task, "repo": repo}
        for user in (turn for turn in turns.values() if not turn["development_origin_kind"]):
            followers = [turn for turn in every if user["id"] in (turn[name] for name in PARENTS)]
            if max([user, *followers], key=lambda turn: when(turn["ended_at"] or turn["created_at"]))["state"] != "COMPLETED":
                continue  # the app shows a failure, or nothing when the turn was stopped, or the work goes on: no finish
            chain = [user] + [turn for turn in followers if turn["state"] == "COMPLETED"]
            end = max(when(turn["ended_at"]) for turn in chain)
            # The card waits for the request's automation to settle, and its read sees the line that says so.
            following = next((start for start in starts if start > when(user["created_at"])), None)
            end = next((at for at in settles if end <= at and (following is None or at < following)), end)
            published = next((turn for turn in chain if turn["development_origin_kind"] == "CREATE_DRAFT_PR" and ready(turn)), None)
            kind = "delivered" if published else "question" if user["result"] and asks(user["result"]) and not answered(con, user) else "other"
            notice = published or (user if kind == "question" else max(chain, key=lambda turn: when(turn["ended_at"])))
            pr = pull_request_at(con, task, branch, end)
            reads = live.get((task, f"finished:{notice['id']}"), [])
            shown = title_then(reads, title)
            found.append({**base, "title": shown, "id": f"app:{notice['id']}", "at": end, "kind": kind,
                          "agent": lane(notice["lane_id"], notice["maximum_runtime_millis"], task_lane),
                          "line": None if kind == "question" else card_line(shown, pr, work_report(notice, turns)),
                          "pull_request": facts(pr), "events": upto(events, end), "live": reads})
        for approval, turn, requested, resolved, outcome, rule in con.execute(
                "select id, turn_id, requested_at, resolved_at, outcome, authorization_json from agent_approval where task_id = ?", (task,)):
            if rule is not None:
                continue  # a rule answered it as it was asked: it never reached the developer
            at = when(requested)
            held = con.execute("select lane_id, maximum_runtime_millis from agent_turn where id = ?", (turn,)).fetchone() or (None, None)
            found.append({**base, "title": title, "id": f"app:approval:{approval}", "at": at, "kind": "question", "agent": lane(*held, task_lane), "line": None,
                          "pull_request": facts(pull_request_at(con, task, branch, at)),
                          "events": upto(events, at), "live": [{"outcome": outcome, "resolved": resolved, "by_rule": rule is not None}]})
    for finish in found:
        finish["set"] = "A" if freeze and finish["at"] >= freeze else "dev"
    return [{**finish, "at": iso(finish["at"])} for finish in sorted(found, key=lambda one: one["at"])]


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--data", help="the app's data folder, or a copy of it")
    parser.add_argument("--repo", action="append", default=[], help="a public repository, as owner/name, whose tasks to read")
    parser.add_argument("--freeze", help="when the read and the rule were frozen, in ISO 8601")
    parser.add_argument("--self-test", action="store_true", help="check this file offline")
    args = parser.parse_args(argv)
    if args.self_test:
        return self_test()
    if not args.data or not args.repo:
        parser.error("name the data folder and at least one repository")
    gone = changed() + replay.changed()
    if gone:
        sys.exit("The app's code changed since these files copied it; update them:\n" + "\n".join(gone))
    con = connect(Path(args.data) / "shifting.db")
    for finish in finishes(con, Path(args.data) / "agent-runtime", set(args.repo), when(args.freeze) if args.freeze else None):
        print(json.dumps(finish, ensure_ascii=False))
    return 0


def self_test():
    assert when("2026-12-06T14:50:18.939405000Z") == datetime(2026, 12, 6, 14, 50, 18, 939405, timezone.utc)
    assert when("2026-12-06 22:50:18+08:00") == datetime(2026, 12, 6, 14, 50, 18, tzinfo=timezone.utc) and when("0") == datetime(1970, 1, 1, tzinfo=timezone.utc)
    assert when(1765190000.25) == when(1765190000250) == when("2025-12-08T10:33:20.25Z")  # a read's seconds, a column's milliseconds
    assert excerpt("abcdef", 6) == "abcdef" and excerpt("abcdefg", 6) == "abc…" and excerpt("ab¢def", 6) == "ab…" and excerpt("a€bcdef", 7) == "a€…"
    assert line_excerpt("  one\n two ", 80) == "one two"
    assert asks({"readyForDelivery": False, "question": {"text": "Which?"}}) and asks({"readyForDelivery": False, "message": f"Call {PUSH} to push"})
    assert not asks({"readyForDelivery": True, "question": {"text": "x"}}) and not asks({"readyForDelivery": False, "message": "Done."})
    assert card_line("  Fix   the parser ", None, None) == "“Fix the parser”: The latest response is ready to read."
    assert card_line("T", {"number": 7, "state": "open", "draft": True}, "All green.") == "“T”: Draft PR #7. All green."
    assert card_line("T", {"number": 7, "state": "merged", "draft": False}, None) == "“T”: PR #7 merged"
    long = card_line("t" * 200, {"number": 7, "state": "open", "draft": False}, "r" * 500)
    assert long == "“" + "t" * 77 + "…”: PR #7. " + "r" * (277 - len("PR #7. ")) + "…"

    with tempfile.TemporaryDirectory() as folder:
        data = Path(folder)
        con = sqlite3.connect(data / "shifting.db")
        for table, columns in READABLE.items():
            con.execute(f"create table {table} ({', '.join(sorted(columns | ({'extra'} if table == 'agent_task' else set())))})")
        con.execute("create table hosting_credentials (secret)")
        con.execute("insert into hosting_credentials values ('key')")
        con.execute("insert into agent_task (id, interactive, repository_owner, repository_name, title, generated_branch, lane_id, extra) "
                    "values ('t1', 1, 'o', 'r', 'Fix the parser and lexer', 'b1', 'claude', 'x')")  # renamed after the read of u3
        con.execute("insert into agent_task (id, interactive, repository_owner, repository_name, title) values ('t2', 1, 'o', 'private', 'Elsewhere')")
        result = lambda ready_, message, question=None: json.dumps({"readyForDelivery": ready_, "message": message, "question": question})
        turns = [("u1", "t1", "COMPLETED", "10:00", "10:05", None, result(True, "Parser fixed, tests pass."), None),
                 ("p1", "t1", "COMPLETED", "10:05", "10:06", "CREATE_DRAFT_PR", result(True, "Opened the draft."), "u1"),
                 ("u2", "t1", "COMPLETED", "11:00", "11:10", None, result(False, "Should I also fix the lexer?", {"text": "Fix the lexer too?"}), None),
                 ("u3", "t1", "COMPLETED", "12:00", "12:30", None, result(False, "Rebased onto main."), None),
                 ("u4", "t1", "FAILED", "13:00", "13:01", None, None, None), ("v1", "t2", "COMPLETED", "10:00", "10:01", None, None, None),
                 ("u5", "t1", "COMPLETED", "13:10", "13:20", None, result(True, "Done."), None),
                 ("p5", "t1", "FAILED", "13:20", "13:21", "CREATE_DRAFT_PR", None, "u5")]  # the app shows the failure, not a finish
        for turn_id, task, state, created, ended, origin, raw, parent in turns:
            con.execute("insert into agent_turn (id, task_id, state, created_at, ended_at, development_origin_kind, development_result, parent_user_turn_id) "
                        "values (?, ?, ?, ?, ?, ?, ?, ?)", (turn_id, task, state, f"2026-12-08T{created}:00Z", f"2026-12-08T{ended}:00Z", origin, raw, parent))
        con.execute("update agent_turn set lane_id = 'codex', maximum_runtime_millis = 600000 where id = 'u3'")  # the turn chose its own agent
        con.execute("update agent_turn set lane_id = 'codex' where id = 'p1'")  # without kept settings the task's agent reads it
        pr = "insert into pull_requests (id, repo, number, head_ref, draft, created_at, merged_at, closed_at) values (?, 'o/r', ?, 'b1', 0, ?, ?, ?)"
        con.execute(pr, (1, 7, "2026-12-08T10:05:30Z", "2026-12-08T12:20:00Z", "2026-12-08T12:20:00Z"))
        con.execute(pr, (2, 5, "2026-12-08T08:00:00Z", None, "2026-12-08T09:00:00Z"))  # closed unmerged: never linked
        con.execute(pr, (3, 9, "2026-12-08T13:00:00Z", None, None))  # opened after every finish
        con.execute("insert into pr_timeline (pr_id, event, timestamp) values (1, 'ready_for_review', '2026-12-08T11:30:00Z')")
        con.execute("insert into agent_approval (id, task_id, turn_id, requested_at, resolved_at, outcome, authorization_json) "
                    "values ('a1', 't1', 'u3', '2026-12-08T12:10:00Z', '2026-12-08T12:11:00Z', 'ALLOWED', NULL)")
        con.execute("insert into agent_approval (id, task_id, turn_id, requested_at, resolved_at, outcome, authorization_json) "
                    "values ('a2', 't1', 'u3', '2026-12-08T12:12:00Z', '2026-12-08T12:12:00Z', 'ALLOWED', '{\"ruleId\": \"r\"}')")  # a rule answered it
        live = {"at": "2026-12-08T12:31:00Z", "conversationId": None, "sourceLine": "“Fix the parser”: PR #7 merged. Rebased onto main.",
                "report": {"delivery": "PASSIVE"}, "read": {"attention": "NONE", "outcome": "ANSWERED"}}
        con.execute("insert into assistant_assessment (task_id, notice_id, state, value) values ('t1', 'finished:u3', 'QUIET', ?)", (json.dumps(live),))
        con.commit()
        con.close()
        runtime = data / "agent-runtime" / "t1"
        runtime.mkdir(parents=True)
        log = [{"type": "user_message", "payload": {"text": "Private review finding f1.\nRules here.\n\nUser comment:\nFix the parser"}},
               {"type": "command", "payload": {"argv": ["mvn", "test"], "state": "COMPLETED", "exitCode": 0, "output": "x" * 3000}},
               {"type": "usage", "payload": {"inputTokens": 5}},
               {"type": "approval_resolved", "payload": {"approvalId": "a0", "outcome": "ALLOWED", "authorization": {"ruleId": "r", "ruleName": "Tests", "ruleVersion": 1}}},
               {"type": "lifecycle", "payload": {"phase": SETTLED, "message": "Development automation settled"}},
               {"type": "assistant_message", "payload": {"text": "Rebased.", "phase": "FINAL"}}]
        stamps = ["10:00", "10:03", "10:04", "12:15", "12:35", "12:40"]
        lines = [json.dumps({"sequence": n + 1, "occurredAt": f"2026-12-08T{stamps[n]}:00Z", "turnId": "u1", **event}) for n, event in enumerate(log)]
        (runtime / "events.jsonl").write_text("\n".join(lines) + "\n" + '{"sequence": 6, "occur', encoding="utf-8")

        con = connect(data / "shifting.db")
        try:
            con.execute("select secret from hosting_credentials").fetchall()
            raise AssertionError("a column READABLE does not name was read")
        except sqlite3.DatabaseError:
            pass
        out = finishes(con, data / "agent-runtime", {"o/r"}, when("2026-12-08T11:00:00Z"))
        assert [(one["id"], one["kind"], one["set"]) for one in out] == [
            ("app:p1", "delivered", "dev"), ("app:u2", "question", "A"), ("app:approval:a1", "question", "A"), ("app:u3", "other", "A")]
        delivered, question, approval, other = out
        assert [one["agent"] for one in out] == ["claude", "claude", "codex", "codex"]  # the approval paused u3
        assert delivered["line"] == "“Fix the parser and lexer”: Draft PR #7. Parser fixed, tests pass." and delivered["at"] == "2026-12-08T10:06:00.000000Z"
        assert other["title"] == "Fix the parser" and other["at"] == "2026-12-08T12:35:00.000000Z"  # the title its read showed; cut where it settled
        assert delivered["pull_request"]["state"] == "open as a draft" and delivered["pull_request"]["checks"] is None
        assert question["line"] is None and question["pull_request"]["state"] == "open as a draft"
        assert other["line"] == "“Fix the parser”: PR #7 merged. Rebased onto main." and other["pull_request"]["state"] == "merged"
        assert other["live"] == [{"state": "QUIET", "at": live["at"], "inbox": True, "requested": False, "line": live["sourceLine"], "delivery": "PASSIVE",
                                  "read": live["read"]}]
        assert approval["live"] == [{"outcome": "ALLOWED", "resolved": "2026-12-08T12:11:00Z", "by_rule": False}] and len(approval["events"]) == 3
        assert [event["type"] for event in other["events"]] == ["user", "command", "usage", "approval", "lifecycle"]  # the agent's last line came later
        first, command, usage, rule, _ = other["events"]
        assert first["words"] == "Fix the parser" and first["bytes"] == len(lines[0].encode("utf-8")) and len(command["output"]) == OUTPUT
        assert usage == {"seq": 3, "at": "2026-12-08T10:04:00Z", "turn": "u1", "bytes": len(lines[2]), "type": "usage"}
        assert rule["rules"] == [{"ruleId": "r", "ruleName": "Tests", "ruleVersion": 1, "outcome": "ALLOWED", "detail": "Permission request a0"}]
        assert replay.evidence(other["events"]).startswith("[event 1] User: Fix the parser\n[event 2] Command: mvn test · COMPLETED · exit 0\n")
        with sqlite3.connect(data / "shifting.db") as more:
            more.execute("insert into agent_approval (id, task_id, turn_id, requested_at, answers_json) values ('a3', 't1', 'u2', '2026-12-08T11:05:00Z', ?)",
                         (json.dumps({" Fix the  Lexer too ": "Yes"}),))  # the report repeats a question answered during the turn
        assert [one["kind"] for one in finishes(con, data / "agent-runtime", {"o/r"}) if one["id"] == "app:u2"] == ["other"]
    assert READ_FIRST.sub("", "Notes from the Assistant c1.\nStart at the lexer.\n\nUser comment:\nFix the parser", count=1) == "Fix the parser"
    if (replay.REPOSITORY / replay.FOLLOWING).is_file():
        assert not changed(), changed()
    print("self-test passed")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
