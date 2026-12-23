#!/usr/bin/env python3
"""Replay the app's read of a finished agent turn on recorded finishes.

The app reads a finished turn in AssistantFollowing.assess, and AppNoticeService.read decides whether the
finish reaches the developer. This script does the same outside the app. It rebuilds the read's input from a
finish record, sends the app's own instructions to a pinned model through the Claude Code command line, reads
the answer as the app does, and applies each policy the paper compares. Finish records are JSON lines, one per
finish, described in README.md.

    python3 study/replay.py --self-test               # offline, no model call
    python3 study/replay.py FINISHES --input-only     # print each rebuilt input, no model call
    python3 study/replay.py FINISHES --model MODEL --instructions SHA256 [--effort LEVEL] [--runs N] [--first-run N] > READS

--instructions is the hash the app keeps on each read. The replay sends the text that has it, the source's or the
paper's (read-instructions.txt), and stops when neither does, or when any line of the app's code that this file copies
has changed (MIRRORED).
"""

import argparse
import atexit
import functools
import hashlib
import json
import os
import re
import shutil
import signal
import subprocess
import sys
import tempfile
import time
import unicodedata
from pathlib import Path

REPOSITORY = Path(__file__).resolve().parents[2]
APP = "backend/app-work/src/main/java/io/github/shiftinglabs/shifting/app/"
AGENT = "backend/agent-core/src/main/java/io/github/shiftinglabs/shifting/agent/core/"
FOLLOWING = APP + "assistant/AssistantFollowing.java"
NOTICES = APP + "notices/AppNoticeService.java"
CONTEXT = "backend/app-base/src/main/java/io/github/shiftinglabs/shifting/app/utils/ContextText.java"
CALL = "backend/app-base/src/main/java/io/github/shiftinglabs/shifting/app/service/ai/TextOnlyHelper.java"
PAPER = Path(__file__).with_name("read-instructions.txt")  # the text of every read in the paper, which prints its hash

EVIDENCE_CHARACTERS = 24_000
PAGE_EVENTS, PAGE_BYTES = 1000, 2 * 1024 * 1024  # the one page of the task's log the read draws on
LIMIT, TRIES = 300, 2  # the seconds assess() gives a read, and how often it asks for a valid answer
POLICIES = ("every", "no_model", "full")
ATTENTION = ("NONE", "DECISION", "RISK", "REQUESTED_NOTIFICATION", "TELL")
NEXT_STEP = ("NONE", "SAFE_CONTINUE")
HAND_BACK = ("NONE", "PUSH", "CLOSE", "OTHER")
# No policy's call on a question, or on delivered work, depends on a read: neither is read. ponytail: the app also reads
# delivered work, to summarize it; add it here if the summaries are ever studied.
UNREAD = ("question", "delivered")

