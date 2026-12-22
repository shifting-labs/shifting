#!/usr/bin/env python3
"""What people did on AIDev's pull requests: whether they came when an agent finished, what told that they would, and
whether a run of like decisions tells the next one.

    python3 study/people.py --self-test
    study/data/venv/bin/python study/people.py study/data/aidev --half development \
        --exclude study/data/aidev-pool.jsonl study/data/aidev-practice.jsonl > results/development.json
    study/data/venv/bin/python study/people.py study/data/aidev --half held-out --curve results/development.json \
        --pool study/data/aidev-pool.jsonl --reads study/data/reads-B.jsonl --figures figures > results/held-out.json

Half of the repositories, by a hash of their id, is the development half, on which the analysis was written; the other is
held out. Pull requests whose record AIDev cut at 30 items of a kind are left out: what people did later is missing from
them, which would look like silence.

A finish is one of aidev.py's agent events on a pull request still open, without Devin's stock notices, which end no work.
People come when one of them, not a bot, a service or the agent, comments, reviews, merges or closes it.

Three decisions are followed. Staying quiet about a finish by an agent that works under its own account: people agree when
none of them comes within SOON. Merging what a person approved, from the first approval while no one's request for changes
stands; and taking the agent's pull request as it stands, from its first finish: people agree when it is merged within
SETTLE as it stood, with no request for changes, no force push and no further finish by the agent first. A run is how many
of the repository's decisions of the kind agreed in a row, counting only outcomes known when the next one came up.

`signs` says how well what is known at a further finish of Copilot's tells whether a person comes within SOON, as the area
under the curve: how often a finish that drew someone scores above one that drew no one, 0.5 when the sign tells nothing.
The word models learn on the development half; on that half itself, each fifth of its repositories is scored by models
that learned on the rest.

Every share has a 95% interval for repositories as clusters: Wilson's, at the sample size the clustered rows are worth.
"""

import argparse
import hashlib
import json
import math
import re
import sys
from bisect import bisect_left, bisect_right
from collections import Counter, defaultdict
from datetime import timedelta
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import aidev  # noqa: E402
from aidev import CUTOFF, when  # noqa: E402

HOURS = (1, 24, 168)
SOON = 1  # hours: a finish that draws a person within it drew them at once
SETTLE = timedelta(days=3)  # the window in which the app's rules judge a proposal by what the developer did
FOLLOWED = timedelta(days=7)  # a decision counts when the record goes on this long after it
OPENS = ("Copilot", "Devin")  # the agents that open their pull requests themselves; a person opens the others'
AGREED = "agreed"
BEFORE = (30, 25, 20, 15, 10, 5)  # minutes before a finish, each the start of a bin of five
AFTER = (0, 5, 10, 15, 20, 25, 30, 45, 60, 90, 120, 180)  # minutes after it: each starts a bin that ends at the next, and the last only ends one
TOOK = ((0, 5), (5, 10), (10, 15), (15, None))  # minutes an agent worked
WORD = re.compile(r"[a-z][a-z']+|[?!]|\d+")
RUNS = ((0, 0), (1, 1), (2, 2), (3, 4), (5, 9), (10, 19), (20, 49), (50, None))
ERRORS = (0.2, 0.1, 0.05)
RULES = [(f"{n} in a row", lambda one, n=n: one["run"] >= n) for n in (1, 3, 5, 10, 20)]
RULES += [(f"{n} of the last 10", lambda one, n=n: one["last"] is not None and one["last"] >= n) for n in (8, 9)]


def half(pr):
    return "development" if hashlib.sha256(str(pr["repo_id"]).encode()).digest()[0] % 2 == 0 else "held-out"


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


def area(rows):
    """How often a true row scores above a false one, ties counting half, from rows of (repository, true or false, score)."""
    yes, no = (sorted(score for _, ok, score in rows if bool(ok) is side) for side in (True, False))
    below = lambda score, others: (bisect_left(others, score) + bisect_right(others, score)) / 2 / len(others)
    value, groups = sum(below(score, no) for score in yes) / len(yes), defaultdict(float)
    for repository, ok, score in rows:
        groups[repository] += (below(score, no) - value) / len(yes) if ok else (1 - below(score, yes) - value) / len(no)
    k = len(groups)
    arm = reach(k) * math.sqrt(k / (k - 1) * sum(one ** 2 for one in groups.values()))
    return {"n": len(rows), "repositories": k, "area": value, "interval": [value - arm, value + arm]}


