#!/usr/bin/env python3
"""The study's numbers: the labeling sample, the results by research question, and the behavior check.

    python3 study/analyze.py --self-test
    python3 study/analyze.py sample FINISHES READS --set A --size 100 > data/sample-A.jsonl
    python3 study/analyze.py practice FINISHES [FINISHES ...] --size 20 > data/practice.jsonl
    python3 study/analyze.py agreement FIRST.json SECOND.json
    python3 study/analyze.py report SAMPLE READS FIRST.json SECOND.json SETTLED.json [--finishes FINISHES] > data/results-A.json
    python3 study/analyze.py behavior RESPONSES FINISHES READS > data/behavior-B.json

FINISHES are finish records and READS the replay's output, both JSON lines. The groups come from the replay's first run
of each finish: delivered, question, flagged, quiet after a read, and quiet without a valid read. `sample` draws the
items to label: half from the two quiet groups and half split equally among the others, a group with too few giving all
it has, each item weighted by its group's size over the items drawn from it. `practice` draws the practice round, none
of it a test item: half from the development set's finishes and half from AIDev events of pull requests outside the
test pool, a quarter of them openings, as in set B's sample. `agreement` gives two labelers' agreement on the items
both answered, for the practice round's check. `report` takes the three labels files the
labeling pages save, the two labelers' and the settled one, and gives every estimate the Method names, with 95%
percentile intervals from bootstrap resamples drawn within each group. RESPONSES, for `behavior`, hold one JSON line
for each agent event (aidev.py writes them): the hours until a person first answered, and whether one did before the
cutoff; the events' groups come from FINISHES and READS.
"""

import argparse
import json
import random
import sys
from collections import Counter, defaultdict
from pathlib import Path

import people

GROUPS = ("delivered", "question", "flagged", "quiet_read", "quiet_no_read")
QUIET = ("quiet_read", "quiet_no_read")
POLICIES = ("every", "no_model", "full")
LABELS = ("now", "later", "not_at_all")
NEEDED = ("DECISION", "RISK", "REQUESTED_NOTIFICATION")  # an inbox read's attention that interrupts, as AssistantFollowing.finish routes it
RESAMPLES, SEED = 10_000, 1


def lines(path):
    return [json.loads(line) for line in Path(path).read_text(encoding="utf-8").splitlines() if line.strip()]


def group(kind, read):
    """A finish's group, from its kind and the replay's first read of it."""
    if kind in ("delivered", "question"):
        return kind
    if read["read"] == "INTERRUPT":
        return "flagged"
    return "quiet_read" if read["outcome"] == "ANSWERED" else "quiet_no_read"


