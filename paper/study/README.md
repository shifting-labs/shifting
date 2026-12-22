# The study's tools

The tools behind the paper's study, in Python. They run beside the app and never ship in it. They need Python 3.9 or
newer and the standard library only, except `aidev.py` and `people.py`, which read AIDev's Parquet tables with pyarrow.

- `aidev.py`: draws the agent events of public pull requests from AIDev, as finish records (set B).
- `people.py`: measures what people did on AIDev's pull requests: whether they came when an agent finished, and whether
  what they did before tells if they agree with the next step. It computes every number of the paper's results.
- `replay.py`: replays the app's read of a finish, and each policy's decision on it.
- `label_kit.py`: makes the labelers' pages, and the page on which they settle their differences.
- `analyze.py`: draws the sample to label, and computes the numbers of the label study.
- `app_finishes.py`: reads the finishes of the app's agent tasks from its database, as finish records (set A). The paper
  uses set B only; with set A, a developer can run the same replay and labels on their own tasks.

Each has a `--self-test` that runs offline. The commands below run from `paper/`. Their output holds the developer's
own task history and other people's pull requests: write it under `study/data/`, which Git ignores.

## Finish records

The tools pass finishes as JSON lines, one object for each finish:

| Field | What it holds |
| --- | --- |
| `id` | A unique name: `app:<turn id>`, `app:approval:<approval id>`, or `aidev:<owner>/<repo>#<number>:<event>`. |
| `set` | `A` for a finish after the freeze, `dev` for one before it, `B` for an AIDev event. |
| `kind` | `delivered`, `question` (a question, or a pause to ask approval) or `other`. |
| `line` | The card's line, which the read gets as App facts. |
| `context` | The request the read answers; an inbox read's own when left out. |
| `state` | The card's state; `RESULT_READY` when left out. |
| `pull_request` | `null`, or `repo`, `number`, `state`, `mergeable`, `checks`, `review` and `requested_reviewers` as they stood at the finish. A `null` field is not known. |
| `rule_actions` | Actions rules took, each with `ruleId`, `ruleName`, `ruleVersion`, `outcome` and `detail`. |
| `events` | The record up to the finish, oldest first, each with `seq` and `type`. |
| `agent` | Set A: the agent the app reads the finish through, its turn's own or else its task's; set B: AIDev's agent. |

The read uses six types of event: `user` (`words`), `agent` (`text`), `readiness` (`ready`, `message`),
`command` (`argv`, `state`, `exit`), `approval` (`outcome`, `rules`) and `lifecycle` (`phase`, `message`). It
leaves other types out, as the app does. An event's `bytes` is the size of its line in the app's log: the read
draws on the newest 1,000 events or 2 MiB of the log, counting every type.

## The app's finishes (set A)

```bash
python3 study/app_finishes.py --data DIR --repo OWNER/NAME --freeze TIME > study/data/app-finishes.jsonl
```

`DIR` is the app's data folder or a copy of it. The database opens read-only, and the file can read only the
columns `READABLE` names. A finish is a turn that completed, with the turns the app runs after it for the same
request, such as publishing its pull request; an agent's pause to ask approval is a finish too. A request whose last
turn failed, was stopped or still runs is no finish, as the app then shows a failure or nothing; nor is an approval a
rule answered as it was asked. A finish ends where the app settles the request's automation: the card waits for that
line, and the read sees it. Each record keeps the task's events up to the finish, the card's line, the pull request as
it stood then, and `live`: the app's own reads of that finish, oldest first. The line uses the title the card of the
app's first read showed; a finish the app did not read gets today's title, since the log notes a rename but not the
title. Whether the pull request merged cleanly, its checks and its reviews at that time are not kept by the app, so
they are unknown.

## Public pull requests (set B)

AIDev's v3 release is the curated set the paper describes. Fetch its tables at the release's commit, and v5's
timeline table at that release's commit, check them against the hashes in `aidev.sha256`, and give pyarrow an
environment of its own:

```bash
mkdir -p study/data/aidev/v3 study/data/aidev/v5 && cd study/data/aidev
for file in pull_request pr_comments pr_reviews pr_review_comments pr_commits pr_timeline issue related_issue repository user; do
  curl -fsSL -o "v3/$file.parquet" "https://huggingface.co/datasets/hao-li/AIDev/resolve/3ca0045773097b138b064550dfd6e72229f40bee/$file.parquet"
done
curl -fsSL -o v5/pr_timeline.parquet "https://huggingface.co/datasets/hao-li/AIDev/resolve/b37f9fd1613cfec55886105bb76721918d015dc7/pr_timeline.parquet"
shasum -a 256 -c ../../aidev.sha256 && cd ../../..
uv venv --python 3.13 study/data/venv && uv pip install --python study/data/venv/bin/python pyarrow==26.0.1
study/data/venv/bin/python study/aidev.py study/data/aidev --per-agent 60 --out study/data/aidev-pool.jsonl \
    --responses study/data/responses-B.jsonl
```

