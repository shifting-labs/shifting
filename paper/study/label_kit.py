#!/usr/bin/env python3
"""Make the labelers' pages: one HTML file each, which works offline in any browser.

    python3 study/label_kit.py --self-test
    python3 study/label_kit.py make ITEMS --labeler NAME --out data/kit-NAME.html [--round NAME]
    python3 study/label_kit.py settle ITEMS FIRST.json SECOND.json --out data/settle.html

ITEMS holds finish records, one JSON object a line. `make` writes a page that shows each record up to its finish,
never the read, the rule's call, the card's line or anything later, and asks the one question. The labeler's answers
stay in their browser until they save them as a file, which they send back. `settle` writes a page for the two
labelers together: the items they answered differently, each with both answers, for the label they agree on.
Text that looks like a secret, such as an access token, is masked on every page.
"""

import argparse
import hashlib
import html
import json
import random
import re
import sys
import tempfile
from pathlib import Path

QUESTION = "When it finished, should the developer have been told: now, later, or not at all?"
LABELS = (("now", "Now", "1"), ("later", "Later", "2"), ("not_at_all", "Not at all", "3"))
# ponytail: the labeling guide is a draft until the paper's appendix fixes it, which must happen before the practice round
GUIDE = """
<p>Each item is a piece of work a coding agent did for a developer, shown as it stood when the agent finished or
paused. You see what the developer asked, what the agent said and did, and the pull request as it stood then.
Nothing after that moment is shown.</p>
<p>Put yourself in the developer's place at that moment, and answer one question: <strong>should they have been
told</strong>?</p>
<ul>
<li><strong>Now</strong>: they should have been told at once, even if it pulled them away from other work. For example,
the agent waits on their answer or go-ahead, it is blocked on something only they can do, or something went wrong
that they need to handle soon.</li>
<li><strong>Later</strong>: worth knowing, but it could wait until they next looked at their agents' work. For example,
finished work they will want to review when it suits them.</li>
<li><strong>Not at all</strong>: nothing in it needs them. For example, routine progress on work still under way.</li>
</ul>
<p>Judge from what the record shows, not from what you guess happened next. If you cannot tell, pick the answer you
find most likely and say why in the note. Work alone, and do not talk about the items with anyone until you have saved
your answers.</p>
"""

SECRETS = re.compile(r"\b(?:gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|sk-(?:ant-)?[A-Za-z0-9_-]{20,}|AKIA[0-9A-Z]{16}"
                     r"|xox[abprs]-[A-Za-z0-9-]{10,}|glpat-[A-Za-z0-9_-]{20,})|(?<=Bearer )[A-Za-z0-9._~+/-]{20,}=*")
HIDDEN = {"usage", "plan_updated"}


def clean(text):
    """Escaped for HTML, with anything that looks like a secret masked."""
    return html.escape(SECRETS.sub("[secret masked]", str(text)))


