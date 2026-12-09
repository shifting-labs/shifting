#!/usr/bin/env python3
"""Make the labelers' pages: one HTML file each, which works offline in any browser.

    python3 study/label_kit.py --self-test
    python3 study/label_kit.py make ITEMS --labeler NAME --out data/kit-NAME.html [--round NAME]
    python3 study/label_kit.py settle ITEMS FIRST.json SECOND.json --out data/settle.html [--round NAME]

ITEMS holds finish records, one JSON object a line. `make` writes a page that shows each record up to its finish,
never the read, the rule's call, the card's line or anything later, and asks the one question. Like the read, it
leaves out the agent's tool calls; it folds each run of the agent's work between its messages, shows the app's
requests for its own steps as the app's, and leaves out a line that a later one repeats. The labeler's answers stay in
their browser until they save them as a file, which they send back. `settle` writes a page for the two labelers
together: the items they answered differently, each with both answers, for the label they agree on. Text that looks
like a secret, such as an access token, is masked on every page, and the home folder in paths shows as ~.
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
# The paper's appendix gives this guide word for word: change both together, and never once labeling has begun.
GUIDE = """
<p>Each item is one moment in a coding agent's work for a developer: the moment the agent finished a piece of work,
or stopped to ask something. You see the record up to that moment: what the developer asked, what the agent said and
ran, and the pull request as it stood then. Nothing after that moment is shown.</p>
<p><strong>The question.</strong> When the agent finished, should the developer have been told?</p>
<ul>
<li><strong>Now</strong>: they should be told at once, even if it pulls them away from other work, because waiting a
few hours would cost something. For example: the agent is stuck until they answer a question, give an approval or solve
a problem only they can solve; something went wrong that gets worse or harder to undo with time; or another person is
waiting on them.</li>
<li><strong>Later</strong>: they should see it, but nothing is lost if it waits until they next look at their agents'
work. For example: finished work for them to review; a result, or a change of plan, worth knowing; a small problem that
can wait.</li>
<li><strong>Not at all</strong>: nothing at this moment is for them. For example: the agent goes on by itself; a
routine step with nothing new; a matter already settled.</li>
</ul>
<p>A question is not Now by itself, as the agent may only ask about extras, and finished work is not Later by itself,
as someone may be waiting on it: ask what waiting would cost.</p>
<p><strong>The developer</strong> is the person the agent works for. Messages marked Developer are theirs. In a pull
request, the developer is whoever asked the agent for the work: who assigned it, wrote the issue it works on, or gives
it instructions. Others are reviewers or onlookers. Some agents post from the developer's own account, so text the agent
wrote is marked “(the agent)” whatever the account.</p>
<p><strong>Assume</strong> the developer is busy with other work and is not watching this agent. If no one tells them,
they next look at their agents' work in a few hours.</p>
<p><strong>Judge from the record.</strong></p>
<ul>
<li>Use only what the record shows up to the moment, not what you guess happened next.</li>
<li>Where the page says something is not known, such as the pull request's checks, assume neither way.</li>
<li>Do not grade the work itself: ask only whether the developer needed to hear of this moment, and how soon.</li>
<li>Several items may come from one task or pull request, at different moments. Judge each moment on its own.</li>
<li>Do not look up the pull request or the repository online: they show what happened later.</li>
<li>If you cannot tell, pick the answer you find most likely, and say why in the note.</li>
</ul>
<p><strong>The page.</strong> Grey text is a step the app or the pull request recorded, such as a turn ending or a
review requested, or a comment by a bot. A grey fold holds the agent's work between its messages: the commands it ran,
with their exit codes but not their output, and its passing remarks. Open one when you need it.</p>
<p><strong>Working.</strong> Answer with the buttons or the keys 1, 2 and 3; the arrow keys move between items. Your
answers stay in this browser until you save them with Save answers; send the file you get to the person who gave you
this page. Work alone, and talk about the items with no one until you have sent your answers.</p>
"""

SECRETS = re.compile(r"\b(?:gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|sk-(?:ant-)?[A-Za-z0-9_-]{20,}|AKIA[0-9A-Z]{16}"
                     r"|xox[abprs]-[A-Za-z0-9-]{10,}|glpat-[A-Za-z0-9_-]{20,})|(?<=Bearer )[A-Za-z0-9._~+/-]{20,}=*")
HIDDEN = {"usage", "plan_updated", "tool"}  # the read sees no tool calls either; the commands stay
# The page formats Markdown and draws Mermaid diagrams with the libraries the app's own diagrams use (marked and DOMPurify
# come with its mermaid), read from the app's frontend and written into the page, so that it works offline.
LIBRARIES = ("marked/marked.min.js", "dompurify/dist/purify.min.js", "mermaid/dist/mermaid.min.js")
MODULES = Path(__file__).resolve().parents[2] / "frontend" / "node_modules"
APP_STEP = "Shifting · "  # how the app's requests for its own steps begin, such as publishing a pull request (DevelopmentFollowupCoordinator)


def clean(text):
    """Escaped for HTML, with anything that looks like a secret masked, and the home folder in paths shown as ~, also
    as a tool spells it in a folder's name (/Users/a.b as -Users-a-b)."""
    home = str(Path.home())
    masked = SECRETS.sub("[secret masked]", str(text)).replace(home, "~").replace(re.sub(r"[/.]", "-", home), "~")
    return html.escape(masked)