def learn(rows):
    """A naive Bayes model of (tokens, true or false) rows, as a function from tokens to a score; tokens of fewer than five rows are left out."""
    seen, n = (Counter(), Counter()), [0, 0]
    for tokens, ok in rows:
        n[ok] += 1
        seen[ok].update(tokens)
    odds = lambda token, ok: (seen[ok][token] + 1) / (n[ok] - seen[ok][token] + 1)
    weight = {token: math.log(odds(token, 1) / odds(token, 0)) for token in seen[0] | seen[1] if seen[0][token] + seen[1][token] >= 5}
    return lambda tokens: sum(weight.get(token, 0) for token in tokens)


def finishes(pr, tables):
    """Each finish on the pull request while it was open, with the finish before it, the first act by a person after it, whether
    a person had acted since the finish before, and for Copilot the minutes since it started."""
    closed, done, acted = when(pr["closed_at"]), aidev.agent_events(pr, tables, notices=False), [stamp for stamp, _ in aidev.acts(pr, tables)]
    began = [when(row["created_at"]) for row in tables.by_pr["pr_timeline"][pr["id"]] if row["event"] == "copilot_work_started" and row["created_at"]]
    took = lambda at: min(((at - start).total_seconds() / 60 for start in began if start < at), default=None)
    return [{"repository": pr["repo_id"], "pr": pr["id"], "agent": pr["agent"], "kind": kind, "at": at, "before": done[n - 1][0] if n else None,
             "asked": n > 0 and any(done[n - 1][0] < stamp <= at for stamp in acted), "took": took(at),
             "left": (CUTOFF - at).total_seconds() / 3600, **aidev.first_response(pr, tables, at)}
            for n, (at, kind) in enumerate(done) if not (closed and closed <= at)]


def came(rows, hours):
    """The share of finishes after which a person came within `hours`, over those whose record goes on that long."""
    return share([(row["repository"], row["answered"] and row["hours"] <= hours) for row in rows if row["left"] >= hours])


def around(pr, tables):
    """For each run of Copilot's, people's acts and the minutes watched in each bin around its finish, as rows of (bin,
    repository, acts, minutes). Before it, only while this run was on, from its second minute, so the request that started it
    is not counted; after it, until the agent starts again or the pull request ends. A review's comments count with it."""
    stamps = [at for at, kind in aidev.acts(pr, tables) if kind != "review comment"]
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


def outcome(pr, tables, at):
    """What became of the pull request as it stood at `at`, and when that was known."""
    closed, merged = when(pr["closed_at"]), when(pr["merged_at"])
    changes = [when(row["submitted_at"]) for row in tables.by_pr["pr_reviews"][pr["id"]]
               if row["submitted_at"] and row["state"] == "CHANGES_REQUESTED" and aidev.person(pr, row["user"], row["user_type"])]
    changes += [when(row["created_at"]) for row in tables.by_pr["pr_timeline"][pr["id"]] if row["event"] == "head_ref_force_pushed" and row["created_at"]]
    changes += [stamp for stamp, _ in aidev.agent_events(pr, tables, notices=False)]
    changed = min((stamp for stamp in changes if stamp > at and not (closed and stamp >= closed)), default=None)
    if changed:
        return "changed first", min(changed, at + SETTLE)
    if merged:
        return (AGREED, merged) if merged <= at + SETTLE else ("merged later", at + SETTLE)
    return ("closed", min(closed, at + SETTLE)) if closed else ("still open", at + SETTLE)


def decisions(prs, tables):
    """The two kinds of decision, each a list of decisions in time order."""
    found = {"merge": [], "take": []}
    for pr in prs:
        done = aidev.agent_events(pr, tables, notices=False)
        for kind, (at, who) in (("merge", approved(pr, tables)), ("take", (done[0][0] if done else None, None))):
            if at and at + FOLLOWED < CUTOFF and not (pr["closed_at"] and when(pr["closed_at"]) <= at):
                what, known = outcome(pr, tables, at)
                found[kind].append({"repository": pr["repo_id"], "agent": pr["agent"], "who": who, "at": at, "outcome": what, "known": known})
    return {kind: sorted(rows, key=lambda one: one["at"]) for kind, rows in found.items()}