def event_html(event):
    """One event of a record, as the labeler reads it; None for one they need not see."""
    kind = event["type"]
    if kind in HIDDEN:
        return None
    if kind == "user":  # a pull request's record names who wrote each part
        who = f'{clean(event["author"])} · {clean(event.get("kind", ""))}' if event.get("author") else "Developer"
        side = " aside" if event.get("role") == "bot" else ""
        return f'<div class="ev person{side}"><div class="who">{who}</div><div class="text">{clean(event.get("body", event["words"]))}</div></div>'
    if kind == "agent":
        who = f'{clean(event["author"])} · {clean(event.get("kind", ""))} (the agent)' if event.get("author") else "Agent"
        side = " aside" if event.get("phase") == "PARTIAL" else ""
        return f'<div class="ev agent{side}"><div class="who">{who}</div><div class="text">{clean(event["text"])}</div></div>'
    if kind == "readiness":
        said = f": {clean(event['message'])}" if event.get("message") else ""
        return f'<div class="ev note">The agent reported its work {"ready to deliver" if event["ready"] else "not ready to deliver"}{said}</div>'
    if kind == "command":
        code = "" if event.get("exit") is None else f' <span class="exit">exit {clean(event["exit"])}</span>'
        return f'<div class="ev cmd"><code>$ {clean(" ".join(event["argv"]))}</code>{code}</div>'
    if kind == "approval":
        by = f" by the rule “{clean(event['rules'][0]['ruleName'])}”" if event.get("rules") else ""
        return f'<div class="ev note">Approval {clean(event["outcome"]).lower()}{by}</div>'
    if kind == "lifecycle":  # the app's steps, or a pull request's timeline, as the read sees them
        said = f" · {clean(event['message'])}" if event.get("message") else ""
        return f'<div class="ev aside small">{clean(event["phase"].lower().replace("_", " "))}{said}</div>'
    if kind in ("comment", "review", "issue", "description", "commit"):  # a pull request's record
        who = clean(event.get("author") or kind)
        role = {"agent": " agent", "bot": " aside"}.get(event.get("role"), " person")
        what = f'{kind}{": " + clean(event["state"]).lower() if event.get("state") else ""}'
        return f'<div class="ev{role}"><div class="who">{who} · {what}</div><div class="text">{clean(event.get("text") or "")}</div></div>'
    shown = [f"{clean(key)}: {clean(value)}" for key, value in event.items() if key not in ("seq", "at", "turn", "bytes", "type") and value not in (None, "")]
    return f'<div class="ev aside small">{clean(kind)}{(" · " + " · ".join(shown)) if shown else ""}</div>'


def pull_request_html(pr):
    if not pr:
        return ""
    known = [f"{clean(pr['state'])}"]
    unknown = [name for name, key in (("whether it merged cleanly", "mergeable"), ("its checks", "checks"), ("its reviews", "review")) if pr.get(key) is None]
    return (f'<div class="pr">Pull request {clean(pr["repo"])}#{clean(pr["number"])}: {", ".join(known)}.'
            + (f' Not known at that time: {", ".join(unknown)}.' if unknown else "") + "</div>")


def item_html(record):
    events = [part for part in map(event_html, record["events"]) if part]
    return (f'<h2>{clean(record.get("title") or "Untitled work")}</h2><p class="where">{clean(record.get("repo") or "")} · '
            f'finished {clean(record["at"])}</p>{pull_request_html(record.get("pull_request"))}<div class="history">{"".join(events)}</div>'
            f'<p class="end">The agent finished or paused here. Nothing later is shown.</p>')