# The app's code this file copies, line by line. The replay refuses to run when one of them is gone.
MIRRORED = {
    AGENT + "impl/FileTaskLogStore.java": [
        "private static final int HISTORY_MAX_EVENTS = 1000;",
        "private static final int HISTORY_MAX_BYTES = AgentEventEnvelope.MAX_SERIALIZED_BYTES;",
        "while (events.size() < HISTORY_MAX_EVENTS && (after.isPresent() ? end < completeEnd : start > 0)) {",
        "if (bytes + record.byteSize() > HISTORY_MAX_BYTES) {",
        "return toIntExact(end - start - 1);",
    ],
    AGENT + "AgentEventEnvelope.java": ["public static final int MAX_SERIALIZED_BYTES = 2 * 1024 * 1024;"],
    FOLLOWING: [
        "AgentHistoryPage history = logs.readHistory(taskId, OptionalLong.empty(), OptionalLong.empty());",
        "private static final int EVIDENCE_CHARACTERS = 24_000;",
        r'"User request or activated rule: " + clip(job.context(), 4000) + "\nApp facts: " + job.sourceLine() + "\nCard state: " + job.report().state()',
        r'.map(pr -> "\nPull request facts (as last synced): " + pullRequestFacts(pr) + since(job, pr)).orElse("");',
        "+ pullRequest + asked",
        r'+ "\nRule actions already recorded (bounded): " + clip(resultReport(job).ruleActions().toString(), 8000)',
        r'+ "\nRetained evidence (bounded, not a complete transcript):\n" + evidence.text();',
        "AssistantRead.Input input = new AssistantRead.Input(sha256(prompt), sha256(evidence.text()), evidence.lastEvent());",
        "return Hashing.sha256().hashString(text, UTF_8).toString();",
        "OptionalLong newest = history.events().isEmpty() ? OptionalLong.empty() : OptionalLong.of(history.events().getLast().sequence());",
        'INSTRUCTIONS, "The Assistant could not read the result", BACKGROUND_RUNTIME);',
        "return first.answer().isPresent() ? first : tryRead(job, lane, model, effort, prompt, input);",
        "report = report.delivered(ruleReview ? AssistantReport.Delivery.INTERRUPT : unread ? AssistantReport.Delivery.ANNOUNCE : AssistantReport.Delivery.PASSIVE,",
        "Interpretation answer = mapper.readValue(unfence(answered), Interpretation.class);",
        'case AgentEventPayload.UserMessage message -> "User: " + clip(message.words(), 2500);',
        'case AgentEventPayload.AssistantMessage message -> "Agent: " + clip(message.text(), 4000);',
        'case AgentEventPayload.DevelopmentResult result -> "Readiness report: " + result;',
        'case AgentEventPayload.CommandActivity command -> "Command: " + clip(String.join(" ", command.argv()), 500) + " · " + command.state()',
        '+ command.exitCode().map(code -> " · exit " + code).orElse("");',
        'case AgentEventPayload.ApprovalResolved resolved -> "Approval: " + resolved.outcome() + " · " + ruleActions(resolved);',
        'case AgentEventPayload.Lifecycle lifecycle -> "Lifecycle: " + lifecycle.phase() + " · " + clip(lifecycle.message(), 500);',
        "if (text.length() + line.length() > EVIDENCE_CHARACTERS) {",
        r'text.insert(0, "[event " + event.sequence() + "] " + line + "\n");',
        'return new Evidence(text.isEmpty() ? "No retained evidence was available." : text.toString(), newest);',
        'String merges = pr.mergeable() == null ? "mergeability unknown" : pr.mergeable() ? "merges cleanly" : "conflicts with its base";',
        'String checks = pr.ciStatus() == null ? "checks unknown" : switch (pr.ciStatus()) {',
        'case PASSING -> "checks pass";',
        'case FAILING -> "checks fail";',
        'case PENDING -> "checks running";',
        'case NONE -> "no checks";',
        'String review = "changes_requested".equalsIgnoreCase(pr.reviewDecision()) ? "changes requested"',
        ': "approved".equalsIgnoreCase(pr.reviewDecision()) ? "approved"',
        ': pr.requestedReviewers().isEmpty() ? "no review requested"',
        ': "waiting on " + pr.requestedReviewers().size() + (pr.requestedReviewers().size() == 1 ? " requested reviewer: " : " requested reviewers: ")',
        '+ String.join(", ", pr.requestedReviewers());',
        'return pr.repo() + "#" + pr.number() + ": " + String.join(", ", state, merges, checks, review);',
        "boolean interrupt = !job.requested() && (answer.attention() == Attention.DECISION || answer.attention() == Attention.RISK || handBack != HandBack.NONE",
        "|| job.conversationId().isEmpty() && answer.attention() == Attention.REQUESTED_NOTIFICATION);",
        'checkText(summary, "summary", 4000);',
        'checkText(reason, "reason", 500);',
        "requireNonNull(nextStep, \"nextStep is null\");",
        "handBack = requireNonNullElse(handBack, HandBack.NONE);",
        "private record Interpretation(String summary, List<String> options, Attention attention, String reason, NextStep nextStep, HandBack handBack, List<String> checked,",
        "private enum NextStep { NONE, SAFE_CONTINUE }",
    ],
    CALL: ["public static final Duration BACKGROUND_RUNTIME = Duration.ofMinutes(5);"],
    "backend/core/src/main/java/io/github/shiftinglabs/shifting/core/domain/AssistantRead.java": [
        "public enum Attention { NONE, DECISION, RISK, REQUESTED_NOTIFICATION, TELL }", "public enum HandBack { NONE, PUSH, CLOSE, OTHER }"],
    AGENT + "AgentEventPayload.java": ["record DevelopmentResult(boolean readyForDelivery, Optional<String> message)"],
    "backend/core/src/main/java/io/github/shiftinglabs/shifting/core/domain/AssistantRuleAction.java": [
        "public record AssistantRuleAction(String ruleId, String ruleName, long ruleVersion, String outcome, String detail)"],
    NOTICES: [
        "boolean delivered = notice.delivery() == AssistantReport.Delivery.ANNOUNCE;",
        "Optional<String> told = delivered || !notice.id().startsWith(FINISHED_NOTICE) ? Optional.empty() : told(notice);",
        "return Optional.of(assessed.delivered(AssistantReport.Delivery.ANNOUNCE, notice.deliveryReason()));",
        "if (open && report.delivery() == AssistantReport.Delivery.INTERRUPT && notice.reviewId().isEmpty() && notice.turnId().isPresent()) {",
        "return Optional.of(told.map(why -> assessed.delivered(AssistantReport.Delivery.ANNOUNCE, why)).orElse(assessed));",
        ": assistant.permissions().quietFinishes() ? Optional.empty() : Optional.of(QUIET_FINISHES_OFF);",
    ],
    CONTEXT: [
        "return ellipsize(oneLine(text), maximumLength);",
        'return text.length() <= maximumLength ? text : cut(text, maximumLength - 1).stripTrailing() + "…";',
        "boolean splitsPair = maximumLength > 0 && Character.isSurrogatePair(text.charAt(maximumLength - 1), text.charAt(maximumLength));",
        'return text.startsWith("```") && text.endsWith("```") && newline > 0 && newline < text.length() - 3',
        '? text.substring(newline + 1, text.length() - 3).strip() : text;',
        'return text.strip().replaceAll("\\\\s+", " ");',
    ],
}


