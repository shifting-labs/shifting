#!/usr/bin/env python3
"""What people did on AIDev's pull requests: whether they came when an agent finished, what told that they would, and
whether the record of like steps before one tells if people agree with it.

    python3 study/people.py --self-test
    study/data/venv/bin/python study/people.py study/data/aidev --half development \
        --exclude study/data/aidev-pool.jsonl study/data/aidev-practice.jsonl > results/development.json
    study/data/venv/bin/python study/people.py study/data/aidev --half held-out --models results/development.json \
        --pool study/data/aidev-pool.jsonl study/data/aidev-later.jsonl --reads study/data/reads-B.jsonl study/data/reads-later.jsonl \
        --figures figures > results/held-out.json

Half of the repositories, by a hash of their id, is the development half, on which the analysis was written; the other is
held out. Pull requests whose record AIDev cut at 30 items of a kind are left out: what people did later is missing from
them, which would look like silence.

A finish is one of aidev.py's agent events on a pull request still open, without Devin's stock notices, which end no work.
People come when one of them, not a bot, a service or the agent, comments, reviews, merges or closes it.

Four kinds of step are followed that a tool could take without asking. Staying quiet about a finish by an agent that works
under its own account: people agree when none of them comes within SOON. Merging a pull request that a person approved, from
the first approval while no one's request for changes stands; one that a person opened, from its opening; and one that the
agent opened, from its first finish: people agree when it is merged within SETTLE as it stood, with no request for changes,
no new commit or force push, and no further finish by the agent first.

The record before a step is how many of the repository's earlier ones of the kind had an outcome known when it came up
(`seen`), and how many of those people agreed with (`agreed`). A model with two numbers for each kind of step, fitted on the
development half, turns it into the chance that people agree with the next: (a + agreed) / (a + b + seen).

`signs` says how well what is known at a finish tells whether a person comes within SOON, as the area under the curve: how
often a finish that drew someone scores above one that drew no one, 0.5 when the sign tells nothing. It does so for Copilot's
further finishes and for the first ones of Copilot and of Devin. The word models learn on the whole development half; on that
half itself, each fifth of its repositories is scored by models that learned on the rest.

Every share has a 95% interval for repositories as clusters: Wilson's, at the sample size the clustered rows are worth.
"""

import argparse
import hashlib
import json
import math
import random
import re
import statistics
import sys
from bisect import bisect_left, bisect_right
from collections import Counter, defaultdict
from datetime import timedelta
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import aidev  # noqa: E402
from aidev import CUTOFF, half, when  # noqa: E402

HOURS = (1, 24, 168)
LATELY = 30  # minutes: a person who acted this shortly before a finish was at work on the pull request as it came
SOON = 1  # hours: a finish that draws a person within it drew them at once
SETTLE = timedelta(days=3)  # the window in which the app's rules judge a proposal by what the developer did
FOLLOWED = timedelta(days=7)  # a decision counts when the record goes on this long after it
OWN = ("Copilot", "Devin")  # the agents that work under their own accounts, so that the record shows when they finish
FROM_BASE = re.compile(r"merge (remote-tracking )?(branch|pull request)|merge (main|master|origin)|update branch", re.I)  # a commit that brings in the base branch
AGREED = "agreed"
LONG_AGO = when("2000-01-01T00:00:00Z")
BEFORE = (30, 25, 20, 15, 10, 5)  # minutes before a finish, each the start of a bin of five
AFTER = (0, 5, 10, 15, 20, 25, 30, 45, 60, 90, 120, 180)  # minutes after it: each starts a bin that ends at the next, and the last only ends one
TOOK = ((0, 5), (5, 10), (10, 15), (15, None))  # minutes an agent worked
WORD = re.compile(r"[a-z][a-z']+|[?!]|\d+")
ERRORS = (0.2, 0.1, 0.05)
# Rules for acting without asking, by the record and the error that the model expects from it; "4 in 5" is the bar for the app's own rules
RULES = [(f"{n} in a row", lambda one, error, n=n: one["run"] >= n) for n in (3, 5, 10, 20)]
RULES += [("4 in 5 of at least 5", lambda one, error: one["seen"] >= 5 and 5 * one["agreed"] >= 4 * one["seen"])]
RULES += [(f"error of at most {most:.0%}", lambda one, error, most=most: error <= most + 1e-9) for most in ERRORS]


def reach(clusters):
    """Student's t at 97.5% for clusters - 1 degrees of freedom, by its expansion around the normal's 1.96."""
    z, df = 1.959964, clusters - 1
    return z + (z ** 3 + z) / (4 * df) + (5 * z ** 5 + 16 * z ** 3 + 3 * z) / (96 * df ** 2) + (3 * z ** 7 + 19 * z ** 5 + 17 * z ** 3 - 15 * z) / (384 * df ** 3)


def share(rows):
    """The share of true rows, each (repository, true or false), with its interval; none below three repositories."""
    n, groups = len(rows), defaultdict(float)
    if not n:
        return {"n": 0, "repositories": 0, "share": None}
    p = sum(ok for _, ok in rows) / n
    for repository, ok in rows:
        groups[repository] += ok - p
    k = len(groups)
    out = {"n": n, "repositories": k, "share": p}
    if k > 2:
        spread = k / (k - 1) * sum(one ** 2 for one in groups.values()) / n ** 2
        worth = min(n, p * (1 - p) / spread) if 0 < p < 1 and spread else k  # all alike: a repository counts once
        t = reach(k)
        middle, arm, scale = p + t * t / (2 * worth), t * math.sqrt(p * (1 - p) / worth + t * t / (4 * worth ** 2)), 1 + t * t / worth
        out["interval"] = [max(0.0, (middle - arm) / scale), min(1.0, (middle + arm) / scale)]
    return out


def rate(rows):
    """Acts per 100 minutes from rows of (repository, acts, minutes), with the interval of a ratio over repositories."""
    acts, minutes, groups = sum(row[1] for row in rows), sum(row[2] for row in rows), defaultdict(lambda: [0, 0.0])
    for repository, count, time in rows:
        groups[repository][0] += count
        groups[repository][1] += time
    value, k = acts / minutes, len(groups)
    error = math.sqrt(k / (k - 1) * sum((count - value * time) ** 2 for count, time in groups.values())) / minutes
    arm = reach(k) * error / value if value else 0
    return {"acts": acts, "minutes": round(minutes), "per_100": 100 * value, "interval": [100 * value * math.exp(-arm), 100 * value * math.exp(arm)]}