The pool takes the same number of pull requests from each agent, in one random order per agent that the seed fixes,
so a larger pool holds a smaller one and reads already made stay of use; `--exclude` leaves out the pull requests of
another file of records, such as the test pool when drawing practice items. An agent event is a
point where the agent finished a piece of work: opening the pull request delivered it, except for Copilot, which opens
its pull request as it starts work, so there its first "work finished" event delivered it, and its later ones are the
further events. For the other agents, comments by the agent's own account and its force pushes are further events.
Events less than ten minutes apart make one. Cursor's account counts for its force pushes only, since its comments
come from Cursor's code-review bot. AIDev keeps no time for a commit, so a commit is no event, and Codex, which has no
account of its own, has its opening only. Each record holds the thread up to the event, the agent's comments on files
as its own, and the pull request's state then: open, merged or closed; a draft or not, Copilot's being a draft until a
change says otherwise; and the reviews' decision, unknown when a review was dismissed, as the state it replaced is not
kept. Whether it merged cleanly and its checks are unknown. AIDev keeps a title, a description and each comment only
as last edited, and a rename without the old title: a record on a pull request renamed after its event says
`renamed_later`. The responses file gives, for each event,
the hours to the first response by a person, not a bot nor the agent, or to the cutoff when none came. The cutoff is
the start of July 30, 2025: v3's pull request table has no merges or closes after that evening, though its other
tables run a few days longer.

v3 keeps at most 30 items of each kind per pull request. Where it cut a timeline, the pull request's whole timeline
comes from v5 instead, up to the cutoff. A record whose thread is still cut, as when v5 lacks the pull request, says
`capped`.

A second pool is for the read alone: 400 of Copilot's later finishes in the half of the repositories that `people.py`
holds out.

```bash
study/data/venv/bin/python study/aidev.py study/data/aidev --later 400 --out study/data/aidev-later.jsonl \
    --exclude study/data/aidev-pool.jsonl study/data/aidev-practice.jsonl
```

They are on pull requests that were still open and whose record is whole and goes on for at least an hour. The
repositories take turns in a random order that the seed fixes, each giving one finish at random and at most two of a
pull request, so all 261 that have one take part and none gives more than two. The draw was fixed before any of these
finishes was read, and it writes nothing of what people did next. The file's SHA-256 is
`e2e0039396130075967e0e862a9ed6c7be718c7423ada959a0b1da1aa4934cda`.

## What people did

```bash
study/data/venv/bin/python study/people.py study/data/aidev --half development \
    --exclude study/data/aidev-pool.jsonl study/data/aidev-practice.jsonl > results/development.json
study/data/venv/bin/python study/people.py study/data/aidev --half held-out --models results/development.json \
    --pool study/data/aidev-pool.jsonl study/data/aidev-later.jsonl --reads study/data/reads-B.jsonl study/data/reads-later.jsonl \
    --figures figures > results/held-out.json
```

These numbers need no labels and no language model. A hash of each repository's id puts it in one of two halves. The analysis was
written on the development half, without the pull requests the read is replayed on; the paper reports the held-out half.
Pull requests whose record AIDev cut at 30 items of a kind are left out, since what people did later is missing from them
and would look like silence. Devin's stock notices, such as "Closing due to inactivity", end no work and are no finishes
here, and services that post from an ordinary account are no people. Each report holds:

- `came`: the share of finishes after which a person came within an hour, a day and a week, by agent and kind of finish,
  and what came first within the hour; `someone other than the author came` gives the same for the pull requests that a
  person opened, without what that person did;
- `around`: people's acts per 100 minutes around the end of Copilot's runs, while it works and after it stops; and the
  same for comments and reviews alone;
- `signs`: how well what is known at a finish tells whether a person comes within an hour, at Copilot's further finishes
  and at the first ones of Copilot and of Devin: the words, by a naive Bayes model and a logistic regression taught on
  the development half; a question mark in them; the hour and the weekday; how long the agent worked; and the record of
  the repository's finishes;