def changed(root=REPOSITORY):
    """The mirrored lines of the app's code that are no longer in it, as "file: line"."""
    gone = []
    for name, lines in MIRRORED.items():
        source = (root / name).read_text(encoding="utf-8")
        gone += [f"{name}: {line}" for line in lines if line not in source]
    return gone


# Java's text, as the app measures and trims it

def java_space(char):
    """Character.isWhitespace: separators other than the no-break spaces, and the ASCII controls it names."""
    if "\t" <= char <= "\r" or "\x1c" <= char <= "\x1f":
        return True
    return unicodedata.category(char) in ("Zs", "Zl", "Zp") and char not in "   "


def strip(text):
    """String.strip."""
    start, end = 0, len(text)
    while start < end and java_space(text[start]):
        start += 1
    while end > start and java_space(text[end - 1]):
        end -= 1
    return text[start:end]


def strip_trailing(text):
    """String.stripTrailing."""
    end = len(text)
    while end and java_space(text[end - 1]):
        end -= 1
    return text[:end]


def blank(text):
    """String.isBlank."""
    return all(java_space(char) for char in text)


def length(text):
    """String.length: UTF-16 units, so a character outside the Basic Multilingual Plane counts twice."""
    return sum(2 if ord(char) > 0xFFFF else 1 for char in text)


def cut(text, most):
    """ContextText.cut: the first `most` UTF-16 units, one fewer where the cut would split a surrogate pair."""
    taken, used = 0, 0
    for char in text:
        width = 2 if ord(char) > 0xFFFF else 1
        if used + width > most:
            break
        used += width
        taken += 1
    return text[:taken]


def one_line(text):
    """ContextText.oneLine: Java's \\s is ASCII whitespace only."""
    return re.sub(r"[ \t\n\x0b\f\r]+", " ", strip(text))


def clip(text, most):
    """ContextText.clip: the text as one line, cut to `most` units with an ellipsis that counts toward them."""
    line = one_line(text)
    return line if length(line) <= most else strip_trailing(cut(line, most - 1)) + "…"


def unfence(answer):
    """ContextText.unfence: a whole answer in a Markdown code fence, without the fence."""
    text = strip(answer)
    newline = text.find("\n")
    if text.startswith("```") and text.endswith("```") and 0 < newline < length(text) - 3:
        return strip(text[newline + 1:len(text) - 3])
    return text


def optional(value):
    """Optional.toString."""
    return "Optional.empty" if value is None else f"Optional[{value}]"


def rule_actions(actions):
    """List<AssistantRuleAction>.toString, each action a dict of the record's fields."""
    return "[" + ", ".join(f"AssistantRuleAction[ruleId={one['ruleId']}, ruleName={one['ruleName']}, ruleVersion={one['ruleVersion']}, "
                           f"outcome={one['outcome']}, detail={one['detail']}]" for one in actions) + "]"


# The read's input

def constants(source):
    """The read's instructions and the request an inbox read answers, from AssistantFollowing's source."""
    head = re.search(r'\bINSTRUCTIONS = """[ \t]*\n', source)
    body = source[head.end():source.index('"""', head.end())]
    judge = re.search(r'\bJUDGE = "([^"\\]*)";', source)
    if "\\" in body or not judge:
        raise ValueError("the instructions hold an escape, or JUDGE is not a plain string: read them by hand")
    lines = body.split("\n")  # the last one holds the closing delimiter's indentation, which counts (JLS 3.10.6)
    indent = min(len(line) - len(line.lstrip(" \t")) for line in [*filter(str.strip, lines[:-1]), lines[-1]])
    return "\n".join(line[indent:].rstrip(" \t") for line in lines), judge.group(1)


def event_line(event):
    """One event as evidence() writes it, or "" for a kind the read leaves out."""
    kind = event["type"]
    if kind == "user":
        return "User: " + clip(event["words"], 2500)
    if kind == "agent":
        return "Agent: " + clip(event["text"], 4000)
    if kind == "readiness":
        return f"Readiness report: DevelopmentResult[readyForDelivery={str(event['ready']).lower()}, message={optional(event.get('message'))}]"
    if kind == "command":
        code = event.get("exit")
        return "Command: " + clip(" ".join(event["argv"]), 500) + " · " + event["state"] + ("" if code is None else f" · exit {code}")
    if kind == "approval":
        return "Approval: " + event["outcome"] + " · " + rule_actions(event.get("rules", []))
    if kind == "lifecycle":
        return "Lifecycle: " + event["phase"] + " · " + clip(event["message"], 500)
    return ""


