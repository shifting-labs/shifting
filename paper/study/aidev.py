#!/usr/bin/env python3
"""Draw set B from AIDev: the agent events of a random pool of public pull requests, as finish records, with each
event's first response by a person for the behavior check.

    python3 study/aidev.py --self-test
    study/data/venv/bin/python study/aidev.py study/data/aidev --per-agent 60 --out study/data/aidev-pool.jsonl \
        --responses study/data/responses-B.jsonl
    study/data/venv/bin/python study/aidev.py study/data/aidev --later 400 --out study/data/aidev-later.jsonl \
        --exclude study/data/aidev-pool.jsonl study/data/aidev-practice.jsonl

DATA holds AIDev's v3 tables in v3/ and v5's timeline table in v5/ (aidev.sha256 lists them with their hashes);
reading them needs pyarrow, which the study's environment has (README). v3 keeps at most CAP events of a pull
request's timeline; where it cut one, v5's whole timeline, up to the cutoff, takes its place. The pool takes the same
number of pull requests from each of the five agents, at random with a fixed seed, leaving out those of --exclude,
such as the test pool when drawing practice items. With --later, it takes that many of Copilot's later finishes instead,
spread over the repositories of the half that people.py holds out.

An agent event is a point where the agent finished a piece of work on a pull request. Opening the pull request
delivered it. Copilot opens its pull request when it starts, so there its first "work finished" event delivered it,
and later ones are further events. Later comments by the agent's own account are events too, as are its force pushes;
Cursor's account counts for its pushes only, since its comments are its code-review bot's. Events within QUIET
minutes of each other are one finish. AIDev keeps no time for a commit, so a commit is no event, and Codex, which
has no account of its own, has its opening only. Each event's record holds the pull
request's thread up to the event: its linked issues, its description, comments, reviews and review comments, and the
timeline events that change its state.
"""

import argparse
import hashlib
import json
import random
import re
import sys
import types
from collections import Counter, defaultdict
from datetime import datetime, timedelta, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import app_finishes  # noqa: E402

CUTOFF = datetime(2025, 7, 30, tzinfo=timezone.utc)  # v3's pull request table has the merges and closes up to the evening of July 30
QUIET = timedelta(minutes=10)
AGENTS = ("OpenAI_Codex", "Copilot", "Devin", "Cursor", "Claude_Code")
ACCOUNTS = {"Copilot": {"Copilot", "copilot-swe-agent[bot]"}, "Devin": {"devin-ai-integration[bot]", "Devin AI"}, "Claude_Code": {"claude[bot]"}}
PUSHERS = {**ACCOUNTS, "Cursor": {"cursor[bot]"}}  # Cursor's account pushes the agent's work, but its comments are its code-review bot's
DEVIN_INTRO = "### 🤖 Devin AI Engineer"  # the note Devin posts as it opens a pull request, part of the opening
NOTICES = ("Closing due to inactivity", "Devin is currently unreachable", "Devin is archived and cannot be woken up")  # Devin's stock notices: no work ended
SERVICE = re.compile(r"(bot|commenter|coveralls|claassistant)$", re.I)  # services that post from an account GitHub calls a user's
STATE_EVENTS = ("ready_for_review", "convert_to_draft", "review_requested", "merged", "closed", "reopened", "head_ref_force_pushed",
                "copilot_work_started", "copilot_work_finished", "copilot_work_finished_failure")
CAP = 30  # v3 keeps at most this many comments, reviews, review comments, commits and timeline events of a pull request
TABLES = {"pull_request": None, "pr_comments": None, "pr_reviews": None, "pr_timeline": ["pr_id", "event", "created_at", "actor", "message"], "related_issue": None,
          "issue": None, "pr_review_comments": ["id", "pull_request_review_id", "in_reply_to_id", "user", "user_type", "path", "body", "created_at"]}


def when(value):
    if isinstance(value, datetime):
        return value if value.tzinfo else value.replace(tzinfo=timezone.utc)
    return app_finishes.when(value)


def half(pr):
    """The half of the repositories that a pull request's is in: the analysis was written on one, and the other is held out."""
    return "development" if hashlib.sha256(str(pr["repo_id"]).encode()).digest()[0] % 2 == 0 else "held-out"


