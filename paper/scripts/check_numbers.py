#!/usr/bin/env python3
"""Check that the numbers of our own data in main.tex are the ones in results/.

Fills each table row and each phrase that states a result from results/, and looks for it in main.tex. One that is not
there is printed, and the check fails: the results or the text changed without the other.

    python3 scripts/check_numbers.py  # from paper/, offline
"""

import json
import re
import sys
from pathlib import Path

PAPER = Path(__file__).resolve().parent.parent
QUIET, APPROVED, PERSON, AGENT = "quiet", "merge, approved", "merge, a person opened it", "merge, the agent opened it"
KINDS = {QUIET: "Stay quiet", APPROVED: "Merge, approved", PERSON: "Merge, a person opened it", AGENT: "Merge, the agent opened it"}
MERGES = (APPROVED, PERSON, AGENT)
FIVE, TEN, IN_A_ROW, APP = "error of at most 20%", "error of at most 10%", "10 in a row", "4 in 5 of at least 5"
POOLS, FLAG = ("aidev-pool", "aidev-later"), "the read's flag"
FINISHES = {"Copilot, first": "Copilot delivered", "Copilot, later": "Copilot other", "Devin, first": "Devin delivered", "Devin, later": "Devin other"}


def pct(share, digits=1):
    return f"{100 * share:.{digits}f}"


def ci(shares):
    return f" \\ci{{{pct(shares['interval'][0])}}}{{{pct(shares['interval'][1])}}}"


def share(of):
    return pct(of["share"]) + "\\%" + ci(of)


def area(sign, interval=False):
    low, high = sign["interval"]
    return f"{sign['area']:.2f}" + (f" \\ci{{{low:.2f}}}{{{high:.2f}}}" if interval else "")


def said(phrase, low, value, high):
    """A phrase that puts a number in words, or one main.tex does not hold when the number is not between the two."""
    return phrase if low <= value <= high else f"{phrase} <- the results say {value:.4g}, not {low} to {high}"


def rule(steps, name):
    return next(found for found in steps["rules"] if found["rule"] == name)


def row(*cells):
    return " & ".join(cells) + " \\\\"


def rows(held, dev):
    """The rows of the tables."""
    names = {name: name for name in ("3 in a row", "5 in a row", IN_A_ROW, APP)}
    names |= {FIVE: "1 in 5 expected", TEN: "1 in 10 expected", "error of at most 5%": "1 in 20 expected"}
    for report in (held, dev):
        for name, label in names.items():
            cells = []
            for kind in KINDS:
                found = rule(report[kind], name)
                known = found["wrong"].get("interval")
                cells += [pct(found["acts"]), pct(found["wrong"]["share"]) + ci(found["wrong"]) if known else "--", pct(found["expected"]) if known else "--"]
            yield row(label, *cells)
        came = {label: (report["came"][key]["asked"]["n"], report["came"][key]) for label, key in FINISHES.items()}
        failed = report["checks"]["came after Copilot failed"]
        came["Copilot, a failed run"] = failed["within_1h"]["n"], failed
        for label, (count, found) in came.items():
            within = (found[window] for window in ("within_1h", "within_24h"))
            yield row(label, f"{count:,}", *(pct(each["share"]) + (ci(each) if each.get("interval") else "") for each in within))
    for kind, label in KINDS.items():
        one = held[kind]
        yield row(label, *(f"{one['bars'][error]} ({one['bars_fitted_here'][error]})" for error in ("0.2", "0.1", "0.05")),
                  str(one["longest_with_nothing_against"]))
        signs = one["signs"]
        yield row(label, f"{dev[kind]['all']['n']:,}", f"{one['all']['n']:,}", pct(dev[kind]["all"]["share"]), pct(one["all"]["share"]),
                  area(signs["the last one"]), area(signs["the run"]), area(signs["the whole record"], True), area(signs["the whole record over the run"], True),
                  *(f"{number:.2f}" for number in (*dev[kind]["fitted_here"], *one["fitted_here"])))
    signs = {"The agent's words, naive Bayes": "the agent's words", "The agent's words, regression": "the agent's words, by regression",
             "All that was said and done, naive Bayes": "all that was said and done",
             "All that was said and done, regression": "all that was said and done, by regression",
             "A question mark in the agent's words": "a question mark in the agent's words", "The hour and the weekday": "the hour and the weekday",
             "How long the agent had worked": "how long it worked", "The record of the repository's finishes": "the record",
             "Working time and record together": "how long it worked and the record"}
    for label, key in signs.items():
        cells = []
        for finishes in ("Copilot other", "Copilot delivered", "Devin delivered"):
            known = key in held["signs"][finishes]
            cells += [area(dev["signs"][finishes][key]), area(held["signs"][finishes][key], True)] if known else ["--", "--"]
        yield row(label, *cells)
    outcomes = {"Merged within three days": "agreed", "New commits or a force push first": "pushed to", "Changes requested first": "changes requested",
                "More work by the agent first": "worked on", "Closed": "closed", "Merged later": "merged later", "Still open when the data end": "still open"}
    for label, key in outcomes.items():
        yield row(label, *(pct(held[kind]["outcomes"].get(key, 0) / held[kind]["all"]["n"]) for kind in MERGES))