def page(events):
    """The newest page of the task's log, as the read gets it (FileTaskLogStore.readHistory): at most 1,000 events
    and 2 MiB, counting every event, also those the read leaves out. An event without `bytes` counts none."""
    taken, used = 0, 0
    for event in reversed(events):
        if taken == PAGE_EVENTS or used + event.get("bytes", 0) > PAGE_BYTES:
            break
        taken += 1
        used += event.get("bytes", 0)
    return events[len(events) - taken:]


def evidence(events):
    """AssistantFollowing.evidence: of the page, the newest events that fit, oldest first, each with its number."""
    text = ""
    for event in reversed(page(events)):
        line = event_line(event)
        if line:
            if length(text) + length(line) > EVIDENCE_CHARACTERS:
                break
            text = f"[event {event['seq']}] {line}\n" + text
    return text or "No retained evidence was available."


def pull_request_facts(pr):
    """AssistantFollowing.pullRequestFacts. The record gives the state at the finish; what cannot be rebuilt for that
    time is null and reads as unknown, as the app says of mergeability and checks. ponytail: "reviewers unknown" is
    the replay's own words; the app always knows its reviewers."""
    merges = "mergeability unknown" if pr.get("mergeable") is None else "merges cleanly" if pr["mergeable"] else "conflicts with its base"
    checks = {None: "checks unknown", "PASSING": "checks pass", "FAILING": "checks fail", "PENDING": "checks running", "NONE": "no checks"}[pr.get("checks")]
    decision, asked = (pr.get("review") or "").lower(), pr.get("requested_reviewers")
    review = ("changes requested" if decision == "changes_requested" else "approved" if decision == "approved" else "reviewers unknown" if asked is None
              else "no review requested" if not asked else f"waiting on {len(asked)} requested reviewer{'' if len(asked) == 1 else 's'}: {', '.join(asked)}")
    return f"{pr['repo']}#{pr['number']}: " + ", ".join((pr["state"], merges, checks, review))


def sha256(text):
    """Guava's sha256 of a Java string's UTF-8, which turns a lone surrogate into "?" as this does."""
    return hashlib.sha256(text.encode("utf-8", "replace")).hexdigest()


def given(finish, judge):
    """What the read is given, as the app keeps it on each read (AssistantRead.Input): the hashes of the whole prompt and of
    its evidence, and the newest event of the page the evidence draws on."""
    drawn = page(finish["events"])
    return {"prompt": sha256(read_input(finish, judge)), "evidence": sha256(evidence(finish["events"])), "lastEvent": drawn[-1]["seq"] if drawn else None}


def read_input(finish, judge):
    """AssistantFollowing.assess's prompt for an inbox read of a development turn, as the turn ends: no one has acted on its
    pull request since, and no question about it waits, so the two parts the app adds for those are empty."""
    pr = finish.get("pull_request")
    return ("User request or activated rule: " + clip(finish.get("context") or judge, 4000) + "\nApp facts: " + finish["line"]
            + "\nCard state: " + finish.get("state", "RESULT_READY")
            + ("\nPull request facts (as last synced): " + pull_request_facts(pr) if pr else "")
            + "\nRule actions already recorded (bounded): " + clip(rule_actions(finish.get("rule_actions", [])), 8000)
            + "\nRetained evidence (bounded, not a complete transcript):\n" + evidence(finish["events"]))


# The answer and the decision

def text(value):
    """A JSON value as Jackson reads it into a String: text, or a number or true/false as text; None where it fails."""
    if isinstance(value, str):
        return value
    if isinstance(value, (bool, int, float)):
        return json.dumps(value)  # ponytail: Jackson keeps the number as written; only blankness and length matter here
    return None


def constant(value, names):
    """A JSON value as Jackson reads it into one of an enum's `names`: the name, trimmed as String.trim does, or its
    index, as a number or as digits; None where Jackson fails, as on an empty string or an unknown name."""
    if isinstance(value, int) and not isinstance(value, bool):
        return names[value] if 0 <= value < len(names) else None
    if not isinstance(value, str):
        return None
    name = value.strip("".join(map(chr, range(33))))
    if name in names:
        return name
    if name[:1] in tuple("0123456789") and not (name[0] == "0" and len(name) > 1) and name.isascii() and name.isdigit():
        return names[int(name)] if int(name) < len(names) else None
    return None


def strings(value):
    """Whether Jackson reads a JSON value into a List<String>: null, or an array of text, numbers, true/false or nulls."""
    return value is None or isinstance(value, list) and all(item is None or text(item) is not None for item in value)