def pull(rows):
    """How often a true row scores above a false one, ties counting half, from rows of (repository, true or false, score); and how far each
    repository pulls that number away from its value."""
    yes, no = (sorted(score for _, ok, score in rows if bool(ok) is side) for side in (True, False))
    below = lambda score, others: (bisect_left(others, score) + bisect_right(others, score)) / 2 / len(others)
    value, pulls = sum(below(score, no) for score in yes) / len(yes), defaultdict(float)
    for repository, ok, score in rows:
        pulls[repository] += (below(score, no) - value) / len(yes) if ok else (1 - below(score, yes) - value) / len(no)
    return value, pulls


def area(rows, against=None):
    """The area under the curve of a score, with its interval for repositories as clusters; or, with the same rows scored `against` it by
    another, how much larger it is than that one's."""
    out = {"n": len(rows), "repositories": len({repository for repository, *_ in rows}), "area": None}
    if len({bool(ok) for _, ok, _ in rows}) < 2:
        return out
    value, pulls = pull(rows)
    if against:
        other, others = pull(against)
        value, pulls = value - other, {repository: one - others[repository] for repository, one in pulls.items()}
    out["area"], k = value, len(pulls)
    if k > 2:
        arm = reach(k) * math.sqrt(k / (k - 1) * sum(one ** 2 for one in pulls.values()))
        out["interval"] = [value - arm, value + arm]
    return out


def learn(rows):
    """A naive Bayes model of (tokens, true or false) rows, as a function from tokens to a score; tokens of fewer than five rows are left out."""
    seen, n = (Counter(), Counter()), [0, 0]
    for tokens, ok in rows:
        n[ok] += 1
        seen[ok].update(tokens)
    odds = lambda token, ok: (seen[ok][token] + 1) / (n[ok] - seen[ok][token] + 1)
    weight = {token: math.log(odds(token, 1) / odds(token, 0)) for token in seen[0] | seen[1] if seen[0][token] + seen[1][token] >= 5}
    return lambda tokens: sum(weight.get(token, 0) for token in tokens)


def regress(rows):
    """A logistic regression on (tokens, true or false) rows, as `learn`, with an L2 penalty and a weight by how rare each token is; it takes
    stochastic steps over the shuffled rows. Penalties from 0.001 to 0.03 score alike on the development half."""
    seen, penalty, base, scale, step, shuffle = Counter(token for tokens, _ in rows for token in tokens), 0.01, 0.0, 1.0, 0, random.Random(1).shuffle
    rarity = {token: math.log(1 + len(rows) / count) for token, count in seen.items() if count >= 5}

    def weigh(tokens):
        some = [(token, rarity[token]) for token in sorted(tokens) if token in rarity]
        size = math.sqrt(sum(value ** 2 for _, value in some)) or 1
        return [(token, value / size) for token, value in some]

    lessons, weight = [(weigh(tokens), ok) for tokens, ok in rows], dict.fromkeys(rarity, 0.0)
    for _ in range(12):
        shuffle(lessons)
        for some, ok in lessons:
            step += 1
            pace = 1 / (penalty * step + 0.25)
            error = 1 / (1 + math.exp(-base - scale * sum(weight[token] * value for token, value in some))) - ok
            scale *= 1 - pace * penalty
            base -= 0.02 * error
            for token, value in some:
                weight[token] -= pace * error * value / scale
    return lambda tokens: sum(weight[token] * value for token, value in weigh(tokens))


def finishes(pr, tables, but=None):
    """Each finish on the pull request while it was open, with the finish before it, the first act by a person after it, whether
    a person had acted since the finish before, the minutes since one last did, and for Copilot the minutes since it started.
    `but` is an account whose acts do not count."""
    closed, done, acts = when(pr["closed_at"]), aidev.agent_events(pr, tables, notices=False), aidev.acts(pr, tables, but)
    acted = [stamp for stamp, _ in acts]
    began = [when(row["created_at"]) for row in tables.by_pr["pr_timeline"][pr["id"]] if row["event"] == "copilot_work_started" and row["created_at"]]
    took = lambda at: min(((at - start).total_seconds() / 60 for start in began if start < at), default=None)
    return [{"repository": pr["repo_id"], "pr": pr["id"], "agent": pr["agent"], "kind": kind, "at": at, "before": done[n - 1][0] if n else None,
             "asked": n > 0 and any(done[n - 1][0] < stamp <= at for stamp in acted), "took": took(at),
             "since": min(((at - stamp).total_seconds() / 60 for stamp in acted if stamp <= at), default=None),
             "first": next((what for stamp, what in acts if stamp > at), None), "left": (CUTOFF - at).total_seconds() / 3600,
             **aidev.first_response(pr, tables, at, but)}
            for n, (at, kind) in enumerate(done) if not (closed and closed <= at)]


def came(rows, hours):
    """The share of finishes after which a person came within `hours`, over those whose record goes on that long."""
    return share([(row["repository"], row["answered"] and row["hours"] <= hours) for row in rows if row["left"] >= hours])