def data(held, dev):
    first, second = (held["read"][pool] for pool in POOLS)
    yield f"We study both on {held['pull_requests']:,} public pull requests"
    yield f"on {sum(held['came'][key]['asked']['n'] for key in FINISHES.values()):,} finishes of the two agents"
    yield f"{held['cut_records_left_out']} of {held['cut_records_left_out'] + held['pull_requests']:,} in the half we report"
    yield f"in the half we report, they are {held['stock_notices_left_out']} comments"
    yield f"{sum(first['by_half'].values())} remain, from {first['pull_requests']} pull requests; {first['by_agent']['Copilot']} of them are Copilot's"
    yield f"{first['by_half']['development']} from the development half and {first['by_half']['held-out']} from the held-out one"
    yield f"{second['by_half']['held-out']} of Copilot's later finishes in the held-out half, on {second['pull_requests']} other pull requests"
    yield f"so all {second['signs'][FLAG]['repositories']} repositories with such a finish take part"
    yield f"for the other agents we have only the {sum(first['by_agent'].values()) - first['by_agent']['Copilot']} in the first pool"
    yield f"\\emph{{development half}}, {dev['pull_requests']:,} pull requests in {dev['repositories']:,} repositories"
    yield f"\\emph{{held-out half}}, {held['pull_requests']:,} pull requests in {held['repositories']:,} repositories"
    largest = 1 - held["checks"][PERSON]["without the five largest"]["all"]["n"] / held[PERSON]["all"]["n"]
    yield f"five repositories hold {pct(largest, 0)}\\% of the held-out half's pull requests that a person opened"
    lines = [report["checks"]["timelines"] for report in (held, dev)]
    pairs, wrong = (sum(line[key] for line in lines) for key in ("dated_rows_after_one_another", "out_of_order"))
    yield f"of {pairs:,} pairs of dated entries that follow each other, {wrong} are out of order"
    yield f"holds for {pct(lines[0]['with_every_review_dated'] / lines[0]['with_reviews'])}\\% of the pull requests that have reviews"