PAGE = """<!DOCTYPE html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>%(title)s</title>
<style>
:root { color-scheme: light dark; --line: #d0d4da; --soft: #6b7280; --accent: #2f5fd0; --back: #f6f7f9; }
@media (prefers-color-scheme: dark) { :root { --line: #3a3f47; --soft: #9aa1ab; --accent: #7fa2ff; --back: #1c1f24; } }
body { font: 15px/1.5 -apple-system, "Segoe UI", sans-serif; margin: 0; }
main { max-width: 860px; margin: 0 auto; padding: 24px 20px 120px; }
.guide { border: 1px solid var(--line); border-radius: 8px; padding: 4px 16px; background: var(--back); }
.where, .end, .small, .aside .who { color: var(--soft); }
.pr { border-left: 3px solid var(--accent); padding: 4px 10px; margin: 8px 0 16px; }
.ev { border-bottom: 1px solid var(--line); padding: 8px 0; }
.who { font-weight: 600; font-size: 13px; }
.text { white-space: pre-wrap; overflow-wrap: anywhere; }
.aside .text { color: var(--soft); }
.cmd code { white-space: pre-wrap; overflow-wrap: anywhere; font-size: 13px; }
.exit { color: var(--soft); font-size: 13px; margin-left: 6px; }
.note { font-style: italic; }
footer { position: fixed; bottom: 0; left: 0; right: 0; background: Canvas; border-top: 1px solid var(--line); padding: 10px 20px; }
.bar { max-width: 860px; margin: 0 auto; display: flex; flex-wrap: wrap; gap: 8px; align-items: center; }
.ask { flex-basis: 100%%; font-weight: 600; }
button { font: inherit; padding: 6px 14px; border-radius: 6px; border: 1px solid var(--line); background: Canvas; color: CanvasText; cursor: pointer; }
button[aria-pressed="true"] { background: var(--accent); border-color: var(--accent); color: #fff; }
button:focus-visible, textarea:focus-visible { outline: 2px solid var(--accent); outline-offset: 2px; }
textarea { font: inherit; flex: 1 1 240px; min-height: 34px; border-radius: 6px; border: 1px solid var(--line); background: Canvas; color: CanvasText; padding: 6px; }
.count { color: var(--soft); margin-left: auto; }
</style></head>
<body><main>
<h1>%(title)s</h1>
<details class="guide" %(open)s><summary>How to answer</summary>%(guide)s</details>
<p class="pr" id="warn" hidden>This browser does not keep your answers between visits. Save them before you close the page, and load the saved file to go on later.</p>
<div id="item" aria-live="polite"></div>
</main>
<footer><div class="bar">
<div class="ask" id="ask"></div>
<span id="choices"></span>
<textarea id="note" aria-label="Note, optional" placeholder="Note (optional): why, or what made it hard"></textarea>
<button id="prev">Back</button><button id="next">Next</button><button id="save">Save answers</button><button id="load">Load answers</button>
<input type="file" id="file" accept="application/json,.json" hidden>
<span class="count" id="count"></span>
</div></footer>
<script>
const KIT = %(kit)s;
const key = "label-kit:" + KIT.id + ":" + KIT.labeler;
let storage = null;
try { localStorage.setItem(key + ":probe", "1"); localStorage.removeItem(key + ":probe"); storage = localStorage; } catch (blocked) {}
document.getElementById("warn").hidden = storage !== null;
const saved = storage ? JSON.parse(storage.getItem(key) || "{}") : {};
let at = Math.max(0, KIT.items.findIndex(item => !saved[item.id]));
const choices = document.getElementById("choices");
document.getElementById("ask").textContent = KIT.question;
KIT.labels.forEach(([value, name, keyName]) => {
  const button = document.createElement("button");
  button.dataset.value = value;
  button.textContent = name + " (" + keyName + ")";
  button.addEventListener("click", () => answer(value));
  choices.appendChild(button);
});
function store() { if (storage) storage.setItem(key, JSON.stringify(saved)); }
function show() {
  const item = KIT.items[at];
  document.getElementById("item").innerHTML = item.html;
  const mine = saved[item.id] || {};
  choices.querySelectorAll("button").forEach(button => button.setAttribute("aria-pressed", String(button.dataset.value === mine.label)));
  document.getElementById("note").value = mine.note || "";
  const done = KIT.items.filter(one => saved[one.id]).length;
  document.getElementById("count").textContent = "Item " + (at + 1) + " of " + KIT.items.length + " · " + done + " answered";
  window.scrollTo(0, 0);
}
function answer(value) {
  const item = KIT.items[at];
  saved[item.id] = {label: value, note: document.getElementById("note").value, at: new Date().toISOString()};
  store();
  show();
}
function move(step) { at = Math.min(KIT.items.length - 1, Math.max(0, at + step)); show(); }
document.getElementById("note").addEventListener("change", event => {
  const item = KIT.items[at];
  if (saved[item.id]) { saved[item.id].note = event.target.value; store(); }
});
document.getElementById("prev").addEventListener("click", () => move(-1));
document.getElementById("next").addEventListener("click", () => move(1));
document.getElementById("save").addEventListener("click", () => {
  const out = {kit: KIT.id, labeler: KIT.labeler, round: KIT.round, answers: saved};
  const link = document.createElement("a");
  link.href = URL.createObjectURL(new Blob([JSON.stringify(out, null, 1)], {type: "application/json"}));
  link.download = "labels-" + KIT.labeler + "-" + KIT.round + ".json";
  link.click();
});
document.getElementById("load").addEventListener("click", () => document.getElementById("file").click());
document.getElementById("file").addEventListener("change", async event => {
  const file = event.target.files[0];
  if (!file) return;
  const loaded = JSON.parse(await file.text());
  if (loaded.kit !== KIT.id) { alert("These answers belong to another page."); return; }
  Object.assign(saved, loaded.answers);
  store();
  at = Math.max(0, KIT.items.findIndex(item => !saved[item.id]));
  show();
});
document.addEventListener("keydown", event => {
  if (event.target.tagName === "TEXTAREA") return;
  const found = KIT.labels.find(one => one[2] === event.key);
  if (found) answer(found[0]);
  if (event.key === "ArrowRight") move(1);
  if (event.key === "ArrowLeft") move(-1);
});
show();
</script></body></html>
"""