def around(pr, tables, kinds=("comment", "review", "merged", "closed")):
    """For each run of Copilot's, people's acts of these kinds and the minutes watched in each bin around its finish, as rows of
    (bin, repository, acts, minutes). Before it, only while this run was on, from its second minute, so the request that started
    it is not counted; after it, until the agent starts again or the pull request ends. A review's comments count with it."""
    stamps = [at for at, kind in aidev.acts(pr, tables) if kind in kinds]
    work = sorted((when(row["created_at"]), row["event"]) for row in tables.by_pr["pr_timeline"][pr["id"]]
                  if row["event"].startswith("copilot_work_") and row["created_at"])
    end = min(when(pr["closed_at"]) or CUTOFF, CUTOFF)
    count = lambda low, high: bisect_right(stamps, high) - bisect_right(stamps, low)
    rows = []
    for n, (at, event) in enumerate(work):
        if event != "copilot_work_finished" or not n or work[n - 1][1] != "copilot_work_started" or at >= end:
            continue
        began = work[n - 1][0] + timedelta(minutes=1)
        upto = min([stamp for stamp, kind in work[n + 1:] if kind == "copilot_work_started"][:1] + [end])
        spans = [(-start, max(at - timedelta(minutes=start), began), at - timedelta(minutes=start - 5)) for start in BEFORE]
        spans += [(start, at + timedelta(minutes=start), min(at + timedelta(minutes=stop), upto)) for start, stop in zip(AFTER, AFTER[1:])]
        rows += [(name, pr["repo_id"], count(low, high), (high - low).total_seconds() / 60) for name, low, high in spans if high > low]
    return rows


def approved(pr, tables):
    """When a person, not its author, first approved the pull request while no one's request for changes stood."""
    latest = {}
    rows = [row for row in tables.by_pr["pr_reviews"][pr["id"]] if row["submitted_at"] and row["user"] != pr["user"] and aidev.person(pr, row["user"], row["user_type"])]
    for row in sorted(rows, key=lambda row: when(row["submitted_at"])):
        if row["state"] in ("APPROVED", "CHANGES_REQUESTED", "DISMISSED"):
            latest[row["user"]] = row["state"]
        if row["state"] == "APPROVED" and "CHANGES_REQUESTED" not in latest.values():
            return when(row["submitted_at"]), row["user"]
    return None, None


def reviews(pr, tables):
    """When each review that has a row in the timeline was sent; one that only replies to earlier comments on files has none."""
    replies = defaultdict(list)
    for row in tables.review_comments[pr["id"]]:
        replies[row["pull_request_review_id"]].append(bool(row.get("in_reply_to_id")))
    only_replies = lambda row: row["state"] == "COMMENTED" and not (row["body"] or "").strip() and all(replies[row["id"]] or [False])
    return sorted(when(row["submitted_at"]) for row in tables.by_pr["pr_reviews"][pr["id"]] if row["submitted_at"] and not only_replies(row))


def dated(pr, tables):
    """The pull request's timeline, each row with its time or None. AIDev dates neither commits nor reviews there, but keeps the rows in
    order, so the reviews take their own times in turn, where they are as many as their rows."""
    rows, sent = tables.by_pr["pr_timeline"][pr["id"]], reviews(pr, tables)
    whole = sum(row["event"] == "reviewed" for row in rows) == len(sent)
    return [(row, when(row["created_at"]) if row["created_at"] else sent.pop(0) if whole and row["event"] == "reviewed" else None) for row in rows]


def pushed(pr, tables, at):
    """By when a commit stood on the pull request that was not there at `at`, or None: one listed after a row of `at` or later."""
    rows, closed, after = dated(pr, tables), when(pr["closed_at"]), False
    for n, (row, time) in enumerate(rows):
        if closed and time and time >= closed:
            return None
        after = after or bool(time and time >= at)
        if after and row["event"] == "committed" and not FROM_BASE.match(row.get("message") or ""):
            return next((later for _, later in rows[n:] if later), CUTOFF)
    return None


def outcome(pr, tables, at, settle=SETTLE):
    """What became of the pull request as it stood at `at`, and when that was known."""
    closed, merged = when(pr["closed_at"]), when(pr["merged_at"])
    changes = [(when(row["submitted_at"]), "changes requested") for row in tables.by_pr["pr_reviews"][pr["id"]]
               if row["submitted_at"] and row["state"] == "CHANGES_REQUESTED" and aidev.person(pr, row["user"], row["user_type"])]
    changes += [(when(row["created_at"]), "pushed to") for row in tables.by_pr["pr_timeline"][pr["id"]] if row["event"] == "head_ref_force_pushed" and row["created_at"]]
    changes += [(stamp, "worked on") for stamp, _ in aidev.agent_events(pr, tables, notices=False)]
    changes = [(stamp, what) for stamp, what in changes if stamp > at and not (closed and stamp >= closed)]
    commit = pushed(pr, tables, at)
    if commit or changes:
        changed, what = min(changes + ([(commit, "pushed to")] if commit else []))
        return what, min(changed, at + settle)
    if merged:
        return (AGREED, merged) if merged <= at + settle else ("merged later", at + settle)
    return ("closed", min(closed, at + settle)) if closed else ("still open", at + settle)


def merges(prs, tables, settle=SETTLE):
    """Merging a pull request that a person approved, at the approval; and one that a person or the agent opened, at its first finish."""
    found = {"merge, approved": [], "merge, a person opened it": [], "merge, the agent opened it": []}
    for pr in prs:
        done = aidev.agent_events(pr, tables, notices=False)
        ended = next((row["actor"] for row in tables.by_pr["pr_timeline"][pr["id"]] if row["event"] == "merged"), None)
        opened = "merge, a person opened it" if aidev.person(pr, pr["user"]) else "merge, the agent opened it"
        for kind, (at, who) in (("merge, approved", approved(pr, tables)), (opened, (done[0][0] if done else None, pr["user"]))):
            if at and at + FOLLOWED < CUTOFF and not (pr["closed_at"] and when(pr["closed_at"]) <= at):
                what, known = outcome(pr, tables, at, settle)
                found[kind].append({"repository": pr["repo_id"], "agent": pr["agent"], "who": who, "at": at, "outcome": what, "known": known, "same": ended == who})
    return {kind: sorted(rows, key=lambda one: one["at"]) for kind, rows in found.items()}


def silences(prs, tables):
    """Staying quiet about each finish by an agent that works under its own account: people agree when none came within SOON."""
    rows = []
    for one in (one for pr in prs if pr["agent"] in OWN for one in finishes(pr, tables) if one["left"] >= SOON):
        came_soon = one["answered"] and one["hours"] <= SOON
        rows.append({**one, "outcome": "came" if came_soon else AGREED, "known": one["at"] + timedelta(hours=one["hours"] if came_soon else SOON)})
    return sorted(rows, key=lambda one: one["at"])