def bot(login, kind=None):
    return kind == "Bot" or (login or "").endswith("[bot]")


def repo_of(pr):
    """owner/name, from the pull request's web address."""
    return "/".join(pr["html_url"].split("/")[3:5])


def cut(timeline):
    """The pull requests whose timeline v3 cut at CAP events."""
    return {pr_id for pr_id, n in Counter(row["pr_id"] for row in timeline).items() if n >= CAP}


def whole_timelines(timeline, later):
    """v3's timeline rows, each timeline it cut replaced by the whole one in `later` (v5's rows of those pull requests)
    up to the cutoff; and the pull requests whose timeline is whole now."""
    whole = cut(timeline) & {row["pr_id"] for row in later}
    rows = [row for row in timeline if row["pr_id"] not in whole]
    return rows + [row for row in later if row["pr_id"] in whole and not (row["created_at"] and when(row["created_at"]) >= CUTOFF)], whole


class Tables:
    """The tables, each row a dict, grouped by pull request; `whole` names the pull requests whose timeline v5 made whole."""

    def __init__(self, rows, whole=()):
        self.whole = set(whole)
        self.prs = {pr["id"]: pr for pr in rows["pull_request"]}
        self.by_pr = {name: defaultdict(list) for name in ("pr_comments", "pr_reviews", "pr_timeline", "related_issue")}
        for name, grouped in self.by_pr.items():
            for row in rows[name]:
                grouped[row["pr_id"]].append(row)
        self.issues = {issue["id"]: issue for issue in rows["issue"]}
        review_pr = {review["id"]: review["pr_id"] for review in rows["pr_reviews"]}
        self.review_comments = defaultdict(list)
        for row in rows["pr_review_comments"]:
            if row["pull_request_review_id"] in review_pr:
                self.review_comments[review_pr[row["pull_request_review_id"]]].append(row)

    def capped(self, pr_id):
        """Whether v3 cut part of the pull request's thread at CAP items of a kind."""
        kinds = ("pr_comments", "pr_reviews") + (() if pr_id in self.whole else ("pr_timeline",))
        return any(len(self.by_pr[kind][pr_id]) >= CAP for kind in kinds) or len(self.review_comments[pr_id]) >= CAP


def agent_events(pr, tables, notices=True):
    """The finishes on one pull request, in time order, each (time, kind). Without `notices`, Devin's stock ones are left out."""
    agent, accounts = pr["agent"], ACCOUNTS.get(pr["agent"], set())
    skipped = (DEVIN_INTRO,) if notices else (DEVIN_INTRO, *NOTICES)
    opened = when(pr["created_at"])
    timeline = tables.by_pr["pr_timeline"][pr["id"]]
    if agent == "Copilot":
        found = sorted(when(row["created_at"]) for row in timeline if row["event"] == "copilot_work_finished" and row["created_at"])
        found = [(at, "delivered" if n == 0 else "other") for n, at in enumerate(found)]
    else:
        found = [(opened, "delivered")]
        found += [(when(row["created_at"]), "other") for row in tables.by_pr["pr_comments"][pr["id"]]
                  if row["user"] in accounts and not (row["body"] or "").startswith(skipped) and when(row["created_at"]) > opened]
        found += [(when(row["created_at"]), "other") for row in timeline
                  if row["event"] == "head_ref_force_pushed" and row["actor"] in PUSHERS.get(agent, set()) and row["created_at"] and when(row["created_at"]) > opened]
    merged = []
    for at, kind in sorted(found):
        if merged and at - merged[-1][0] < QUIET:
            merged[-1] = (at, merged[-1][1])  # ponytail: one finish ends after QUIET minutes without another event
        else:
            merged.append((at, kind))
    return [(at, kind) for at, kind in merged if at < CUTOFF]