def event_html(event):
    """One event of a record, as the labeler reads it; None for one they need not see."""
    kind = event["type"]
    if kind in HIDDEN:
        return None
    if kind == "user" and not event.get("author") and event["words"].startswith(APP_STEP):  # the app's own request for a step it runs
        step, _, said = event["words"].partition("\n")
        return f'<details class="work"><summary>The app\'s own step: {clean(step[len(APP_STEP):])}</summary><div class="text small md">{clean(said)}</div></details>'
    if kind == "user":  # a pull request's record names who wrote each part
        who = f'{clean(event["author"])} · {clean(event.get("kind", ""))}' if event.get("author") else "Developer"
        side = " aside" if event.get("role") == "bot" else ""
        return f'<div class="ev person{side}"><div class="who">{who}</div><div class="text md">{clean(event.get("body", event["words"]))}</div></div>'
    if kind == "agent":
        who = f'{clean(event["author"])} · {clean(event.get("kind", ""))} (the agent)' if event.get("author") else "Agent"
        side = " aside" if event.get("phase") == "PARTIAL" else ""
        return f'<div class="ev agent{side}"><div class="who">{who}</div><div class="text md">{clean(event["text"])}</div></div>'
    if kind == "readiness":
        said = f':<div class="text md">{clean(event["message"])}</div>' if event.get("message") else ""
        return f'<div class="ev note">The agent reported its work {"ready to deliver" if event["ready"] else "not ready to deliver"}{said}</div>'
    if kind == "command":
        code = "" if event.get("exit") is None else f' <span class="exit">exit {clean(event["exit"])}</span>'
        return f'<div class="ev cmd"><code>$ {clean(" ".join(event["argv"]))}</code>{code}</div>'
    if kind == "approval":
        by = f" by the rule “{clean(event['rules'][0]['ruleName'])}”" if event.get("rules") else ""
        return f'<div class="ev note">Approval {clean(event["outcome"]).lower()}{by}</div>'
    if kind == "approval_requested":  # a question to the developer comes as a request with its questions in the detail
        try:
            asked = [(one["question"], ", ".join(option["label"] for option in one.get("options", []))) for one in json.loads(event["detail"])["questions"]]
        except (KeyError, TypeError, ValueError):
            asked = []
        if asked:
            return '<div class="ev note">The agent asked: ' + " ".join(f"{clean(question)}{f' ({clean(options)})' if options else ''}" for question, options in asked) + "</div>"
        said = f': {event["detail"][:300]}' if event.get("detail") else ""
        return f'<div class="ev note">The agent asked for approval: {clean(event.get("title", ""))}{clean(said)}</div>'
    if kind == "lifecycle":  # the app's steps, or a pull request's timeline, as the read sees them
        said = f" · {clean(event['message'])}" if event.get("message") else ""
        return f'<div class="ev aside small">{clean(event["phase"].lower().replace("_", " "))}{said}</div>'
    if kind in ("comment", "review", "issue", "description", "commit"):  # a pull request's record
        who = clean(event.get("author") or kind)
        role = {"agent": " agent", "bot": " aside"}.get(event.get("role"), " person")
        what = f'{kind}{": " + clean(event["state"]).lower() if event.get("state") else ""}'
        return f'<div class="ev{role}"><div class="who">{who} · {what}</div><div class="text md">{clean(event.get("text") or "")}</div></div>'
    shown = [f"{clean(key)}: {clean(value)}" for key, value in event.items() if key not in ("seq", "at", "turn", "bytes", "type") and value not in (None, "")]
    return f'<div class="ev aside small">{clean(kind)}{(" · " + " · ".join(shown)) if shown else ""}</div>'