def silences(prs, tables):
    """Staying quiet about each finish by an agent that works under its own account: people agree when none came within SOON."""
    rows = []
    for one in (one for pr in prs if pr["agent"] in OPENS for one in finishes(pr, tables) if one["left"] >= SOON):
        came_soon = one["answered"] and one["hours"] <= SOON
        rows.append({**one, "outcome": "came" if came_soon else AGREED, "known": one["at"] + timedelta(hours=one["hours"] if came_soon else SOON)})
    return sorted(rows, key=lambda one: one["at"])


def with_runs(rows, key=lambda one: one["repository"]):
    """Each decision with the run before it, how many of the last ten agreed, and the streak, a run of decisions that did not
    agree counting below zero: from outcomes known when it came up."""
    groups = defaultdict(list)
    for one in rows:
        groups[key(one)].append(one)
    out = []
    for group in groups.values():
        known = sorted(group, key=lambda one: one["known"])
        for one in group:
            past = [other["outcome"] == AGREED for other in known if other["known"] <= one["at"] and other is not one]
            run, against = (next((n for n, ok in enumerate(reversed(past)) if ok is end), len(past)) for end in (False, True))
            out.append({**one, "run": run, "streak": run - against, "last": sum(past[-10:]) if len(past) >= 10 else None})
    return out


def fit(rows):
    """a and b of the curve (a + run) / (a + b + run), the chance that the next decision agrees, by maximum likelihood."""
    counts = Counter((one["run"], one["outcome"] == AGREED) for one in rows)
    likelihood = lambda a, b: sum(n * math.log(((a + run) if ok else b) / (a + b + run)) for (run, ok), n in counts.items())
    best, step = (1.0, 1.0), 2.0
    for _ in range(300):
        new = max(((best[0] * up, best[1] * over) for up in (1 / step, 1, step) for over in (1 / step, 1, step)), key=lambda pair: likelihood(*pair))
        best, step = new, step if new != best else math.sqrt(step)
    return best


def bars(curve):
    """How many agreements in a row it takes until the curve expects at most each share of ERRORS."""
    return {str(error): max(0, math.ceil(curve[1] / error - sum(curve) - 1e-9)) for error in ERRORS}


def follow(rows, curve):
    """How often people agreed, by the run before; what each rule for acting without asking would have done; the curve."""
    agrees = lambda some: share([(one["repository"], one["outcome"] == AGREED) for one in some])
    expected = lambda some: sum((curve[0] + one["run"]) / (curve[0] + curve[1] + one["run"]) for one in some) / len(some) if some else None
    here = fit(rows)
    out = {"all": agrees(rows), "outcomes": dict(Counter(one["outcome"] for one in rows)), "curve": curve, "fitted_here": here,
           "bars": bars(curve), "bars_fitted_here": bars(here),
           "streak": area([(one["repository"], one["outcome"] == AGREED, one["streak"]) for one in rows]), "runs": [], "rules": []}
    for low, high in RUNS:
        some = [one for one in rows if one["run"] >= low and (high is None or one["run"] <= high)]
        out["runs"].append({"from": low, "to": high, **agrees(some), "mean_run": sum(one["run"] for one in some) / max(1, len(some)), "curve": expected(some)})
    for name, rule in RULES:
        acts = [one for one in rows if rule(one)]
        out["rules"].append({"rule": name, "acts": len(acts) / len(rows), "wrong": share([(one["repository"], one["outcome"] != AGREED) for one in acts]),
                             "outcomes": dict(Counter(one["outcome"] for one in acts)), "curve": 1 - expected(acts) if acts else None})
    return out


def told(pr, tables, after, upto):
    """What was said and done on the pull request after one time and up to another, as a set of (who, word)."""
    tokens = set()
    for event in aidev.thread(pr, tables):
        if after < when(event["at"]) <= upto:
            who = "agent" if event["type"] == "agent" else event["phase"] if event["type"] == "lifecycle" else event.get("role", "person")
            tokens.update((who, word) for word in WORD.findall((event.get("text") or event.get("words") or "").lower()) or [""])
    return tokens