def interpret(answered):
    """The answer as the app reads it into Interpretation, or None where the app finds it unreadable."""
    try:
        value, _ = json.JSONDecoder().raw_decode(unfence(answered))  # Jackson reads the first value and ignores what follows
    except ValueError:
        return None
    if not isinstance(value, dict):
        return None
    summary, reason = text(value.get("summary")), text(value.get("reason"))
    attention, step = constant(value.get("attention"), ATTENTION), constant(value.get("nextStep"), NEXT_STEP)
    hand = "NONE" if value.get("handBack") is None else constant(value["handBack"], HAND_BACK)
    if None in (summary, reason, attention, step, hand) or not all(strings(value.get(name)) for name in ("options", "checked", "notChecked")):
        return None
    if blank(summary) or blank(reason) or length(summary) > 4000 or length(reason) > 500:
        return None
    return {"attention": attention, "handBack": hand, "nextStep": step}


def delivery(answer):
    """What an inbox read of a turn found (AssistantFollowing.finish): INTERRUPT when the developer is needed, ANNOUNCE when
    no try gave a valid answer, else PASSIVE."""
    if answer is None:
        return "ANNOUNCE"
    needed = answer["attention"] in ("DECISION", "RISK", "REQUESTED_NOTIFICATION") or answer["handBack"] != "NONE"
    return "INTERRUPT" if needed else "PASSIVE"


def decisions(kind, read):
    """Each policy's call on a finish of an open task (AppNoticeService.read), given the read's delivery or None.
    every: quiet finishes off, so every finish tells the developer once and a flagged one asks them; no_model: only
    delivered work and questions; full: the app's default, with the read."""
    if kind == "question":
        return dict.fromkeys(POLICIES, "INTERRUPT")
    if kind == "delivered":
        return dict.fromkeys(POLICIES, "ANNOUNCE")
    return {"every": "INTERRUPT" if read == "INTERRUPT" else "ANNOUNCE", "no_model": "PASSIVE", "full": read or "PASSIVE"}


# The model call

@functools.cache
def folder():
    """The empty folder every read of this run runs in. Claude Code's system prompt names its folder, so one folder
    for all keeps that prompt the same and lets each read take it from the cache instead of writing it again."""
    made = tempfile.mkdtemp(prefix="replay-reads-")
    atexit.register(shutil.rmtree, made, True)
    return made


def ask(prompt, instructions, model, effort=None, program="claude", limit=LIMIT):
    """One read through the Claude Code command line, with the session options the app gives a read: no tools, no
    settings or servers of the person's, no slash commands and no child agents, in an empty folder. Unlike the app's
    call, it saves no session and has no host server. Returns (answer or None, details)."""
    argv = [shutil.which(program) or program, "--print", "--output-format", "json", "--model", model,
            *(["--effort", "xhigh" if effort.lower() == "extra" else effort.lower()] if effort else []),
            "--strict-mcp-config", "--mcp-config", '{"mcpServers":{}}', "--setting-sources=", "--tools=", "--disable-slash-commands",
            "--disallowedTools", "Agent,Task,Skill,Workflow,SendMessage", "--no-session-persistence", "--append-system-prompt", instructions]
    # A command line started from inside an agent session would join that session.
    env = {name: value for name, value in os.environ.items() if not name.startswith("CLAUDE_CODE_") and name != "CLAUDECODE"}
    where = folder()
    if os.listdir(where):
        sys.exit(f"A read left files in {where}, which every read needs empty")
    started = time.monotonic()
    one = subprocess.Popen(argv, cwd=where, env=env, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, start_new_session=True)
    try:
        printed, said = one.communicate(prompt, timeout=limit)
    except subprocess.TimeoutExpired:
        stop(one.pid)
        one.communicate()
        printed, said = "", f"no answer within {limit} seconds"
    finally:
        stop(one.pid)  # what it left running in the background
    details = {"seconds": round(time.monotonic() - started, 1)}
    try:
        answer = json.loads(printed)
    except ValueError:
        return None, {**details, "error": (said or printed).strip()[-500:] or f"exit code {one.returncode}"}
    if not isinstance(answer, dict) or answer.get("is_error") or not isinstance(answer.get("result"), str):
        return None, {**details, "error": str(answer.get("result") if isinstance(answer, dict) else answer)[-500:]}
    return answer["result"], {**details, "usage": answer.get("usage"), "models": sorted(answer.get("modelUsage") or {})}


def stop(group):
    """Stop a process and all it started; it leads its own group, as it was started in a session of its own."""
    try:
        os.killpg(group, signal.SIGKILL)
    except (ProcessLookupError, PermissionError):  # macOS says no where all of it has already ended
        pass