- `quiet`, `merge, approved`, `merge, a person opened it` and `merge, the agent opened it`, one for each kind of step that
  a tool could take without asking:
  - `all` and `outcomes`: how often people agreed with the step, and what became of the pull request instead;
  - `model`: the two numbers `a` and `b`, fitted on the development half, which turn the record before a step into the
    chance that people agree with it, `(a + agreed) / (a + b + seen)`; `fitted_here` holds this half's own;
  - `expected`: that chance against how often people agreed, in ten bins, and `gap`, how far apart the two are on average;
  - `rules`: what each rule for acting without asking would have done; and `on its own`, the same for a tool that, once
    it acts, hears only of the steps on which people did otherwise;
  - `bars`: how many agreements with nothing against them the model asks for before it expects at most one error in five,
    ten or twenty;
- `merge, approved, by approver`: the same, with the record of the one approver in place of the repository's;
- `read`, for each pool apart: what people did after the finishes that the replayed read flagged, and after those it left quiet;
- `checks`: the same numbers cut other ways: by whether a person had acted since the finish before, or shortly before it;
  after a run that failed; without the five repositories with the most steps; with seven days to merge; and for Copilot
  and for Devin alone. `timelines` says how well the order of the timelines' entries, by which a commit is placed before
  or after a step, agrees with the times of those that have one.

## Replay

```bash
python3 study/replay.py study/data/app-finishes.jsonl --input-only
python3 study/replay.py study/data/app-finishes.jsonl --model MODEL --instructions SHA256 > study/data/reads-A.jsonl
python3 study/replay.py study/data/sample-A.jsonl --model MODEL --instructions SHA256 --runs 2 --first-run 2 >> study/data/reads-A.jsonl
```

The paper's reads of public finishes, `reads-B.jsonl` of `aidev-pool.jsonl` and `reads-later.jsonl` of `aidev-later.jsonl`, are
one run each with `--model claude-opus-5-5 --effort Extra` and the instructions that the paper prints.

`--input-only` prints the input each read would get and calls no model. The first run reads every finish and sets the
groups; once the sample is drawn, two more runs read the sampled finishes again, for the read's stability (the sample
holds whole records). A replay writes one line for each run of
each finish: the read's `outcome` (`ANSWERED`, `UNREADABLE`, `FAILED`, or `NOT_READ`), its `attention`, `handBack`
and `nextStep`, the model's whole answer, `read` (`INTERRUPT` or `PASSIVE`), `input` (the SHA-256 of the prompt and of
its evidence, and the newest event of the page the evidence drew on, as the app keeps them on each read), and each
policy's decision (`ANNOUNCE`, `INTERRUPT` or `PASSIVE`):

- `every`: quiet finishes off. Every finish tells the developer once, and one the read flags asks them.
- `no_model`: only delivered work and questions reach the developer.
- `full`: the app's rule, which adds the finishes the read flags.

A question and delivered work are not read, since no policy's call on them depends on a read.

## How the replay stays the app's read

- It takes the read's instructions and the inbox request from the app's source, or the instructions of the paper's reads
  from `read-instructions.txt`. It sends the text whose SHA-256 is the hash given, which the app keeps on each read, and
  stops when neither has it.
- It reads the answer as the app's Jackson reads it into its record: text where text is due, and numbers or
  true/false as text; an enum by its name, trimmed, or by its index; lists of text; anything else unreadable.
- It copies the app's input, its checks of the answer and its decision rule. `MIRRORED` lists the lines of the
  app's code it copies, and the replay stops when one of them is gone; `app_finishes.py` does the same for the lines
  it copies. A finish is read as it comes, so two parts of the app's input are always empty here: what people did since
  the turn ended, and the question the app already asked about it.
- It calls Claude Code with the options the app gives a read: no tools, none of the person's settings or servers,
  no slash commands and no child agents, in an empty folder: one for all of a run's reads, as Claude Code's system
  prompt names the folder and stays cached only while the name does. Unlike the app, it saves no session, has no host
  server, and sends the instructions alone, without any notes the app's agent library adds to them. A finish the
  app read through another agent is replayed through Claude Code too, so the comparison with live reads is given
  for each agent apart.

Replaying finishes the app also read live shows how often the two calls agree, and whether the two reads were given
the same input. The app keeps on each read the outcome, attention and hand-back of its answer, the hash of its
instructions, the hashes of its prompt and of its evidence, the newest event of its log page, the agent, the model and
effort the task's settings name (none named means the agent's own default ran), and the build: `dev.sh` names the
commit it built, with `+changes` when `backend/` differs from it. A read that fails before it reaches the model is kept
as failed. It keeps none of the task's words and not the model's whole answer.

## Labeling

The practice round comes first, on items no test set holds: the development set's finishes, and AIDev events of pull
requests outside the test pool. Each agent's pull requests come in one fixed order, so the practice pool takes those
after the test pool's, and the test pool must keep its size from then on.