def further(prs, tables):
    """Copilot's further finishes, each with whether a person came within SOON, the streak before it, and what was said since the finish before."""
    rows = [one for one in with_runs(silences(prs, tables)) if one["agent"] == "Copilot" and one["kind"] == "other" and one["took"] is not None]
    return [{**one, "came": one["outcome"] != AGREED, "record": told(tables.prs[one["pr"]], tables, one["before"], one["at"])} for one in rows]


def signs(prs, tables, taught=None):
    """How well each sign at a further finish of Copilot's tells whether a person comes within SOON."""
    rows = further(prs, tables)
    fold = lambda one: hashlib.sha256(str(one["repository"]).encode()).digest()[1] % 5
    parts = [(further(taught, tables), rows)] if taught else [([one for one in rows if fold(one) != k], [one for one in rows if fold(one) == k]) for k in range(5)]
    step = lambda value, starts: sum(value >= start for start in starts)
    learned = {"the agent's words": lambda one: {token for token in one["record"] if token[0] == "agent"}, "all that was said and done": lambda one: one["record"],
               "how long it worked and the streak": lambda one: {("took", step(one["took"], (5, 10, 15, 30))), ("streak", step(one["streak"], (-9, -4, -2, 0, 1, 3, 6, 11)))}}
    out = {}
    for name, tokens in learned.items():
        scored = []
        for lessons, tests in parts:
            score = learn([(tokens(one), one["came"]) for one in lessons])
            scored += [(one["repository"], one["came"], score(tokens(one))) for one in tests]
        out[name] = area(scored)
    for name, score in {"a question mark in the agent's words": lambda one: ("agent", "?") in one["record"], "how long it worked": lambda one: -one["took"],
                        "the streak": lambda one: -one["streak"]}.items():
        out[name] = area([(one["repository"], one["came"], score(one)) for one in rows])
    return out


def read_calls(pool, reads, tables):
    """What people did after the finishes the read was replayed on, by its first call; and by a question mark in the agent's last words."""
    calls = {one["id"]: one["read"] for one in reads if one.get("run", 1) == 1 and one["outcome"] == "ANSWERED"}
    groups, scored = {name: [] for name in ("flagged", "quiet", "question mark", "no question mark")}, {"the read's flag": [], "a question mark": []}
    for one in pool:
        pr, at = tables.prs[one["pr_id"]], when(one["at"])
        if one["id"] not in calls or tables.capped(pr["id"]) or (pr["closed_at"] and when(pr["closed_at"]) <= at):
            continue
        if at not in [stamp for stamp, _ in aidev.agent_events(pr, tables, notices=False)]:
            continue
        row = {"repository": pr["repo_id"], "left": (CUTOFF - at).total_seconds() / 3600, **aidev.first_response(pr, tables, at)}
        said = [event["text"] for event in one["events"] if event["type"] == "agent"]
        flagged, asks = calls[one["id"]] == "INTERRUPT", bool(said) and "?" in said[-1]
        groups["flagged" if flagged else "quiet"].append(row)
        groups["question mark" if asks else "no question mark"].append(row)
        if row["left"] >= SOON:
            for name, sign in zip(scored, (flagged, asks)):
                scored[name].append((row["repository"], row["answered"] and row["hours"] <= SOON, sign))
    return {**{name: {f"within_{hours}h": came(rows, hours) for hours in HOURS} for name, rows in groups.items()}, "signs": {name: area(rows) for name, rows in scored.items()}}