def steps(prs, tables, settle=SETTLE):
    """The four kinds of step that a tool could take without asking."""
    return {"quiet": silences(prs, tables), **merges(prs, tables, settle)}


def with_record(rows, key=lambda one: one["repository"]):
    """Each decision with the record before it, of outcomes known when it came up: whose record it is, how many, how many agreed, and how
    many of the latest did in a row."""
    groups, out = defaultdict(list), []
    for one in rows:
        groups[key(one)].append(one)
    for name, group in groups.items():
        known, records = sorted(group, key=lambda one: one["known"]), [(0, 0, 0)]
        for one in known:
            (seen, agreed, run), ok = records[-1], one["outcome"] == AGREED
            records.append((seen + 1, agreed + ok, run + 1 if ok else 0))
        times = [one["known"] for one in known]
        for one in group:
            seen, agreed, run = records[bisect_left(times, one["at"])]
            out.append({**one, "of": name, "seen": seen, "agreed": agreed, "run": run})
    return out


def expect(model, one):
    """The chance that people agree with a decision, by the record before it."""
    return (model[0] + one["agreed"]) / (sum(model) + one["seen"])


def fit(rows):
    """a and b of `expect`, by maximum likelihood."""
    counts = Counter((one["agreed"], one["seen"], one["outcome"] == AGREED) for one in rows)
    likelihood = lambda a, b: sum(n * math.log(((a + agreed) if ok else (b + seen - agreed)) / (a + b + seen)) for (agreed, seen, ok), n in counts.items())
    best, step = (1.0, 1.0), 2.0
    for _ in range(300):
        new = max(((best[0] * up, best[1] * over) for up in (1 / step, 1, step) for over in (1 / step, 1, step)), key=lambda pair: likelihood(*pair))
        best, step = new, step if new != best else math.sqrt(step)
        if step < 1.00001:
            break
    return best


def bars(model):
    """How many agreements, with nothing against, it takes until the model expects at most each share of ERRORS."""
    return {str(error): max(0, math.ceil(model[1] / error - sum(model) - 1e-9)) for error in ERRORS}


def follow(rows, model):
    """How well the record before a decision tells whether people agree with it, the agreement the model expects against what was
    measured, and what each rule for acting without asking would have done."""
    agrees = lambda some: share([(one["repository"], one["outcome"] == AGREED) for one in some])
    mean = lambda some: sum(expect(model, one) for one in some) / len(some) if some else None
    here, scored = fit(rows), lambda score: [(one["repository"], one["outcome"] == AGREED, score(one)) for one in rows]
    out = {"all": agrees(rows), "outcomes": dict(Counter(one["outcome"] for one in rows)), "model": model, "fitted_here": here,
           "bars": bars(model), "bars_fitted_here": bars(here), "longest_with_nothing_against": max(one["seen"] for one in rows if one["agreed"] == one["seen"]),
           "signs": {"the last one": area(scored(lambda one: one["run"] > 0 if one["seen"] else 0.5)), "the run": area(scored(lambda one: one["run"])),
                     "the whole record": area(scored(lambda one: expect(model, one))),
                     "the whole record over the run": area(scored(lambda one: expect(model, one)), scored(lambda one: one["run"]))},
           "expected": [], "rules": []}
    for low in range(10):
        some = [one for one in rows if low <= 10 * expect(model, one) < low + 1]
        out["expected"].append({"from": low / 10, **agrees(some), "mean": mean(some)})
    out["gap"] = sum(one["n"] * abs(one["share"] - one["mean"]) for one in out["expected"] if one["n"]) / len(rows)
    for name, rule in RULES:
        acts = [one for one in rows if rule(one, 1 - expect(model, one))]
        out["rules"].append({"rule": name, "acts": len(acts) / len(rows), "wrong": share([(one["repository"], one["outcome"] != AGREED) for one in acts]),
                             "outcomes": dict(Counter(one["outcome"] for one in acts)), "expected": 1 - mean(acts) if acts else None})
    out["on its own"] = {"4 in 5 of at least 5": on_its_own(rows, lambda agreed, seen: seen >= 5 and 5 * agreed >= 4 * seen),
                         "10 in a row": on_its_own(rows, lambda agreed, seen: seen >= 10 and agreed == seen),
                         **{f"error of at most {most:.0%}": on_its_own(rows, lambda agreed, seen, most=most: model[1] + seen - agreed <= most * (sum(model) + seen) + 1e-9)
                            for most in ERRORS}}
    return out


def on_its_own(rows, bar):
    """What a tool would have done that asks until the record meets the bar, then acts, hears only of the steps on which people did
    otherwise, and after one of those asks again with a new record. `bar` takes the agreements and the answers of the record."""
    groups, acts = defaultdict(list), []
    for one in rows:
        groups[one["of"]].append(one)
    for group in groups.values():
        steps = sorted([(one["at"], 1, n) for n, one in enumerate(group)] + [(one["known"], 0, n) for n, one in enumerate(group)])
        acting, acted, agreed, seen = False, set(), 0, 0
        for _, comes_up, n in steps:
            ok = group[n]["outcome"] == AGREED
            if comes_up and acting:
                acted.add(n)
                acts.append((group[n]["repository"], not ok))
            elif not comes_up and n in acted and acting and not ok:
                acting, agreed, seen = False, 0, 0
            elif not comes_up and n not in acted and not acting:
                agreed, seen = agreed + ok, seen + 1
                acting = bar(agreed, seen)
    return {"acts": len(acts) / len(rows), "wrong": share(acts)}


def told(pr, tables, after, upto):
    """What was said and done on the pull request after one time and up to another, as a set of (who, word)."""
    tokens = set()
    for event in aidev.thread(pr, tables):
        if after < when(event["at"]) <= upto:
            who = "agent" if event["type"] == "agent" else event["phase"] if event["type"] == "lifecycle" else event.get("role", "person")
            tokens.update((who, word) for word in WORD.findall((event.get("text") or event.get("words") or "").lower()) or [""])
    return tokens