def page(items, labeler, round_name, title, guide=True):
    """The page, with the items in an order of the labeler's own, so that the two labelers see them differently ordered."""
    order = sorted(items, key=lambda one: one["id"])
    random.Random(f"{labeler}:{round_name}").shuffle(order)
    kit = {"labeler": labeler, "round": round_name, "question": QUESTION, "labels": LABELS, "items": order}
    kit["id"] = hashlib.sha256(json.dumps([one["id"] for one in order]).encode("utf-8")).hexdigest()[:16]
    data = json.dumps(kit, ensure_ascii=False).replace("</", "<\\/")  # no item can end the script
    return PAGE % {"title": html.escape(title), "guide": GUIDE if guide else "", "open": "open" if guide else "", "kit": data}


def make(records, labeler, round_name):
    return page([{"id": one["id"], "html": item_html(one)} for one in records], labeler, round_name, f"Labeling: {round_name}")


def answers(path):
    saved = json.loads(Path(path).read_text(encoding="utf-8"))
    return saved["labeler"], {item: value["label"] for item, value in saved["answers"].items()}


def settle(records, first, second):
    """A page of the items the two labelers answered differently, each with both answers, for the label they agree on."""
    (one, mine), (two, theirs) = first, second
    names = dict((value, name) for value, name, _ in LABELS)
    items = []
    for record in records:
        a, b = mine.get(record["id"]), theirs.get(record["id"])
        if a and b and a != b:
            told = f'<p class="pr">{clean(one)} answered <strong>{names[a]}</strong>; {clean(two)} answered <strong>{names[b]}</strong>. Agree on one answer.</p>'
            items.append({"id": record["id"], "html": told + item_html(record)})
    return page(items, "settled", "settle", f"Settle: {len(items)} items answered differently", guide=False)


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("command", nargs="?", choices=("make", "settle"))
    parser.add_argument("items", nargs="?")
    parser.add_argument("labels", nargs="*", help="settle: the two labelers' saved answers")
    parser.add_argument("--labeler")
    parser.add_argument("--round", default="test")
    parser.add_argument("--out")
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args(argv)
    if args.self_test:
        return self_test()
    if not (args.command and args.items and args.out):
        parser.error("name a command, a file of items and --out")
    records = [json.loads(line) for line in Path(args.items).read_text(encoding="utf-8").splitlines() if line.strip()]
    if args.command == "make":
        if not args.labeler:
            parser.error("name the labeler")
        text = make(records, args.labeler, args.round)
    else:
        if len(args.labels) != 2:
            parser.error("settle takes the two labelers' answers")
        text = settle(records, answers(args.labels[0]), answers(args.labels[1]))
    Path(args.out).write_text(text, encoding="utf-8")
    return 0