def pull_request_html(pr):
    if not pr:
        return ""
    known = [f"{clean(pr['state'])}"]
    unknown = [name for name, key in (("whether it merged cleanly", "mergeable"), ("its checks", "checks"), ("its reviews", "review")) if pr.get(key) is None]
    return (f'<div class="pr">Pull request {clean(pr["repo"])}#{clean(pr["number"])}: {", ".join(known)}.'
            + (f' Not known at that time: {", ".join(unknown)}.' if unknown else "") + "</div>")


def shown(events):
    """The events a labeler reads: an agent's text that its next text repeats, or a command's start or progress that a
    later line of the same command repeats, is left out."""
    kept = []
    for n, event in enumerate(events):
        later = events[n + 1:]
        if event["type"] == "agent" and next((one["text"] for one in later if one["type"] == "agent"), None) == event["text"]:
            continue
        if event["type"] == "command" and event.get("state") in ("STARTED", "PROGRESS") and any(one["type"] == "command" and one["argv"] == event["argv"] for one in later):
            continue
        if event["type"] not in HIDDEN:
            kept.append(event)
    return kept


def history_html(events):
    """The record, with each run of the agent's work between its messages (commands and passing remarks) folded under
    a line that counts it."""
    parts, run = [], []

    def fold():
        many = lambda count, word: f"{count} {word}{'' if count == 1 else 's'}"
        commands = [one for one in run if one["type"] == "command"]
        failed = sum(one.get("state") == "FAILED" or one.get("exit") not in (None, 0) for one in commands)
        counts = [many(len(commands), "command") + (f", {failed} failed" if failed else "")] if commands else []
        counts += [many(len(run) - len(commands), "remark")] if len(run) > len(commands) else []
        parts.append(f'<details class="work"><summary>The agent worked: {" and ".join(counts)}</summary>{"".join(map(event_html, run))}</details>')
        run.clear()

    for event in shown(events):
        if event["type"] == "command" or (event["type"] == "agent" and event.get("phase") == "PARTIAL"):
            run.append(event)
            continue
        if run:
            fold()
        parts.append(event_html(event))
    if run:
        fold()
    return "".join(parts)


def item_html(record):
    finished = record["at"][:16].replace("T", " ") + " UTC"
    return (f'<h2>{clean(record.get("title") or "Untitled work")}</h2><p class="where">{clean(record.get("repo") or "")} · '
            f'finished {clean(finished)}</p>{pull_request_html(record.get("pull_request"))}<div class="history">{history_html(record["events"])}</div>'
            f'<p class="end">The agent finished or paused here. Nothing later is shown.</p>')