def signs(prs, tables, model, taught=None):
    """How well what is known at a finish tells whether a person comes within SOON: at Copilot's further finishes, and at the first ones
    of each agent that works under its own account. `model` turns the record of quiet into a chance. The models learn on `taught`, or
    without it on four fifths of the repositories at a time, scored on the last fifth."""
    fold = lambda one: hashlib.sha256(str(one["repository"]).encode()).digest()[1] % 5
    step = lambda value, starts: sum(value >= start for start in starts)

    def rows(some, agent, kind):
        some = [one for one in some if one["agent"] == agent and one["kind"] == kind and (agent != "Copilot" or one["took"] is not None)]
        return [{**one, "came": one["outcome"] != AGREED, "told": told(tables.prs[one["pr"]], tables, one["before"] or LONG_AGO, one["at"])} for one in some]

    def learned(parts, teach, tokens, asked=lambda one: one["came"]):
        scored = []
        for lessons, tests in parts:
            score = teach([(tokens(one), asked(one)) for one in lessons])
            scored += [(one["repository"], asked(one), score(tokens(one))) for one in tests]
        return area(scored)

    here, there = with_record(silences(prs, tables)), with_record(silences(taught, tables)) if taught else []
    words, all_ = lambda one: {token for token in one["told"] if token[0] == "agent"}, lambda one: one["told"]
    clock = lambda one: {("hour", one["at"].hour), ("weekend", one["at"].weekday() >= 5)}
    both = lambda one: {("took", step(one["took"], (5, 10, 15, 30))), ("record", int(10 * expect(model, one)))}
    out = {}
    for agent, kind in (("Copilot", "other"), ("Copilot", "delivered"), ("Devin", "delivered")):
        tests, lessons = rows(here, agent, kind), rows(there, agent, kind)
        parts = [(lessons, tests)] if taught else [([one for one in tests if fold(one) != k], [one for one in tests if fold(one) == k]) for k in range(5)]
        plain = lambda score: area([(one["repository"], one["came"], score(one)) for one in tests])
        out[f"{agent} {kind}"] = found = {
            "the agent's words": learned(parts, learn, words), "the agent's words, by regression": learned(parts, regress, words),
            "all that was said and done": learned(parts, learn, all_), "all that was said and done, by regression": learned(parts, regress, all_),
            "a question mark in the agent's words": plain(lambda one: ("agent", "?") in one["told"]), "the hour and the weekday": learned(parts, learn, clock),
            "the record": plain(lambda one: -expect(model, one))}
        if agent == "Copilot":
            found["how long it worked"], found["how long it worked and the record"] = plain(lambda one: -one["took"]), learned(parts, learn, both)
        if taught and kind == "other":  # the same words, and other lengths of "at once"
            for hours in (0.25, 4, 24):
                within = lambda one: one["answered"] and one["hours"] <= hours
                long = [([one for one in some if one["left"] >= hours] for some in part) for part in parts]
                found[f"the agent's words, by regression, for {hours} hours"] = learned(long, regress, words, within)
    return out


def read_calls(pool, reads, tables):
    """What people did after the finishes the read was replayed on, by its first call; and by a question mark in the agent's last words."""
    calls = {one["id"]: one["read"] for one in reads if one.get("run", 1) == 1 and one["outcome"] == "ANSWERED"}
    groups, scored, places = {name: [] for name in ("flagged", "quiet", "question mark", "no question mark")}, {"the read's flag": [], "a question mark": []}, []
    for one in pool:
        pr, at = tables.prs[one["pr_id"]], when(one["at"])
        if one["id"] not in calls or tables.capped(pr["id"]) or (pr["closed_at"] and when(pr["closed_at"]) <= at):
            continue
        if at not in [stamp for stamp, _ in aidev.agent_events(pr, tables, notices=False)]:
            continue
        row = {"repository": pr["repo_id"], "left": (CUTOFF - at).total_seconds() / 3600, **aidev.first_response(pr, tables, at)}
        said = [event["text"] for event in one["events"] if event["type"] == "agent"]
        flagged, asks = calls[one["id"]] == "INTERRUPT", bool(said) and "?" in said[-1]
        places.append((pr["id"], pr["agent"], half(pr)))
        groups["flagged" if flagged else "quiet"].append(row)
        groups["question mark" if asks else "no question mark"].append(row)
        if row["left"] >= SOON:
            for name, sign in zip(scored, (flagged, asks)):
                scored[name].append((row["repository"], row["answered"] and row["hours"] <= SOON, sign))
    return {"pull_requests": len({place[0] for place in places}), "by_agent": dict(Counter(place[1] for place in places)), "by_half": dict(Counter(place[2] for place in places)),
            **{name: {f"within_{hours}h": came(rows, hours) for hours in HOURS} for name, rows in groups.items()}, "signs": {name: area(rows) for name, rows in scored.items()}}


def report(prs, tables, models=None):
    rows = [one for pr in prs for one in finishes(pr, tables)]
    notices = sum((row["body"] or "").startswith(aidev.NOTICES) for pr in prs if pr["agent"] == "Devin" for row in tables.by_pr["pr_comments"][pr["id"]])
    out = {"pull_requests": len(prs), "repositories": len({pr["repo_id"] for pr in prs}), "finishes": len(rows), "stock_notices_left_out": notices, "came": {}}
    within = lambda some: {f"within_{hours}h": came(some, hours) for hours in HOURS}
    for kind in ("delivered", "other"):
        for agent in aidev.AGENTS:
            some = [one for one in rows if one["kind"] == kind and one["agent"] == agent]
            soon = Counter(one["first"] for one in some if one["left"] >= SOON and one["answered"] and one["hours"] <= SOON)
            out["came"][f"{agent} {kind}"] = {"asked": share([(one["repository"], one["asked"]) for one in some]), **within(some), "first_act_within_1h": dict(soon)}
    others = [one for pr in prs if pr["agent"] not in OWN for one in finishes(pr, tables, but=pr["user"]) if one["kind"] == "delivered"]
    out["someone other than the author came"] = {agent: within([one for one in others if one["agent"] == agent]) for agent in aidev.AGENTS if agent not in OWN}
    for name, kinds in (("around", ("comment", "review", "merged", "closed")), ("around, comments and reviews", ("comment", "review"))):
        bins = defaultdict(list)
        for pr in prs:
            for start, *row in around(pr, tables, kinds) if pr["agent"] == "Copilot" else ():
                bins[start].append(row)
        out[name] = {str(start): rate(bins[start]) for start in sorted(bins)}
        out[name]["while it works"] = rate([row for start in bins if start < 0 for row in bins[start]])
    records = {kind: with_record(some) for kind, some in steps(prs, tables).items()}
    records["merge, approved, by approver"] = with_record(records["merge, approved"], lambda one: (one["repository"], one["who"]))
    for kind, some in records.items():
        out[kind] = follow(some, (models or {}).get(kind) or fit(some))
        merged = [one for one in some if one["outcome"] == AGREED and "same" in one]
        if merged:
            out[kind]["merged_by_the_same_person"] = share([(one["repository"], one["same"]) for one in merged])
            out[kind]["median_minutes_to_the_merge"] = statistics.median((one["known"] - one["at"]).total_seconds() / 60 for one in merged)
    return out