def report(prs, tables, curves=None):
    rows = [one for pr in prs for one in finishes(pr, tables)]
    out = {"pull_requests": len(prs), "repositories": len({pr["repo_id"] for pr in prs}), "finishes": len(rows), "came": {}}
    for kind in ("delivered", "other"):
        for agent in aidev.AGENTS + (None,):
            some = [one for one in rows if one["kind"] == kind and agent in (None, one["agent"])]
            out["came"][f"{agent or 'all'} {kind}"] = {"asked": share([(one["repository"], one["asked"]) for one in some]),
                                                       **{f"within_{hours}h": came(some, hours) for hours in HOURS}}
    bins = defaultdict(list)
    for pr in prs:
        for name, *row in around(pr, tables) if pr["agent"] == "Copilot" else ():
            bins[name].append(row)
    out["around"] = {str(name): rate(bins[name]) for name in sorted(bins)}
    out["took"] = [{"finish": kind, "from": low, "to": high, **came([one for one in rows if one["kind"] == kind and one["took"] is not None
                                                                     and low <= one["took"] and (high is None or one["took"] < high)], SOON)}
                   for kind in ("delivered", "other") for low, high in TOOK]
    found = {"quiet": silences(prs, tables), **decisions(prs, tables)}
    for name, own in (("take, a person opened it", False), ("take, the agent opened it", True)):
        found[name] = [one for one in found["take"] if (one["agent"] in OPENS) is own]
    for kind, some in found.items():
        some = with_runs(some)
        out[kind] = follow(some, (curves or {}).get(kind) or fit(some))
    out["merge, by approver"] = follow(with_runs(found["merge"], lambda one: (one["repository"], one["who"])), out["merge"]["curve"])
    return out


def checks(prs, tables, commits):
    """The same numbers cut other ways. `commits` counts each pull request's commits, which AIDev does not date."""
    rows = [one for pr in prs for one in finishes(pr, tables) if one["kind"] == "other"]
    out = {"came": {f"{agent}, {'after a person acted' if asked else 'no one had acted'}": {f"within_{hours}h": came(some, hours) for hours in HOURS}
                    for agent in OPENS for asked in (True, False) for some in [[one for one in rows if one["agent"] == agent and one["asked"] == asked]]}}
    agrees = lambda some: {f"run of {low} or more": share([(one["repository"], one["outcome"] == AGREED) for one in some if one["run"] >= low]) for low in (0, 5, 10, 20)}
    found = decisions(prs, tables)
    single = decisions([pr for pr in prs if commits[pr["id"]] <= 1], tables)
    for kind, all_ in found.items():
        largest = {repository for repository, _ in Counter(one["repository"] for one in all_).most_common(5)}
        out[kind] = {"a person opened it": agrees(with_runs([one for one in all_ if one["agent"] not in OPENS])),
                     "the agent opened it": agrees(with_runs([one for one in all_ if one["agent"] in OPENS])),
                     "one commit": agrees(with_runs(single[kind])),
                     "without the five largest": agrees([one for one in with_runs(all_) if one["repository"] not in largest])}
    return out


def write_figures(folder, out):
    """The numbers the two figures draw, as one TeX command a row."""
    row = lambda *values: "\\point" + "".join(f"{{{round(value, 2)}}}" for value in values) + "%\n"
    ends = {**{-start: 5 - start for start in BEFORE}, **dict(zip(AFTER, AFTER[1:]))}
    Path(folder, "around.dat").write_text("% from and to in minutes, acts per 100 minutes, and their interval\n" + "".join(
        row(int(name), ends[int(name)], one["per_100"], *one["interval"]) for name, one in out["around"].items() if ends[int(name)] <= 60))
    for name, kind in {"quiet": "quiet", "merge": "merge", "take-person": "take, a person opened it", "take-agent": "take, the agent opened it"}.items():
        Path(folder, f"runs-{name}.dat").write_text("% the bin of runs, the share that agreed, its interval, and the curve's prediction, in percent\n" + "".join(
            row(n, *(100 * value for value in (one["share"], *one["interval"], one["curve"]))) for n, one in enumerate(out[kind]["runs"]) if one.get("interval")))


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("data", nargs="?", help="the folder holding AIDev's v3 tables in v3/ and v5's timeline table in v5/")
    parser.add_argument("--half", choices=("development", "held-out"), default="development")
    parser.add_argument("--exclude", nargs="*", default=[], help="finish records whose pull requests to leave out")
    parser.add_argument("--curve", help="an earlier report whose curves to judge, in place of fitting them here")
    parser.add_argument("--pool", help="the finish records the read was replayed on")
    parser.add_argument("--reads", help="the replayed reads of them")
    parser.add_argument("--figures", help="a folder to write the figures' numbers into")
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args(argv)
    if args.self_test:
        return self_test()
    if not args.data:
        parser.error("name the data folder")
    records = lambda path: [json.loads(line) for line in Path(path).read_text(encoding="utf-8").splitlines() if line]
    import pyarrow.parquet as pq  # only here: the self-test needs no pyarrow
    rows, whole = aidev.read_tables(args.data)
    tables = aidev.Tables(rows, whole)
    commits = Counter(pq.read_table(Path(args.data) / "v3" / "pr_commits.parquet", columns=["pr_id"]).column(0).to_pylist())
    left_out = {one["pr_id"] for path in args.exclude for one in records(path)}
    mine = [pr for pr in tables.prs.values() if half(pr) == args.half and pr["id"] not in left_out]
    prs = [pr for pr in mine if not tables.capped(pr["id"])]
    earlier = json.loads(Path(args.curve).read_text(encoding="utf-8")) if args.curve else {}
    curves = {kind: one["curve"] for kind, one in earlier.items() if isinstance(one, dict) and "curve" in one}
    out = {"half": args.half, "cut_records_left_out": len(mine) - len(prs), **report(prs, tables, curves)}
    taught = [pr for pr in tables.prs.values() if half(pr) == "development" and not tables.capped(pr["id"])]
    out["signs"] = signs(prs, tables, taught if args.half == "held-out" else None)
    out["checks"] = checks(prs, tables, commits)
    if args.pool and args.reads:
        out["read"] = read_calls(records(args.pool), records(args.reads), tables)
    if args.figures:
        write_figures(args.figures, out)
    json.dump(out, sys.stdout, indent=1)
    print()
    return 0