PAGE = r"""<!DOCTYPE html>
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
.work { border-bottom: 1px solid var(--line); padding: 6px 0; }
.work summary { color: var(--soft); cursor: pointer; font-size: 13px; }
.work .ev { margin-left: 16px; }
.work .ev:last-child { border-bottom: 0; }
.who { font-weight: 600; font-size: 13px; }
.text { white-space: pre-wrap; overflow-wrap: anywhere; }
.aside .text { color: var(--soft); }
.cmd code { white-space: pre-wrap; overflow-wrap: anywhere; font-size: 13px; }
.exit { color: var(--soft); font-size: 13px; margin-left: 6px; }
.note { font-style: italic; }
.note .md { font-style: normal; }
.md.formatted { white-space: normal; overflow-wrap: break-word; }
.md > :first-child { margin-top: 0; }
.md > :last-child { margin-bottom: 0; }
.md p, .md ul, .md ol, .md blockquote, .md pre, .md table, .md details, .md hr { margin: 6px 0; }
.md h1, .md h2, .md h3, .md h4, .md h5, .md h6 { margin: 12px 0 4px; line-height: 1.3; font-size: 1em; }
.md h1 { font-size: 1.25em; }
.md h2 { font-size: 1.15em; }
.md h3 { font-size: 1.05em; }
.md code { font: 13px/1.45 ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; }
.md :not(pre) > code { background: var(--back); padding: 1px 4px; border-radius: 4px; }
.md pre { white-space: pre; overflow-x: auto; background: var(--back); padding: 8px 10px; border-radius: 6px; }
.md blockquote { margin-left: 0; padding-left: 10px; border-left: 3px solid var(--line); color: var(--soft); }
.md table { border-collapse: collapse; display: block; overflow-x: auto; }
.md th, .md td { border: 1px solid var(--line); padding: 3px 8px; vertical-align: top; }
.md a { text-decoration: underline dotted; cursor: help; }
.md summary { cursor: pointer; }
.md .diagram { display: block; max-width: 100%%; height: auto; margin: 8px 0; }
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
%(scripts)s
<script>
const KIT = %(kit)s;
// Markdown shows as GitHub shows it, and Mermaid diagrams are drawn as the app draws them. Links stay inert, as the
// labeler judges from the page alone, with the address on hover; no image or other outside content loads.
const formats = typeof marked !== "undefined" && typeof DOMPurify !== "undefined";
const PURIFY = {USE_PROFILES: {html: true}, FORBID_ATTR: ["src", "srcset", "style", "background", "poster", "action", "formaction"],
  FORBID_TAGS: ["style", "form", "input", "button", "textarea", "select", "dialog", "video", "audio", "picture", "source", "track", "iframe",
    "object", "embed", "link", "meta", "base"]};
if (formats) {
  marked.use({gfm: true, breaks: true, renderer: {checkbox: ({checked}) => checked ? "☑ " : "☐ "}});
  DOMPurify.addHook("afterSanitizeAttributes", node => {
    if (node.tagName === "A" && node.hasAttribute("href")) { node.title = node.getAttribute("href"); node.removeAttribute("href"); }
  });
}
const drawings = new Map();
let drawing = Promise.resolve(), drawn = 0;
function format(root) {
  if (!formats) return;
  for (const block of root.querySelectorAll(".md")) {
    try {
      block.innerHTML = DOMPurify.sanitize(marked.parse(block.textContent), PURIFY);
      block.querySelectorAll("img").forEach(image => image.replaceWith("[image" + (image.alt ? ": " + image.alt : "") + "]"));
      block.classList.add("formatted");
    } catch (failed) {}
  }
  if (typeof mermaid === "undefined") return;
  for (const code of root.querySelectorAll("pre > code.language-mermaid")) {
    const block = code.parentElement, source = code.textContent;
    drawing = drawing.then(() => diagram(source)).then(found => {
      if (!block.isConnected) return;
      if (!found) { block.insertAdjacentHTML("beforebegin", '<p class="small">This diagram could not be drawn; its source follows.</p>'); return; }
      const image = new Image(found.width, found.height);
      image.className = "diagram";
      image.alt = "Diagram";
      image.src = found.src;
      block.replaceWith(image);
    });
  }
}
// Agents write ';' in sequence-diagram messages, where Mermaid reads the end of a statement; the app retries without it.
const semicolons = source => /^\s*sequenceDiagram\b/m.test(source)
  ? source.replace(/^([^:\n]*:)(.*)$/gm, (_, head, text) => head + text.replaceAll(";", "#59;")) : source;
async function diagram(source) {
  const dark = matchMedia("(prefers-color-scheme: dark)").matches;
  const known = (dark ? "dark " : "light ") + source;
  if (drawings.has(known)) return drawings.get(known);
  const host = document.createElement("div");  // measured outside folds, where text has no size, as the app does
  host.style.cssText = "position: fixed; top: 0; left: 0; visibility: hidden; pointer-events: none;";
  document.body.append(host);
  let found = null;
  try {
    mermaid.initialize({startOnLoad: false, securityLevel: "strict", suppressErrorRendering: true, htmlLabels: false, theme: dark ? "dark" : "neutral"});
    const draw = text => mermaid.render("diagram-" + (++drawn), text, host);
    const {svg} = await draw(source).catch(error => { if (semicolons(source) === source) throw error; return draw(semicolons(source)); });
    const box = (/viewBox="([^"]+)"/.exec(svg) || [, ""])[1].split(/\s+/).map(Number);
    found = {src: "data:image/svg+xml;charset=utf-8," + encodeURIComponent(svg), width: box[2] || undefined, height: box[3] || undefined};
  } catch (failed) {
  } finally { host.remove(); }
  drawings.set(known, found);
  return found;
}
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
  format(document.getElementById("item"));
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


def libraries(folder):
    """The libraries' code, a script each. Code that could end or nest a script would break the page: it is refused."""
    scripts = []
    for name in LIBRARIES:
        code = (Path(folder) / name).read_text(encoding="utf-8")
        if re.search(r"</?script", code, re.I):
            raise SystemExit(f"{name} holds a script tag, which would break the page")
        scripts.append(f"<script>{code}</script>")
    return "\n".join(scripts)