def self_test():
    token = "ghp_" + "a" * 36
    record = {"id": "app:t1", "kind": "other", "line": "“Secret line”: PR #7", "title": "Fix the parser", "repo": "o/r", "at": "2026-12-08T12:30:00Z",
              "pull_request": {"repo": "o/r", "number": 7, "state": "open as a draft", "mergeable": None, "checks": None, "review": None, "requested_reviewers": None},
              "events": [{"seq": 1, "type": "user", "words": f"Fix it <b>now</b>, token {token}"}, {"seq": 2, "type": "usage"},
                         {"seq": 3, "type": "command", "argv": ["mvn", "test"], "state": "COMPLETED", "exit": 0, "output": "SECRET-OUTPUT"},
                         {"seq": 4, "type": "agent", "text": "Tests pass.", "phase": "FINAL"},
                         {"seq": 5, "type": "readiness", "ready": True, "message": "Done"},
                         {"seq": 6, "type": "comment", "author": "octo", "role": "human", "text": "LGTM"},
                         {"seq": 8, "type": "user", "author": "rev", "kind": "review", "role": "person", "words": "rev reviewed: Fine.", "body": "(approved) Fine."},
                         {"seq": 9, "type": "user", "author": "ci[bot]", "kind": "comment", "role": "bot", "words": "ci[bot] commented: Green."},
                         {"seq": 7, "type": "tool", "name": "Read", "summary": "src/A.java"},
                         {"seq": 10, "type": "lifecycle", "phase": "DEVELOPMENT_AUTOMATION_UPDATED", "message": "Automation stopped. Checks failed."}],
              "live": [{"read": {"attention": "DECISION"}}]}
    shown = item_html(record)
    assert token not in shown and "[secret masked]" in shown and "&lt;b&gt;now&lt;/b&gt;" in shown
    assert "SECRET-OUTPUT" not in shown and "DECISION" not in shown and "Secret line" not in shown and "usage" not in shown
    assert "$ mvn test" in shown and "exit 0" in shown and "ready to deliver: Done" in shown and "octo · comment" in shown and "Read" in shown
    assert "open as a draft" in shown and "Not known at that time: whether it merged cleanly, its checks, its reviews." in shown
    assert "development automation updated · Automation stopped. Checks failed." in shown
    assert "rev · review</div>" in shown and "(approved) Fine." in shown and "rev reviewed: Fine." not in shown
    assert 'class="ev person aside"><div class="who">ci[bot] · comment' in shown and "Developer</div><div class=\"text\">Fix it" in shown
    assert SECRETS.sub("x", "Authorization: Bearer abcdefghijklmnopqrstuvwxyz") == "Authorization: Bearer x" and SECRETS.sub("x", "sk-ant-" + "b" * 30) == "x"

    records = [{**record, "id": f"app:t{n}"} for n in range(5)]
    first, second = make(records, "L1", "practice"), make(records, "L2", "practice")
    kit = lambda text: json.loads(re.search(r"const KIT = (.*);\n", text).group(1).replace("<\\/", "</"))
    assert [one["id"] for one in kit(first)["items"]] != [one["id"] for one in kit(second)["items"]]
    assert sorted(one["id"] for one in kit(first)["items"]) == [f"app:t{n}" for n in range(5)] and kit(first)["question"] == QUESTION
    assert kit(first)["id"] != kit(second)["id"] and "<\\/b>" not in first and "</script>" in first
    tricky = make([{**record, "events": [{"seq": 1, "type": "user", "words": "</script><script>alert(1)</script>"}]}], "L1", "x")
    assert tricky.count("</script>") == 1  # the item's text cannot end the page's script

    with tempfile.TemporaryDirectory() as folder:
        saved = Path(folder)
        (saved / "a.json").write_text(json.dumps({"labeler": "L1", "answers": {"app:t0": {"label": "now"}, "app:t1": {"label": "later"}, "app:t2": {"label": "now"}}}))
        (saved / "b.json").write_text(json.dumps({"labeler": "L2", "answers": {"app:t0": {"label": "now"}, "app:t1": {"label": "not_at_all"}}}))
        settling = settle(records, answers(saved / "a.json"), answers(saved / "b.json"))
        items = kit(settling)["items"]
        assert [one["id"] for one in items] == ["app:t1"] and "L1 answered <strong>Later</strong>; L2 answered <strong>Not at all</strong>" in items[0]["html"]
    print("self-test passed")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