def allocate(sizes, size):
    """How many items to draw from each group: half the sample from the quiet groups and half from the others, equal
    shares within each half; what a group cannot use goes to the others in its half, then to any group."""
    take = dict.fromkeys(sizes, 0)

    def fill(groups, budget):
        open_ = [name for name in groups if sizes.get(name, 0) > take.get(name, 0)]
        while budget and open_:
            share = max(1, budget // len(open_))
            for name in list(open_):
                add = min(share, sizes[name] - take[name], budget)
                take[name] += add
                budget -= add
                if take[name] == sizes[name]:
                    open_.remove(name)
                if not budget:
                    break
        return budget

    half = size // 2
    left = fill(QUIET, half) + fill([name for name in GROUPS if name not in QUIET], size - half)
    fill(GROUPS, left)
    return take


def sample(finishes, reads, which, size, seed=SEED):
    """The items to label from one set, each with its group and weight."""
    first = {read["id"]: read for read in reads if read["run"] == 1}
    members, records = defaultdict(list), {}
    for finish in finishes:
        if finish["set"] == which and finish["id"] in first:
            members[group(finish["kind"], first[finish["id"]])].append(finish["id"])
            records[finish["id"]] = finish
    take = allocate({name: len(ids) for name, ids in members.items()}, size)
    rng = random.Random(seed)
    drawn = []
    for name in GROUPS:
        for item in sorted(rng.sample(sorted(members[name]), take.get(name, 0))):
            drawn.append({**records[item], "group": name, "weight": len(members[name]) / take[name]})  # the whole record, for the pages and later runs
    return drawn


def practice(records, size, seed=SEED):
    """The practice round's items, all at random with a fixed seed: half of them the development set's finishes, and
    half AIDev events, a quarter of them openings and the rest later events, as in set B's sample, with at most one
    later event of each pull request. The AIDev records must come from pull requests outside the test pool."""
    rng = random.Random(seed)
    dev = sorted((record for record in records if record["set"] == "dev"), key=lambda record: record["id"])
    prs = defaultdict(list)
    for record in records:
        if record["set"] == "B":
            prs[record["pr_id"]].append(record)
    opened, later = [], []
    for _, events in sorted(prs.items()):
        events = sorted(events, key=lambda record: record["id"])
        opened += [event for event in events if event["kind"] == "delivered"]
        rest = [event for event in events if event["kind"] != "delivered"]
        later += [rng.choice(rest)] if rest else []
    half = size - size // 2
    return rng.sample(dev, size // 2) + rng.sample(opened, half // 4) + rng.sample(later, half - half // 4)


def answers(path):
    """A labels file's answers, by item."""
    return {item: answer["label"] for item, answer in json.loads(Path(path).read_text(encoding="utf-8"))["answers"].items()}


# Estimates

def alerts(decision):
    return decision != "PASSIVE"


def estimates(items):
    """The weighted estimates for one list of labeled items: each has a weight, its final label and each policy's call."""
    total = sum(item["weight"] for item in items)
    now = sum(item["weight"] for item in items if item["label"] == "now")
    out = {"share": {label: sum(item["weight"] for item in items if item["label"] == label) / total for label in LABELS} if total else {}}
    for policy in POLICIES:
        alerted = sum(item["weight"] for item in items if alerts(item["calls"][policy]))
        hit = sum(item["weight"] for item in items if alerts(item["calls"][policy]) and item["label"] == "now")
        missed = sum(item["weight"] for item in items if not alerts(item["calls"][policy]) and item["label"] == "now")
        out[policy] = {"precision": hit / alerted if alerted else None, "recall": hit / now if now else None,
                       "alerts_per_100": 100 * alerted / total if total else None, "needed_quiet_per_100": 100 * missed / total if total else None}
    for name, (a, b) in {"full_minus_no_model": ("full", "no_model"), "full_minus_every": ("full", "every")}.items():
        out[name] = {measure: None if out[a][measure] is None or out[b][measure] is None else out[a][measure] - out[b][measure] for measure in out[a]}
    return out


def kappa(pairs):
    """Cohen's kappa of two labelers' answers, as (first, second) pairs."""
    n = len(pairs)
    if not n:
        return None
    observed = sum(a == b for a, b in pairs) / n
    first, second = Counter(a for a, _ in pairs), Counter(b for _, b in pairs)
    expected = sum(first[name] * second[name] for name in set(first) | set(second)) / n / n
    return None if expected == 1 else (observed - expected) / (1 - expected)


def agreement(pairs):
    """Agreement on whether the answer is "now": kappa, and positive and negative agreement."""
    binary = [(a == "now", b == "now") for a, b in pairs]
    both, neither = sum(a and b for a, b in binary), sum(not a and not b for a, b in binary)
    split = len(binary) - both - neither
    return {"kappa_now": kappa(binary), "kappa_three": kappa(pairs), "positive": 2 * both / (2 * both + split) if both + split else None,
            "negative": 2 * neither / (2 * neither + split) if neither + split else None, "n": len(pairs)}


def quantile(values, share):
    ordered = sorted(value for value in values if value is not None)
    if not ordered:
        return None
    place = share * (len(ordered) - 1)
    low = int(place)
    return ordered[low] + (ordered[min(low + 1, len(ordered) - 1)] - ordered[low]) * (place - low)


def intervals(point, draws):
    """Each number of `point` with the 2.5th and 97.5th percentiles of the same number over the draws."""
    if isinstance(point, dict):
        return {key: intervals(value, [draw[key] for draw in draws]) for key, value in point.items()}
    return {"value": point, "low": quantile(draws, 0.025), "high": quantile(draws, 0.975)}


def bootstrap(items, measure, resamples, seed):
    """`measure` of the items, with its interval from resamples drawn within each group."""
    rng = random.Random(seed)
    by_group = defaultdict(list)
    for item in items:
        by_group[item["group"]].append(item)
    draws = [measure([rng.choice(members) for members in by_group.values() for _ in members]) for _ in range(resamples)]
    return intervals(measure(items), draws)


def first_read(finish, instructions=None):
    """The app's first inbox read of a finish that ran, not one a rule asked for, with the frozen instructions when they are
    given; None when there is none. The first read saw the finish as it was; a later one saw a later card."""
    return next((one["read"] for one in finish.get("live", []) if one.get("inbox") and not one.get("requested") and one.get("read")  # oldest first
                 and (instructions is None or one["read"].get("instructions") == instructions)), None)


def live_call(read):
    """The call the app's rule makes of a read's verdict: INTERRUPT when it found the developer needed, ANNOUNCE when it gave none, else PASSIVE."""
    if read.get("outcome") != "ANSWERED":
        return "ANNOUNCE"
    needed = read.get("attention") in NEEDED or read.get("handBack") not in (None, "NONE")
    return "INTERRUPT" if needed else "PASSIVE"


def final_labels(drawn, first, second, settled):
    """Each item's label: the settled one, or else the answer both labelers gave. The settling page holds only the
    items they answered differently, so an item with neither has no label yet."""
    out = {}
    for item in drawn:
        if item["id"] in settled:
            out[item["id"]] = settled[item["id"]]
        elif item["id"] in first and first[item["id"]] == second.get(item["id"]):
            out[item["id"]] = first[item["id"]]
    return out


def report(drawn, reads, first, second, settled, finishes=(), resamples=RESAMPLES, seed=SEED, instructions=None):
    by_run = defaultdict(dict)
    for read in reads:
        by_run[read["run"]][read["id"]] = read
    final = final_labels(drawn, first, second, settled)
    labeled = [item for item in drawn if item["id"] in final]
    items = [{**item, "label": final[item["id"]], "calls": by_run[1][item["id"]]["decisions"]} for item in labeled]
    out = {"items": len(items), "by_group": dict(Counter(item["group"] for item in items)), "by_agent": dict(Counter(item.get("agent") for item in items)),
           "unlabeled": len(drawn) - len(items)}
    out["estimates"] = bootstrap(items, estimates, resamples, seed)
    present = [name for name in GROUPS if any(item["group"] == name for item in items)]
    out["share_by_group"] = bootstrap(items, lambda chosen: {name: estimates([item for item in chosen if item["group"] == name])["share"] for name in present},
                                      resamples, seed)
    # How many needed the developer now, with intervals that hold when none did and that take one pull request's items together
    needed = lambda some: people.share([(item.get("pr_id", item["id"]), item["label"] == "now") for item in some])
    asks = lambda item: "?" in next((event["text"] for event in reversed(item.get("events", ())) if event["type"] == "agent"), "")
    routed = [item for item in items if item["group"] not in ("delivered", "question")]
    out["now"] = {**{name: needed([item for item in items if item["group"] == name]) for name in present},
                  "question mark": needed([item for item in routed if asks(item)]), "no question mark": needed([item for item in routed if not asks(item)])}
    out["table"] = {policy: {label: dict(Counter(item["calls"][policy] for item in items if item["label"] == label)) for label in LABELS} for policy in POLICIES}
    pairs = [{**item, "pair": (first[item["id"]], second[item["id"]])} for item in drawn if item["id"] in first and item["id"] in second]
    out["agreement"] = bootstrap(pairs, lambda chosen: agreement([item["pair"] for item in chosen]), resamples, seed)
    # Only a read can vary between runs: delivered work and questions are not read again, and keep their first calls.
    variable = [item for item in items if item["group"] not in ("delivered", "question")]
    runs = sorted(run for run in by_run if variable and all(item["id"] in by_run[run] for item in variable))
    if len(runs) > 1:
        calls = [[by_run[run][item["id"]]["decisions"]["full"] for run in runs] for item in variable]
        per_run = [estimates([{**item, "calls": by_run[run].get(item["id"], by_run[1][item["id"]])["decisions"]} for item in items])["full"] for run in runs]
        out["stability"] = {"runs": len(runs), "same_call_share": sum(len(set(call)) == 1 for call in calls) / len(calls) if calls else None,
                            **{f"{measure}_range": [min(one[measure] for one in per_run), max(one[measure] for one in per_run)] for measure in ("precision", "recall")
                               if all(one[measure] is not None for one in per_run)}}
    sets = {item["set"] for item in drawn}  # this set's finishes only: the development set is never pooled with set A
    live = [(finish, first_read(finish, instructions)) for finish in finishes if finish["set"] in sets and finish["kind"] == "other" and finish["id"] in by_run[1]]
    if live:
        compared = [(finish, live_call(read)) for finish, read in live if read]
        same = lambda chosen: sum(by_run[1][finish["id"]]["decisions"]["full"] == call for finish, call in chosen) / len(chosen) if chosen else None
        agents = defaultdict(list)  # the app reads a finish through the task's agent; the replay reads every one through Claude Code
        for finish, call in compared:
            agents[finish.get("agent")].append((finish, call))
        # Whether the replay gave the read what the app's read was given, by the hashes both keep.
        inputs = [(by_run[1][finish["id"]]["input"], read["input"]) for finish, read in live if read and read.get("input") and by_run[1][finish["id"]].get("input")]
        share = lambda key: sum(mine[key] == theirs[key] for mine, theirs in inputs) / len(inputs) if inputs else None
        out["replay_vs_live"] = {"compared": len(compared), "same_call": same(compared), "unread_live": len(live) - len(compared),
                                 "by_agent": {agent: {"compared": len(chosen), "same_call": same(chosen)} for agent, chosen in agents.items()},
                                 "same_input": {"compared": len(inputs), **{key: share(key) for key in ("prompt", "evidence", "lastEvent")}}}
    return out


# The behavior check

def kaplan_meier(times):
    """The product-limit curve of (hours, answered) pairs, as (hours, share not yet answered) at each answer."""
    curve, left = [], 1.0
    for hour in sorted({hours for hours, answered in times if answered}):
        at_risk = sum(1 for hours, _ in times if hours >= hour)
        left *= 1 - sum(1 for hours, answered in times if hours == hour and answered) / at_risk
        curve.append((hour, left))
    return curve


CURVES = {"flagged": "flagged", "quiet_read": "quiet", "quiet_no_read": "quiet", "delivered": "delivered", "question": "question"}


def grouped(responses, finishes, reads):
    """Each event's response row with its curve: flagged, quiet, or delivered, by the replay's first run."""
    first = {read["id"]: read for read in reads if read["run"] == 1}
    kinds = {finish["id"]: finish["kind"] for finish in finishes}
    return [{**one, "group": CURVES[group(kinds[one["id"]], first[one["id"]])]} for one in responses if one["id"] in first and one["id"] in kinds]


def behavior(responses):
    out = {}
    for name in sorted({one["group"] for one in responses}):
        times = [(one["hours"], one["answered"]) for one in responses if one["group"] == name]
        curve = kaplan_meier(times)
        day = [left for hour, left in curve if hour <= 24]
        out[name] = {"events": len(times), "answered": sum(answered for _, answered in times),
                     "median_hours": next((hour for hour, left in curve if left <= 0.5), None), "answered_within_a_day": 1 - (day[-1] if day else 1.0)}
    return out


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("command", nargs="?", choices=("sample", "practice", "agreement", "report", "behavior"))
    parser.add_argument("files", nargs="*")
    parser.add_argument("--set", dest="which", default="A")
    parser.add_argument("--size", type=int, default=100)
    parser.add_argument("--finishes", help="report: the finish records, to compare replayed calls with live ones")
    parser.add_argument("--instructions", help="report: the frozen instructions' SHA-256; only live reads that ran with them are compared")
    parser.add_argument("--resamples", type=int, default=RESAMPLES)
    parser.add_argument("--seed", type=int, default=SEED)
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args(argv)
    if args.self_test:
        return self_test()
    if args.command == "sample" and len(args.files) == 2:
        for item in sample(lines(args.files[0]), lines(args.files[1]), args.which, args.size, args.seed):
            print(json.dumps(item))
    elif args.command == "practice" and args.files:
        for item in practice([record for path in args.files for record in lines(path)], args.size, args.seed):
            print(json.dumps(item))
    elif args.command == "agreement" and len(args.files) == 2:
        first, second = map(answers, args.files)
        print(json.dumps(agreement([(first[item], second[item]) for item in sorted(first.keys() & second.keys())]), indent=1))
    elif args.command == "report" and len(args.files) == 5:
        labels = [answers(path) for path in args.files[2:]]
        out = report(lines(args.files[0]), lines(args.files[1]), *labels, lines(args.finishes) if args.finishes else (), args.resamples, args.seed,
                     args.instructions)
        print(json.dumps(out, indent=1))
    elif args.command == "behavior" and len(args.files) == 3:
        print(json.dumps(behavior(grouped(*map(lines, args.files))), indent=1))
    else:
        parser.error("see the usage at the top of this file")
    return 0


def self_test():
    close = lambda a, b: abs(a - b) < 1e-9

    # Groups and the sample
    assert group("delivered", {"read": "INTERRUPT"}) == "delivered" and group("other", {"read": "INTERRUPT", "outcome": "ANSWERED"}) == "flagged"
    assert group("other", {"read": "PASSIVE", "outcome": "ANSWERED"}) == "quiet_read" and group("other", {"read": "PASSIVE", "outcome": "FAILED"}) == "quiet_no_read"
    assert allocate({"delivered": 50, "question": 50, "flagged": 50, "quiet_read": 50, "quiet_no_read": 50}, 100) == {
        "delivered": 17, "question": 17, "flagged": 16, "quiet_read": 25, "quiet_no_read": 25}
    assert allocate({"delivered": 50, "flagged": 3, "quiet_read": 400, "quiet_no_read": 10}, 100) == {"delivered": 47, "flagged": 3, "quiet_read": 40, "quiet_no_read": 10}
    assert allocate({"delivered": 5, "quiet_read": 6}, 100) == {"delivered": 5, "quiet_read": 6}
    finishes = [{"id": f"f{n}", "set": "A", "kind": "other", "agent": "claude"} for n in range(40)] + [
        {"id": "d0", "set": "A", "kind": "delivered", "agent": "codex"}, {"id": "x", "set": "dev", "kind": "other"}]
    reads = [{"id": f"f{n}", "run": 1, "read": "INTERRUPT" if n < 4 else "PASSIVE", "outcome": "ANSWERED"} for n in range(40)]
    reads += [{"id": "d0", "run": 1, "read": "PASSIVE", "outcome": "ANSWERED"}, {"id": "x", "run": 1, "read": "PASSIVE", "outcome": "ANSWERED"}]
    drawn = sample(finishes, reads, "A", 10)
    assert Counter(item["group"] for item in drawn) == {"quiet_read": 5, "flagged": 4, "delivered": 1} and all(item["id"] != "x" for item in drawn)
    assert [item["weight"] for item in drawn if item["group"] == "quiet_read"] == [36 / 5] * 5 and drawn == sample(finishes, reads, "A", 10)
    assert Counter(item["agent"] for item in drawn) == {"claude": 9, "codex": 1}

    # The practice round: half development finishes, half AIDev events (a quarter openings, one later event per pull request), never set A
    records = finishes + [{"id": f"x{n}", "set": "dev", "kind": "other"} for n in range(7)]
    records += [{"id": f"aidev:p{pr}:{n}", "set": "B", "pr_id": pr, "kind": "delivered" if n == 0 else "other"} for pr in range(8) for n in range(3)]
    picked = practice(records, 16)
    assert [item["set"] for item in picked] == ["dev"] * 8 + ["B"] * 8 and [item["kind"] for item in picked[8:]] == ["delivered"] * 2 + ["other"] * 6
    assert len({item["pr_id"] for item in picked[10:]}) == 6 and picked == practice(records, 16) and len({item["id"] for item in picked}) == 16

    # Weighted estimates, worked by hand: two groups, weights 1 and 3
    calls = lambda every, no_model, full: {"every": every, "no_model": no_model, "full": full}
    items = [{"group": "flagged", "weight": 1, "label": "now", "calls": calls("INTERRUPT", "PASSIVE", "INTERRUPT")},
             {"group": "flagged", "weight": 1, "label": "later", "calls": calls("INTERRUPT", "PASSIVE", "INTERRUPT")},
             {"group": "quiet_read", "weight": 3, "label": "now", "calls": calls("ANNOUNCE", "PASSIVE", "PASSIVE")},
             {"group": "quiet_read", "weight": 3, "label": "not_at_all", "calls": calls("ANNOUNCE", "PASSIVE", "PASSIVE")}]
    found = estimates(items)
    assert close(found["share"]["now"], 4 / 8) and close(found["full"]["precision"], 1 / 2) and close(found["full"]["recall"], 1 / 4)
    assert close(found["every"]["alerts_per_100"], 100) and close(found["full"]["alerts_per_100"], 25) and close(found["full"]["needed_quiet_per_100"], 37.5)
    assert found["no_model"]["precision"] is None and close(found["no_model"]["needed_quiet_per_100"], 50)
    assert close(found["full_minus_every"]["alerts_per_100"], -75) and close(found["full_minus_no_model"]["recall"], 1 / 4)

    # Agreement: a textbook case, kappa = (0.7 - 0.5) / 0.5 = 0.4
    pairs = [("now", "now")] * 35 + [("now", "later")] * 15 + [("later", "now")] * 15 + [("later", "later")] * 35
    assert close(kappa(pairs), 0.4) and kappa([("now", "now")] * 3) is None
    agreed = agreement(pairs)
    assert close(agreed["kappa_now"], 0.4) and close(agreed["positive"], 0.7) and close(agreed["negative"], 0.7)
    assert quantile([1, 2, 3, 4], 0.5) == 2.5 and quantile([None, 5], 0.975) == 5

    # The report, end to end: the labelers agree on a, c, d and q and settle b; the question q is read once, the rest three times
    drawn = [{"id": item, "set": "A", "group": name, "weight": weight, "agent": agent, "events": [{"type": "agent", "text": "Which?" if item == "c" else "Done."}]}
             for item, name, weight, agent in
             (("a", "flagged", 1, "claude"), ("b", "flagged", 1, "claude"), ("c", "quiet_read", 3, "codex"), ("d", "quiet_read", 3, "codex"),
              ("q", "question", 1, "claude"))]
    decisions = {"a": calls("INTERRUPT", "PASSIVE", "INTERRUPT"), "b": calls("INTERRUPT", "PASSIVE", "INTERRUPT"), "c": calls("ANNOUNCE", "PASSIVE", "PASSIVE"),
                 "d": calls("ANNOUNCE", "PASSIVE", "PASSIVE"), "q": dict.fromkeys(POLICIES, "INTERRUPT"), "e": calls("ANNOUNCE", "PASSIVE", "PASSIVE")}
    reads = [{"id": item, "run": run, "decisions": decisions[item] if (run, item) != (2, "a") else calls("ANNOUNCE", "PASSIVE", "PASSIVE"),
              **({"input": {"prompt": "p2", "evidence": "e", "lastEvent": 5}} if (run, item) == (1, "c") else {})}
             for item in decisions for run in (1, 2, 3) if run == 1 or item not in ("q", "e")]
    first, second = {"a": "now", "b": "now", "c": "now", "d": "later", "q": "now"}, {"a": "now", "b": "later", "c": "now", "d": "later", "q": "now"}
    verdict = lambda attention, hashed="h": {"outcome": "ANSWERED", "attention": attention, "handBack": "NONE", "instructions": hashed}
    finishes = [{"id": "c", "set": "A", "kind": "other", "agent": "codex", "live": [
                    {"state": "QUIET", "inbox": True, "read": verdict("RISK", "old")},
                    {"state": "SUPERSEDED", "inbox": True, "read": {**verdict("DECISION"), "input": {"prompt": "p", "evidence": "e", "lastEvent": 5}}},
                    {"state": "QUIET", "inbox": True, "read": verdict("NONE")}]},
                {"id": "a", "set": "A", "kind": "other", "agent": "claude", "live": [{"state": "PUBLISHED", "inbox": False, "read": verdict("NONE")}]},
                {"id": "b", "set": "A", "kind": "other", "agent": "claude", "live": [{"state": "QUIET", "inbox": True, "read": None}]},
                {"id": "e", "set": "dev", "kind": "other", "agent": "codex", "live": [{"state": "QUIET", "inbox": True, "read": verdict("NONE")}]}]
    out = report(drawn, reads, first, second, {"b": "later"}, finishes, 200, 7, "h")
    assert out["items"] == 5 and out["unlabeled"] == 0 and out["by_agent"] == {"claude": 3, "codex": 2}
    assert close(out["estimates"]["full"]["recall"]["value"], 2 / 5) and out["estimates"]["full"]["recall"]["low"] <= 2 / 5
    assert {name: (one["n"], one["share"]) for name, one in out["now"].items()} == {
        "question": (1, 1.0), "flagged": (2, 0.5), "quiet_read": (2, 0.5), "question mark": (1, 1.0), "no question mark": (3, 1 / 3)}
    assert out["table"]["full"]["now"] == {"INTERRUPT": 2, "PASSIVE": 1} and close(out["share_by_group"]["question"]["now"]["value"], 1)
    assert close(out["agreement"]["kappa_three"]["value"], kappa([("now", "now"), ("now", "later"), ("now", "now"), ("later", "later"), ("now", "now")]))
    assert out["stability"]["runs"] == 3 and close(out["stability"]["same_call_share"], 3 / 4) and out["stability"]["recall_range"] == [0.2, 0.4]
    # c's first read with the frozen instructions found a decision; a was read in a conversation and b without a verdict; e is not in set A
    assert out["replay_vs_live"] == {"compared": 1, "same_call": 0.0, "unread_live": 2, "by_agent": {"codex": {"compared": 1, "same_call": 0.0}},
                                     "same_input": {"compared": 1, "prompt": 0.0, "evidence": 1.0, "lastEvent": 1.0}}  # same evidence, a prompt apart
    unsettled = report(drawn, reads, first, second, {}, (), 50, 7)
    assert unsettled["items"] == 4 and unsettled["unlabeled"] == 1 and "replay_vs_live" not in unsettled

    # Kaplan-Meier: answered at 1 h and 3 h, one censored at 2 h, one never: 3/4 left after 1 h, 3/8 after 3 h
    curve = kaplan_meier([(1, True), (2, False), (3, True), (30, False)])
    assert [(hour, round(left, 4)) for hour, left in curve] == [(1, 0.75), (3, 0.375)]
    checked = behavior([{"group": "quiet", "hours": hours, "answered": answered} for hours, answered in ((1, True), (2, False), (3, True), (30, False))])
    assert checked["quiet"]["median_hours"] == 3 and close(checked["quiet"]["answered_within_a_day"], 0.625) and checked["quiet"]["answered"] == 2
    rows = grouped([{"id": "e1", "hours": 2, "answered": True}, {"id": "e2", "hours": 5, "answered": False}, {"id": "e3", "hours": 1, "answered": True}],
                   [{"id": "e1", "kind": "other"}, {"id": "e2", "kind": "other"}, {"id": "e3", "kind": "delivered"}],
                   [{"id": "e1", "run": 1, "read": "INTERRUPT", "outcome": "ANSWERED"}, {"id": "e2", "run": 1, "read": "PASSIVE", "outcome": "FAILED"},
                    {"id": "e3", "run": 1, "outcome": "NOT_READ", "read": "PASSIVE"}])
    assert [row["group"] for row in rows] == ["flagged", "quiet", "delivered"]
    print("self-test passed")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