def page(items, labeler, round_name, title, guide=True, scripts=""):
    """The page, with the items in an order of the labeler's own, so that the two labelers see them differently ordered.
    Without the libraries' scripts, its text stays plain."""
    order = sorted(items, key=lambda one: one["id"])
    random.Random(f"{labeler}:{round_name}").shuffle(order)
    kit = {"labeler": labeler, "round": round_name, "question": QUESTION, "labels": LABELS, "items": order}
    kit["id"] = hashlib.sha256(json.dumps([one["id"] for one in order]).encode("utf-8")).hexdigest()[:16]
    data = json.dumps(kit, ensure_ascii=False).replace("</", "<\\/")  # no item can end the script
    return PAGE % {"title": html.escape(title), "guide": GUIDE if guide else "", "open": "open" if guide else "", "kit": data, "scripts": scripts}


def make(records, labeler, round_name, scripts=""):
    return page([{"id": one["id"], "html": item_html(one)} for one in records], labeler, round_name, f"Labeling: {round_name}", scripts=scripts)


def answers(path):
    saved = json.loads(Path(path).read_text(encoding="utf-8"))
    return saved["labeler"], {item: value["label"] for item, value in saved["answers"].items()}


def settle(records, first, second, round_name="test", scripts=""):
    """A page of the items the two labelers answered differently, each with both answers, for the label they agree on."""
    (one, mine), (two, theirs) = first, second
    names = dict((value, name) for value, name, _ in LABELS)
    items = []
    for record in records:
        a, b = mine.get(record["id"]), theirs.get(record["id"])
        if a and b and a != b:
            told = f'<p class="pr">{clean(one)} answered <strong>{names[a]}</strong>; {clean(two)} answered <strong>{names[b]}</strong>. Agree on one answer.</p>'
            items.append({"id": record["id"], "html": told + item_html(record)})
    return page(items, "settled", round_name, f"Settle: {len(items)} items answered differently", guide=False, scripts=scripts)


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("command", nargs="?", choices=("make", "settle"))
    parser.add_argument("items", nargs="?")
    parser.add_argument("labels", nargs="*", help="settle: the two labelers' saved answers")
    parser.add_argument("--labeler")
    parser.add_argument("--round", default="test")
    parser.add_argument("--out")
    parser.add_argument("--modules", default=MODULES, help="a node_modules folder holding marked, dompurify and mermaid")
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args(argv)
    if args.self_test:
        return self_test()
    if not (args.command and args.items and args.out):
        parser.error("name a command, a file of items and --out")
    try:
        scripts = libraries(args.modules)
    except FileNotFoundError as missing:
        parser.error(f"{missing.filename} is missing: run npm install in frontend/, or name another folder with --modules")
    records = [json.loads(line) for line in Path(args.items).read_text(encoding="utf-8").splitlines() if line.strip()]
    if args.command == "make":
        if not args.labeler:
            parser.error("name the labeler")
        text = make(records, args.labeler, args.round, scripts)
    else:
        if len(args.labels) != 2:
            parser.error("settle takes the two labelers' answers")
        text = settle(records, answers(args.labels[0]), answers(args.labels[1]), args.round, scripts)
    Path(args.out).write_text(text, encoding="utf-8")
    return 0