def thread(pr, tables):
    """The pull request's record as timed events, oldest first, in the finish record's event shape."""
    accounts = ACCOUNTS.get(pr["agent"], set())
    items = []
    for link in tables.by_pr["related_issue"][pr["id"]]:
        issue = tables.issues.get(link["issue_id"])
        if issue and issue["created_at"]:
            items.append((when(issue["created_at"]), {"type": "user", "author": issue["user"], "kind": "issue",
                                                      "words": f"Issue #{issue['number']}: {issue['title']}\n\n{issue['body'] or ''}".strip()}))
    items.append((when(pr["created_at"]), {"type": "agent", "author": pr["user"], "kind": "description",
                                            "text": f"Opened pull request #{pr['number']}: {pr['title']}\n\n{pr['body'] or ''}".strip()}))
    for row in tables.by_pr["pr_comments"][pr["id"]]:
        if row["user"] in accounts:
            items.append((when(row["created_at"]), {"type": "agent", "author": row["user"], "kind": "comment", "text": row["body"] or ""}))
        else:
            role = "bot" if bot(row["user"], row["user_type"]) else "person"
            items.append((when(row["created_at"]), {"type": "user", "author": row["user"], "kind": "comment", "role": role,
                                                    "words": f"{row['user']} commented: {row['body'] or ''}", "body": row["body"] or ""}))
    for row in tables.by_pr["pr_reviews"][pr["id"]]:
        if row["submitted_at"] and (row["body"] or row["state"] != "COMMENTED"):
            role = "bot" if bot(row["user"], row["user_type"]) else "person"
            # A dismissal comes later, and the state it replaced is not kept: such a review shows no state.
            state = "" if row["state"] == "DISMISSED" else f" ({row['state'].lower().replace('_', ' ')})"
            items.append((when(row["submitted_at"]), {"type": "user", "author": row["user"], "kind": "review", "role": role,
                                                      "state": None if row["state"] == "DISMISSED" else row["state"],
                                                      "words": f"{row['user']} reviewed{state}: {row['body'] or ''}".strip(),
                                                      "body": f"{state.strip()} {row['body'] or ''}".strip()}))
    for row in tables.review_comments[pr["id"]]:
        if row["user"] in accounts:
            items.append((when(row["created_at"]), {"type": "agent", "author": row["user"], "kind": "review comment", "text": f"On {row['path']}: {row['body'] or ''}"}))
            continue
        role = "bot" if bot(row["user"], row["user_type"]) else "person"
        items.append((when(row["created_at"]), {"type": "user", "author": row["user"], "kind": "review comment", "role": role,
                                                "words": f"{row['user']} commented on {row['path']}: {row['body'] or ''}", "body": f"On {row['path']}: {row['body'] or ''}"}))
    for row in tables.by_pr["pr_timeline"][pr["id"]]:
        if row["event"] in STATE_EVENTS and row["created_at"]:
            items.append((when(row["created_at"]), {"type": "lifecycle", "phase": row["event"].upper(), "message": row["actor"] or ""}))
    items.sort(key=lambda item: item[0])
    return [{"seq": n + 1, "at": app_finishes.iso(at), **event} for n, (at, event) in enumerate(items)]


def state_at(pr, tables, at):
    """The pull request as it stood at `at`, for the read: merged, closed or open, a draft or not, and the reviews'
    decision so far; whether it merged cleanly, its checks and who was asked to review are not in the record."""
    merged, closed = when(pr["merged_at"]), when(pr["closed_at"])
    state = "merged" if merged and merged <= at else "closed" if closed and closed <= at else "open"
    changes = sorted((when(row["created_at"]), row["event"]) for row in tables.by_pr["pr_timeline"][pr["id"]]
                     if row["event"] in ("ready_for_review", "convert_to_draft") and row["created_at"])
    earlier = [event for stamp, event in changes if stamp <= at]
    # With no change at all, Copilot's pull request is a draft, as Copilot opens them; another's is taken as ready.
    draft = earlier[-1] == "convert_to_draft" if earlier else changes[0][1] == "ready_for_review" if changes else pr["agent"] == "Copilot"
    latest = {}
    for row in sorted((row for row in tables.by_pr["pr_reviews"][pr["id"]] if row["submitted_at"] and when(row["submitted_at"]) <= at
                       and not bot(row["user"], row["user_type"])), key=lambda row: when(row["submitted_at"])):
        if row["state"] in ("APPROVED", "CHANGES_REQUESTED", "DISMISSED"):
            latest[row["user"]] = row["state"]
    # A review dismissed by now or later hides the state it had at `at`, so the decision is not known then.
    decision = None if "DISMISSED" in latest.values() else "changes_requested" if "CHANGES_REQUESTED" in latest.values() else "approved" if "APPROVED" in latest.values() else None
    return {"repo": repo_of(pr), "number": pr["number"], "state": state, "draft": state == "open" and draft, "review": decision}