def self_test():
    stamp = lambda day, clock="10:00:00": f"2025-06-{day:02}T{clock}Z"
    pr = lambda n, repo=1, agent="OpenAI_Codex", opened=1, closed=None, merged=False: {
        "id": n, "number": n, "title": "T", "body": "", "agent": agent, "user": "dev", "repo_id": repo, "created_at": stamp(opened), "closed_at": closed,
        "merged_at": closed if merged else None, "html_url": f"https://github.com/o/r/pull/{n}"}
    review = lambda n, day, state, user="rev", clock="12:00:00": {
        "id": 100 * n + day, "pr_id": n, "user": user, "user_type": "User", "state": state, "submitted_at": stamp(day, clock), "body": ""}
    event = lambda n, name, day, clock, actor="dev": {"pr_id": n, "event": name, "created_at": stamp(day, clock), "actor": actor}
    rows = {"pull_request": [pr(1, closed=stamp(2), merged=True), pr(2, closed=stamp(8), merged=True), pr(3, closed=stamp(2)), pr(4),
                             pr(5, closed=stamp(3), merged=True), pr(6, agent="Copilot", closed=stamp(4), merged=True)],
            "pr_comments": [{"pr_id": 6, "id": 61, "user": "dev", "user_type": "User", "created_at": stamp(1, "11:33:00"), "body": "Thanks."}],
            "pr_reviews": [review(1, 1, "APPROVED"), review(2, 1, "APPROVED"), review(3, 1, "APPROVED", "dev"), review(5, 1, "CHANGES_REQUESTED"),
                           review(5, 1, "APPROVED", "other", "13:00:00"), review(5, 2, "APPROVED")],
            "pr_review_comments": [], "related_issue": [], "issue": [],
            "pr_timeline": [event(5, "head_ref_force_pushed", 2, "15:00:00"), event(6, "copilot_work_started", 1, "11:00:00"), event(6, "copilot_work_finished", 1, "11:30:00"),
                            event(6, "copilot_work_started", 1, "12:00:00"), event(6, "copilot_work_finished", 1, "12:20:00")]}
    tables = aidev.Tables(rows)
    one = tables.prs
    assert approved(one[1], tables) == (when(stamp(1, "12:00:00")), "rev") and approved(one[3], tables) == (None, None)  # one's own approval is none
    assert approved(one[5], tables)[0] == when(stamp(2, "12:00:00"))  # the first approval came while a request for changes stood
    opened = when(stamp(1))
    assert outcome(one[1], tables, opened) == (AGREED, when(stamp(2))) and outcome(one[2], tables, opened) == ("merged later", when(stamp(4)))
    assert outcome(one[3], tables, opened) == ("closed", when(stamp(2))) and outcome(one[4], tables, opened) == ("still open", when(stamp(4)))
    assert outcome(one[5], tables, opened) == ("changed first", when(stamp(1, "12:00:00")))  # the request for changes came before the merge
    assert outcome(one[5], tables, when(stamp(2, "12:00:00"))) == ("changed first", when(stamp(2, "15:00:00")))  # a push after the approval
    assert outcome(one[6], tables, when(stamp(1, "11:30:00")))[0] == "changed first" and outcome(one[6], tables, when(stamp(1, "12:20:00")))[0] == AGREED
    found = decisions(tables.prs.values(), tables)
    assert Counter(row["outcome"] for row in found["take"]) == {AGREED: 1, "merged later": 1, "closed": 1, "still open": 1, "changed first": 2}
    assert [row["outcome"] for row in found["merge"]] == [AGREED, "merged later", "changed first"]
    bins = {name: (acts, minutes) for name, _, acts, minutes in around(one[6], tables)}
    assert bins[-30] == (0, 4.0) and bins[120] == (0, 60.0) and 180 not in bins
    assert [(row["kind"], row["asked"], round(row["hours"], 2)) for row in finishes(one[6], tables)] == [("delivered", False, 0.05), ("other", True, 69.67)]
    first = [row for row in around(one[6], tables) if row[0] == 0]
    assert [row[2:] for row in first] == [(1, 5.0), (0, 5.0)]  # the thanks came 3 minutes after the first finish
    assert [row[3] for row in around(one[6], tables) if row[0] == 25] == [5.0, 5.0]
    assert [row[3] for row in around(one[6], tables) if row[0] == 30] == [15.0]  # the first finish's watch ends when the agent starts again
    assert [row[3] for row in around(one[6], tables) if row[0] == -20] == [5.0, 4.0]  # the second run was on for 20 minutes, the first minute left out
    assert [(row["pr"], row["outcome"], row["took"]) for row in silences(tables.prs.values(), tables)] == [(6, "came", 30.0), (6, AGREED, 20.0)]
    since = told(one[6], tables, when(stamp(1, "11:30:00")), when(stamp(1, "12:20:00")))
    assert {("person", "thanks"), ("COPILOT_WORK_FINISHED", "")} <= since and ("agent", "opened") not in since
    looked = checks(tables.prs.values(), tables, Counter({1: 1, 2: 3}))
    assert looked["came"]["Copilot, after a person acted"]["within_1h"]["n"] == 1 and looked["came"]["Copilot, no one had acted"]["within_1h"]["n"] == 0
    assert looked["take"]["the agent opened it"]["run of 0 or more"]["n"] == 1 and looked["take"]["one commit"]["run of 0 or more"]["n"] == 5
    day = lambda n, ok, known=None: {"repository": 1, "agent": "Devin", "who": None, "at": when(stamp(n)), "outcome": AGREED if ok else "closed",
                                     "known": when(stamp(known or n, "11:00:00"))}
    series = with_runs([day(1, True), day(2, True, 5), day(3, True), day(4, False), day(6, True), day(7, True)])
    assert [row["streak"] for row in series] == [0, 1, 1, 2, 1, 2] and with_runs([day(1, False), day(2, False), day(3, True)])[-1]["streak"] == -2
    assert [row["run"] for row in series] == [0, 1, 1, 2, 1, 2]  # the second's outcome, known on the 5th, counts from then on, after the 4th's
    assert series[-1]["last"] is None and with_runs([day(n, n != 3) for n in range(1, 13)])[-1]["last"] == 9
    a, b = fit([{"run": run, "outcome": AGREED if n < 1000 * (3 + run) / (5 + run) else "closed"} for run in range(12) for n in range(1000)])
    assert abs(a - 3) < 0.1 and abs(b - 2) < 0.1
    assert bars((3, 2)) == {"0.2": 5, "0.1": 15, "0.05": 35} and bars((9, 1)) == {"0.2": 0, "0.1": 0, "0.05": 10}
    assert area([(1, True, 3), (2, True, 1), (3, False, 2), (4, False, 0)])["area"] == 0.75 and area([(1, True, 0), (2, False, 0), (3, True, 0)])["area"] == 0.5
    tell = learn([({"stuck"}, True), ({"fine"}, False)] * 5)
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