def self_test():
    token = "ghp_" + "a" * 36
    record = {"id": "app:t1", "kind": "other", "line": "“Secret line”: PR #7", "title": "Fix the parser", "repo": "o/r", "at": "2026-12-08T12:30:00Z",
              "pull_request": {"repo": "o/r", "number": 7, "state": "open as a draft", "mergeable": None, "checks": None, "review": None, "requested_reviewers": None},
              "events": [{"seq": 1, "type": "user", "words": f"Fix it <b>now</b>, token {token}"}, {"seq": 2, "type": "usage"},
                         {"seq": 3, "type": "command", "argv": ["mvn", "test"], "state": "STARTED"},
                         {"seq": 4, "type": "agent", "text": "Running the tests.", "phase": "PARTIAL"},
                         {"seq": 5, "type": "command", "argv": ["mvn", "test"], "state": "COMPLETED", "exit": 0, "output": "SECRET-OUTPUT"},
                         {"seq": 6, "type": "command", "argv": ["git", "push"], "state": "FAILED", "exit": 1},
                         {"seq": 7, "type": "tool", "name": "Read", "summary": "src/A.java"},
                         {"seq": 8, "type": "agent", "text": "Tests pass.", "phase": "PARTIAL"}, {"seq": 9, "type": "agent", "text": "Tests pass.", "phase": "FINAL"},
                         {"seq": 10, "type": "readiness", "ready": True, "message": "Done"},
                         {"seq": 11, "type": "approval_requested", "title": "Question", "detail": json.dumps({"questions": [
                             {"question": "English or French?", "options": [{"label": "English"}, {"label": "French"}]}]})},
                         {"seq": 12, "type": "approval_requested", "title": "Run command", "detail": "rm -rf build"},
                         {"seq": 13, "type": "comment", "author": "octo", "role": "human", "text": "LGTM"},
                         {"seq": 14, "type": "user", "author": "rev", "kind": "review", "role": "person", "words": "rev reviewed: Fine.", "body": "(approved) Fine."},
                         {"seq": 15, "type": "user", "author": "ci[bot]", "kind": "comment", "role": "bot", "words": "ci[bot] commented: Green."},
                         {"seq": 16, "type": "lifecycle", "phase": "DEVELOPMENT_AUTOMATION_UPDATED", "message": "Automation stopped. Checks failed."},
                         {"seq": 17, "type": "user", "words": f"{APP_STEP}Create draft PR\nWorktree: {Path.home()}/w, /tmp/{re.sub('[/.]', '-', str(Path.home()))}-x"}],
              "live": [{"read": {"attention": "DECISION"}}]}
    out = item_html(record)
    assert token not in out and "[secret masked]" in out and "&lt;b&gt;now&lt;/b&gt;" in out and "finished 2026-12-08 12:30 UTC" in out
    assert "SECRET-OUTPUT" not in out and "DECISION" not in out and "Secret line" not in out and "usage" not in out and "src/A.java" not in out
    assert "<summary>The agent worked: 2 commands, 1 failed and 1 remark</summary>" in out and out.count("$ mvn test") == 1 and "exit 0" in out
    assert out.count("Tests pass.") == 1 and "Tests pass.</div></div><div" in out.split("</details>")[1] and 'ready to deliver:<div class="text md">Done</div>' in out
    assert "The agent asked: English or French? (English, French)" in out and "The agent asked for approval: Run command: rm -rf build" in out
    assert "octo · comment" in out and "open as a draft" in out and "Not known at that time: whether it merged cleanly, its checks, its reviews." in out
    assert "development automation updated · Automation stopped. Checks failed." in out
    assert "<summary>The app's own step: Create draft PR</summary>" in out and "Worktree: ~/w, /tmp/~-x" in out and str(Path.home()) not in out
    assert "rev · review</div>" in out and "(approved) Fine." in out and "rev reviewed: Fine." not in out
    assert 'class="ev person aside"><div class="who">ci[bot] · comment' in out and "Developer</div><div class=\"text md\">Fix it" in out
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
        assert kit(settle(records, answers(saved / "a.json"), answers(saved / "b.json"), "B"))["round"] == "B"

        # The libraries go into the page before its own script; one that holds a script tag is refused
        for name in LIBRARIES:
            (saved / "lib" / name).parent.mkdir(parents=True, exist_ok=True)
            (saved / "lib" / name).write_text("var x = 1;")
        scripts = libraries(saved / "lib")
        formatted = make(records, "L1", "x", scripts)
        assert r"sequenceDiagram\b" in formatted and "\x08" not in formatted  # the template is a raw string, so the script's regexes survive
        assert scripts.count("<script>var x = 1;</script>") == 3 and formatted.index(scripts) < formatted.index("const KIT")
        (saved / "lib" / LIBRARIES[2]).write_text('var y = "<SCRIPT>";')
        try:
            libraries(saved / "lib")
            raise AssertionError("a library that holds a script tag must be refused")
        except SystemExit:
            pass

    # The paper's appendix gives the guide word for word
    words = lambda text: re.sub(r"\s+", " ", text).strip()
    tex = (Path(__file__).resolve().parent.parent / "main.tex").read_text(encoding="utf-8")
    quote = tex.split(r"\begin{quote}\small", 1)[1].split(r"\end{quote}", 1)[0]
    quote = re.sub(r"\\textbf\{([^}]*)\}", r"\1", re.sub(r"\\(?:begin|end)\{itemize\}|\\item", " ", quote))
    assert words(quote.replace("``", "“").replace("''", "”")) == words(html.unescape(re.sub(r"<[^>]+>", "", GUIDE))), "the appendix and GUIDE differ"
    print("self-test passed")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