def person(pr, login, kind=None):
    """Whether an account is a person's: not a bot's, a service's nor the pull request's agent's."""
    return bool(login) and login not in ACCOUNTS.get(pr["agent"], set()) and not bot(login, kind) and not SERVICE.search(login)


def acts(pr, tables, but=None):
    """What people did on the pull request, in time order, each (time, kind): a comment, a review, a review comment, a
    merge or a close. `but` leaves out what one account did."""
    counts = lambda login, kind=None: login != but and person(pr, login, kind)
    found = [(when(row["created_at"]), "comment") for row in tables.by_pr["pr_comments"][pr["id"]] if counts(row["user"], row["user_type"])]
    found += [(when(row["submitted_at"]), "review") for row in tables.by_pr["pr_reviews"][pr["id"]] if row["submitted_at"] and counts(row["user"], row["user_type"])]
    found += [(when(row["created_at"]), "review comment") for row in tables.review_comments[pr["id"]] if counts(row["user"], row["user_type"])]
    ended = {row["event"]: row["actor"] for row in tables.by_pr["pr_timeline"][pr["id"]] if row["event"] in ("merged", "closed")}
    # a merged pull request closed by its merge: the merge says who ended it
    for event, stamp in (("merged", pr["merged_at"]), ("closed", None if pr["merged_at"] else pr["closed_at"])):
        if stamp and (event not in ended or counts(ended[event])):  # a capped timeline may hide who did it: counted as a person
            found.append((when(stamp), event))
    return sorted(act for act in found if act[0])


def first_response(pr, tables, at, but=None):
    """Hours from `at` to the first act by a person, `but` left out, or the hours to the cutoff, unanswered."""
    later = [stamp for stamp, _ in acts(pr, tables, but) if at < stamp < CUTOFF]
    if later:
        return {"hours": (later[0] - at).total_seconds() / 3600, "answered": True}
    return {"hours": (CUTOFF - at).total_seconds() / 3600, "answered": False}


def developer(pr, tables):
    """Who started the agent's work, as the record shows: the author of a pull request a person opened, the person who
    started Copilot's work, and for Devin no one the record names."""
    if not bot(pr["user"]) and pr["user"] not in ACCOUNTS.get(pr["agent"], set()):
        return pr["user"]
    started = [row["actor"] for row in sorted(tables.by_pr["pr_timeline"][pr["id"]], key=lambda row: str(row["created_at"]))
               if row["event"] == "copilot_work_started" and row["actor"]]
    return started[0] if started else None


def records(pr, tables):
    """The finish records and behavior rows of one pull request's agent events."""
    events = thread(pr, tables)
    # AIDev keeps a title, a description and each comment only as last edited, and a rename without the old title.
    renamed = [when(row["created_at"]) for row in tables.by_pr["pr_timeline"][pr["id"]] if row["event"] == "renamed" and row["created_at"]]
    out, responses = [], []
    for n, (at, kind) in enumerate(agent_events(pr, tables)):
        upto = [event for event in events if when(event["at"]) <= at]
        said = [event["text"] for event in upto if event["type"] == "agent"]
        state = state_at(pr, tables, at)
        line = app_finishes.card_line(pr["title"] or "", state, said[-1] if said else None)
        facts = {**app_finishes.facts(state), "review": state["review"]}
        identity = f"aidev:{repo_of(pr)}#{pr['number']}:{n}"
        out.append({"set": "B", "id": identity, "pr_id": pr["id"], "agent": pr["agent"], "developer": developer(pr, tables), "repo": repo_of(pr),
                    "title": pr["title"], "at": app_finishes.iso(at), "kind": kind, "line": line, "pull_request": facts, "events": upto,
                    "capped": tables.capped(pr["id"]), "renamed_later": any(stamp > at for stamp in renamed)})
        responses.append({"id": identity, **first_response(pr, tables, at)})
    return out, responses