def checks(prs, tables, models):
    """The same numbers cut other ways, and whether the timelines' order can date a commit."""
    rows, within = [one for pr in prs for one in finishes(pr, tables)], lambda some: {f"within_{hours}h": came(some, hours) for hours in HOURS}
    later = [one for one in rows if one["kind"] == "other"]
    out = {"came": {f"{agent}, {'after a person acted' if asked else 'no one had acted'}": within([one for one in later if one["agent"] == agent and one["asked"] == asked])
                    for agent in OWN for asked in (True, False)}}
    again, near = [one for one in later if one["agent"] == "Copilot"], lambda one: one["since"] is not None and one["since"] <= LATELY
    out["lately"] = {"of_all": share([(one["repository"], near(one)) for one in again]),
                     "median_minutes": statistics.median([one["since"] for one in again if near(one)] or [0]), **within([one for one in again if near(one)])}
    out["came to Copilot within five minutes"] = came([one for one in rows if one["agent"] == "Copilot"], 1 / 12)
    out["came after Copilot failed"] = within(failures(prs, tables))
    listed = [[time for _, time in dated(pr, tables) if time] for pr in prs]
    reviewed = [pr for pr in prs if reviews(pr, tables)]
    out["timelines"] = {"dated_rows_after_one_another": sum(max(len(times) - 1, 0) for times in listed), "out_of_order": sum(b < a for times in listed for a, b in zip(times, times[1:])),
                        "with_reviews": len(reviewed), "with_every_review_dated": sum(sum(row["event"] == "reviewed" and bool(time) for row, time in dated(pr, tables)) == len(reviews(pr, tables)) for pr in reviewed)}
    longer = steps(prs, tables, FOLLOWED)
    for kind, all_ in steps(prs, tables).items():
        largest = {repository for repository, _ in Counter(one["repository"] for one in all_).most_common(5)}
        cuts = {"without the five largest": [one for one in with_record(all_) if one["repository"] not in largest]}
        if kind != "quiet":
            cuts["within seven days"] = with_record(longer[kind])
            cuts.update({f"{agent} only": with_record([one for one in all_ if one["agent"] == agent]) for agent in OWN if kind == "merge, the agent opened it"})
        out[kind] = {name: follow(some, models[kind] if name == "without the five largest" else fit(some)) for name, some in cuts.items() if some}
    return out


def failures(prs, tables):
    """Copilot's runs that failed while the pull request was open, with the first act by a person after each."""
    rows = []
    for pr in prs:
        for row in tables.by_pr["pr_timeline"][pr["id"]]:
            at = when(row["created_at"]) if row["event"] == "copilot_work_finished_failure" else None
            if at and at < CUTOFF and not (pr["closed_at"] and when(pr["closed_at"]) <= at):
                rows.append({"repository": pr["repo_id"], "left": (CUTOFF - at).total_seconds() / 3600, **aidev.first_response(pr, tables, at)})
    return rows


def write_figures(folder, out):
    """The numbers the two figures draw, as one TeX command a row."""
    row = lambda *values: "\\point" + "".join(f"{{{round(value, 2)}}}" for value in values) + "%\n"
    ends = {**{-start: 5 - start for start in BEFORE}, **dict(zip(AFTER, AFTER[1:]))}
    Path(folder, "around.dat").write_text("% from and to in minutes, acts per 100 minutes, and their interval\n" + "".join(
        row(int(name), ends[int(name)], one["per_100"], *one["interval"]) for name, one in out["around"].items() if name in map(str, ends) and ends[int(name)] <= 60))
    for name, kind in {"quiet": "quiet", "approved": "merge, approved", "person": "merge, a person opened it", "agent": "merge, the agent opened it"}.items():
        Path(folder, f"record-{name}.dat").write_text("% the agreement that the model expects, what was measured, and its interval, in percent\n" + "".join(
            row(*(100 * value for value in (one["mean"], one["share"], *one["interval"]))) for one in out[kind]["expected"] if one.get("interval")))


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("data", nargs="?", help="the folder holding AIDev's v3 tables in v3/ and v5's timeline table in v5/")
    parser.add_argument("--half", choices=("development", "held-out"), default="development")
    parser.add_argument("--exclude", nargs="*", default=[], help="finish records whose pull requests to leave out")
    parser.add_argument("--models", help="an earlier report whose models to judge, in place of fitting them here")
    parser.add_argument("--pool", nargs="*", default=[], help="files of finish records that the read was replayed on, each reported apart")
    parser.add_argument("--reads", nargs="*", default=[], help="the replayed reads of each of them, in the same order")
    parser.add_argument("--figures", help="a folder to write the figures' numbers into")
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args(argv)
    if args.self_test:
        return self_test()
    if not args.data or len(args.pool) != len(args.reads):
        parser.error("name the data folder, and one file of --reads for each --pool")
    records = lambda path: [json.loads(line) for line in Path(path).read_text(encoding="utf-8").splitlines() if line]
    tables = aidev.Tables(*aidev.read_tables(args.data))
    left_out = {one["pr_id"] for path in args.exclude for one in records(path)}
    mine = [pr for pr in tables.prs.values() if half(pr) == args.half and pr["id"] not in left_out]
    prs = [pr for pr in mine if not tables.capped(pr["id"])]
    earlier = json.loads(Path(args.models).read_text(encoding="utf-8")) if args.models else {}
    out = {"half": args.half, "cut_records_left_out": len(mine) - len(prs),
           **report(prs, tables, {kind: one["model"] for kind, one in earlier.items() if isinstance(one, dict) and "model" in one})}
    models = {kind: one["model"] for kind, one in out.items() if isinstance(one, dict) and "model" in one}
    taught = [pr for pr in tables.prs.values() if half(pr) == "development" and not tables.capped(pr["id"])]
    out["signs"] = signs(prs, tables, models["quiet"], taught if args.half == "held-out" else None)
    out["checks"] = checks(prs, tables, models)
    if args.pool:
        out["read"] = {Path(pool).stem: read_calls(records(pool), records(reads), tables) for pool, reads in zip(args.pool, args.reads)}
    if args.figures:
        write_figures(args.figures, out)
    json.dump(out, sys.stdout, indent=1)
    print()
    return 0