def when_people_come(held):
    came, checks, around = held["came"], held["checks"], held["around"]
    working, after = around["while it works"]["per_100"], around["0"]
    low, high = after["interval"]
    yield f"people act on its pull request {working:.2f} times per 100 minutes"
    yield f"they act {after['per_100']:.2f} times (95\\% interval {low:.2f} to {high:.2f}), " + said("five times as often", 4.75, after["per_100"] / working, 5.25)
    yield said("they act five times as often as while it works", 4.75, after["per_100"] / working, 5.25)
    words = held["around, comments and reviews"]
    yield said("comments and reviews alone are four times as often", 3.75, words["0"]["per_100"] / words["while it works"]["per_100"], 4.25)
    yield said("The rate has halved ten to fifteen minutes after the finish", .45, around["10"]["per_100"] / after["per_100"], .55)
    yield f"is back at {around['30']['per_100']:.2f} after half an hour"
    yield f"within five minutes after {share(checks['came to Copilot within five minutes'])} of Copilot's finishes"
    copilot = [came[key] for key in ("Copilot delivered", "Copilot other")]
    for each in copilot:
        yield said("within an hour after half of them", .45, each["within_1h"]["share"], .55)
        yield said("About three in four draw someone within a day", .72, each["within_24h"]["share"], .79)
    acted, not_acted = (checks["came"][key]["within_1h"] for key in ("Devin, after a person acted", "Devin, no one had acted"))
    yield f"if so, {share(acted)} drew someone at once, and if not, {share(not_acted)}"
    yield f"since {pct(copilot[1]['asked']['share'])}\\% of them follow something a person did"
    lately = checks["lately"]
    yield f"{share(lately['of_all'])} came within half an hour of the last thing that a person did on the pull request, and half of those within {lately['median_minutes']:.1f} minutes"
    yield f"Yet only {share(lately['within_1h'])} of them drew someone back"
    failed = checks["came after Copilot failed"]["within_1h"]
    yield f"of Copilot's {failed['n']} runs that failed, {share(failed)} drew a person"
    codex = came["OpenAI_Codex delivered"]
    first = codex["first_act_within_1h"]
    yield (f"Someone acts on {pct(codex['within_1h']['share'])}\\% of the pull requests made with Codex within an hour, but "
           + said("nine times in ten that is a merge", .88, first["merged"] / sum(first.values()), .92))
    yield f"Anyone else comes to {share(held['someone other than the author came']['OpenAI_Codex']['within_1h'])} of them"


def what_the_signs_tell(held):
    later, copilot, devin = (held["signs"][key] for key in ("Copilot other", "Copilot delivered", "Devin delivered"))
    bayes, regression = "the agent's words", "the agent's words, by regression"
    for key in later:
        if "hours" in key:
            yield f"the regression's area is {area(later[key])}"
    yield f"the two models reach {area(copilot[bayes])} and {area(copilot[regression])} for Copilot and {area(devin[bayes])} for Devin"
    yield f"{area(devin[regression])} for Devin"
    for each in (later, copilot):
        yield f"{area(each['the record'])} at both kinds of Copilot's finishes and {area(devin['the record'])} at Devin's"
    for pool in POOLS:
        read = held["read"][pool]
        flagged, quiet = read["flagged"], read["quiet"]
        yield (f"Of the {flagged['within_1h']['n']} finishes that it flagged, {share(flagged['within_1h'])} drew a person within an hour, "
               f"against {share(quiet['within_1h'])} of the {quiet['within_1h']['n']} that it kept quiet")
        yield f"an AUC of {area(read['signs'][FLAG], True)}"
        yield f"{pct(flagged['within_24h']['share'])}\\% and {pct(quiet['within_24h']['share'])}\\%"
    flagged, quiet = flagged["within_1h"], quiet["within_1h"]  # the second pool's
    apart, (low, high) = abs(flagged["share"] - quiet["share"]), read["signs"][FLAG]["interval"]
    yield said("The app's read comes from a much stronger model than our two models of words, and does no better than they do", 1, low < .5 < high, 1)
    for phrase in (f"of {flagged['n'] + quiet['n']} finishes, people came as often to those that it would keep quiet as to those that it flagged",
                   "People came as often to the finishes that the read kept quiet as to those that it flagged"):
        yield said(phrase, 0, apart, .02)
    for phrase in ("It flagged {}\\% of the second pool", "It also flagged {}\\% of all these finishes"):
        yield phrase.format(pct(flagged["n"] / (flagged["n"] + quiet["n"]), 0))