def pool(tables, per_agent, seed, exclude=()):
    """The same number of pull requests from each agent, at random with a fixed seed. Each agent's pull requests are
    put in one random order, whatever the size, so a larger pool holds a smaller one and its reads stay of use."""
    chosen = []
    for agent in AGENTS:
        order = sorted(pr_id for pr_id, pr in tables.prs.items() if pr["agent"] == agent)
        random.Random(f"{seed}:{agent}").shuffle(order)
        chosen += [pr_id for pr_id in order if pr_id not in exclude][:per_agent]
    return chosen


def later_finishes(tables, size, seed, exclude=()):
    """`size` of Copilot's later finishes in the held-out half, each (pull request, its number there), on pull requests still open
    then whose record is whole and goes on for an hour. The repositories take turns in a random order, each giving one of its
    finishes at random and at most two of a pull request, so that as many as there are take part. A longer draw begins with a
    shorter one."""
    draw, groups, turns = random.Random(f"{seed}:later"), defaultdict(list), []
    for pr_id, pr in sorted(tables.prs.items()):
        if pr["agent"] == "Copilot" and pr_id not in exclude and half(pr) == "held-out" and not tables.capped(pr_id):
            closed = when(pr["closed_at"])
            some = [(pr_id, n) for n, (at, kind) in enumerate(agent_events(pr, tables)) if kind == "other" and not (closed and closed <= at) and at + timedelta(hours=1) <= CUTOFF]
            groups[pr["repo_id"]] += draw.sample(some, min(2, len(some)))
    for group in groups.values():
        draw.shuffle(group)
        turns += [(turn, draw.random(), one) for turn, one in enumerate(group)]
    return [one for _, _, one in sorted(turns)[:size]]


def read_tables(folder):
    """v3's tables, with v5's whole timeline of each pull request whose timeline v3 cut; and those pull requests."""
    import pyarrow.parquet as pq  # only here: the self-test needs no pyarrow
    rows = {name: pq.read_table(Path(folder) / "v3" / f"{name}.parquet", columns=columns).to_pylist() for name, columns in TABLES.items()}
    later = pq.read_table(Path(folder) / "v5" / "pr_timeline.parquet", columns=TABLES["pr_timeline"],
                          filters=[("pr_id", "in", sorted(cut(rows["pr_timeline"])))]).to_pylist()
    rows["pr_timeline"], whole = whole_timelines(rows["pr_timeline"], later)
    return rows, whole


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("data", nargs="?", help="the folder holding AIDev's v3 tables in v3/ and v5's timeline table in v5/")
    parser.add_argument("--per-agent", type=int, default=60, help="pull requests to draw from each agent")
    parser.add_argument("--seed", type=int, default=1)
    parser.add_argument("--later", type=int, help="draw this many of Copilot's later finishes from the held-out half instead")
    parser.add_argument("--exclude", nargs="*", default=[], help="finish records whose pull requests to leave out")
    parser.add_argument("--out", help="where to write the finish records")
    parser.add_argument("--responses", help="where to write each event's first response by a person")
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args(argv)
    if args.self_test:
        return self_test()
    if not (args.data and args.out):
        parser.error("name the data folder and --out")
    rows, whole = read_tables(args.data)
    tables = Tables(rows, whole)
    print(f"timelines made whole from v5: {len(whole)}, still cut: {len(cut(rows['pr_timeline']) - whole)}", file=sys.stderr)
    exclude = {one["pr_id"] for path in args.exclude for one in map(json.loads, Path(path).read_text(encoding="utf-8").splitlines()) if one.get("pr_id")}
    if args.later:
        drawn = [[each[n] for each in records(tables.prs[pr_id], tables)] for pr_id, n in later_finishes(tables, args.later, args.seed, exclude)]
    else:
        drawn = [one for pr_id in pool(tables, args.per_agent, args.seed, exclude) for one in zip(*records(tables.prs[pr_id], tables))]
    found, answered = zip(*drawn)
    Path(args.out).write_text("".join(json.dumps(one, ensure_ascii=False) + "\n" for one in found), encoding="utf-8")
    if args.responses:
        Path(args.responses).write_text("".join(json.dumps(one) + "\n" for one in answered), encoding="utf-8")
    kinds = Counter((one["agent"], one["kind"]) for one in found)
    print(f"{len({one['pr_id'] for one in found})} pull requests in {len({one['repo'] for one in found})} repositories, {len(found)} events; capped threads: "
          f"{len({one['pr_id'] for one in found if one['capped']})}; events on pull requests renamed later: {sum(one['renamed_later'] for one in found)}",
          file=sys.stderr)
    for agent in AGENTS:
        print(f"  {agent}: delivered {kinds[(agent, 'delivered')]}, other {kinds[(agent, 'other')]}", file=sys.stderr)
    return 0