```bash
study/data/venv/bin/python study/aidev.py study/data/aidev --per-agent 30 --exclude study/data/aidev-pool.jsonl \
    --out study/data/aidev-practice.jsonl --responses study/data/responses-practice.jsonl
python3 study/analyze.py practice study/data/app-finishes.jsonl study/data/aidev-practice.jsonl --size 20 > study/data/practice.jsonl
python3 study/label_kit.py make study/data/practice.jsonl --labeler L1 --round practice --out study/data/kit-L1-practice.html
python3 study/analyze.py agreement labels-L1-practice.json labels-L2-practice.json
python3 study/label_kit.py make study/data/sample-B.jsonl --labeler L1 --round B --out study/data/kit-L1-B.html
python3 study/label_kit.py settle study/data/sample-B.jsonl labels-L1-B.json labels-L2-B.json --round B --out study/data/settle-B.html
```

Each labeler gets one HTML file that works offline in any browser. It shows each record up to its finish, the app's
lifecycle lines or the pull request's timeline included as the read sees them, never the read, the rule's call, the
card's line or anything later, in an order of its own for each labeler, and asks the one question. Like the read, it
leaves out the agent's tool calls. Each run of the agent's work between its messages, its commands and passing remarks,
is folded under a line that counts it; the app's requests for its own steps, such as publishing the pull request, show
as the app's, not as the developer's words; a line that a later one repeats is left out. The settling page holds only
the items the two answered differently; an item's label is the settled one, or else the answer both gave. The answers
stay in the browser, where it allows that, and leave it only when the labeler saves them as a file; a saved file loads
back into the same page. A command's output is left out, text that looks like a secret, such as an access token, is
masked, and the home folder in paths shows as `~`. The guide in `GUIDE` is the one the paper's appendix gives word for
word: change both together, and never once labeling has begun.

Text written in Markdown shows formatted, as GitHub shows it, and Mermaid diagrams are drawn as the app draws them:
the page carries the app's own copies of mermaid and of the marked and DOMPurify it comes with, read from
`frontend/node_modules` (run `npm install` there first, or name another folder with `--modules`), so it still works
offline, at 4 to 5 MB. Only safe HTML is kept: links do not open, the address shows on hover, and no image or other
outside content loads.

`agreement` gives, over the items both labelers answered, kappa on "now" and on all three answers, and positive and
negative agreement. Below a kappa of 0.6 on "now", the two discuss the question and label a fresh practice round.

## Analysis

```bash
python3 study/analyze.py sample study/data/app-finishes.jsonl study/data/reads-A.jsonl --set A --size 100 > study/data/sample-A.jsonl
python3 study/analyze.py report study/data/sample-A.jsonl study/data/reads-A.jsonl labels-L1-A.json labels-L2-A.json \
    labels-settled-A.json --finishes study/data/app-finishes.jsonl --instructions SHA256 > study/data/results-A.json
python3 study/analyze.py behavior study/data/responses-B.jsonl study/data/aidev-pool.jsonl study/data/reads-B.jsonl > study/data/behavior-B.json
```

`sample` puts each finish in its group by the replay's first run, and draws the items to label as the paper
says: half from the two quiet groups, split equally, and half from the others, a group with too few giving its
share to the rest. Each item is the whole record, with its group and weight. `report` gives, for one set:

- how many finishes of each group needed the developer now, and how many with and without a question mark in the agent's
  last words, each with an interval that takes one pull request's items together and holds when none did;
- the weighted share of each answer, overall and by group, each with its interval;
- each policy's weighted precision and recall, and the full rule against the rule without the read;
- alerts, and finishes that need the developer kept quiet, per 100 finishes, and the full rule against alerting on
  every finish;
- the answers against each policy's calls, as a table;
- the labelers' agreement before they settle: kappa on "now", kappa on all three answers, and positive and negative
  agreement;
- the read's stability over the runs: the share of the items a read decides that get the same call in every run,
  and the range of precision and recall;
- the labeled items by agent;
- with `--finishes`, for this set's finishes only, how often the replayed call matches the live app's, overall and
  for each agent the app read through. The live call is the verdict of the app's first inbox read of the finish that
  ran (with `--instructions`, with the frozen instructions); a finish without one counts as unread by the live app.
  Where the app's read kept its input, the share of those finishes whose replay got the same prompt, the same
  evidence and the same newest event.

Every estimate comes with a 95% percentile interval from 10,000 resamples drawn within each group. `behavior` gives,
for flagged, quiet and delivered events, the Kaplan–Meier median hours to a person's first response and the share
answered within a day.