def replay(finish, run, instructions, judge, model, effort, program="claude", hashed=None):
    """One run of one finish: the read, as the app would keep it, and each policy's decision."""
    out = {"id": finish["id"], "run": run, "model": model, "effort": effort, "instructions": hashed, "input": given(finish, judge)}
    if finish["kind"] in UNREAD:
        return {**out, "outcome": "NOT_READ", "read": None, "decisions": decisions(finish["kind"], None)}
    answer = None
    for _ in range(TRIES):
        if answer is None:
            answered, details = ask(read_input(finish, judge), instructions, model, effort, program)
            answer = None if answered is None else interpret(answered)
    outcome = "FAILED" if answered is None else "UNREADABLE" if answer is None else "ANSWERED"
    read = delivery(answer)
    return {**out, **details, "outcome": outcome, **(answer or {}), "answer": answered, "read": read, "decisions": decisions(finish["kind"], read)}


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("finishes", nargs="?", help="a file of finish records, one JSON object a line")
    parser.add_argument("--model", help="the pinned model, as the agent command line names it")
    parser.add_argument("--effort", help="the read's effort, as the app passes it")
    parser.add_argument("--instructions", help="the SHA-256 of the frozen instructions, as the app keeps it on each read")
    parser.add_argument("--runs", type=int, default=1, help="reads of each finish, for the read's stability")
    parser.add_argument("--first-run", type=int, default=1, help="the first run's number, as for the sampled items' later runs")
    parser.add_argument("--program", default="claude", help="the Claude Code command")
    parser.add_argument("--input-only", action="store_true", help="print each finish's rebuilt input and call no model")
    parser.add_argument("--self-test", action="store_true", help="check this file offline")
    args = parser.parse_args(argv)
    if args.self_test:
        return self_test()
    if not args.finishes:
        parser.error("name a file of finish records")
    gone = changed()
    if gone:
        sys.exit("The app's read changed since this file copied it; update replay.py:\n" + "\n".join(gone))
    instructions, judge = constants((REPOSITORY / FOLLOWING).read_text(encoding="utf-8"))
    known = {sha256(text): text for text in (instructions, PAPER.read_text(encoding="utf-8"))}
    finishes = [json.loads(line) for line in Path(args.finishes).read_text(encoding="utf-8").splitlines() if line.strip()]
    if args.input_only:
        for finish in finishes:
            print(f"=== {finish['id']} ({finish['kind']})\n{read_input(finish, judge)}")
        return 0
    if not args.model or args.instructions not in known:
        sys.exit("Name the model, and the frozen instructions' hash: the source's and the paper's are " + " and ".join(known))
    for finish in finishes:
        for run in range(args.first_run, args.first_run + args.runs):
            print(json.dumps(replay(finish, run, known[args.instructions], judge, args.model, args.effort, args.program, args.instructions), ensure_ascii=False), flush=True)
    return 0