def self_test():
    stamp = lambda text: f"2025-06-0{text}Z"
    rows = {
        "pull_request": [
            {"id": 1, "number": 7, "title": "[WIP] Fix the parser", "body": "Plan: fix it.", "agent": "Copilot", "user": "Copilot", "state": "closed",
             "created_at": stamp("1T10:00:00"), "closed_at": stamp("3T10:00:00"), "merged_at": stamp("3T10:00:00"), "html_url": "https://github.com/o/r/pull/7"},
            {"id": 2, "number": 9, "title": "Add retry", "body": "Adds a retry.", "agent": "OpenAI_Codex", "user": "dev", "state": "open",
             "created_at": stamp("2T09:00:00"), "closed_at": None, "merged_at": None, "html_url": "https://github.com/o/s/pull/9"}],
        "pr_timeline": [
            {"pr_id": 1, "event": "copilot_work_started", "created_at": stamp("1T10:00:00"), "actor": "maint"},
            {"pr_id": 1, "event": "copilot_work_finished", "created_at": stamp("1T10:30:00"), "actor": "maint"},
            {"pr_id": 1, "event": "ready_for_review", "created_at": stamp("1T10:31:00"), "actor": "Copilot"},
            {"pr_id": 1, "event": "copilot_work_finished", "created_at": stamp("2T12:00:00"), "actor": "maint"},
            {"pr_id": 1, "event": "copilot_work_finished", "created_at": stamp("2T12:05:00"), "actor": "maint"},
            {"pr_id": 1, "event": "committed", "created_at": None, "actor": "Copilot"},
            {"pr_id": 1, "event": "merged", "created_at": stamp("3T10:00:00"), "actor": "mergify[bot]"},
            {"pr_id": 2, "event": "head_ref_force_pushed", "created_at": stamp("2T10:00:00"), "actor": "dev"}],
        "pr_comments": [
            {"pr_id": 1, "id": 11, "user": "maint", "user_type": "User", "created_at": stamp("2T11:00:00"), "body": "Please also handle empty input."},
            {"pr_id": 1, "id": 12, "user": "Copilot", "user_type": "Bot", "created_at": stamp("2T12:04:00"), "body": "Handled empty input in 3f2a."},
            {"pr_id": 2, "id": 21, "user": "vercel[bot]", "user_type": "Bot", "created_at": stamp("2T09:05:00"), "body": "Preview ready."}],
        "pr_reviews": [
            {"pr_id": 1, "id": 31, "user": "copilot-swe-agent[bot]", "user_type": "Bot", "state": "COMMENTED", "submitted_at": stamp("1T10:30:00"), "body": ""},
            {"pr_id": 1, "id": 32, "user": "maint", "user_type": "User", "state": "CHANGES_REQUESTED", "submitted_at": stamp("2T11:01:00"), "body": "Needs a test."},
            {"pr_id": 2, "id": 33, "user": "rev", "user_type": "User", "state": "APPROVED", "submitted_at": stamp("4T09:00:00"), "body": "LGTM"}],
        "pr_review_comments": [{"id": 41, "pull_request_review_id": 32, "user": "maint", "user_type": "User", "path": "src/p.py", "body": "Here.",
                                "created_at": stamp("2T11:01:00")}],
        "related_issue": [{"pr_id": 1, "issue_id": 51, "source": "body"}],
        "issue": [{"id": 51, "number": 3, "title": "Parser crashes", "body": "On empty input.", "user": "maint", "created_at": stamp("1T09:00:00")}],
    }
    tables = Tables(rows)
    copilot, codex = tables.prs[1], tables.prs[2]
    assert agent_events(copilot, tables) == [(when(stamp("1T10:30:00")), "delivered"), (when(stamp("2T12:05:00")), "other")]  # 12:00 and 12:05 are one finish
    assert agent_events(codex, tables) == [(when(stamp("2T09:00:00")), "delivered")]  # the author's force push is no agent event
    cursor = {"id": 4, "number": 3, "title": "Tidy", "body": "", "agent": "Cursor", "user": "dev", "created_at": stamp("1T08:00:00"),
              "closed_at": None, "merged_at": None, "html_url": "https://github.com/o/c/pull/3"}
    tidy = Tables({**{name: [] for name in rows}, "pull_request": [cursor],
                   "pr_timeline": [{"pr_id": 4, "event": "head_ref_force_pushed", "created_at": stamp("1T09:00:00"), "actor": "cursor[bot]"}],
                   "pr_comments": [{"pr_id": 4, "id": 61, "user": "cursor[bot]", "user_type": "Bot", "created_at": stamp("1T08:30:00"), "body": "BugBot couldn't run"}]})
    assert agent_events(cursor, tidy) == [(when(stamp("1T08:00:00")), "delivered"), (when(stamp("1T09:00:00")), "other")]  # its push counts, its bot's note not
    wip = {"id": 5, "number": 4, "title": "Tidy", "body": "", "agent": "Copilot", "user": "Copilot", "created_at": stamp("1T08:00:00"),
           "closed_at": None, "merged_at": None, "html_url": "https://github.com/o/w/pull/4"}
    worked = lambda clock: {"pr_id": 5, "event": "copilot_work_finished", "created_at": stamp(clock), "actor": "maint"}
    later = Tables({**{name: [] for name in rows}, "pull_request": [wip],
                    "pr_timeline": [worked("1T09:00:00"), worked("1T09:10:00"), {"pr_id": 5, "event": "renamed", "created_at": stamp("1T09:30:00"), "actor": "Copilot"}],
                    "pr_reviews": [{"pr_id": 5, "id": 71, "user": "rev", "user_type": "User", "state": "DISMISSED", "submitted_at": stamp("1T08:30:00"), "body": "No."}],
                    "pr_review_comments": [{"id": 72, "pull_request_review_id": 71, "user": "Copilot", "user_type": "Bot", "path": "a.py", "body": "Fixed.",
                                            "created_at": stamp("1T08:40:00")}]})
    wip_found, _ = records(wip, later)
    assert [one["kind"] for one in wip_found] == ["delivered", "other"] and all(one["renamed_later"] for one in wip_found)  # ten minutes apart: two finishes
    assert wip_found[0]["pull_request"]["state"] == "open as a draft" and wip_found[0]["pull_request"]["review"] is None  # no change: Copilot's draft
    shown = {event.get("kind"): event for event in wip_found[1]["events"]}
    assert shown["review"]["words"] == "rev reviewed: No." and shown["review comment"] == {**shown["review comment"], "type": "agent", "text": "On a.py: Fixed."}
    assert developer(copilot, tables) == "maint" and developer(codex, tables) == "dev"
    found, responses = records(copilot, tables)
    first, second = found
    assert first["id"] == "aidev:o/r#7:0" and first["kind"] == "delivered" and first["set"] == "B" and not first["capped"]
    assert [event.get("kind") or event["phase"] for event in first["events"]] == ["issue", "description", "COPILOT_WORK_STARTED", "COPILOT_WORK_FINISHED"]
    assert first["pull_request"] == {"repo": "o/r", "number": 7, "state": "open as a draft", "mergeable": None, "checks": None, "review": None, "requested_reviewers": None}
    assert first["line"] == "“[WIP] Fix the parser”: Draft PR #7. Opened pull request #7: [WIP] Fix the parser Plan: fix it."
    assert second["pull_request"]["state"] == "open" and second["pull_request"]["review"] == "changes_requested"
    assert second["line"].endswith("PR #7. Handled empty input in 3f2a.") and second["events"][-1]["phase"] == "COPILOT_WORK_FINISHED"
    kinds = [(event["type"], event.get("kind")) for event in second["events"]]
    assert ("user", "review") in kinds and ("user", "review comment") in kinds and ("agent", "comment") in kinds and ("user", "comment") in kinds
    assert all("copilot-swe-agent" not in json.dumps(event) for event in second["events"])  # an empty agent review is no event
    assert responses[0] == {"id": "aidev:o/r#7:0", "hours": 24.5, "answered": True}  # the maintainer's comment the next day
    assert responses[1]["answered"] is False and round(responses[1]["hours"], 2) == round((CUTOFF - when(stamp("2T12:05:00"))).total_seconds() / 3600, 2)
    codex_found, codex_responses = records(codex, tables)
    assert codex_responses == [{"id": "aidev:o/s#9:0", "hours": 48.0, "answered": True}]  # the bot's preview is no response; the review two days on is
    assert [event["words"] for event in codex_found[0]["events"] if event["type"] == "user"] == []  # the bot's comment came after the opening
    import replay
    assert "Agent: Opened pull request #7: [WIP] Fix the parser Plan: fix it." in replay.read_input(first, "J")
    assert "User: maint reviewed (changes requested): Needs a test." in replay.read_input(second, "J")
    assert pool(tables, 1, 1) == [2, 1] and pool(tables, 1, 1, exclude={1}) == [2]
    many = types.SimpleNamespace(prs={n: {"agent": "Copilot" if n % 2 else "Devin"} for n in range(100, 140)})
    small, large = pool(many, 5, 1), pool(many, 15, 1)
    assert len(large) == 30 and small == [one for one in large if one in set(small)] and len(small) == 10  # a larger pool holds a smaller one
    here, there = ([n for n in range(50) if half({"repo_id": n}) == name] for name in ("held-out", "development"))
    ends = lambda n, *stamps: [{"pr_id": n, "event": "copilot_work_finished", "created_at": at, "actor": "maint"} for at in stamps]
    clocks = [stamp(f"1T{hour:02}:00:00") for hour in range(9, 15)]
    wide = Tables({**{name: [] for name in rows}, "pull_request": [{**wip, "id": n, "repo_id": repo, "closed_at": closed} for n, repo, closed in (
                       (1, here[0], None), (2, here[0], None), (3, here[1], None), (4, there[0], None), (5, here[2], clocks[1]), (6, here[3], None), (7, here[4], None), (8, here[5], None))],
                   "pr_timeline": [*ends(1, *clocks), *(row for n in (2, 3, 4, 5, 6) for row in ends(n, *clocks[:2])), *ends(7, *clocks[:2]) * CAP, *ends(8, clocks[0], "2025-07-29T23:30:00Z")]})
    drawn = later_finishes(wide, 10, 1, exclude={6})  # not the other half's 4, nor 5, closed by then, nor 7, whose record is cut, nor 8, whose record ends too soon
    assert Counter(pr_id for pr_id, _ in drawn) == {1: 2, 2: 1, 3: 1} and all(n for _, n in drawn) and len(set(drawn)) == 4
    assert later_finishes(wide, 2, 1, exclude={6}) == drawn[:2] and {wide.prs[pr_id]["repo_id"] for pr_id, _ in drawn[:2]} == {here[0], here[1]}  # each repository gives one first
    cut_off = [{"pr_id": 3, "event": "labeled", "created_at": stamp("1T10:00:00"), "actor": "maint"}] * CAP
    later = cut_off + [{"pr_id": 3, "event": "merged", "created_at": stamp("5T10:00:00"), "actor": "maint"},
                       {"pr_id": 3, "event": "closed", "created_at": "2025-09-01T00:00:00Z", "actor": "maint"},
                       {"pr_id": 2, "event": "closed", "created_at": stamp("5T10:00:00"), "actor": "dev"}]
    timeline, whole = whole_timelines(rows["pr_timeline"] + cut_off, later)
    assert whole == {3} and timeline == rows["pr_timeline"] + later[:CAP + 1]  # 2's timeline was whole already; v5's events past the cutoff stay out
    assert not Tables({**rows, "pr_timeline": timeline}, whole).capped(3) and Tables({**rows, "pr_timeline": timeline}).capped(3)
    print("self-test passed")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