def what_the_record_tells(held):
    quiet, approved, person, agent = (held[kind] for kind in KINDS)
    every = (quiet, approved, person, agent)
    yield f"{pct(quiet['gap'])} points apart for staying quiet, and {pct(approved['gap'])}, {pct(person['gap'])} and {pct(agent['gap'])} for the three kinds of merge"
    yield said("comes within about three points of what they did", .025, max(each["gap"] for each in every), .0325)
    bins = [each for steps in every for each in steps["expected"] if each.get("interval")]
    yield f"In {sum(each['interval'][0] <= each['mean'] <= each['interval'][1] for each in bins)} of the {len(bins)} bins shown"
    record, run, over = ([steps["signs"][key] for steps in every] for key in ("the whole record", "the run", "the whole record over the run"))
    yield "an AUC of {} for staying quiet, and of {}, {} and {} for the merges, against {}, {}, {} and {}".format(*map(area, record + run))
    clear = [sign["interval"][0] > 0 for sign in over]
    yield said("The gain is clear of zero for all but the pull requests that a person opened", 1, clear == [True, True, False, True], 1)

    checks = held["checks"]
    few = {kind: checks[kind]["without the five largest"] for kind in KINDS}
    acts, wrong = (lambda steps, name=FIVE: pct(rule(steps, name)["acts"]) + "\\%"), (lambda steps, name=FIVE: rule(steps, name)["wrong"])
    yield f"could have merged {pct(rule(approved, FIVE)['acts'], 0)}\\% of the approved pull requests without asking, at an error of {pct(wrong(approved)['share'], 0)}\\%."
    yield f"could have merged {acts(person)} of the pull requests that a person opened without asking, and people did otherwise on {pct(wrong(person)['share'])}\\% of those"
    yield f"Without the five largest it is {acts(few[PERSON])}, at an error of {share(wrong(few[PERSON]))}"
    yield f"the same person merged it {pct(person['merged_by_the_same_person']['share'])}\\% of the time"
    yield said("half of these merges came within a minute", 0, person["median_minutes_to_the_merge"], 1)
    yield (f"the same tool could have merged {acts(approved)} at an error of {pct(wrong(approved)['share'])}\\%, and without the five largest repositories "
           f"{acts(few[APPROVED])} at {share(wrong(few[APPROVED]))}")
    yield f"stayed quiet about {acts(quiet)}, and a person would have come at once to {pct(wrong(quiet)['share'])}\\% of those"
    for kind in KINDS:
        yield said("without the five largest a tool saves less for every kind of step", 0, rule(few[kind], FIVE)["acts"], rule(held[kind], FIVE)["acts"])

    for phrase in ("It could have merged none of those that an agent opened itself", "it could have merged none"):
        yield said(phrase, 0, rule(agent, FIVE)["acts"], 0)
    yield f"people merged only {pct(agent['all']['share'], 0)}\\% of these as they stood"
    yield f"People merged only {share(agent['all'])} of them"
    yield f"people merged {pct(agent['all']['share'], 0)}\\% as it stood"
    yield said("Half got new commits first", .48, agent["outcomes"]["pushed to"] / agent["all"]["n"], .52)
    yield said("a fifth were closed", .18, agent["outcomes"]["closed"] / agent["all"]["n"], .22)
    yield said("no repository's record held more than four agreements with nothing against them", 4, agent["longest_with_nothing_against"], 4)
    yield f"the share is lower still, {share(checks[AGENT]['Copilot only']['all'])}"

    for steps in (quiet, approved, person):
        yield said("At one in five, the measured error stayed below the accepted one", 0, wrong(steps)["share"], .2)
    yield f"it did so for the pull requests that a person opened, {pct(wrong(person, TEN)['share'])}\\%"
    ten = wrong(approved, TEN)
    yield f"people did otherwise on {share(ten)}, of only {ten['n']} merges in " + said("four repositories", 4, ten["repositories"], 4)
    missed = [round(wrong(steps)["share"] * wrong(steps)["n"]) for steps in (approved, person)]
    pushed, closed = rule(approved, FIVE)["outcomes"]["pushed to"], rule(person, FIVE)["outcomes"]["closed"]
    yield f"Of the {missed[0]} approved pull requests that a tool at one in five would have merged and people did not, {pushed} got new commits first"
    yield f"of the {missed[1]:,} that a person opened, {closed:,} were closed"

    app = sorted(wrong(steps, APP)["share"] for steps in (quiet, approved, person))
    yield f"Four in five of at least five answers went wrong on {pct(app[0], 0)}\\% to {pct(app[-1], 0)}\\% of the steps"
    yield "the error in our data was {}\\%, {}\\% and {}\\% for three kinds of step".format(*(pct(each, 0) for each in app))
    yield f"went wrong on {share(wrong(approved, IN_A_ROW))} of the approved pull requests and saved {acts(approved, IN_A_ROW)} of the asking"
    bars = [steps["bars"]["0.1"] for steps in every]
    yield f"needs {bars[1]} agreements with nothing against them before it merges approved pull requests, {bars[2]} for those that a person opened, {bars[0]} to stay quiet and {bars[3]} for those that the agent opened"
    yield "ask for fewer before a merge, {}, {} and {}.".format(*(steps["bars_fitted_here"]["0.1"] for steps in every[1:]))
    enough = [steps["longest_with_nothing_against"] >= bar for steps, bar in zip(every, bars)]
    yield said("Our data hold records that long only for the pull requests that a person approved or opened", 1, enough == [False, True, True, False], 1)

    alone = [steps["on its own"][FIVE] for steps in (quiet, approved, person)]
    yield (f"could have merged {pct(alone[1]['acts'])}\\% of the approved pull requests at an error of {share(alone[1]['wrong'])}, and {pct(alone[2]['acts'])}\\% of those "
           f"that a person opened at {share(alone[2]['wrong'])}, and it could have stayed quiet about {pct(alone[0]['acts'])}\\% of the finishes")
    approver = held["merge, approved, by approver"]
    yield f"could have merged {acts(approver)} of the approved pull requests at an error of {share(wrong(approver))}"
    week = [checks[kind]["within seven days"] for kind in (APPROVED, PERSON)]
    yield (f"could have merged {acts(week[0])} of the approved pull requests at an error of {share(wrong(week[0]))}, and {acts(week[1])} of those that a person opened "
           f"at {share(wrong(week[1]))}")

    yield f"Only {acts(quiet, IN_A_ROW)} of the finishes came after ten in a row that drew no one at once"
    yield said("even then a person came at once to one in four", .22, wrong(quiet, IN_A_ROW)["share"], .28)
    expected = [steps["model"][1] / (sum(steps["model"]) + 10) for steps in (approved, agent)]
    yield f"the model expects an error of {pct(expected[0], 0)}\\% for merging an approved pull request, and of {pct(expected[1], 0)}\\% for merging one that the agent opened itself"
    yield said("one merge in five", .18, rule(approved, FIVE)["acts"], .22) + " at an error of " + said("one in nine", .105, wrong(approved)["share"], .118)


def main():
    held, dev = (json.loads((PAPER / "results" / f"{half}.json").read_text()) for half in ("held-out", "development"))
    tex = " ".join((PAPER / "main.tex").read_text().split())
    claims = [*rows(held, dev), *data(held, dev), *when_people_come(held), *what_the_signs_tell(held), *what_the_record_tells(held)]
    missing = [claim for claim in claims if " ".join(claim.split()) not in tex]
    for claim in missing:
        print("not in main.tex:", claim)
    print(f"{len(claims)} rows and phrases, {len(missing)} not in main.tex")
    return 1 if missing else 0


if __name__ == "__main__":
    sys.exit(main())
