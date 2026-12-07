# The study's tools

The tools behind the paper's study, in Python. They run beside the app and never ship in it. All but `aidev.py` need
Python 3.9 or newer and the standard library only; `aidev.py` reads AIDev's Parquet tables with pyarrow.

- `app_finishes.py`: reads the finishes of the app's agent tasks from its database, as finish records (set A).
- `aidev.py`: draws the agent events of public pull requests from AIDev, as finish records (set B).
- `replay.py`: replays the app's read of a finish, and each policy's decision on it.
- `label_kit.py`: makes the labelers' pages, and the page on which they settle their differences.
- `analyze.py`: draws the sample to label, and computes every number the paper reports.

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
request, such as publishing its pull request; an agent's pause to ask approval is a finish too. Each record keeps the
task's events up to the finish, the card's line as the app built it, the pull request as it stood then, and
`live`: the app's own reads of that finish. Whether the pull request merged cleanly, its checks and its reviews at
that time are not kept by the app, so they are unknown.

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

The pool takes the same number of pull requests from each agent at random, with a fixed seed; `--exclude` leaves out
the pull requests of another file of records, such as the test pool when drawing practice items. An agent event is a
point where the agent finished a piece of work: opening the pull request delivered it, except for Copilot, which opens
its pull request as it starts work, so there its first "work finished" event delivered it. Later "work finished"
events, comments by the agent's own account and the agent's force pushes are further events; events within ten minutes
make one. Cursor's account counts for its force pushes only, since its comments come from Cursor's code-review bot.
AIDev keeps no time for a commit, so a commit is no event, and Codex, which has no account of its own, has its opening
only. Each record holds the thread up to the event, and the pull request's state then, its reviews'
decision included; whether it merged cleanly and its checks are unknown. The responses file gives, for each event,
the hours to the first response by a person, not a bot nor the agent, or to the cutoff when none came. The cutoff is
the start of July 30, 2025: v3's pull request table has no merges or closes after that evening, though its other
tables run a few days longer.

v3 keeps at most 30 items of each kind per pull request. Where it cut a timeline, the pull request's whole timeline
comes from v5 instead, up to the cutoff. A record whose thread is still cut, as when v5 lacks the pull request, says
`capped`.

## Replay

```bash
python3 study/replay.py study/data/app-finishes.jsonl --input-only
python3 study/replay.py study/data/app-finishes.jsonl --model MODEL --instructions SHA256 --runs 3 > study/data/reads-A.jsonl
```

`--input-only` prints the input each read would get and calls no model. A replay writes one line for each run of
each finish: the read's `outcome` (`ANSWERED`, `UNREADABLE`, `FAILED`, or `NOT_READ`), its `attention`, `handBack`
and `nextStep`, the model's whole answer, `read` (`INTERRUPT` or `PASSIVE`), and each policy's decision
(`ANNOUNCE`, `INTERRUPT` or `PASSIVE`):

- `every`: quiet finishes off. Every finish tells the developer once, and one the read flags asks them.
- `no_model`: only delivered work and questions reach the developer.
- `full`: the app's rule, which adds the finishes the read flags.

A question and delivered work are not read, since no policy's call on them depends on a read.

## How the replay stays the app's read

- It takes the read's instructions and the inbox request from the app's source. It runs only when the
  instructions' SHA-256 equals the hash given, which the app keeps on each read.
- It copies the app's input, its checks of the answer and its decision rule. `MIRRORED` lists the lines of the
  app's code it copies, and the replay stops when one of them is gone; `app_finishes.py` does the same for the lines
  it copies.
- It calls Claude Code with the options the app gives a read: no tools, none of the person's settings or servers,
  no slash commands and no child agents, in an empty folder. Unlike the app, it saves no session, has no host
  server, and sends the instructions alone, without any notes the app's agent library adds to them. A finish the
  app read through another agent is replayed through Claude Code too, so the comparison with live reads is given
  for each agent apart.

Replaying finishes the app also read live shows how often the two calls agree.

## Labeling

```bash
python3 study/label_kit.py make study/data/sample-A.jsonl --labeler L1 --round practice --out study/data/kit-L1-practice.html
python3 study/label_kit.py settle study/data/sample-A.jsonl labels-L1-test.json labels-L2-test.json --out study/data/settle.html
```

Each labeler gets one HTML file that works offline in any browser. It shows each record up to its finish, never the
read, the rule's call, the card's line or anything later, in an order of its own for each labeler, and asks the one
question. The answers stay in the browser, where it allows that, and leave it only when the labeler saves them as a
file; a saved file loads back into the same page. A command's output is left out, and text that looks like a secret,
such as an access token, is masked. The guide in `GUIDE` is a draft until the paper's appendix fixes it, which must
happen before the practice round.

## Analysis

```bash
python3 study/analyze.py sample study/data/app-finishes.jsonl study/data/reads-A.jsonl --set A --size 100 > study/data/sample-A.jsonl
python3 study/analyze.py report study/data/sample-A.jsonl study/data/reads-A.jsonl labels-L1-test.json labels-L2-test.json \
    labels-settled-settle.json --finishes study/data/app-finishes.jsonl > study/data/results-A.json
python3 study/analyze.py behavior study/data/responses-B.jsonl study/data/aidev-pool.jsonl study/data/reads-B.jsonl > study/data/behavior-B.json
```

`sample` puts each finish in its group by the replay's first run, and draws the items to label as the Method's
Sample says. `report` gives, for one set:

- the weighted share of each answer, overall and by group (RQ1);
- each policy's weighted precision and recall, and the full rule against the rule without the read (RQ2);
- alerts, and finishes that need the developer kept quiet, per 100 finishes, and the full rule against alerting on
  every finish (RQ3);
- the answers against each policy's calls, as a table;
- the labelers' agreement before they settle: kappa on "now", kappa on all three answers, and positive and negative
  agreement;
- the read's stability over the runs: the share of items with the same call in every run, and the range of
  precision and recall;
- the labeled items by agent;
- with `--finishes`, how often the replayed call matches the live app's, overall and for each agent the app read
  through.

Every estimate comes with a 95% percentile interval from 10,000 resamples drawn within each group. `behavior` gives,
for flagged, quiet and delivered events, the Kaplan–Meier median hours to a person's first response and the share
answered within a day.