def self_test():
    # Java's text rules
    assert strip("  a  ") == "a  " and blank(" \t ") and not blank(" ")
    assert clip("  a \n\t b  ", 10) == "a b" and clip("a  b", 10) == "a  b"
    assert clip("abcdef", 4) == "abc…" and clip("ab  cdef", 4) == "ab…"
    assert length("😀") == 2 and cut("a😀b", 2) == "a" and clip("a😀bcd", 3) == "a…" and clip("😀😀", 4) == "😀😀"
    assert unfence("```json\n{\"a\": 1}\n```") == '{"a": 1}' and unfence("```{}```") == "```{}```"
    assert optional(None) == "Optional.empty" and optional("x") == "Optional[x]"
    action = {"ruleId": "r1", "ruleName": "Tests", "ruleVersion": 2, "outcome": "ALLOWED", "detail": "Permission request a1"}
    assert rule_actions([]) == "[]"
    assert rule_actions([action]) == "[AssistantRuleAction[ruleId=r1, ruleName=Tests, ruleVersion=2, outcome=ALLOWED, detail=Permission request a1]]"

    # A text block as javac reads it
    source = 'x\n    static final String INSTRUCTIONS = """\n            One  \n\n              two\n            """;\n    static final String JUDGE = "Say it.";\n'
    assert constants(source) == ("One\n\n  two\n", "Say it.")

    # Evidence: newest first until the budget is spent, written oldest first
    events = [{"seq": 1, "type": "user", "words": "Fix the parser"}, {"seq": 2, "type": "usage"},
              {"seq": 3, "type": "command", "argv": ["mvn", "test"], "state": "COMPLETED", "exit": 0},
              {"seq": 4, "type": "readiness", "ready": False, "message": "Done, not pushed"},
              {"seq": 5, "type": "approval", "outcome": "ALLOWED", "rules": [action]},
              {"seq": 6, "type": "lifecycle", "phase": "TURN_COMPLETED", "message": "ok"}, {"seq": 7, "type": "agent", "text": "All tests pass."}]
    assert evidence(events) == ("[event 1] User: Fix the parser\n[event 3] Command: mvn test · COMPLETED · exit 0\n"
                                "[event 4] Readiness report: DevelopmentResult[readyForDelivery=false, message=Optional[Done, not pushed]]\n"
                                f"[event 5] Approval: ALLOWED · {rule_actions([action])}\n[event 6] Lifecycle: TURN_COMPLETED · ok\n[event 7] Agent: All tests pass.\n")
    assert evidence([]) == "No retained evidence was available."
    long = [{"seq": n, "type": "agent", "text": "x" * 4000} for n in range(1, 8)]
    kept = evidence(long)
    assert kept.startswith("[event 3] ") and kept.count("[event") == 5  # 5 x 4,018 + 4,007 would pass 24,000
    heavy = [{"seq": n, "type": "user", "words": f"m{n}", "bytes": 700_000} for n in range(1, 5)]
    assert evidence(heavy) == "[event 3] User: m3\n[event 4] User: m4\n"  # a third would pass 2 MiB
    many = [{"seq": n, "type": "usage", "bytes": 10} for n in range(1, 1001)] + [{"seq": 1001, "type": "user", "words": "late", "bytes": 10}]
    assert page([{"seq": 0, "type": "user", "words": "early", "bytes": 10}] + many)[0]["seq"] == 2 and "early" not in evidence([{"seq": 0, "type": "user", "words": "early"}] + many)

    # The prompt
    pr = {"repo": "o/r", "number": 7, "state": "open", "mergeable": None, "checks": None, "review": None, "requested_reviewers": ["riley"]}
    assert pull_request_facts(pr) == "o/r#7: open, mergeability unknown, checks unknown, waiting on 1 requested reviewer: riley"
    assert pull_request_facts({**pr, "requested_reviewers": ["riley", "sam"]}).endswith("waiting on 2 requested reviewers: riley, sam")
    assert pull_request_facts({**pr, "requested_reviewers": []}).endswith("no review requested")
    assert pull_request_facts({**pr, "mergeable": True, "checks": "PASSING", "requested_reviewers": None}) == "o/r#7: open, merges cleanly, checks pass, reviewers unknown"
    assert pull_request_facts({**pr, "review": "APPROVED", "requested_reviewers": []}).endswith("approved")
    finish = {"id": "A:t1", "kind": "other", "line": "Finished: parser fix", "events": events[:1], "pull_request": pr}
    assert read_input(finish, "Say it.") == ("User request or activated rule: Say it.\nApp facts: Finished: parser fix\nCard state: RESULT_READY\n"
                                             "Pull request facts (as last synced): o/r#7: open, mergeability unknown, checks unknown, waiting on 1 requested reviewer: riley\n"
                                             "Rule actions already recorded (bounded): []\nRetained evidence (bounded, not a complete transcript):\n"
                                             "[event 1] User: Fix the parser\n")
    assert "Pull request facts" not in read_input({**finish, "pull_request": None}, "Say it.")
    assert sha256("abc") == "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad" and sha256("\ud800") == sha256("?")
    assert given({**finish, "events": []}, "Say it.")["lastEvent"] is None

    # Reading the answer
    good = {"summary": "Fixed.", "options": [], "attention": "DECISION", "reason": "Needs a push.", "nextStep": "NONE", "handBack": "PUSH", "checked": [], "notChecked": []}
    assert interpret("```json\n" + json.dumps(good) + "\n```") == {"attention": "DECISION", "handBack": "PUSH", "nextStep": "NONE"}
    assert interpret(json.dumps(good) + " and some words after") is not None
    assert interpret(json.dumps({**good, "handBack": None, "extra": 1}))["handBack"] == "NONE"
    for broken in ({**good, "attention": "decision"}, {**good, "reason": "x" * 501}, {**good, "summary": " "}, {**good, "nextStep": None},
                   {**good, "options": "one"}, {k: v for k, v in good.items() if k != "reason"}):
        assert interpret(json.dumps(broken)) is None, broken
    assert interpret("Here it is: {}") is None and interpret("[]") is None
    assert interpret(json.dumps({**good, "summary": "😀" * 2000})) is not None and interpret(json.dumps({**good, "summary": "😀" * 2001})) is None
    # Jackson's reading of each field's type, as the app's Interpretation record declares it
    for broken in ({**good, "checked": [{"check": "Unit tests", "result": "pass"}]}, {**good, "options": [["a"]]}, {**good, "handBack": ""},
                   {**good, "attention": "01"}, {**good, "attention": 5}, {**good, "attention": True}, {**good, "attention": " "}, {**good, "summary": None}):
        assert interpret(json.dumps(broken)) is None, broken
    for loose, attention in ((" DECISION ", "DECISION"), (1, "DECISION"), ("1", "DECISION"), ("\tRISK\n", "RISK")):
        assert interpret(json.dumps({**good, "attention": loose}))["attention"] == attention, loose
    assert interpret(json.dumps({**good, "summary": 5, "checked": [1, None, "x"], "options": None})) is not None

    # The decisions
    calm = {"attention": "NONE", "handBack": "NONE"}
    assert delivery(None) == "ANNOUNCE" and delivery(calm) == "PASSIVE" and delivery({**calm, "handBack": "OTHER"}) == "INTERRUPT"
    assert all(delivery({**calm, "attention": name}) == "INTERRUPT" for name in ("DECISION", "RISK", "REQUESTED_NOTIFICATION"))
    assert decisions("other", "INTERRUPT") == {"every": "INTERRUPT", "no_model": "PASSIVE", "full": "INTERRUPT"}
    assert decisions("other", "PASSIVE") == {"every": "ANNOUNCE", "no_model": "PASSIVE", "full": "PASSIVE"}
    assert decisions("other", "ANNOUNCE") == {"every": "ANNOUNCE", "no_model": "PASSIVE", "full": "ANNOUNCE"}
    assert decisions("delivered", "INTERRUPT") == dict.fromkeys(POLICIES, "ANNOUNCE")
    assert decisions("question", None) == dict.fromkeys(POLICIES, "INTERRUPT")

    # The model call, through a stand-in command line that records what it was given
    with tempfile.TemporaryDirectory() as folder:
        seen = Path(folder) / "seen.json"
        stand_in = Path(folder) / "claude"
        stand_in.write_text("#!/usr/bin/env python3\nimport json, os, sys\n"
                            f"json.dump({{'argv': sys.argv[1:], 'stdin': sys.stdin.read(), 'cwd': os.getcwd(), 'env': sorted(os.environ)}}, open({str(seen)!r}, 'w'))\n"
                            "print(json.dumps({'is_error': False, 'result': " + repr(json.dumps(good)) + ", 'modelUsage': {'m1': {}}}))\n")
        stand_in.chmod(0o755)
        before = os.environ.get("CLAUDE_CODE_ENTRYPOINT")
        os.environ["CLAUDE_CODE_ENTRYPOINT"] = "test"
        try:
            out = replay({**finish, "kind": "other"}, 2, "Be brief.", "Say it.", "m1", "Extra", str(stand_in), "h")
        finally:
            if before is None:
                del os.environ["CLAUDE_CODE_ENTRYPOINT"]
            else:
                os.environ["CLAUDE_CODE_ENTRYPOINT"] = before
        call = json.loads(seen.read_text())
        assert call["stdin"] == read_input(finish, "Say it.") and "replay-reads-" in call["cwd"] and "CLAUDE_CODE_ENTRYPOINT" not in call["env"]
        replay({**finish, "kind": "other"}, 3, "Be brief.", "Say it.", "m1", "Extra", str(stand_in), "h")
        assert json.loads(seen.read_text())["cwd"] == call["cwd"] and not os.listdir(call["cwd"])  # one empty folder for every read
        assert call["argv"][call["argv"].index("--effort") + 1] == "xhigh" and call["argv"][-2:] == ["--append-system-prompt", "Be brief."]
        assert {"--tools=", "--setting-sources=", "--no-session-persistence", "--strict-mcp-config"} <= set(call["argv"])
        assert out["outcome"] == "ANSWERED" and out["read"] == "INTERRUPT" and out["decisions"]["full"] == "INTERRUPT" and out["models"] == ["m1"]
        assert out["input"] == {"prompt": sha256(call["stdin"]), "evidence": sha256("[event 1] User: Fix the parser\n"), "lastEvent": 1}
        failing = Path(folder) / "failing"
        failing.write_text(f"#!/bin/sh\necho x >> {folder}/tries\necho 'not signed in' >&2\nexit 1\n")
        failing.chmod(0o755)
        out = replay(finish, 1, "Be brief.", "Say it.", "m1", None, str(failing), "h")
        assert out["outcome"] == "FAILED" and "not signed in" in out["error"] and out["decisions"]["full"] == "ANNOUNCE"
        assert (Path(folder) / "tries").read_text().count("x") == TRIES
    assert replay({**finish, "kind": "question"}, 1, "", "", "m1", None)["outcome"] == "NOT_READ"
    unread = replay({**finish, "kind": "delivered"}, 1, "", "", "m1", None)
    assert unread["outcome"] == "NOT_READ" and unread["decisions"] == dict.fromkeys(POLICIES, "ANNOUNCE")

    assert sha256(PAPER.read_text(encoding="utf-8")) == "ec468d767aff4b38176007782348a96af45181860762ff576b814ad0d75ba51f"

    # The app's code still says what this file copies
    if (REPOSITORY / FOLLOWING).is_file():
        assert not changed(), changed()
        instructions, judge = constants((REPOSITORY / FOLLOWING).read_text(encoding="utf-8"))
        assert instructions.startswith("Explain the supplied task result") and instructions.endswith("unless every result was requested.\n")
        assert judge.startswith("Say what this finished turn delivered")
    print("self-test passed")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