def self_test():
    stamp = lambda day, clock="10:00:00": f"2025-06-{day:02}T{clock}Z"
    pr = lambda n, repo=1, agent="OpenAI_Codex", opened=1, closed=None, merged=False: {
        "id": n, "number": n, "title": "T", "body": "", "agent": agent, "user": "Copilot" if agent == "Copilot" else "dev", "repo_id": repo, "created_at": stamp(opened), "closed_at": closed,
        "merged_at": closed if merged else None, "html_url": f"https://github.com/o/r/pull/{n}"}
    review = lambda n, day, state, user="rev", clock="12:00:00": {
        "id": 100 * n + day, "pr_id": n, "user": user, "user_type": "User", "state": state, "submitted_at": stamp(day, clock), "body": ""}
    event = lambda n, name, day, clock, actor="dev": {"pr_id": n, "event": name, "created_at": stamp(day, clock), "actor": actor}
    commit = lambda n, message: {"pr_id": n, "event": "committed", "created_at": None, "actor": "dev", "message": message}
    rows = {"pull_request": [pr(1, closed=stamp(2), merged=True), pr(2, closed=stamp(8), merged=True), pr(3, closed=stamp(2)), pr(4),
                             pr(5, closed=stamp(3), merged=True), pr(6, agent="Copilot", closed=stamp(4), merged=True), pr(7, closed=stamp(2), merged=True), pr(8, closed=stamp(2), merged=True),
                             pr(9, closed=stamp(2), merged=True)],
            "pr_comments": [{"pr_id": 6, "id": 61, "user": "dev", "user_type": "User", "created_at": stamp(1, "11:33:00"), "body": "Thanks."}],
            "pr_reviews": [review(1, 1, "APPROVED"), review(2, 1, "APPROVED"), review(3, 1, "APPROVED", "dev"), review(5, 1, "CHANGES_REQUESTED"),
                           review(5, 1, "APPROVED", "other", "13:00:00"), review(5, 2, "APPROVED"), review(9, 1, "APPROVED"), review(9, 2, "COMMENTED", clock="09:00:00")],
            "pr_review_comments": [{"id": 91, "pull_request_review_id": 902, "in_reply_to_id": 90, "user": "rev", "user_type": "User", "path": "a.py", "body": "Yes.", "created_at": stamp(2, "09:00:00")}],
            "related_issue": [], "issue": [],
            "pr_timeline": [event(5, "head_ref_force_pushed", 2, "15:00:00"), event(6, "copilot_work_started", 1, "11:00:00"), event(6, "copilot_work_finished", 1, "11:30:00"),
                            event(6, "copilot_work_started", 1, "12:00:00"), event(6, "copilot_work_finished", 1, "12:20:00"),
                            commit(7, "First"), event(7, "labeled", 1, "10:00:05"), commit(7, "Merge branch 'main' into it"), event(7, "merged", 2, "10:00:00"),
                            commit(8, "First"), event(8, "labeled", 1, "10:00:05"), commit(8, "Fix the test"), event(8, "merged", 2, "10:00:00", "rev"),
                            commit(9, "First"), {**commit(9, None), "event": "reviewed"}, commit(9, "Fix the test"), event(9, "merged", 2, "10:00:00")]}
    tables = aidev.Tables(rows)
    one = tables.prs
    assert approved(one[1], tables) == (when(stamp(1, "12:00:00")), "rev") and approved(one[3], tables) == (None, None)  # one's own approval is none
    assert approved(one[5], tables)[0] == when(stamp(2, "12:00:00"))  # the first approval came while a request for changes stood
    opened = when(stamp(1))
    assert outcome(one[1], tables, opened) == (AGREED, when(stamp(2))) and outcome(one[2], tables, opened) == ("merged later", when(stamp(4)))
    assert outcome(one[3], tables, opened) == ("closed", when(stamp(2))) and outcome(one[4], tables, opened) == ("still open", when(stamp(4)))
    assert outcome(one[5], tables, opened) == ("changes requested", when(stamp(1, "12:00:00")))  # the request came before the merge
    assert outcome(one[5], tables, when(stamp(2, "12:00:00"))) == ("pushed to", when(stamp(2, "15:00:00")))  # a push after the approval
    assert outcome(one[6], tables, when(stamp(1, "11:30:00")))[0] == "worked on" and outcome(one[6], tables, when(stamp(1, "12:20:00")))[0] == AGREED
    assert outcome(one[7], tables, opened)[0] == AGREED  # one commit is as old as the pull request, the other brings in the base branch
    assert outcome(one[8], tables, opened) == ("pushed to", when(stamp(2)))  # a commit listed after the label, known by the merge
    assert outcome(one[9], tables, when(stamp(1, "12:00:00"))) == ("pushed to", when(stamp(2)))  # a commit after the approval; the later reply has no row
    found = merges(tables.prs.values(), tables)
    assert Counter(row["outcome"] for row in found["merge, a person opened it"]) == {AGREED: 2, "merged later": 1, "closed": 1, "still open": 1, "changes requested": 1, "pushed to": 2}
    assert [row["outcome"] for row in found["merge, approved"]] == [AGREED, "merged later", "pushed to", "pushed to"] and [row["outcome"] for row in found["merge, the agent opened it"]] == ["worked on"]
    assert [row["same"] for row in found["merge, a person opened it"] if row["outcome"] == AGREED] == [False, True]  # no merge event names who merged the first
    bins = {name: (acts, minutes) for name, _, acts, minutes in around(one[6], tables)}
    assert bins[-30] == (0, 4.0) and bins[120] == (0, 60.0) and 180 not in bins
    assert [(row["kind"], row["asked"], round(row["hours"], 2)) for row in finishes(one[6], tables)] == [("delivered", False, 0.05), ("other", True, 69.67)]
    assert [row["since"] for row in finishes(one[6], tables)] == [None, 47.0]  # the thanks came 47 minutes before the second finish
    first = [row for row in around(one[6], tables) if row[0] == 0]
    assert [row[2:] for row in first] == [(1, 5.0), (0, 5.0)]  # the thanks came 3 minutes after the first finish
    assert [row[3] for row in around(one[6], tables) if row[0] == 25] == [5.0, 5.0]
    assert [row[3] for row in around(one[6], tables) if row[0] == 30] == [15.0]  # the first finish's watch ends when the agent starts again
    assert [row[3] for row in around(one[6], tables) if row[0] == -20] == [5.0, 4.0]  # the second run was on for 20 minutes, the first minute left out
    assert [(row["pr"], row["outcome"], row["took"]) for row in silences(tables.prs.values(), tables)] == [(6, "came", 30.0), (6, AGREED, 20.0)]
    since = told(one[6], tables, when(stamp(1, "11:30:00")), when(stamp(1, "12:20:00")))
    assert {("person", "thanks"), ("COPILOT_WORK_FINISHED", "")} <= since and ("agent", "opened") not in since
    looked = checks(tables.prs.values(), tables, dict.fromkeys(steps([], tables), (3, 2)))
    assert looked["timelines"] == {"dated_rows_after_one_another": 6, "out_of_order": 0, "with_reviews": 5, "with_every_review_dated": 1}  # only the last has its reviews' rows
    assert looked["came after Copilot failed"]["within_1h"]["n"] == 0
    assert looked["came"]["Copilot, after a person acted"]["within_1h"]["n"] == 1 and looked["came"]["Copilot, no one had acted"]["within_1h"]["n"] == 0
    assert (looked["lately"]["of_all"]["n"], looked["lately"]["of_all"]["share"], looked["lately"]["within_1h"]["n"]) == (1, 0, 0)
    opened_by_people = looked["merge, a person opened it"]
    assert opened_by_people["within seven days"]["all"]["n"] == 8 and "without the five largest" not in opened_by_people  # its one repository is among them
    day = lambda n, ok, known=None: {"repository": 1, "agent": "Devin", "who": None, "at": when(stamp(n)), "outcome": AGREED if ok else "closed",
                                     "known": when(stamp(known or n, "11:00:00"))}
    series = with_record([day(1, True), day(2, True, 5), day(3, True), day(4, False), day(6, True), day(7, True)])
    assert [(row["seen"], row["agreed"], row["run"]) for row in series] == [(0, 0, 0), (1, 1, 1), (1, 1, 1), (2, 2, 2), (4, 3, 1), (5, 4, 2)]  # the second's outcome counts from the 5th on
    assert expect((3, 2), series[-1]) == 0.7
    a, b = fit([{"seen": seen, "agreed": agreed, "outcome": AGREED if n < 1000 * (3 + agreed) / (5 + seen) else "closed"}
                for seen in range(6) for agreed in range(seen + 1) for n in range(1000)])
    assert abs(a - 3) < 0.1 and abs(b - 2) < 0.1
    followed = {one["rule"]: one for one in follow(series, (3, 2))["rules"]}
    assert followed["4 in 5 of at least 5"]["acts"] == 1 / 6 and followed["3 in a row"]["acts"] == 0 and followed["error of at most 20%"]["acts"] == 0
    twice = with_record([day(n, n != 5) for n in range(1, 10)])  # asked on days 1 and 2, alone on 3, 4 and 5, asked again on 6 and 7, alone on 8 and 9
    assert on_its_own(twice, lambda agreed, seen: seen == agreed == 2) == {"acts": 5 / 9, "wrong": {"n": 5, "repositories": 1, "share": 1 / 5}}
    assert bars((3, 2)) == {"0.2": 5, "0.1": 15, "0.05": 35} and bars((9, 1)) == {"0.2": 0, "0.1": 0, "0.05": 10}
    ranked = [(1, True, 3), (2, True, 1), (3, False, 2), (4, False, 0)]
    assert area(ranked)["area"] == 0.75 and area([(1, True, 0), (2, False, 0), (3, True, 0)])["area"] == 0.5 and area(ranked[:2])["area"] is None
    assert area(ranked, [(n, ok, 0) for n, ok, _ in ranked])["area"] == 0.25 and area(ranked, ranked)["interval"] == [0, 0]
    for teach in (learn, regress):
        tell = teach([({"stuck", "the"}, True), ({"fine", "the"}, False)] * 5)
        assert tell({"stuck"}) > 0 > tell({"fine"}) and tell({"new"}) == 0
    alike = share([(n, True) for n in range(20)] * 5)
    assert alike["share"] == 1 and 0.8 < alike["interval"][0] < 0.85 and alike["interval"][1] == 1  # 100 rows of 20 repositories that never differ are worth 20
    spread_out, clustered = share([(n, n % 4 > 0) for n in range(400)]), share([(n % 40, n % 40 % 4 > 0) for n in range(400)])
    assert spread_out["interval"][0] > clustered["interval"][0] and spread_out["interval"][0] < 0.75 < spread_out["interval"][1]
    assert "interval" not in share([(1, True), (2, False)]) and share([])["share"] is None
    paced = rate([(n, 2, 100.0) for n in range(10)])
    assert round(paced["per_100"], 6) == 2 and [round(end, 6) for end in paced["interval"]] == [2, 2]
    assert half({"repo_id": 1}) in ("development", "held-out") and len({half({"repo_id": n}) for n in range(20)}) == 2
    print("self-test passed")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
