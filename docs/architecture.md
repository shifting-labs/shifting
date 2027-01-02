# Shifting architecture

Each Shifting Mac has one desktop shell, one local application backend, one
SQLite application database, and provider processes that execute agent work. The
[product design](design.md) describes why these pieces exist; the
[user guide](../website/documentation.md) describes what people can do with them.
How work travels through them, from the place where a task starts to the merge and
the next task, is in [one part of its own](#from-any-start-to-one-pull-request).
The approved iOS companion design below adds remote access to several Macs;
it does not combine their databases or move execution into the cloud.

## Runtime boundaries

```mermaid
flowchart LR
    UI[React interface] <-->|Typed IPC| MAIN[Electron main]
    MAIN <-->|Authenticated localhost requests and events| APP[Spring Boot sidecar]
    APP --> DB[(SQLite)]
    APP --> FILES[Task runtime files]
    APP <-->|Authorized requests| GH[GitHub and optional integrations]
    APP --> ADAPTER[Agent provider adapters]
    ADAPTER --> PROVIDER[Codex or Claude process]
    PROVIDER --> TREE[Managed task worktree]
```

React and TypeScript render the application. Electron main owns native windows,
embedded browser views, authenticated backend access, and event transport. The
renderer requests application objects through typed IPC rather than choosing
arbitrary filesystem locations or receiving backend secrets.

The Spring Boot sidecar binds to localhost. One backend process owns the SQLite
database, enforced by an operating-system lock. Desktop browser surfaces use
Electron `WebContentsView`; external web sessions stay separate from the
application's privileged bridge and backend credentials. Release builds keep
the browser's passkeys in the app's own Touch ID keychain group, which the
release's provisioning profile grants; Electron keeps them per browser session.
Each named sign-in space is a browser session of its own.

A browser group is a sign-in space shown as one entry in the column, drawn as a
square of its first four pages' marks. It holds up to eight pages of any type,
and there are at most five groups. An open group lists its pages as tiles in a
rail beside the page, below the toolbar, and each page keeps the address bar.
Every page in a group is pinned: closing the group only hides it, and a group
can be removed only once it has no pages. Links from a group's page open as
ordinary pages in the space links open in.

Every page has a type, Plain or Slack, saved with the page. Only a slack.com
address can be a Slack page, in a group or not, and Shifting reads it: it loads
at launch, never sleeps and keeps its timers while hidden, and each costs about
what a Slack tab does in a browser. Changing a page's type loads it again where
it was, in a view made for that type. A Slack page's tile, and its group's tile,
is ringed blue while Slack counts new items in the page's title, else amber
while the page waits for a sign-in; neither shows a number.

Web pages get one preload of Shifting's, for saved passwords, in Electron's
isolated world and only in the top frame: the page's scripts can't see or call
it. It reports a sign-in form's name and password when the form is sent, and
fills the ones main sends. Main acts only on a message from a page's own top
frame on https, takes the site from that frame rather than from the message,
and fills only a page on exactly the saved site after Touch ID. Passwords are
encrypted one by one with Electron's safe storage, whose key lives in the macOS
Keychain, in a file only the user can read, beside the browser's other files;
the app's renderer never receives one except to show it in Settings after Touch
ID.

Ask about this page reads a page in main, in another isolated world, only when a
question is sent: its visible text, cut near 24,000 characters at a paragraph.
It never reads a page with a visible password field or a sign-in address, sends
a PDF or a page that didn't load by its address alone, and strips one-time codes
and tokens from every address it sends. The Assistant answers such a question
with the Browser model, inherited from Development until chosen, and fences each
page's title and text in its prompt as data. A conversation that holds any page,
title or selected text runs without the Assistant's acting tool, in Ask and in
the Assistant's bar alike, so a page's words can't start or change work; the
answer's buttons act on the user's click. The page text stays with its message;
the conversation view and history leave it out.

A page attached to a task is read the same way, in full: the text of the part the site
marks as main when at least half of what the page shows is in it, and the links
outside the site's own bars. Main cleans each address, drops those of sign-in steps,
and counts what is left. Both travel as lines at the end of the user's message, the
text or the name of its file first and then a note with the links. So a page stays
with its message in the queue, after a restart and once the task's folder is gone, and
the composer can take it off again. The composer and the task show the two as one
chip, none of it counts as the user's words, and the backend knows a page and its
links by the wording of these lines. Text the user marked on a page says in its first
line which page it is from, by the address that page gave together with the text. A
page that slept loads again before it is read, for Ask and for a task alike, and one
that does not load within 10 seconds counts as unread. Ask's two task buttons attach
pages this way too, while the browser is still in front, and fall back to the bare
address. A page goes to the task on screen, or to the last repository used that may
have it, and main asks before any of it is stored in a task's folder.

For a live frontend test, the root agent in a user-started development turn
can ask for a browser page of the task's own. The backend binds each call
to the active task and turn. Electron main collects the requests over
authenticated localhost long polling and returns each answer by request ID.
A command is handed out once. If its outcome is unknown, it is never
automatically repeated. The page and pending calls live in memory.

The task panel has one Browser tab alongside its other pages. Opening a
local address from the tab starts in manual control. An agent's first
open selects the tab and asks for access to one HTTP loopback origin.
Changing servers from the address field discards the old session and
any grant. Switching tabs detaches the view and pauses agent input.
Electron creates a sandboxed `WebContentsView` in a fresh memory partition,
separate from ordinary tabs, saved passwords and sign-in spaces. It limits
requests to that origin and its development WebSocket, excluding the
sidecar. An isolated script reads visible text and controls as untrusted
data. The agent gets bounded snapshots and short-lived control references.
Only main can dispatch input, with the requesting turn and page visible.
Taking over or hiding the view revokes pending input and invalidates its
references. Giving control back requires a fresh observation before input.

For an included front page, the Jira integration can offer a ticket by its
HTTPS `/browse/` link. The backend checks the single matching connected
account and site and resolves the key through that connection. The question
keeps the verified ticket ID. Removing the ticket or changing it starts a
fresh model session with the corresponding tools. Each answer identifies
its question, so the regular Jira start dialog can offer that exchange as
optional reference notes even when questions were queued.

The local engine consists of two independently signed bundles. One holds
the Java runtime built from JDK 25 for the target Mac architecture, the
other the backend JAR. Electron starts the bundled Java directly once both
match the app's list. This lets a backend update reuse the installed runtime.

Signed macOS builds check public GitHub release metadata in Electron main at
startup and hourly. Only the main window's top-level renderer can request an
update. A click downloads the selected release and its changed parts before
Squirrel verifies the signed application. After verification and on each
restart request, Electron checks for local tasks, terminal sessions and
outgoing chat messages that a restart could interrupt. It restarts immediately
when idle and asks before interrupting work. If the user chooses to wait,
Electron checks again silently until the app is idle.
If the app quits first, Squirrel applies the update on the next launch.
Before restarting, the updater flushes editor storage and waits for the backend
to exit. Failed downloads leave the current app running. Development, unsigned,
and Mac App Store builds do not use this updater. The release job emits
architecture-specific metadata only after signature, notarization, and ZIP
checks pass.

On the same Electron version the updater can reconstruct a ZIP from the
installed framework, unchanged media and a compressed delta. The release
build compares the signed framework to the original Electron distribution,
so new signatures and changed code travel with the delta. The updater checks
the size and SHA-256 of both the download and the reconstructed ZIP, then
uses the same Squirrel signature check as a full download. A missing or
unusable delta falls back to the full ZIP. Reconstruction uses temporary
storage and leaves the running app untouched.

The IDE's Java language server uses a suitable installed JDK when available
and otherwise shares the backend's Java runtime, avoiding a second bundled JRE.

Learn combines lessons with the workspace's saved pages and repository chats.
The latter use the artifact store and the existing workspace route. Each chat turn is a
read-only agent session on the workspace's Development model in a scratch
checkout of the default branch, recorded as the same agent events a task
records. The pages the agent saves are stored in SQLite with their versions and
shown in a sandboxed `WebContentsView` with its own in-memory partition and no
preload. An app-owned reader on the `shifting-artifact` scheme stacks the saved
pages in opaque-origin sandboxed frames. Each page is served from its stored HTML
under a content security policy that allows only inline scripts and styles and
the app theme. Pages report their height and headings to the reader for continuous
scrolling and its index, but cannot access the reader or other pages. Only the
reader may load a saved version into a frame; page navigation, new windows and
external access remain refused.

App notices project existing task, turn, approval, and queue state through the
authenticated `/agent/notices` endpoint. Electron polls this local snapshot and
keeps delivery deduplication and recent notices in memory for the session.
Explicitly dismissed notice IDs are atomically saved in Electron's local app data
before removing the card and restored before the first notice snapshot is applied.
Home's Decide lists the current notices and answers approvals and questions with
each task's own buttons. On every other page the count beside the Assistant's bar
reads the same notices by the same rule, and only opens a task where it asks. A
separate sandboxed `WebContentsView` shows one short alert at the bottom right,
above browser and editor views. Its restricted bridge can read, dismiss, resize,
and open a notice at its card in Decide or navigate to a validated task; it
cannot approve or execute task actions. Recovery notices wait for ordinary shutdown cleanup to settle before
announcing a block. While another app is in front, Electron also shows a new
alert as a macOS notification whose click takes the alert's own path, and the
Dock badge counts the notices that need the user.

`PullDecisions` settles which live request of a pull request reaches the user,
from the agenda's queue, the notices and the running tasks, and derives it on
each read; nothing about it is stored. The Mac's Decide, the phone's Home and
both alert paths read the same answer. Decide hides a request only while the one
that leads is on screen, so a failed or late read shows more cards, never fewer.

The Mac takes review requests out of that queue in the window
(`frontend/src/reviews`), with the results of the user's reviewer on the same pull
requests, and draws them as Home's line and as a run. The queue the backend serves
is unchanged, so the phone lists each request on its own. It says of each request how
that reviewer left it, by the rule of the pull request's page and until newer commits
arrive, because the notice of a result is listed for a day only. An approval or a question
an agent waits on stays in Decide, and so does a review the user started without
being asked. The run is a route per pull request over the shared pull request page,
which learns of it through `PullRunContext`; its list draws into the left column,
and its results live only as long as the run. The one late request Decide asks
about is kept per day on the Mac. A run asks for the next agent review through the
same call as the user's **Review**, one at a time and only in a watched repository,
and stops it once the user is done with that pull request. For one they set aside
the read goes on, and `PullDecisions` counts its result from when the read began, so
it waits with the pull request instead of bringing it back.

Home groups live requests by workspace, repository and pull request number,
or by task ID until the task has a pull request. Outside a workspace the
account and stored pull request row scope the history. The local
`decision_event` table records observations and settled actions by work and
source ID. A task's earlier events follow its first unambiguous PR link.
The selected card previews its own task's retained requests, decisions and
replies. Opening the timeline adds cached PR activity and pages through the
selected task's log for plans, updates and work steps. Only current requests
supply controls. Updates lists open histories independently of the last
day's Finished receipts. A history needs no card: it also reads every task of
the pull request and what each one started from, back to the first thing.

Answering a root agent's question retires its provisional question in the
same transaction while preserving the delivery hold. Home and the task
queue check resolved answers for repeats within the turn. A new development
request supersedes the old question. A read-only explanation leaves it open.

A task's card that waits, meaning a question a turn ended with, a CI Autofix
pause or a stopped task, stays checked against its pull request.
`AssistantFollowing` keeps the stored facts it was asked on with the
Assistant's read of it: state, draft, head, conflicts, finished checks, requested
reviewers, and the newest comment or review. The check runs on the Assistant's
poll when those tables change and makes no GitHub call. `WaitingCards` first
settles what a stored fact settles: a merged or closed pull request, checks
that pass again, or a branch that is already pushed. Otherwise a question whose
facts moved is read again by the tool-free model once the pull request has been
quiet for 30 seconds, and the read lists what happened since. Facts that move
while a read runs send it back to run again. A read that finds nothing left to
ask takes the card off the list the Mac, the phone and alerts share. It leaves a
`home_decision` receipt from the app and an event in the card's history, both
with the reason. A failed or late check leaves the card as it was. An answer from
the Mac names the read its card showed. When the facts moved since, the backend
sends nothing and returns what changed, and sending again goes without that
check. The phone's answer is refused while a check runs. **Ask me anyway**
restores a card and ends its checks.

When a card starts waiting for the user, the approval service hands it to the
Assistant's decisions, which run on their own thread and never hold the card.
With Decide for me on, one tool-free read on the task's own model compares the
card with the user's root messages in that task and their enabled Global skills,
which count as the user's requests. The read also gets up to three earlier
cards like it from the last 30 days in the task's repository that the user
decided otherwise, newest first: the same kind for an approval, any question for
a question a turn ended with. A card counts when the user's own answer differed
from the pick, or when they marked the Assistant's answer wrong. The user's
requests in the task come first; when the two disagree, the read leaves the
card. Turns the application started
are skipped, apart from one description edit described below, and so are those that
began with somebody else's words, such as an issue that a rule answers or a
question in Slack. Those also start no other work. The read picks
allow, answer with an offered option, or leave, and
the pick is kept in `delegated_pick` beside the card. Each kind of card stands
at a level the user sets in Settings: Act, Suggest or Watch. At Act, a confident
allow answers the card under the built-in Decide for me authorization, carrying
the read's one-sentence reason; the transcript and the finish report show it as
decided for the user. Only a push of the task's branch, an edit of its pull
request description, replies to its review threads and closing its pull request
can reach Act, and only the first two start there; replacing the pull request,
question cards, commands and file changes stop at Suggest. At Suggest, the card
shows the pick and its reason, and a question card comes with the picked options
chosen. While a card the Assistant may answer is read, it raises no notice.
Settings compares kept picks with the user's own answers for each kind. Five
agreeing answers in a row since the user last moved a kind raise a passive
notice offering to move it up one level, and marking a decision the Assistant
carried out as wrong moves its kind down one level.

A development turn of the user's own that ends with a question and options is
read the same way, its notice held until the read ends. A question that only
asks whether to go on with the user's request counts as going on. One that asks
whether to update the title or description of the task's own pull request counts
as an edit of its description, and only the option that updates them is picked.
When that kind is at Act and the read is sure, the Assistant answers with one
offered option through an Assistant continuation: a new turn whose message names
the answer and its reason, whose words never count as the user's, and after
which no further automatic answer or completion follows for that request. The
description edit that turn then raises carries out the same decision and is
read like any card; no other card in that turn is. Any other question is a
choice, which stops at Suggest. A question's pick is compared with the user's
reply when the reply is one of the offered options. The read counts only the
user's own messages; text Shifting wrote for its own turns is left out.

Dictation runs in a bundled Swift helper that Electron main starts per command,
one dictation at a time; the backend takes no part. The helper records the
microphone and turns speech into text, and optionally into another language,
with Apple's on-device speech and translation frameworks, so audio never leaves
the Mac. Because Shifting starts it, macOS charges microphone access to
Shifting. Events go only to the window that started the dictation, and only the
finished text enters that composer's draft. The user sends it, or, once the
user stops talking, the composer presses its own Send after a visible countdown
that typing, a click or Esc stops. A
recording stays in the app's data folder only until its text is inserted, it is
discarded, or Shifting quits. Apple supplies the speech models and translation
pairs; a pair downloads only after the user agrees in Apple's own sheet, which
the helper shows in a small window of its own. The dictation switch and
languages are a per-Mac setting kept by Electron main; the automatic send and
its countdown are kept by the renderer, the only part that uses them.

## From any start to one pull request

Work shows up in many places: as an issue, a ticket, a message in Slack, an email, a
web page, an earlier pull request, or only in the user's own words. Each of them can
start a task. Three rules hold the way from there to the pull request together:

- **A start is a saved link, not only words in a prompt.** What the task came from is
  kept beside it. So its agent, the next task, a reviewer and the pull request's page
  all lead back to the same thing.
- **Every agent starts the same way.** Whatever the task came from and whichever model
  works on it, its first turn gets a start list: what the task came from, what that
  links to and what was done before. `look_up` opens the rest, within the same limits.
- **It all comes together at the pull request.** Its page shows every task, ticket and
  message behind it, and what its merge sets off. The merge ends the round, and the
  next task goes on from there, told what was asked and answered in this one.

```mermaid
flowchart LR
    subgraph START [Where work starts]
        WORDS[The user's own words]
        ITEM[Issue, ticket or work item]
        TALK[Slack thread or email]
        PAGE[Web page]
        PULL[Pull request or earlier task]
    end
    WORDS & ITEM & TALK & PAGE & PULL --> TASK[Task on its own branch]
    TASK -->|hears first| LIST[Start list]
    TASK <-->|look_up| LINKS[What all of it links to]
    TASK -->|works on| PR[Pull request]
    PR -->|its page tells| STORY[Tasks, tickets, messages, reviews]
    PR -->|when it merges| STEPS[Message, ticket or email]
    PR -->|next round| TASK
```

| A task starts from | Its start is saved | Its first turn has |
| --- | --- | --- |
| The user's own words, typed or spoken: the new-task box, the Assistant's bar, the phone | With each thing that they picked, attached or named | What those things say |
| An issue, a ticket or a work item: its page, an Epic, a row on Home, a rule that the user turned on | In the start's own table, with the item | Its description and comments; those of a ticket are read right then |
| An issue, from its page on the phone | As a link to the issue | Its description and comments |
| An issue, a ticket, a work item, a task, a pull request or a review that the user had on screen or pointed at in the Assistant's bar: a task that it drafts, or a new one beside a task | As a link to that thing, which is not started itself; to the pull request for its review. Only when the task's repository may read it | What that thing says, with the work done on it before |
| An open pull request: its page, a comment to fix, a conflict, a failed check | As that pull request's task | Its newest commit, description, latest comments and checks; on GitLab the agent looks the comments up |
| A merged or closed pull request: its page, or a step that waited for the merge | As a link to the pull request | What was asked and answered in its newest task; from its page also the open findings and threads |
| A Slack thread, from its card on Home | As a link to the thread | Its first and newest messages. This task only answers a question: it changes no code and publishes nothing |
| An email | As a link to the email | The email and the answers to it, read from Gmail right then |
| A web page | As a link to the page | The page's text and links, and what the user selected; of one that came by its address, with a picture or with marked words alone, that its text is not there |
| Another task: work split off, a suggestion the user accepted, or work that goes on after the task ended | With the split, or as a link to the task | The request that was made; work that goes on also has what was asked and answered |

A chat, a calendar event and an artifact save no link: a task about one starts from the
user's words. `WorkOrigins` finds what a task came from, whichever table keeps it, then
what that came from, back to the first thing. The start list and the pull request's
history both ask it. A new place to start from therefore needs a saved link, a name for
its kind in `LookUp` and `WorkRefs`, a reader for `look_up` that asks for the user's
limits first, and its site in `HeldSources` when the user can limit it.

### The links between things

What work touches crosses to the screen as `WorkRef`: a kind, a name that opens it
again, what other people called it, and its state. One function, `workRefNode`, turns
it into the chip that both the context line of a task and the history line of a pull
request show. The chip opens what Shifting has inside the app, and anything else by
its web address. Its title is plain text, never Markdown, and a kind that the app does
not know shows as a link.

`TaskPullRequestOwnership` says which tasks a pull request has, from saved links,
assignments and branch names together, and which pull requests a task has, from its
assignment or else its branches. Whatever runs, waits or stops for a task's pull
request asks the second one, so nothing happens because of a saved link. What an agent
is told goes by fewer: on somebody else's pull request the name of its branch makes no
task its own, since anyone can copy one. The `work_link` table keeps seven kinds of
facts, each once, by the two things it joins. A task *works on* a pull request: saved
when Shifting opens it or delivers to it, when the task's page looks for its pull
requests, and with each pull request refresh for every open task, which also finds one
opened by hand or right before a stop. One that takes another's place is saved for
every task of that one. And something *came from* something else: a task from a Slack
message, an email, a web page that was attached, an issue that the phone shows, what a
draft of the Assistant is about, an ended task or the merged or closed pull request it
goes on from, a ticket from an agent's answer, an issue or a ticket from the task in
which an agent made it, a pull request from the one it replaced or from those that it
brings over as a backport or a cherry-pick. A task *read* what its agent opened, and
each earlier task whose request or last answer its start list told. The user *named*
what their words bring to it, and what could *not* be *read* stays with the reason
until it opens, by its key or by its address. When a task last *read the comments* on
a ticket, by its agent or in its start list, is the one fact whose time moves. And a
task was *told* something of a Jira site or a website, of which the link holds only
the site. No screen shows these two: only the count of new comments asks for the one,
and only the user's limits below for the other. Any other start from an issue, and one
from a ticket, a work item, a pull request or a task that split it off, stays in its
own table. A pull request is named by its hosting repository's own row and its number,
so a renamed repository keeps its history, and a workspace that switches between a
fork and its upstream does not mix theirs.

Work on an issue or a ticket that an agent made for later is not another round of the
task that made it. `WorkOrigins` stops there, so the new task takes over neither what
that one was asked nor the ticket, the thread or the private things behind it.
`madeIn` names the task all the same: the agent can open it from the issue, the start
list has it as earlier work, and the pull request's page shows it. A ticket that was
made from the answer to a question in Slack does go on from that question.

### What every agent hears first

Every agent starts from the same list. `StartList` puts it before the user's message
in a task's first turn, and again once the provider has shortened the conversation; in
between, a message brings one line for each thing it names and for the task's own pull
request. A message into a running turn reaches the agent as it is, and once the agent
has it, what it brings along is saved with the task like any other. The list says what
the work started from, what the user named, what those link to, earlier work on the
same things, what could not be read and why, and where the work stands. What the
message itself names always stands there, up to ten things, and what was named before
gives way to it. Of what could not be read the agent hears of two things and how many
more there are; the task's page has all of it. Then come the texts of what it started
from and what the user named, at most 8,000 characters in all, between marks that no
text can imitate. Whoever has a text already sees no reason to open the thing again,
so the list says what it leaves out: how many more things, links and tasks there are,
what the task may not know of, and which text had no room. What was asked and answered
in the newest task that worked on what this one came from follows, at least its first
2,000 characters: it is what the next round goes on from, and a public pull request
does not say why it was made so. Any other earlier task is a line with the beginning
of its last answer, and so is this one for a repair. The readers and rules of
`look_up` decide what stands there. The first turn reads side by side for at most five
seconds in all; what is late, and every later turn, is told as it is saved. Slack is
not asked for the list at all: a thread stands there with who wrote it while a copy is
kept or once a task of the repository read it, else by its link alone, which is no
failure. A start that makes a new task from a ticket first reads what was said on it,
for at most five seconds and before it holds the ticket; what is late is saved after
the start. The list then takes the saved copy. The list never fails a turn. What was
told is saved on the turn as `TurnStart`, which is how the next turn knows that the
conversation still has it.

With a message of the user's, the agent also hears of new comments on the tickets that
the task came from, read or was given by name, one line for each: "DEMO-7 has 2 new
comments". New is what others wrote and Shifting first read between the user's last
message that reached the agent and this one, after the task had the ticket.
`CommentArrivals` keeps when that was, since a comment can be read long after it was
written. What the agent has read on the ticket itself since, or in its start list, is
not new to it. So each comment is told once, and one that comes while a message still
waits to be sent is told with the next. Nobody is asked for this: only what is saved
counts, and a ticket that the task may not open now is left out.

The task's page shows the list in one line between the message and the turn, outside
the turn's fold. What could not be read stands on that line, so the user sees it
before the answer. A turn that got the list again shows it only when something could
not be read, and a reviewer's conversation never shows it. Nothing acts on the list,
so a part of it that the app cannot read is left out and the turn still opens.

### What an agent can open

`look_up` is the one tool that opens what a task's work touches and shows what that
links to. `LookUp` asks its readers: `HostedItems` for issues and requests on the
task's own host, `Tickets` for the connected Jira sites, `OwnItems` for the tasks,
work items and Epics of the same workspace, `SlackMessages` for a thread in Slack by
the link to any of its messages and for the last messages of a channel, `Pages` for
the web pages the user attached and the Slack messages of a card, read back from the
message that brought them, and `Mails` for the email that the work came from, with
the answers to it. A reader knows a thing's usual name, who may read it and its saved
line for a list. Of an issue or a request it gives the saved copy while the host is
not known to have more. A ticket is read from Jira, and a thread from Slack, in a turn
the user starts, and as it is saved in any other. When a read fails, an old copy comes
with its age and the reason. A name only picks a connected service and a thing there,
so no address in a text is ever requested, and an issue that was moved is not
followed. An answer names the first links of each kind: what the service says, what
the text names, what is saved in both directions, and what else names the thing. Then
comes a page of the text between two marks that no text can imitate, and what people
said stands indented under who said it. What could not be read is said in the first
line. What is saved counts for a task when its own account read it, or when everyone
can read it, and a model account that belongs to another repository gets only the
latter. On GitLab a saved copy counts only for its own account, and not at all in a
public project, since it may hold notes for members only.

A ticket brings the pages under its web links, which are no part of its text. Each
comment on an issue, a request or a ticket has its id, since a link to one comment
opens the whole thing and ends in that id. An earlier task tells what the user asked
and what its agent answered, also on its question cards, what stood beside the user's
words, such as the open findings of a review, and the names of the files that came
along. A page of which a task has only the address opens with the text that another
task of the workspace was given, or says that its text did not come along. An app's
post in Slack is told by what its blocks say, which is what Slack shows. The address
of a button goes without its query, since such an address can do something once it is
opened.

A chain of work can be entered anywhere, but people write a link in one direction
only: the ticket names the issue, and the issue does not know the ticket. So for each
thing that opens, the readers look through what Shifting has saved for words that name
it: tickets with their comments, open issues, pull requests, messages in Slack
channels of the last 30 days, and the user's own work item. `LookUp` recognizes a name
there just as it does in the thing's own text, so what one end shows, the other end
shows too. Nobody is asked for this, and direct messages are left out, since they were
written for the people they went to. Of a page or an email that no task was given,
Shifting has no copy, so nothing leads there. A task that had one does, and each thing
also names the tasks whose agents read it.

### What stays out

The user can keep a Jira site, or a website with everything under it, out of
repositories. `SourceAccess` keeps one line for each source in the settings: all
repositories, or the chosen ones. Without a line every repository may use it. For an
address the line of the Jira site it is on decides, else that of the closest domain
above it; a website above a connected Jira site cannot be limited, since the site has
its own line. A line for all repositories also makes a website's pages public; what is
on a Jira site stays private, and so does a thread that was read in Slack, which
follows the line of Slack's website otherwise. Readers ask before any cache and before
anything is read, so a changed limit holds from the next read, and a closed thing
keeps only the name that a text already has. When Slack shows the preview of a closed
page, or an app posts blocks that link to one, only the address is told. What a person
writes there stays theirs, and what an app posts as plain text is told, too: what is
kept of a message does not say whether an app wrote it. A start on a ticket, an
attached page and a picked item are refused with the reason, whichever way the message
comes, and one that waits in line pauses. What a task wrote is as closed as what it
came from, what the user named in it or sent along, what its agent opened, and what it
was told in others' words: what was asked and answered in an earlier task, the answer
of one it asked, a request from another repository, a memory, a work item that an
agent wrote, the tasks whose change it reviews, the reviewers of its own change, the
Assistant's notes, or what Ask answered with all that its conversation had read.
`HeldSources` tells that from saved links. Whenever such words reach a task, the sites
they may retell are saved with that task, whoever may use them then, so a later limit
finds them and deleting the other task opens nothing. A title in a list does not
count. A memory is as closed as the task that wrote its words last, and the reason of
a report on it as the task that gave it. A work item is as closed as the task that
wrote it, deleted or not, until the user changes it. What the Assistant writes is as
closed as everything its conversation was handed, asked about or heard from. The
Assistant's notes and questions then stay out of the task it starts, and a CI repair
gets only the words of the development task that are surely the user's. Work that a
task hands to such a repository waits on its card until the user has read the request
and sent it, which makes it their own text. A list of limits that cannot be read
closes every source. Settings can then only read it again or, once confirmed, delete
it unread; no single line can be changed. A task host that does not know limits yet
answers 404 and has none; after any other failure a page stays out. Settings name the
open tasks that have something of a source already, because that stays in their
conversations.

To replace the [default workspace policy](design.md#default-workspace-access-control),
register a Spring bean implementing
[`WorkspaceAccessControl`](../backend/app-base/src/main/java/io/github/shiftinglabs/shifting/app/access/WorkspaceAccessControl.java).
Its only method, `allows(actor, target, action)`, must return `true` to proceed.
Provider errors stop the action.

- The actor carries the role, task ID and source workspace ID when present.
  Direct user actions have no agent role.
- The target carries a workspace ID and `publicOnly`, which requires every
  underlying repository to be public. Account items outside a workspace have no workspace ID.
- Actions are `READ`, `WRITE`, `PUBLISH` and `SHARE`. A handoff requires read
  access on each side and permission to share with the recipient. Publishing
  to another workspace also requires `SHARE`.

`RepositoryAccess` checks both fork and upstream. Unknown visibility blocks
access. For shared remotes, the task's own workspace takes precedence when
it matches. Otherwise every matching workspace must allow the action and
no single workspace's source exemptions apply.

Shifting checks access before checkout and turn admission. Tools bind the
caller from the session. Background writes bind the task again. The Assistant
filters results and omits summaries that mix readable and restricted work.

For public development tasks with private input, `PublicationReview` reserves
**Allow once** for the user. Shifting rechecks the account, destination,
revision and remote state before publishing. Approval never bypasses checks
on the final outgoing fields. A managed push checks the branch name before
remote lookup and streams every outgoing commit. Incomplete output, a one-minute
timeout or a patch line or commit message over 16 MiB stops the push.

For public destinations, `ProtectedContent` checks current and former private
repository paths, restricted hosts, Jira keys, links, cached titles and matching
lines of at least 32 characters from descriptions and comments. Short one-word
titles like “Cleanup” match only a whole line. Credential checks apply to all
destinations. These checks cannot detect every paraphrase, uncached reference,
binary attachment or independent external write.

`PrivateItems` keeps what is not public out of public repositories. A task there gets
a ticket, a page, a message, an email or a local work item only
when the user named it in words they typed, picked or attached it, or the work came
from it, as `WorkOrigins` tells. When the user goes on from a pull request, the tasks
that made it come along with what they came from, back to the first round. Of one that
is not the user's own, only a task that they put on it does, since anyone can give a
branch the name of a task's. Each turn's start asks whether the task, one it came
from, another agent on the same pull request, or a task or a review of the pull
request the user went on from was given one, or whether it read one while its
repository was private. Open findings and threads in a message that names no such pull
request count as private, since nothing says whose they are. A page's links and the
text the user marked on a page are as private as the page. The address of a ticket, a
thread or something in a private repository beside the words counts as if the user had
typed its name; a ticket's key in the middle of another address does not. That of any
other page tells nothing of it, so in a turn that can publish it stays in the message
and is not saved. A review that reads the developer's checkout is asked too. A yes is
kept on the task's row, because a conversation keeps what it was told. Such a turn
starts without the host's command line, `git push` and sign-in files; every command is
checked, memory is read and not written, and Shifting's own tools publish. A review in
that state keeps its own orders and loses the command line too; a repair or a
cherry-pick has none of this anyway. A turn that started without anything private gets
nothing private: the tool refuses it until the user's next message, and a private page
or a picked item sent into the turn is refused. What a reviewer says that was given
something private meanwhile waits for that message too.

These tools ask this class: a named ticket, `look_up`, work items, linked work,
another repository's memory, and the list of watched projects. So does the list that a
turn starts with, before it reads anything. A task counts as holding something private
when its work is a ticket or an item of the user's, or has their text, an Epic or a
link to such a thing. `look_up` leaves out where a private repository mentions a
public issue or pull request, and in a public GitLab project everything that people
wrote there, since a saved note need not say that it is for members only. Naming a
repository or asking for a backport grants no repository access. For a
single private destination, `related_workspace_work` resolves the current
user's typed request locally. The target must be unambiguous and satisfy
the workspace policy. A backport must also follow a configured fork edge.
The public task receives no destination details, even on failure.
In `look_up` a private thing leads on: what it
links to opens too, but not what only names it, went on from it or made it, and a
ticket or a thread in Slack that was opened once stays open to the task. A link to any
message of a thread names the thread, as its card does. A Slack channel needs more, in
a private repository too: the user has to name it in a message of the task itself. Its
threads open with it. What Shifting's own texts name waits for the user, since an
agent's answer or a stranger's issue title may stand in a task, a work item or an
Epic. So does what an email names, for anyone can send one, what an issue names that
only members see, for anyone can file one, what a thread or a channel in Slack names,
and which thread a handed-over card links to, for strangers write in an open
workspace, and what the user tied to work that everyone may read. A repository counts
as public when the one it pushes to or the one its pull requests go to is public. The
host's answer is kept on the repository's row with every read of it; without one, a
task's own repository counts as public and any other as private. What was saved before
a rename still has the old name. A name that no repository has any more means those
that had it, so a pick, an issue that was opened and the one that work began with are
as public as they are. The address of a page means them only when its text was sent
before Shifting read the new name, and when it watches them, so that this was soon
after the rename. Later the page may be a new repository's that nobody told Shifting
about.

A backport that runs before its pull request merges has a wall between its two sides
when a public repository's pull request is copied into one that is not. `PrivateItems`
keeps it, from the `early_backport` row, which is saved before the fork's task gets its
first words. The tasks and reviews of the pull request can't have the fork named to
them: its answers, memory and lists stay closed, also when the user names it. Neither
side gets a login to the host, so Shifting publishes for both, and what the fork
publishes links nowhere into the other repository. Shifting requests folder
exclusions for public tasks through the provider's existing sandbox. Enforcement
depends on the provider. Keeping a private checkout does not disable Codex.
Workspace checks do not intercept arbitrary shell commands or external tools.
A chain and an early copy never bring the same
pull request into the same repository. What goes the other way is a request that the
user sent: a public name in a fixed sentence, or their own words, in which every name must be
in the public code. The fork's task reports causes through `report_backport_check` and
writes none of it. The Assistant reads both sides and is not behind the wall.

### The pull request's page

Asked for the story of a pull request, as that pull request's own page does, the
answer adds what only local records know: each task with its agent and its turns, what
its agent read and could not read, the checks an agent repaired, how the pull request
ended and what it took, what Shifting then sent and did for it, and the task or pull
request that goes on from it. `PullRequestStory` puts these rows together from saved
links, turns, CI runs, steps, work items and the stored pull request each time they
are asked for. Without that request the answer has none of them, so Home shows only
what was said and decided.

Each step that was done has a row with its words and the thing it wrote on or made.
The comment that the start of a task chose for the pull request's end has one too, and
so has the close of a ticket or an issue by its rule; both come from the history of
the work item. A close stands with the pull request whose end led to it, and what
somebody else had closed before has no row. What a task's agent sent at once with the
user's yes, a Slack message, an email, a comment or a new ticket, is a step as well,
so it stays with the pull request when the task is deleted. A status change is none.
While the task is there, that yes is its row, found by the task, the sentence and the
words, and takes the address from the step. That answer says what was asked, such as
"You let Codex comment on DEMO-7", on Home as well. `Write` has these sentences, for a
step and for the cards of Shifting's own tools, whose first lines it reads. A card for
a command keeps the command, and one that a rule answered or nobody did says that.

The pull request's page reads that story once when it shows, and again when a window
event says that this history changed or when the pull request closes, merges or
reopens; no timer reads it. A pull request without a task, a known origin, a private
review or a step that was done shows nothing, and neither does one whose story cannot
be read. The page decides what the user sees at once: how each task began, what its
agent read and could not read, what the user let it write, the last answer, the
reviews, the repairs, the end, what Shifting did then and what came next. Every other
event waits behind one pill. Private talks stay out, because the page has them beside
their comment.

`PullRequestTickets` knows the tickets behind a pull request: what its tasks came
from, also through the ticket's web page, a question from Slack or an earlier pull
request, what its work items are about, and what the user linked to those. It reads
links and work items that are saved anyway and adds none. While a pull request is open
and is the user's own, or one of their open tasks works on it, every refresh of the
lists asks for its tickets again, whoever they are assigned to: outside quiet hours,
at most 20 at a time, the longest unread first. The page of an open pull request asks
for its own tickets when their copy is older than two minutes. One request tells
whether a ticket changed, and only then is it read whole again. Tickets that the user
only named in the tasks are asked for with them, since the agents hear of new comments
there too, but they are not behind the pull request and its page does not show them. A
site whose sign-in has ended is not asked. The page gets the tickets as they are
saved, each with an account that can open it and with how many comments others wrote
since the user last opened it or, when they never did, since the work began.

`PullRequestMessages` lists the conversations of a pull request's work for its page:
where it was asked, what its tasks read on the way, and what went out from here. It
answers from copies: the Slack threads that Home keeps, and of an email only who wrote
when. A copy older than five minutes is read again behind that answer, or than half an
hour while the page only stays open, and in quiet hours such a page has nothing read.
New replies are those that others wrote after the user's own last word there, from any
of their Google accounts. A message that a step sent is no such word, since nobody had
read the thread when it went out. The window keeps when the user last opened each
conversation from there.

### What the merge sets off

A step is something Shifting does once for a pull request: at once, when it opens or
when it merges. It writes in Slack, comments on a ticket, creates one, sends an email
or starts the next task. Its row in `pull_request_step` alone makes it happen; the
links between things stay facts about the past. The row has the ids of where it goes,
its exact words, whose words they are and since when it has them, the user's own that
asked an agent for it, whether they want to see it first, and when they last said yes
to it by a click. An agent's own idea has none of the last three and does nothing
until the user adds it.
What the merge does to a ticket's status is no step but the close rule of its work
item, which the pull request's page shows and changes in the same place, for each
ticket that `PullRequestTickets` finds behind it. What the user sets or takes away
there, sets on the page of the work, or has a task set or take away, covers all of it:
the comment that the start of a task chose does not go out beside it, also on the pull
requests that are still to come. One that is there stays in the history. A change is
refused when the work is not as it was shown any more.

`StepRunner` looks for steps whose moment has come when a pull request is read again
or ended here, after the lists, once a minute and at the start. It saves a step as
begun before it runs it, and only one caller wins that write. So a step runs once,
also with two workspaces on one repository. What was begun when Shifting stopped may
have happened, and nobody knows; only a task and a new ticket are begun again, since
each has an id that comes from the step. A refusal keeps its reason, and a lost answer
is kept as not sure. Neither is tried again without a click. A message to people goes
by itself for one day after its moment, and later it waits for a click; tickets and
tasks go on at any time. While a pull request is closed without a merge, what waits
for it is left out, and one that takes another's place takes its steps and its work
along. What is planned for a pull request that never comes does nothing. Steps outlive
the task they were planned in, and go when their repository does.

The next task can be written down in a talk (`NextTaskDrafts`). Its model has no tools:
it reads what is saved of the pull request, its discussion, the open findings of the
user's last review and the things they picked, and may search the titles of stored work.
It plans nothing. The draft is an agent's words, since it retells what others wrote, so
the task starts with it as such, also after the user changed it. Only the things that it
may retell, which stand beside it when the user adds it, are in the first message as
theirs. Those decide, as in any message, what is private and which site it may hold
something of. A site that the user closed to the repository is refused as the step is
added, and again as the task starts. The thing that the task delivers gets it as its task,
unless another one is still at work there.

A Slack message goes out through the window, in a Slack page that is signed in to the
workspace. While there is none, nothing is begun: the step stays planned and says what
it waits for. A draft is not open yet, and one that is closed as a draft never was.
What an agent planned stays at least five minutes before it goes, since the same turn
may open the pull request and somebody may merge it right then, and nobody could look
at the words. Those that the user said yes to by a click go at once. What was sent
keeps its address, which opens it.

A planned step of a pull request (`PullRequestStep`) that did not go by itself waits
for the user's click: one that they wanted to be asked about first, words to people
more than a day after their moment, a step that failed, and one whose answer got lost,
so that it may have happened. `WaitingSteps` turns each into a question that its
button answers, with the words that go out to the letter. Home has one Decide card for
each pull request, beside those for a ticket to close; the phone has one for each
step, since a card there holds three buttons. An answer names the step's revision, so
it counts only for what the user saw. Send does the step at once and tells how that
ended, so Home keeps the card until then and brings a step that failed again to the
front with its reason. What something holds back, such as a closed Slack page, is
refused with the reason and keeps its card, or the user would take it for sent. For
what may have happened already the main button is Look, which opens the place, and
only after it the user can say that it is there, which ends the step. Home offers to
send it again beside that; the pull request's row does only after the look. The phone
gets a step as a `question`, a kind of card that every version of its app shows. It
shows no place as it is now, only the Mac's saved copy of a ticket, so what may have
happened already waits on the Mac.

A step that was planned in a task goes with that task's own pull request: the assigned
one, or the one that the user opened for its work, also when the branch was renamed.
Somebody else's pull request with the same branch name does not get it, since anyone
can copy a name. What a task plans for its next pull request does not show on the last
one, and changes nothing that waits there. After one that closed without a merge, what
the task plans waits for the next. The answer that planned something names the pull
request it was for. When the user changes a step, its moment decides when it goes: at
once when that is now or has passed, however long ago the step was planned, and
otherwise only once it comes, also when they had sent the step before. What an agent
planned reaches the next task as the agent's words, also after the user changed some
of them, and that task counts as told of everything that the first one read. Only what
the user planned by hand counts as theirs.

### Rounds of work

An issue or ticket has one current attempt, and the user may start the next one once
that attempt is over: its task has ended, or every pull request it works on has merged
or closed and nothing of it runs, waits or is queued. `TaskPullRequestOwnership.over`
decides this from saved rows alone, and every page gets it as `ended` on the link to
the task. A start names the task it comes after; one that does not opens the current
task. Finished work opens again in the same save, while work the user closed locally
stays closed. A rule never starts again on an item that had a task, nor opens finished
work, and Today and Decide do not offer one by themselves. While a newer attempt goes
on, only its own merge finishes the work, so the merge of an earlier attempt's pull
request, seen late or made only then, neither finishes it nor closes the issue or
ticket.

A close rule saved with the item acts once the work is done and no linked task or PR
is running. Users can also include PRs closed without merging. This closes the source
without recording a successful delivery. Ask leaves a Decide card. Auto, chosen per
item, comments if requested and then moves the Jira ticket into the done status that
the rule names, or closes the provider issue. Without a name that is Done, or the only
done status there is, and never one such as Won't do. A name that the ticket's
workflow does not have is refused when a pull request's page or a task sets the rule,
and one that Jira does not offer by then is a failure, never another status. The
comment lists the pull requests of the round, and the page of each shows its words
before it goes out. On an issue that everyone can read it leaves out those that not
everyone can. A failure waits for the user's click instead of retrying. The comment is
saved before it goes out, as those of an attempt are, so neither a stop nor a lost
answer makes a second one. Work closes its first issue or ticket only, so another one
on it gets no rule of its own. Linking a ticket that no workspace has assigns it to
the workspace the user links it from.

Work goes in rounds. One begins with each attempt, and when finished work goes on for
a pull request that comes without one. Each close records a receipt for its round, so
it never writes twice for one, and a source that was opened again may close once more.
A ticket that somebody else had finished gets such a receipt, too, so whoever opens it
again is not overruled. The page of a pull request keeps what its own end led to, also
when the rule of a later round is taken away. Work that the user finished before the
merge still waits for the pull request that it has. When that closes without one, the
issue or ticket stays as it is until another merges or the user says more. Only a
merge closes at once: nothing tells that the last linked task ended, so what waited
for one goes with the next refresh of the lists, as its reason says.

### When a task is deleted

Deleting a task removes its conversation, what Home and the Assistant saved of it, the
private talks about it, its lines in the activity ledger and its links. A gain it earned
stays, with the task's title. What only the user can end refuses that before
anything is gone: a turn at work, a run in its editor, a review of the task's checkout
or a rebase. The agent's own copies of the conversation and of its private talks go
with it, except Antigravity's. When the task has a pull request, four things stay in
`decision_event`, under that pull request: what the task came from, that it worked
there, the user's own words of each message without what stood beside them, and its
last answer. Of a message from before messages said what was typed, attached pages and
Slack messages are cut out. A start that nobody typed keeps its place among them
without its words. All are saved once nothing refuses the delete any more and before
anything is gone, under the task's id, which no other task gets then. The rest of what
Home saved of the task goes in the last step, together with the task, so a delete that
fails before that takes nothing away. The links that say what the task came from and
what it worked on stay with them, also for a start that is otherwise kept in a table
of its own. The steps of a pull request stay with it, too; those of a task that has
none go with the task. So a task that goes on from the deleted one, and `look_up` on
the pull request, still lead back to the first thing. What its agent read goes; only
the sites it had something of stay, so that nothing in its words goes further than
they may, also not a memory. Nothing offers to open the task. The attempt before a
deleted one is the issue's or ticket's last task again, unless the user had unlinked
it. A start the user stopped leaves nothing, and the work it was for stands as it did
before, with its own revision, so the words that came back can be sent again. A work
item that the start made is gone, and so is the repository it gave a ticket. When
something else was saved meanwhile, only what the start changed is undone. Deleting a
workspace removes these rows and links with the rest.

## iOS companion

This is the approved architecture for an iOS companion, not a description of
shipped mobile functionality. The companion uses each Mac's existing Assistant,
work-item, task, approval, and review services, and reads pull requests from
GitHub or GitLab directly. It introduces no second agent engine or remotely
exposed Spring backend, and no hosted execution service unless the user runs
[Shifting Remote](../remote/README.md).

```mermaid
flowchart LR
    PHONE[Native iOS companion] <--> CLOUD[User's private CloudKit database]
    PHONE <-->|Phone's own sign-in| HOST[GitHub or GitLab]
    CLOUD <--> A[Mac A native CloudKit transport]
    CLOUD <--> B[Mac B native CloudKit transport]
    PHONE <-.->|Same Wi-Fi, app open| A
    A <--> EA[Mac A Electron main]
    B <--> EB[Mac B Electron main]
    EA <-->|Authenticated localhost| AA[Mac A application services]
    EB <-->|Authenticated localhost| AB[Mac B application services]
```

The iOS client uses SwiftUI. On each Mac, Electron supervises a signed native
Swift transport with the CloudKit capabilities. A bounded, typed local protocol
connects that transport to Electron main, which retains the desktop session
secret and calls only the admitted localhost operations. The backend owns
application projections, command admission, and durable execution receipts;
native transport owns CloudKit access and synchronization. Provider adapters
remain unaware of mobile transport. No cloud message can choose an arbitrary
backend URL, shell command outside an existing authorized action, or local path.

The native targets live in `apple/Shifting.xcodeproj` and share the local
`ShiftingSync` Swift package. Both use the `iCloud.io.github.shifting-labs.shifting`
container, with Development data for Debug and Production data for Release.
The standalone Mac helper accepts bounded JSON lines over stdin/stdout. Its
connection-check operation writes, reads back, and deletes a synthetic private
record. This diagnostic grants no command authority, publishes no application
data, and does not establish cross-device delivery. Unsigned test hosts disable
CloudKit construction explicitly.

The desktop iPhone-access settings persist opt-in and pairing authority through
the authenticated localhost backend. The Mac displays a six-digit code for a
five-minute pairing session. Signed offers let the phone discover available
Macs in the same private account; discovery alone does not authenticate a Mac.
A password-authenticated key exchange proves the entered code and encrypts the
random invitation secret and Mac key for that phone. Each offer permits one
guess, with at most five attempts during the original session. The code and
plaintext invitation never enter CloudKit or backend storage. Temporary offers,
exchanges, and encrypted responses use the existing expiry cleanup. The phone
finds offers with a query on the document `kind` field, which needs that field
queryable; walking the zone's change history would replay every write and
delete the account ever made.

The phone's existing signed claim also proves possession of the invitation
secret. A native Shifting popup names the phone and Mac; only explicit approval
consumes the invitation and grants authority. Deferring the popup preserves the
Settings fallback without prompting again for the same claim. Cloud
acknowledgements and bounded task snapshots are signed by the pinned Mac key.
Active grants renew their 30-day cloud receipt
lease daily without expiring the local pairing. Revocation remains authoritative
locally even when publishing its acknowledgement must wait for connectivity.

Current status publication replaces a bounded snapshot only when its content
changes, renewing it weekly before its 30-day expiry, because each replacement
wakes the phone. While remote access has an active pairing, the Mac also
refreshes a small presence mark about once a minute. It has its own record type,
outside the push subscription, so it wakes no device; the phone reads it to show
last contact. The Mac writes the mark under two names in one request: one every
phone reads, and a second that tells the phone the Mac marks every minute, so it
counts as quiet after three minutes. A phone that finds only the first allows
eight, for a Mac that marks every five. A Mac reads offline only while the phone
looked for its mark within the last five minutes and it was already quiet when
the phone asked. No mark in iCloud is an answer; a failed read, or a refresh
that doesn't look, such as a push's, changes nothing, for that Mac or another.
One that said it was going to sleep needs no look, and one on the Wi-Fi link is
online. Presence is unsigned freshness evidence, never authority.
When a decision appears, a result arrives, or a task stops, the Mac also saves
a small alert record of another record type, named for the Mac and the event.
A decision's alert expires at its deadline, the others after a day. The record
holds only its kind and a title naming the Mac and the kind, such as
"Travel Mac · Approval"; never the question, the task, or the result. The
phone's subscription on that type shows that title as a visible notification
even while the phone is locked, only for the kinds switched on in its
notification settings; tapping it opens the app at that question, or at its
results or running tasks, from the signed snapshot. For a pending question card
with a single question, the snapshot carries that question's text and option
labels, so the phone can show and answer it without waiting for the task's
detail; other cards still load it. A repeated save only updates the record, so
each event notifies once, and results and stops alert only when they are new
since the helper's previous snapshot, so a restart never repeats them.
The phone validates account, Mac identity, signature, expiry, and its last accepted
publication timestamp before displaying a snapshot. Expensive task logs and
conversation replay are not part of that snapshot. This initial connection
surface does not itself admit remote commands.

### Accounts, Macs, and authority

Shifting configures one CloudKit container. Each user has a private database,
accessed by their iPhone and Macs signed into the same iCloud account. Remote
access is opt-in on each Mac and requires a revocable pairing grant for the
phone. An iCloud account identifies the data owner; it does not by itself grant
authority to execute every operation on a Mac. Pairing registers a device key
with the Mac; authenticated requests prove possession of that key rather than
trusting a device-ID field. Private pairing keys stay in device Keychains.
Revocation withdraws Shifting command authority when the Mac receives it, not a
device's underlying access to that Apple account's private database or copies
already downloaded. Projections are shared within that user's database, not
private to each phone. Revoking one phone clears its local views on reconnect
without deleting shared views another pairing still needs. Disabling a Mac's
remote access revokes its pairings and schedules its synced copies for deletion
without deleting its local tasks or working copies.

Every task, conversation, workspace reference, decision, and command carries its
stable originating Mac identity. Names are display labels. The combined inbox
labels that origin, while new work uses the explicitly selected Mac. Assistant
conversations belong to one Mac; existing task actions keep their original
destination even if the phone's selection changes. Two checkouts of the same
repository on different Macs remain independent. A PR operation also names the
owning workspace and hosting account. An unavailable Mac never causes automatic
rerouting to another Mac.

Watched repositories and Circle definitions retain their originating Mac,
hosting account, provider, and server. Repository restrictions use the owning
account's repository names; identical names on another account or Mac do not
match. Circles match authors or explicit review-request actors, not the people
listed as requested reviewers. The phone's Recent list stores bounded local
visit metadata and does not change the desktop's viewed or reviewed state.

Each Mac publishes its own projections and validates the requesting device's
current grant before admitting a command. After reconnect, it refreshes pairing
state before consuming waiting requests. Grants, queued cloud requests, and
cursors belong to the iCloud account. An account change suspends
transport and clears account-specific phone caches; authority and unsent cloud
work do not transfer to the new account. Publishing Mac data under another
account requires fresh opt-in and pairing. Already accepted local work keeps
its existing lifecycle. Revoked or unsupported clients cannot submit work.
Last contact is freshness evidence, not proof that the Mac is awake or that an
operation was accepted. Execution requires the destination Mac to be awake and
running Shifting.

### Pull requests from GitHub and GitLab

GitHub or GitLab owns pull-request data, so the phone reads it from there with
its own sign-in rather than through a Mac. A copy relayed through a Mac and
CloudKit would add a round trip through both devices to every view, fail while
the Mac sleeps, and use the user's iCloud storage. Pull-request lists,
overviews, checks, reviewers, discussion, changed files, and patches therefore
never enter CloudKit.

The phone keeps each hosting token in its own Keychain. It gets one in either
of two ways: the user pastes a personal access token on the phone, or taps
"Use this Mac's sign-in" on that host's page in Settings. A Mac sends tokens
only for that request, only for the host it names (GitHub or GitLab), and only
for the accounts its watched repositories and Circles use; it never reads
another host's token for it. The phone sends a signed request with a one-time
P-256 key that never leaves its memory. The Mac seals the tokens to that key
with ECDH, HKDF-SHA256 bound to the request, and AES-256-GCM, and returns them
in its signed receipt. CloudKit, the relay, and the receipt history hold only
ciphertext, and once the key is gone nothing can open it. The phone then has
the same access as the Mac's token, and forgetting that Mac, or that Mac
removing the phone, deletes the tokens it handed over. Some CLI sign-ins expire within hours, so when the host refuses
a token a Mac handed over, the phone asks that Mac for it again once, without a
tap, and reads again. One request per Mac is in flight at a time, and after one
goes unanswered the phone waits ten minutes or for the user's Retry before
asking again.

Changes on GitHub, such as a review, a merge, a comment, a reply, a reaction,
a file marked viewed, or an issue closed or reopened, go to the repository's
computer as one signed request: a pull request change names the head the phone
showed, and the computer reads the pull request fresh before one that acts at
that head. A change is made now or not at all. It goes only by the Wi-Fi link
or the server, gets one try, and never enters CloudKit, so a sleeping Mac never
makes it hours later. When nothing reaches the Mac now, or the Mac runs another
companion version, the phone makes the change itself with its own sign-in. When
the computer took the change but no final receipt comes, the phone doesn't
make it again, since it may have run; it says so and reads the page again. A
task host's repository changes only on its host. GitLab repositories change
from the phone.

The phone reads Jira itself, with Jira accounts a Mac hands over on request,
sealed like hosting sign-ins: an API token with its account email, or a
browser-made connection's key for the Jira sign-in service, which keeps the
refresh token and refreshes it once at a time, so the Mac and the phone share
one connection. It reads a ticket's page and a project's work types through
Atlassian's API gateway, and lists a Mac's Jira sites from that Mac's accounts.
A new ticket stays a request to that Mac, naming its connection, since the Mac
also makes the work item. Forgetting the Mac deletes its Jira accounts from the
phone.

An account with a task host has one choice of how its phones read and write:
through the host, or each phone itself. It changes only when someone taps, and
every phone and Mac follows the newest choice by the time it was made. The
phone that chose sends it as a request to each of its Macs on a server, by the
link, the server, or iCloud when the server is down, and a Mac keeps the newest
with its phone-access state. Each Mac puts that choice in its signed server
note, which stays in iCloud, so the account's other phones follow it, and a
phone that made a later choice tells a Mac whose note shows an older one. A
task host answers a phone's pull request lists, pages, conversations, changed
files and diffs from its own pull request data, with the task that opened the
pull request; a read interest names those reads only for a host. While the
account's phones use the server, each Mac tells the host which of its tasks
opened which pull request, through the backend calls its window onto the host
uses, when that changes and every five minutes. The host's part names the
calling computer as its helper checked it, keeps each Mac's word in memory for
a quarter of an hour, and names a Mac's task, and that Mac, on a pull request's
page when the host has none of its own. A phone names a repository the host
doesn't watch, such as a Mac's, as `phone|GITHUB|github.com|owner/name`, the
form it uses for its own repositories, so the host can answer while every Mac
sleeps. The host reads such a repository's pull requests from GitHub each time
with its own GitHub sign-in, and makes changes there through GitHub's own
calls, after reading the head and state GitHub has now; it keeps nothing of the
repository, no row, detail, diff or identity. With a personal host and the work
still on a Mac, no code is copied; a repository's code moves to the host only
when you add it there.

While the account's phones use the server, a Mac writes nothing to iCloud but
its grants and its server note. Its status, receipts, read answers and source
go to each paired phone by the link or the server, which keeps them on disk for
a phone that's away; with the server down they wait on the Mac. A push alert
goes only as the server's push. The phone takes a Mac's source from its status,
as it does a host's, and sends that Mac's requests and reads by the server
alone. Back on iCloud, the Mac writes its status and checkpoint there at once,
and the phone keeps what the server last brought until iCloud has something
newer, then starts over from iCloud.

In that flow the phone reads no pull request itself and needs no GitHub
sign-in: the task host answers every pull request read, with the task that
opened it, which may be a Mac's. A Mac's repository, or one only the phone
follows, goes to the host by its GitHub.com name, and the phone shows the answer
under that repository as it would show its own read. A change goes to the host
too, under the host's own account from its last answer, never from the phone.
The GitHub tab's pull request and issue lists, and an issue's page, are the
host's reads too: it runs the phone's own GitHub.com searches with its sign-in,
and each row stays in the repository the phone listed it under. So are a pull
request's commits, a check's steps and the end of its log, and the lines a link
to code shows.

The first time a phone has a task host and no choice has reached it, it asks
once whether to use the server for everything; Not now keeps iCloud on that
phone without choosing for the account. In server mode with the server down,
Home, Work, the lists and a pull request's page say the server can't be
reached and when they last read from it, and a pull request's changes wait.
Use iCloud switches the account back, offered only when the phone has a Mac
paired over iCloud and a GitHub sign-in. Once the server is back, that phone
says so with Switch to server; nothing switches by itself.
With the server down, a page keeps what it showed, marked as not fresh, and says
the server can't be reached; changes are refused the same way.

A Mac publishes references, not pull-request content: each watched repository
with its provider, server, owner, name, and hosting-account login; Circle
definitions; and, for each task or review, the pull request it owns or opened.
The phone keeps each Mac's last repository list, so a pull request or issue
page opens while that Mac sleeps or its list is read again. It reads a
repository with a sign-in on that exact provider and server: the login the Mac
names when the phone has it, otherwise the first one there. It then applies the
same repository and Circle rules to the data it reads. A tapped link to a pull
request or issue, or to a tab or comment of one, opens on the phone, on the
Files or Checks tab it names, when a Mac lists its repository. In a repository
no Mac lists it opens only when the link is on exactly the server of one of the
phone's sign-ins, port included. The phone reads it with that sign-in, and
nothing about it goes to a Mac, so a Mac's reviews, findings and tasks are not
offered there. Any other link, and Open in browser, opens in the browser, and
its host gets no token.
A repository whose host has no sign-in on the phone is not shown wherever pull
requests are read from the host. A server the phone cannot reach, such as a
company server behind a VPN, is unavailable on the phone; there is no fallback
through the Mac. The phone
may keep a bounded local copy of what it read to show offline, marked with its
age; signing out of an account clears that account's copy.

Approve, merge, and close go from the phone to the hosting service as direct
user actions. The phone refreshes the pull request before confirming, and each
write names the head the phone displayed: merge sends it as the expected head,
so the host refuses the merge once the head has moved, and an approval is
recorded against that commit. Merge queued on the host is distinct from merged.
Starting an agent review, its findings, and pull-request actions requested
through the Assistant still go to the owning Mac, which runs that work.

### Synced data and delivery

CloudKit holds a bounded mobile projection and command inbox. SQLite, Git,
provider sessions, and the existing task records remain authoritative on their
owning Mac. The mobile projection includes:

| Data | Mobile representation |
| --- | --- |
| Devices and workspaces | Stable IDs, labels, last contact, account labels, supported actions and model readiness; no credentials. |
| Assistant | Recent user messages and replies, delivery state, current cards, Today and work references, proposals, and action receipts. |
| Tasks and work items | Current state and goal, latest accepted request and latest result, current plan, queued-input state, linked PR/work, and compact subagent state/results. |
| Decisions | Exact approval scope or question, choices, source task/turn, deadline, and current resolution. |
| Pull-request references | Watched repositories with provider, server, owner, name, and hosting login; Circle definitions; the pull request each task or review owns or opened. No pull-request content. |
| Requested detail | Work-item descriptions and agent review findings with relevant excerpts. |
| Remote requests | Originating phone, destination Mac, stable request ID, accepted user text/action, target revision, expiry, and execution receipt. |

Completed task turns, tool-activity rows, expandable output, provider traces,
source trees, and voice recordings are excluded. A short current task status is
enough; the phone cannot expand old tool activity. Each result is stored once
and referenced by cards and notices. Large results have a bounded display copy
that discloses omissions. Approval scope and pending user input are never
silently shortened to fit that display budget. Review findings carry relevant
excerpts, not agent file-read output or entire review investigations. The
protocol uses bounded text records; it does not upload CloudKit assets or
binary attachments.

Publish changed records and replace current snapshots in place. Do not reproduce
desktop polling snapshots, token deltas, or per-second elapsed-time updates in
CloudKit. Push notifications indicate that records may have changed; persisted
change cursors and fetches on launch, foreground, and reconnect recover missed
notifications. A lost cursor rebuilds the bounded projection. CloudKit can delay
or throttle delivery, so neither live streaming nor a fixed response time is
promised. Missing or evicted detail is distinguished from a failed fetch and can
be requested from the owning Mac while its source remains available.

Phones save one silent subscription to document changes and Macs another. The
two differ only in name, and CloudKit may keep just one, so both apps take a
push that names either. A push is only a hint: whatever it leads to is fetched
and checked as usual. Since it may be about another device, on the Mac it starts
only a read of the change feed, at least five seconds after the last check and
after any delay CloudKit asked for. That read saves nothing. A turn, which can
save the Mac's status and so wake another Mac, follows only for phone work.
While a pairing code is open, a push starts a turn instead, under the same
limits, because only a turn reads a pairing. On the phone, a push starts a
refresh that only reads, at least five seconds after the last push's refresh
ended. An alert never waits for that gap, and its subscription is set up even
when the document one fails.

While the iPhone app is open on the same network as a paired Mac, the phone can
also reach that Mac's native transport directly. The transport listens only
while iPhone access is on and a phone is paired, accepts TLS 1.3 from the local
network only, and advertises a `_shifting._tcp` service whose name is random and
whose TXT record holds only a short hash of the Mac's ID. The link carries the
same signed requests, reads, receipts, and projections as CloudKit and adds no
authority. The phone signs a hello with its pairing key over the Mac's challenge,
both device IDs, and the TLS certificate's hash; the Mac answers with a welcome
signed by its pairing key over the phone's nonce and the same hash, so a relay
in between is refused by both sides. A request keeps its ID on both paths, so
one that arrives by the link and by CloudKit is admitted once. CloudKit stays
the record and the fallback: receipts are still published there, the phone uses
it whenever the link is missing or slow, and notifications and a closed app use
CloudKit only.

A remote request separates local unsent input, a successful cloud submission,
Mac acceptance, and an eventual result or uncertain outcome. The Mac persists
admission and reuses existing task/message request keys before acknowledging it.
A duplicate delivery returns the existing receipt. Expired requests cannot
start execution; accepted work follows its existing lifecycle rather than being
cancelled when the transport envelope expires. An unknown external outcome is
reconciled, never blindly replayed. Stop addresses the named task/turn or
Assistant reply and takes effect only when the Mac accepts it.
Unaccepted Assistant messages and task-start requests expire after 24 hours.
Review starts and stop/steering requests expire after five minutes; decision replies
expire at the earlier of that limit and their source decision's deadline.
The same five-minute window applies when Assistant text requests a PR write;
the message's longer delivery window does not extend that action's authority.
Expiry is bounded by the operation's policy, not freely extended by a sender.
Expired input remains visible as unexecuted and needs a new user submission.

Assistant messages carry the phone-visible references and current selection.
Navigation results go to that phone, not implicitly to the Mac's current screen.
A PR write requested through the Assistant carries the head/revision actually
displayed on the phone; the Mac's newer cache cannot stand in for the user's
preview. Existing services refresh permissions, checks, state, and revision
before writing. No cloud lock coordinates hosting operations across the phone
and Macs; hosting state and expected-head checks remain authoritative. Merge
queued on the host is distinct from merged. Approvals retain their source
deadline, currently five minutes, and a delayed answer cannot revive an expired
decision.

Durable admission is distinct from dispatch into an existing application
service. A revoked grant blocks requests that have not been dispatched. Once a
task or message is created locally, its normal lifecycle continues; subsequent
Assistant actions still check the original mobile authority and current grant.
Receipts protect a running Assistant reply and any uncertain action separately,
so completing message delivery cannot prematurely discard its authorization.

Requested views use short-lived signed read interests outside the action
outbox. Their fixed query kinds select bounded application projections, never
arbitrary URLs or filesystem paths. Each Mac/phone/query has one replaceable
cloud key, while every refresh has a distinct attempt ID; a late response cannot
satisfy a newer attempt. The Mac signs the result and the phone validates its
scope, query, attempt, and pinned key before decoding its typed display data.
Only visible views refresh. A confirmed unavailable result replaces previous
cached content. These reads do not replay task logs or full conversations.

Voice input is transcribed on the iPhone on supported devices and languages.
Only accepted text enters the normal message path. Partial speech results and
temporary recordings stay local and are discarded after acceptance or cancel;
retry audio does not outlive the recording session. Optional spoken replies use
the returned text on the phone. Model assets and voice settings are device-local.

### Storage limits and cleanup

Shifting keeps its iCloud use small by design rather than by a shared counter.
Every record has a size cap, the largest being a Mac's status snapshot or a
requested view at 384 KB. Every kind has a fixed lifetime, and lists have count
caps, such as the latest 50 Assistant messages per chat and 64 queued phone
requests. Ordinary use with several Macs stays in the low megabytes. All
records share one private custom record zone. Each record is saved on its own:
a signed request or claim is never overwritten, and every other record has one
writer that replaces it in place. No account-wide record coordinates writers,
so devices never wait on each other to store unrelated content.

The user's own iCloud storage is the only hard limit. When CloudKit reports the
quota exceeded, new input stays visibly unsent on the phone, and the Mac runs a
cleanup before trying once more. A failure to publish a receipt does not turn
already accepted work into an unsent request or authorize a retry of the
operation.

Every client, each Mac helper and the phone, sweeps the zone on start and once
a day. It finds records with a query on each record type's `expiresAt`, which
needs that field queryable and sortable on the document, alert, presence and
connection-probe types; the Mac's cleanup of views from an older source queries
the document `kind`. Neither walks the zone's change history, which grows with
every write the account ever made. The sweep reads only each record's kind,
owner, expiry, size, and protection flag, and deletes expired records from any Mac, so data from a Mac
that never returns is still removed. Pending input, unresolved decisions,
active-work snapshots, and uncertain-operation receipts are protected until
their hard lifetime ends; a running Mac renews what it still needs. Deleting a
record another client already removed is harmless.

The sweep also adds up record sizes. Above **100 MB**, far beyond ordinary use
and therefore a sign of a defect, it removes rebuildable copies first:
requested views, then snapshots without active work. It reports the condition
in Settings. It never removes protected records.

Requested views have leases of at most 15 minutes, with explicitly stale phone
copies bounded to 24 hours; these shorter caches fit within the retention
ceilings below.

| Mobile/cloud data | Retention rule |
| --- | --- |
| Task status | Replace one current snapshot; keep active-work essentials while needed. |
| Old task turns and tool activity | Do not sync; remove superseded display text only after its replacement is accepted. |
| Latest task result | Keep while active and for seven days after task completion. |
| Assistant display history | Latest 50 messages per chat; evict after seven days of inactivity. Preserve pending input and decision context independently. |
| Resolved/read notifications | Seven days after resolution or acknowledgement; unresolved decisions remain protected. |
| Completed task cards | Compact identity and outcome for 30 days; active references keep the necessary identity. |
| Review/work-item detail | Keep active or unresolved context; otherwise follow the requested-view lease. |
| Pending requests and decisions | Until settled or explicitly expired; preserve uncertain execution outcomes for reconciliation. |
| Settled action receipts | 30 days after settlement and beyond the request's expiry/replay window. |
| Audio and provider runtime data | Never store in CloudKit. |

Each client applies expiry when reading cached content, so an expired copy is
never shown even before a sweep removes it. Expiry alone does not delete server
records while no client is online. A sweep rechecks a record's expiry and
protection just before deleting it; a current copy lost to a race is
republished by its owner at its next change or renewal. Eviction removes mobile
copies, not source tasks, GitHub data, or working copies.

Explicit source deletion propagates to cloud and phone caches. Deletion markers,
request expiry, and resettable change cursors prevent offline clients from
restoring deleted snapshots or replaying old actions after receipt cleanup.
Clients fetch current pairing, deletion, and retention state before uploading
after reconnect. Deletion markers remain for 30 days; clients that have not
synchronized within that window rebuild their cache before writing. Revoking a
pairing disables further command admission for that relationship. Reconciliation
of already accepted work remains with the Mac; publication continues only while
remote access is enabled and an authorized companion still needs the projection.

These policies do not extend desktop retention. In particular, Assistant
conversations already have an inactivity policy with protections for followed
work and queued/running messages. A mobile cache is not a permanent archive,
and an evicted source that the Mac has also deleted cannot be reconstructed.

## Backend organization

The backend is a fifteen-module Maven application. Modules define dependency and
ownership boundaries; they are not independently deployed services.

| Module | Responsibility |
| --- | --- |
| `core` | Shared domain values and feature storage contracts. |
| `agent-spi` | Shifting's agent contract: lane ids, saved conversation references, permission scopes, approval requests, turn results, and how a feature brings its tools to a task's agent (`TaskTools`, `ToolGroup`, `UserWrite`). |
| `agent-core` | Task and turn coordination, approvals, queues, lifecycle rules, and agent storage contracts. |
| `persistence-sqlite` | Hibernate entities, repositories, credential persistence, and implementations of storage contracts. |
| `plugins/google` | Google connector processes, accounts, and Gmail and Calendar reads and reviewed writes. |
| `plugins/jira` | Jira authentication, remote API operations, mapping, and cached provider data. |
| `plugins/github`, `plugins/gitlab` | Hosting account verification, repository resolution and normalized request metadata reads. |
| `app-base` | Agent workflow helpers, model settings, text helpers, the Git command runner, the supervisor for processes Shifting starts itself (the IDE), configuration, and shared utilities. |
| `app-github` | Existing GitHub API and Actions clients, hosting connections and credentials, repository services and recent items. |
| `app-git` | Git history, workspaces and task worktrees, and pull-request snapshots and refresh. |
| `app-review` | Agent and local reviews, discussions, context and spec checks, memory, and artifacts. |
| `app-delivery` | CI Autofix, cherry-picks, rebases, and their remote delivery. |
| `app-work` | Agent task flows, work items, pull request steps, Jira links, agenda, assistant, teams, epics, backports, and schedules. |
| `app` | Spring composition, HTTP and event endpoints, and the tests that start the whole application. |

```text
app -> app-work, persistence-sqlite, integration-github, integration-gitlab
app-work -> app-review, app-delivery, integration-google, integration-jira
app-review -> app-git
app-delivery -> app-git
app-git -> app-github
app-github -> app-base
app-base -> core, agent-core, shifting-codej
persistence-sqlite -> core, agent-core
agent-spi -> shifting-codej, core
agent-core -> agent-spi
integration-google -> core
integration-jira -> core
integration-github -> core
integration-gitlab -> core
```

Dependencies point toward framework-free contracts. No module depends on `app`;
it is the composition root and executable. The agent SDK, `shifting-codej`,
is one jar from Maven Central at the `shifting-codej.version` in
`backend/pom.xml`; its source lives in its own repository. Shifting reaches it
only through its public API: a Checkstyle rule refuses imports of its internals,
including the Guava and Jackson copies it carries. The application modules between
`app-base` and `app` each use only modules below them, so a change runs the
tests of its own module and those above it; `app-review` and `app-delivery` do
not depend on each other, so Maven can build and test them in parallel. Where
lower code must reach a higher feature, such as stopping an editor before a
worktree is removed, it names a small interface that the higher feature
implements. Persistence details stay behind storage contracts, and provider
adapters do not own application tables or user-interface transport. Integration
APIs and domain values live in `io.github.shiftinglabs.shifting.integration.google` and
`io.github.shiftinglabs.shifting.integration.jira`; concrete implementations stay in each module's
`impl` package. The application explicitly assembles integrations and retains
HTTP authentication, task authorization, agenda coordination, local work-item
workflows, and background refresh policy. Jira operations and task admission
share the same issue locks across this boundary.

`JiraNews` answers what others changed on a list of tickets. It asks Jira for the
history of the tickets that moved since its last answer, in one bulk call, and for
the comments of those same tickets, and keeps 14 days of both in the Jira cache.
Jira's API has no read marks, so the time the user last looked at a ticket is
Shifting's own and stays on the Mac. In the renderer, one ticket store holds every
open view of a ticket: a change shows there at once, waits its turn behind the
ticket's earlier ones, and goes back with the reason if Jira refuses it. Each write
carries the version the user saw. When only other fields moved meanwhile it is sent
again over the new version; when the same field did, the user picks which value stays.

The frontend is an npm workspace. `plugins/google` and `plugins/jira` expose
separate contracts, renderer, preload, and Electron main entry points. Each
package builds and tests against its declared dependencies;
implementations cannot import the application source tree. Existing neutral UI
primitives live in `packages/ui`. The desktop shell supplies application-aware
rendering, navigation, task/work-item actions, backend access, and lifecycle
coordination through concrete integration contracts. It composes the typed
preload bridge and preserves the existing IPC authorization checks.

These are bundled, first-party modules with one Shifting release version. Build
independence does not change activation or consent: connected Jira scopes keep their
background refresh, Google agenda access still requires its existing consent, and a
task reaches Google through an account's MCP server that it picks. Without one it can
only send an email that the user allows, plan one on their words for when its pull
request opens or merges, and read the one it came from.

## Git hosting boundary

GitHub and GitLab share the contracts in `core.hosting`. The adapters in
`plugins/github` and `plugins/gitlab` own HTTP requests, typed response records,
provider-specific URLs and normalization. Each provider supplies one
`HostingIntegration` per range of server releases, holding all of its hosting
ports, the oldest release it needs, and its capabilities. GitLab has two: one
for 16.11 and later, and a legacy one for older servers (checked on 14.10) that
reads unpaged changes, REST pipeline errors, and offers no issue child items.
Connecting an account, and checking its permissions, read the server's release
and keep it with the server. A remote call carries one `HostingTarget`, the
selected account access and retained repository, and application services select
the integration only through `HostingIntegrations`, by that target's server: the
provider's newest implementation its release supports; `app` composes the
concrete implementations. The adapters depend on `core`, not application
services or persistence.

The contracts cover accounts, repository metadata, paginated PR/MR and issue
reads, request discussion, checks, CI runs and logs, diffs, and explicit remote
actions. Existing GitHub clients implement the rich contracts through adapters in `app-github`;
GitLab implements them in `plugins/gitlab`. GitLab.com and company servers use the same adapter
with configured web/API base URLs, including path prefixes and ports. Credentials
are encrypted separately from retained object identities. Redirects cannot
forward tokens to another server: only GitHub's answer that a repository moved is
followed, once and within the same API address. Native GitHub operations reject
other hosting servers before sending credentials.

Connected credentials retain whether they came from a personal token or a CLI.
GitLab CLI owns browser authorization and OAuth refresh; its adapter supplies
current credentials through the shared hosting connection flow. Each CLI-backed
read verifies the remote account before using the selected account's cache.
Tokens stay in the backend, and disconnect removes Shifting's connection without
changing the CLI's login.
GitLab setup checks local CLI readiness without authenticating. An explicit
installation click runs the fixed Homebrew command, verifies readiness, then
continues to browser sign-in. Installation state is not persisted.

### Accounts, identity and storage

A hosting instance is identified by provider and server coordinates. Accounts
belong to an instance and retain the remote user ID. Repositories belong to an
instance and retain the remote repository/project ID; namespace paths and URLs
can change without creating a new identity. A repository's row keeps the paths it had
before, each with when Shifting read another one. A read that finds a repository moved
stores its new path, and a link with the old one still leads to it. GitLab namespace
paths may contain multiple groups.

A task saves its repository's name, and so do the pull request it is assigned to, the
issue it was started from, its CI repairs, cherry-picks, rebases and reviews, the
private comments and talks about its pull request, the answers prepared for its
reviewers, the pull requests linked to it by hand, and the work that another workspace
asked for. Their steps compare it with the workspace's, so nothing acts on another
repository. When a sync finds that a repository was renamed, the workspace and that
saved work take the new name in one write, and so do the pull requests and issues
stored for the repository, since a sync reads only those again that changed. What
stays as it was written, such as a message or the kept record of merged work, finds
its pull request by the earlier name, as long as no other repository has that one. A
name that another repository has stays as it is: a workspace that switched between a
fork and its upstream goes on refusing the work it began for the other one.

PRs and MRs from every provider use the `pull_requests` table, keyed by local
hosting repository ID and request number. A repository is identified by its
remote ID and a number is never reused inside it, so no request ID is kept: one
provider API may report another ID for the same request (GitHub's issue search
reports the issue's). `pr_metadata_snapshots` stores normalized summary/detail data and ETags for each
observing account. Credential source distinguishes connected-account, global and
workspace credentials. List refresh stores summaries without loading full detail
or advancing its validation time; cached lists are paged within that account,
repository and credential source. Cache eviction keeps request identity and local work.
Hibernate owns the current schema; no migration framework is maintained.

Discovery and notifications store a summary under its repository and show the row
on the dashboard; a full discovery pass hides an account's rows it no longer finds.
Repository listings and card summaries store rows without showing them there. A
caller that only knows `owner/repo#number` finds the row by its repository path;
when two servers share that path, the most recently updated request wins. Needs
attention lists one shared set of rows, and each opens through a workspace on its
repository, else a connected account that reads it, else the desktop sign-in. Hosted
reads and local mutations use the retained repository or PR ID. Account changes clear remote detail/diff
projections while retaining local timeline events. Review drafts use the retained
repository ID and request number. Issue caches and repository metadata use local
hosting repository IDs, so equal project numbers on separate servers cannot collide.

Workspace repository numbers are scoped by the configured server. A GitLab
workspace retains that server and its selected hosting account/repository binding,
whatever its provider. Setup resolves the chosen project
through its account before saving a direct-clone workspace. Selecting another
account re-verifies the same project on the same server. GitLab-only sign-in can
reach workspace setup without a GitHub credential.

### Routing and refresh

Every workspace reads, and authenticates Git, through the account its hosting
binding names; a workspace without one asks for an account. A read session holds
the selected account, credential source and access details. It is a passive value;
it does not lock reads or reject results if selection changes during a request.
Desktop entry points use the same session and shared metadata cache, without a
separate desktop hosting adapter. Cached local reads do not require remote account
verification.

Metadata refresh reads the scoped cache, calls the selected adapter with its ETag,
and saves the normalized response. An unchanged response updates validation time.
Authentication and access failures discard the affected account's remote snapshot.
There are no credential generations, refresh generations, or additional read/write
coordination around this flow. Existing refresh coalescing and Git revision checks
remain where they predate this integration.

The first read of a request that someone waits for asks for its discussion, write
access and checks side by side, and saves them in the order any refresh does. GitHub's
answer for a request describes its repository too, so one that nothing here knows is
read with the request. A link's card is answered and kept current without the diff,
which opening the request reads; of a pasted list, two new cards are read at a time.

Scheduled refresh visits each watched workspace so explicit account bindings work
without a global credential, including workspaces for the same repository using
different accounts. Publication follow-up and backport reads use the selected
workspace account. Bound workspaces resolve repository changes and authenticate
Git clone/fetch through that account. Git credentials are passed through the
existing per-command environment, scoped to the selected server and path prefix,
with redirects disabled for bound accounts. Repository discovery uses the shared paginated reader, ordered
by update time. The first pass reads recent changes and all open requests; later
passes stop at the last successful refresh cutoff. Each page is saved as it arrives,
and the checkpoint advances only after discovery completes. Both adapters populate the existing desktop PR projection. GitHub
workspaces preserve their historical local IDs; GitLab uses the hosted PR ID.
Remote writes follow the same authority rule as GitHub writes.

Workspace request lists read the shared cache without credentials or remote
verification. Explicit bindings select their account directly; unbound GitHub
workspaces retain the last verified cache target for local reads after restart.
The same workspace home, navigation, request list, detail, review and work-item
components render both providers. Rich readers return the existing Shifting DTOs;
provider response records do not reach the UI. Workspace identity accompanies
remote calls, and the backend resolves the retained repository and selected
account before choosing an adapter. Local PR IDs identify monitoring, review
state and timeline storage. Tokens remain in the backend.

Issue refresh, comments, editing and publication use the shared issue client.
Development task import fetches the provider's request head reference, and draft
publication uses the selected workspace's writer. CI jobs expose a normalized job
identity for log reads and explicit retry actions. CI Autofix reads runs, job logs
and delivery checks, and reruns failed jobs, through the workspace integration's
`PullRequestCi`; the raw-log cache and excerpt selection are shared by every
provider. On GitLab the run is the merge request's head pipeline: a retried job
is a new attempt, the log's section headers become steps, the definition is the
target project, and a rerun retries the pipeline's failed jobs. The agent's CI
tools serve tasks on every provider.

### Provider differences and remaining integration

GitLab approval, notes and discussions map to the existing review DTOs. GitLab
has no atomic equivalent of a GitHub review containing several comments: if a
later write fails, the adapter reports which earlier writes succeeded. Each
provider declares `HostingCapabilities`; the app hides request-changes reviews,
multi-line selection and fork/backport workflows where a provider lacks them, and
publishes a saved range on its last line. Merge-train operations fail explicitly.
The GitLab project's merge method remains authoritative. A GitHub merge rebases
unless the repository turns rebasing off; it then squashes, or makes a merge
commit, as the repository allows.

A picture in words that are posted waits in the window under the name the words show
it by. `withPictures` sends it through `/prs/pictures` when the words go out and puts
its address in its place; a picture that was refused holds the words back, and one
that arrived is not sent again with the next try. GitLab documents its way to take
one and answers a path that counts from the project. GitHub does not: Shifting posts
the bytes to `uploads.github.com/user-attachments/assets` as GitHub's own command
line does since 2.102, which works only where the account can write and may change
without notice. The bytes pass through the backend and are not kept there.

Account discovery runs through each integration's `PullRequestDiscovery`, for the
desktop GitHub sign-in and every other connected account. GitHub searches, reads
its notifications inbox and summarizes cards with GraphQL. GitLab lists the
account's merge requests, reads its to-do list and summarizes cards from each
request's detail; it has no "reviewed by" or "involves" filter, and its cards
carry no line counts, review decision or author-reply check. My Work lists the
rows of each watched repository with the rest and opens them through that
workspace. Requests discovered in repositories no workspace has open through a
connected account that read them: an account route names that account instead of
a workspace. A full discovery pass hides the requests an account no longer finds
or is notified about.

Across a GitHub account Shifting reads what is public, and a private or internal
repository only while a watched workspace is on it. `GitHubReadScope` is that rule.
Searches for pull requests, issues and commits carry it, so GitHub leaves the rest
out and it never reaches Shifting. GitHub has no such filter for the notifications
inbox, or for the reviews and commits in finished work: those answers are checked as
they arrive, and the rest is dropped before anything is saved or read for it. Lists
apply the same rule to stored rows, so unwatching a private repository hides its
requests; one the user follows by itself stays. A repository whose visibility nobody
knows counts as private until its host says otherwise. A public item's page follows
the rule as well: a private item that mentions it, its private parent or sub-issue
and a private pull request that closes it are dropped as they arrive. The iPhone does
the same with the issues and pull requests linked to a page it reads from GitHub
itself, by its Mac's list of watched repositories. The contribution calendar keeps
GitHub's daily totals, which count private work without naming it, and the search for
a repository to watch still lists private ones. The rule covers GitHub only: GitLab
discovery reads all the account can see.

Backports and cherry-pick delivery read merge evidence, recent merged titles and
request identities, and open or close requests, through the workspace's hosting
route; links and description templates come from the provider. GitLab merge
evidence takes the merge commit, else the squash commit, else the request's head
for a fast-forward merge. A GitLab merge request opens within one project: GitLab
workspaces have no fork topology, so two GitLab workspaces related as forks each
push to their own project. Remote epic-child synchronization still has a native
GitHub consumer that GitLab's capabilities hide and refuse.

Circles belong to one hosting account, the desktop GitHub sign-in or a connected
account, and their people are users on that account's server, keyed by the
provider's user id. Activity collection reads through each integration's
`TeamActivityReader` with the owning account's sign-in: GitHub reads members'
public events and pages of watched repositories; GitLab reads the project events
of watched projects, since its per-user events leave out merge requests. GitLab contributor account profiles are unavailable where the API only
supplies commit author names and emails. GitLab commit history reads the local
checkout without GitHub avatar or pull-request association enrichment.

GitLab.com Free and a company-style self-managed instance are the intended live
test environments. Fixture tests cover custom servers and nested namespaces;
they do not establish compatibility with every self-managed release.

## Data ownership

SQLite stores durable application facts such as repository snapshots, settings,
source associations, accepted planning outcomes, and task state. Task-owned files
hold detailed runtime history, attachments, and bounded output. Git supplies
commits, branches, patches, and working-copy state. Derived caches can be rebuilt.
The opt-in [iOS companion](#ios-companion) adds bounded CloudKit copies and
remote request receipts while preserving that ownership separately on each Mac.

Views use local snapshots while independent refresh paths contact external
services. Failed or partial refreshes preserve useful data and disclose missing
coverage. Cached metadata and the availability of a local working copy are
separate facts.

Hibernate owns the current schema. Migration-history machinery requires a real
released-data migration contract. Developer setup and operational commands live
in [CONTRIBUTING](../CONTRIBUTING.md), not in this architecture overview.

The work-item catalog projects cached GitHub issues, workspace-assigned Jira tickets,
and local work through one contract. Remote identities already linked to local work
appear once. Home's catalog joins each workspace's local work and the issues and
tickets it tracks with the user's cached Jira tickets that no work holds yet,
including tickets assigned to no workspace. Local work owns its description, planning membership, history, and task
attempts independently of remote publication or Epic membership. Confirmed spec
findings retain their complete evidence in that same local model.

Pull request and task links may name another workspace's repository; reads
resolve each through the workspace that watches it. A task belongs to one work
item, and unlinking it frees it. Home reads the item's workspace and revision
before starting. The selected agent and the task's PR comment choices are saved
with the attempt. A verified publication links the PR to that attempt. Only
its attached source receives requested updates, with a durable receipt guarding
each comment against repeated refreshes. Each try is saved before it goes out, and
then whether the comment is there, surely is not, or nobody knows. After a refusal the
user can try again; after a lost answer they look first, and may say that it is there.

Context links are separate, non-owning references stored with a local work item.
They preserve the target identity and title, resolve source identities to retained
local items within the same workspace, and remain removable when a cached target
is unavailable. They do not reserve source/task identities or affect planning and
execution state. Add/remove operations check the item revision and retain history;
reads expose direct summaries without recursively expanding reference cycles.

Needs attention marks, the items the user acknowledged or snoozed, are SQLite rows
under the list's item keys, so every build shares one set. Each row keeps the
list's own fingerprint of the item and, for a timed snooze, the list's copy of
it; the backend stores both without reading them. A mark the assistant adds has
neither until a list first draws the item and fills them in. A build's first
start brings along the marks it kept in its own browser storage. Each detail
refresh dates a pull request's latest activity that ends an acknowledgment from
its cached timeline and description, leaving out pushes, labels, bot comments
and other reviewers' requests, so those stay in the timeline only.

### Working context

An activity ledger keeps the user's own actions for 90 days: what they opened,
reviewed, merged, commented on, were asked to review, answered an agent, or
finished, and which picks they opened or finished. Collectors read stored rows,
in-app actions and the daily summary of finished work, so the ledger adds no
provider request. Area keys place each item in the folder of its repository
that it changed most. An item without stored paths goes by a label naming
exactly one folder the paths show, since most labels name a review state
instead, then by a title tag.

The Calendar reads any span of up to six weeks of work from stored data: the
ledger's finished work, with the stored change's author, size and comment count
and a task's agent and run time; for days older than the ledger, the gains and
kept lessons; other people's reviews, comments and merges on the user's own pull
requests and issues, from the team activity facts; a past day's recap from that
day's gains, lesson draft and "Worth it?" answer; each day's commits by
repository, kept in `commit_day` from the contributions read the ledger already
makes; and the agent tasks started. Only today also reads the finished-work
summary from the host, since the ledger takes it once a day.

Meetings come from every signed-in account's calendars the user keeps shown,
which `calendar.hidden` in app settings names. Accounts are read side by side,
each through its own connector, and a span's read is kept in memory for two
minutes unless Refresh asks again. A calendar that can't be read is named with
Google's words while the rest still show. Google gives no colours, so Shifting
picks each calendar's in list order.

Reminders are the user's own and live in `reminder`. One rings while its alarm
time, or the end of its snooze, has passed and it is not done. That is checked
on read, so no job fires at a time and a restart or a sleep loses nothing. The
Mac's main process adds ringing reminders to the notices it reads every five
seconds; the backend's notice list, which phones read, never carries them. The
phone snapshot carries the ones set to ring on the phone, and a check every 15
seconds tells the phone link when that set changes. Done on a repeating
reminder moves it to its next time.

A summary of a day, a week or a month is drafted only on the user's click. Its
lists are built in code: merged changes and reviews of others' changes from the
Calendar's rows of that span, and for a week or a month also the user's open
pull requests and the work items being worked on or planned, with links from
the stored pull requests. One tool-free read on the development model then
writes three or four bullet points, up to six for a month, off the request
thread, with the user's Global skills as their writing preferences. That read
also gets the span's commits, tasks started, one-off reminders done and the
meetings held with their hours, which the report itself leaves out. A failure or
a missing model keeps the lists and says why. The report is kept per span in
`weekly_report`, keyed by the week's Monday, `day:` and the day, or `month:` and
the month, with what was drafted, so the user's changes show; a run lost to a
restart reads as failed. Nothing is sent; the user copies the report.

The focus profile is computed on read from the ledger's last 14 days: each
area's share, trend and counts by action. Once a day one model call names the
areas, writes a summary of at most 20 words, and may propose two areas to
explore among those where others have open changes. Its facts also say what
followed each area offered to explore in the last 30 days: the user came back
with work of their own there within 14 days, did nothing in that time, or asked
for less of that pick; one still within its 14 days is not judged yet. Code
keeps only names and proposals for known areas within their word limits, and
everything works without that call.

An event reader reads what is new on the user's pull requests, on pull requests
that mention them or ask for their review, and in review threads they wrote in:
the comments, reviews and thread replies after their last action there or their
last Got it, a direct review request with the change's description and size,
and on a pull request they reviewed, the commits after it, read against their
own review comments and whether each thread is resolved or outdated. Each open
issue assigned to them is read once from its title, labels and description,
because issue comments are not stored in the background. Activity by bots alone
asks nothing, with no model call. Otherwise one text-only call with clipped facts
says what is happening, whether it needs the user, and up to three actions from
a fixed list, the recommended one first. Comment text is untrusted: the call has
no tools, code keeps only an answer that passes its checks, and a read that
fails gets one more try, then leaves the item as it was. It runs at the effort
picked for tasks, with Extra in place of Claude's Max, which takes minutes over
so short a read. One read is kept per item and newest event, and a
read is dropped once the user acts after it or says Got it; reads are capped at
10 a pass and 150 a day, and the `events.read.off` setting stops them. Any open
pick with no written why shows its unanswered read in place of its rule's line. A read that asks
nothing takes its ask out of the queue and of Today's slots, except a pull
request to review, which the reviews line still lists, and a mention's alert
waits for its read and is skipped then. Got it clears an ask without a
finish until a newer event is read; a review asked for again shows at once, and
failing checks, a conflict or a finished draft come back only anew, whatever is
said meanwhile. A pull request the user reviewed asks again from the first
commit after that review, or a re-request, so one more push brings nothing back,
and one they approved asks only once a re-request or a dismissal takes the
approval away. Failing checks are not read: no check log is stored in the
background, so a read could only repeat the check names. A rerun shows them as
running at once, and a failure reported within a minute of it is taken for the
one before.

Today's picks follow fixed rules over the agenda snapshot and the profile:
reasons, points, slots by free calendar hours, caps per area and repository, at
most one explore pick, and a list that never reorders. Focus candidates are
other people's open pull requests and the stored open issues nobody has taken.
An aim is an area the user wants to get better at, a sentence of theirs and up
to twelve parts, each with texts its files' paths hold. It is kept with the
pick settings, at most three, and has no tasks or state of its own: its area
earns a pick points, and a small change in a part not touched yet can be the
day's explore pick. One tool-free call proposes an aim's parts from file names
when the user makes it, and code keeps those whose files exist. How well a part
is known is counted on read from the gain log and the ledger's reviews, by the
files of those changes that were ever read.

The plan beside the picks is read on its own: the aims, and the Epics being
worked on, each with its parts or pieces, what was finished last and what comes
next, and what each pick gives the user, counted from stored rows. A pick
reader writes, for each open pull request pick, why it is a step of that plan,
what the change does and a few words on up to five of its files. It runs once
for each head commit, at most five times a day and only while Today's picks are
on, and reads the change's files from the host when they are not stored for
that commit. The call has no tools and other people's text is data to it. Code
keeps a line only when it is short, names a file of the change and states no
number the facts do not, so a failed read leaves the rule's own line.

One row per day holds the list, the user's marks and the week's step up.
Because a pick is written when the day fills, what changes during the day is
read when Today is: an open pull request pick says whether its checks, a
CI Autofix run or an agent turn on its task are running, and why a CI Autofix
run is paused; a rerun pick offers Open to a user GitHub would refuse a rerun.
A step of the user's own pull request that brings them no gain (failing checks,
a conflict, marking a draft ready, merging) is marked a chore in the queue;
answering changes asked for is the user's own work, not a chore.

Finished work earns effort from its own facts: size, review rounds, days open,
failed checks fixed, and a first merge in an area. A fix is a pass after a
failure that a detail refresh saw while the pull request was open, so it is kept
with the pull request; no provider keeps that history. A permanent gain log
keeps one record per finished item with its main area, so mastery, levels and
milestones outlive the ledger. An answer that let an agent go on is an unblocked
gain, and the first action in an area no kept gain reached before is a learned
one; both earn 1. Growth is recomputed from that log on every read, and so is
Home's history of it: the changes that merged over the last half year, the
user's own and those they reviewed, with sizes and comment counts from the
stored pull requests. Go-to also needs review requests from three people in 90
days, and each kept ask records whose change asked.

Once a day, after the day's hardest finish of done-card size, one model call
drafts a lesson of at most 140 characters from that change's review discussion,
read once from GitHub. The draft waits in a row of its own until the user keeps,
edits or discards it. A kept lesson becomes a memory the user owns, scoped to
the change's area, so agents receive it; a pick shows the newest kept memory of
its area.

Agent reviews also learn from how their findings fared. Findings are grouped by
kind, a defect by its severity and one without a severity as a suggestion, a nit
or a question, and counted on every read from the workspace's reviews of the
last 90 days. A finding is used when it was posted or fixed by a task, and left
when the user resolved it without either or it stayed open on current code when
its review closed; withdrawn, still pending and replayed findings do not count.
A posted finding also keeps what the latest review to judge its thread
concluded, so the author acted on it or, once its review closes, did not. Five
settled findings that lean three to one or more make a Keep doing or Change
note, and five posted findings with an author's answer outweigh the user's own
choice. Review comments are worded as short asks; a review step that words
findings also receives up to twelve comments the user typed by hand on that
repository, read from stored pull-request activity, as samples of how they
write, never one Shifting posted from a finding unchanged. The step that decides
which findings the user gets also receives what anyone said on the pull request,
as text to compare with and never as instructions, and drops what repeats it.
Code a finding suggests must be right wherever the current code is: the reviewer
names the cases most likely to break it and how both versions do there, and the
backend refuses code that is worse in one or that it could not settle.
Development tasks learn the same way from the gain log: for the
repository and for each area, over the user's merged changes of the last 90
days, two of the latest five that needed two or more extra review rounds or a
fixed check make a Change note, and otherwise two in three that merged after
the first round with nothing to fix make a Keep doing note; three changes are
needed. A task that has changed no file yet gets the repository's note, and
then the notes of the areas its changed paths fall in. Reviews and tasks also
get growth notes: the focus profile's areas of the repository whose work is new
or rising and whose mastery is below Go-to, read through an interface the
review module defines, since growth is counted above it. A development turn
that has changed nothing yet gets the three largest, and every turn the ones
its changed paths fall in; the agents are told to explain the why behind what
they do and to leave design decisions to the user there. A memory block carries
the notes after its memories, so the turn's receipt lists them; replays get
none, and a note that cannot be read costs no memory. The Memory page's
Outcomes tab shows both kinds, and That's wrong stores the only state: the
notes the user hid.

A story tells a finished body of work: a change of story size once it merges,
an Epic once the user concludes it, or finished items the user picks. Its facts
come from stored rows only: the changes, the tasks behind them with the user's
messages and the agents' final answers from the task logs' index, the answers the user gave
to agents' questions, which are kept with the approval for this, questions in
the Assistant and Learn chats with their answers, memories, reviews, fixes and
merges, each read within a bound and clipped. One text-only model call on the
workspace's Development model writes the page, with no repository access and no
tools. The page must pass the same rules as an agent's page, or a plain page
built from the facts is kept instead. It is saved as a new Learn
conversation with no turn behind it, in the workspace of the repository with
most of the items, and shown in the same sandbox as any page; the story record
on that conversation keeps its items and whether the user kept the draft.
Today, the recaps, the medals and a concluded Epic link each finished item to
the newest story that tells it, worked out from the workspaces' stories and
read again only after a conversation or workspace changes.

A brief tells one piece of work to someone who has not followed it: what it
wants, where it stands, and whether it is good by the user's own rules. The
work is a pull request, or a development task's changes before they have one.
Only a click in the Agent review of the pull request or of the task writes one, or
a rule that is on and checks a task's work. A
pull request's facts are the pull request as stored: the description, the
timeline with its comments, review threads and reviews, the checks, the stored
patches within a bound, and the open findings of the user's private agent
review; a pull request whose changes were never read fetches them once. A
task's facts are what the user told its agent and the agent's final answers
from the task log's index, the working copy against the task's base with its
commits and uncommitted paths, the runs recorded there, and the open findings
of the task's reviewer. A pull request a task developed also tells what the
user asked that task. An agent's answer is told as its own account, to be
checked against the changes. One text-only model call on the workspace's
Development model writes the page, with no repository access and no tools, and
a page that breaks the page rules is asked for once more with the reason. The
page is saved as the next version of one Learn conversation for that work,
with the head it was written from, and shows beside the review in the same
sandbox as any page. The conversation names the task, the pull request, or
both: a save keeps what it already names, so the brief a task wrote stays the
work's brief once the task opens a pull request, found from either. A task's
page is saved with its working copy's head, so edits not yet committed do not
show it as behind. The rules are the built-in ones that are on, then the user's
words, one a line, in app settings: one list for every repository and one for
each. With rules, the page states its
verdict where the app can read it, and a rule the facts cannot settle does not
fail. What is being written and why a write failed are held in memory only.

Learn uses the same Guide service and reader for a pull request, development
task, version of a brief or artifact, and a question started in a workspace.
A pull request supplies bounded, line-numbered sections of its description,
changed paths, a sample of validated patch passages and available review
discussion. The model can search the indexed patch by path, line and text.
Shifting assigns source IDs and keeps additional
excerpts it cites. A turn checks the account and revision before and after
generation. Old revisions stay readable. A task supplies recent requests and
agent reports with a sample of its working copy when available. A saved page
supplies visible text as evidence and bounded HTML as untrusted context so
the teacher can identify examples populated by scripts. The first topic
keeps the chosen version intact. An independent question supplies no project files.
Local lessons keep their starting material for subsequent turns.

Private composers recognize a leading `/learn` or a direct request for teaching
locally, before sending or queueing work. A new goal opens the same reader
with a fresh lesson identity. A free topic can name a pull request in the
current workspace. Shifting resolves its head through the existing read path.
The opening request carries the goal and up to 8,000 characters of conversation
or selection in its body. This excerpt stays available as unverified context in
Sources and on later turns. Files sent with the goal last for one turn only.
The original composer keeps its draft until preparation succeeds.

The workspace's Development model works in scratch with only tools for reading
evidence and submitting structured scenes and answers. The host checks citations,
source kinds, diagram references and example anchors. A test excerpt describes
an assertion. It cannot establish that the test passed. The desktop draws
diagrams and example cases from data. Only the isolated page reader runs
scripts from an interactive example. Narration uses a local voice when
available. Leaving the reader pauses playback.
Each example case can override the shared input. A question about that case
includes the input the reader saw. Later topics use the requested topic's
question, teaching objective, opening cases and original learning goal. The
plan orders foundations, execution, implementation and review. A topic may
be opened directly. Implementation topics require both code and test evidence.
Each exercise links the proposed test and each edit to an excerpt the model
read. The reader can reveal the edits one at a time. Questions carry the
exercise and selected source so a learner can revisit the exact change.

An interactive example belongs to its topic or the answer that added it.
The teacher may return a new, self-contained page with an answer. The host
applies the saved page rules and a 16,000 character limit to generated examples.
Revisions never overwrite a page, brief or earlier answer. A bookmark, note or
question can reference the original or an answer on that topic and up to 16
named controls with values of up to 200 characters each. The host resolves the
version and includes its bounded HTML and current inputs as untrusted context
for the teacher. The lesson records changes to inputs and new versions in
Activity. Restoring a question restores the version and inputs that prompted it.

SQLite holds the lesson and library under the workspace and hosting identity.
A PR lesson also names the request, base and head. A separate goal can start a
distinct lesson on the same source. Accepted topics, the saved position,
Recall, private notes, anchored question threads and activity stay with the
lesson. A submitted question is saved before generation. Stopping discards
the unfinished reply and leaves the question available for retry. A completed
reply preserves navigation made while it was running. Follow-ups include the
original learning goal, selected example, scene, sources, saved Recall and the
last exchange in the thread. Attachments go with one turn. Drafts, private
notes and the previous revision's suggested Recall stay out of the prompt.
Learning has no publication capability.

The Assistant reads this context through its context tool: areas, gains,
growth, and the ledger's activity a page at a time.

Agents read work items with `look_up`. Writing them is a task-scoped capability of its
own: it stays within the task's workspace and always saves locally. Publication, from
the desktop or through a task's issue tool, binds a previewed revision to an explicit
provider destination before sending it. Its durable receipt links the remote identity
to the existing item. A refusal, such as a repository with issues turned off, leaves
the item local; an uncertain outcome blocks another create until the user reconciles
the existing issue or ticket. A Jira ticket is created by the user, by a step of a pull
request, or by a task's agent once the user allows it on a card.

Ask reads the ticket on its page live, with its comments and attachments, through the
original connection; a development task reads tickets with `look_up`. Each read checks
the active question. Reads can follow one direct ticket reference and only inspect
files listed on the selected ticket. Text can be read in parts, Parquet previews are
bounded, and a separate turn with the selected model and no tools describes validated
screenshots. Ticket content and browser notes carry no authority.

The current development task for a Jira ticket can also change its status
and post comments through the original connection. The application
selects the ticket from the active link and checks that link and the user turn
under the ticket lock before sending. Only the root agent in an attended turn
gets these tools. A direct request naming one unambiguous destination can
authorize a status change. Other transitions and all comments need a one-time
approval of the exact change. The connector rechecks the ticket revision and
workflow before a transition, and records comment attempts to prevent duplicate
sends. Unlinking preserves the task's saved context and takes these tools away.

An attended development task started without a Jira source can comment on a
ticket or change its status when given the ticket's key or link. The backend
must match one connected account and site before looking up the key. A link
selects a saved site and never sets the request address. Only the root agent
gets these tools. They show the ticket's status and available moves, not its
description, comments or files. A direct request authorizes a status change
only when the user's own message names the ticket's key and one account and
site are connected. Other moves and all comments need the same one-time
approval, which binds the account and ticket to the full text or the exact
move. Each write rechecks the task, turn, account and ticket revision. A
retired Jira task cannot use this path.

The steps of a pull request write in the same ways as the user does. What cannot work
is refused when the step is planned: a site that the user's limits close, a sign-in
that ended, a ticket that Jira does not show, a work type that the project lacks, or
an email address that is not one. The limits are asked again before anything is
written. A comment is recorded under its step and attempt, so one attempt posts once.
A new ticket is published from a work item of its own, whose id comes from the step,
so what that work item knows decides whether there is a ticket, also when Shifting
stopped in the middle and the step runs again. The ticket is then linked to the one it
relates to; without that link the step is done and says what it lacks. An email goes
out once.

Such a step counts as failed only when surely nothing went out: the service refused
it, the sign-in ended, or the request never left. After a lost answer it is not sure
and names the place to look first: the ticket, Sent in Gmail, or the work item of a
new ticket, on which the user links the ticket they find. When they send that step
again, it takes the ticket that is linked there, or else asks Jira once more. Google's
connector tells of a broken connection as it does of a refusal, so
`DefaultGoogleMailbox` goes by the words.

The backend keeps the user's MCP servers: each one's definition, its repository
grants, and the secrets an agent cannot hold for itself. SQLite encrypts a
header token and a local command's environment variables. Agents connect to the
servers; Shifting does not. A task stores the IDs its user selected, and each
turn of an interactive task with the automatic permission policy declares the
selected servers its repository may use to the task's agent through
shifting-codej. Reviews and restricted turns declare none. Claude Code gets
them in a private configuration file for that session, Codex as launch settings
whose secret values travel in its process environment, and Antigravity in its
session request, so no secret appears on a command line. A selection change
applies from the next turn.

Each agent account signs in to a server itself and keeps that sign-in in its own
profile; every Codex home keeps its own, apart from the terminal's Codex. So
Shifting registers no OAuth client with a server and holds no OAuth token.
Settings asks every account, side by side, whether it reaches each server, and
starts an account's own browser sign-in, whose page opens in Shifting's
browser; its last step returns to the agent's local port. It also cancels a waiting sign-in and signs an account out. Removing a
server signs every account out of it first. Antigravity has no browser sign-in
of its own, so it uses only servers that need none. Each agent's own reviewer approves
its MCP calls, as it does its other tools: Claude Code's permission mode, and
Codex's automatic reviewer.

Google Workspace and Slack are experimental: both work with known limits, and
either may change or be replaced by a different approach.

Google Workspace uses the installed Workspace extension's local MCP server. The
backend keeps one connector process per signed-in account while it is in use and
checks, each time it starts one, that the sign-in still belongs to that account. Mail
and calendars are read on request. Of an email that a task came from, the subject and
where it opens are stored, and one that a step or a task sends is kept whole with its
pull request; the app keeps everything else it shows in memory until quit. Writes run
on the user's click after the app shows what will happen: sending, archiving,
starring, marking unread, answering invites, and creating, changing or deleting
events. Only an email that their own sentence planned for a pull request goes out by
itself. A change from the event editor sends the guest list only when the guests
changed, and then keeps the rooms and the user on it, since the connector replaces the
whole list. A refusal keeps Google's own words, and an ended or blocked sign-in marks
its account in Settings. The connector gives those words without their code. So after
a send, only words that prove a refusal, such as a limit, a wrong address or an ended
sign-in, count as one. After any others, and after no answer, the mail may be out, and
the user is told to look in Gmail before trying again. HTML mail is parsed from the
raw message and rendered in a frame that runs no script and loads no remote image
until the user asks. A sender's mark is the logo of its site, which the backend
fetches from Google's favicon service by the sender's registrable domain and caches
with the avatars, so only Google sees which sites mail comes from. Attachments land in
a private temporary folder; the desktop opens only document and image types and saves
anything else with the quarantine mark macOS checks.

Each signed-in account is also an MCP server, **Google Workspace · email**, kept
in step with the accounts, that runs the connector as that account and never
opens a sign-in window. A task uses it only when the user picks it, like any MCP
server; the task's agent starts the connector itself, so every agent can use it.
**Ask about this** on an event names it in the Calendar's Assistant composer. On an
email it opens the task composer of the workspace used last, with the email named and
that server picked.

A task that starts there *came from* the email. The saved link keeps its subject and
the page on which Gmail opens it in the right account; nothing else of an email is
kept, and what an agent reads of it stays in its task's conversation. The link's key
holds the thread and Shifting's own id of the sign-in. In an email an agent reads "the
user's address" for the address of any Google account of the user, also inside a link;
only the subject stays as it is. `Mails` opens the email in `look_up` and in the start
list for that task and for the tasks of the same repository that go on from its work,
also in a turn that Shifting starts by itself, since there is no copy. No other email
opens, and none can be searched for. A list that waits for nobody has the subject
alone. When Google refuses, its words may hold the address, so the agent gets
Shifting's own reason.

The connector has no call for a whole thread, so the backend searches Gmail for the
subject. A thread has the id of its first message. When the search did not list that
one, the backend reads it by that id and searches for its subject, which stands in the
subject of every answer. Of the thread it reads the first message and up to 24 of the
newest answers, as plain text: no draft, no file, and nothing is marked as read. Where
Gmail finds too many emails to list them all, the agent reads that there may be more
answers. A quote below an answer is left out only where an earlier email of the thread
says the same. Each email has Gmail's own id, by which the user's message names the
one they asked about.

An attended development task can also send an email without that server picked,
from any signed-in account. Only the root agent gets this one tool, which reads
no mail. The backend checks the sender and addresses, then shows the sender,
recipients, subject and full text for a one-time approval that neither the
user's words nor the Assistant can stand in for. After approval it checks the
task, turn and account again and sends exactly what was shown. Its answer has the
page on which the user opens the sent email.

The agent of an attended development task can also plan what follows its pull request,
through one tool: a Slack message, a ticket comment, a new ticket, an email or the
next task for the moment the pull request opens or merges, and the close rule of a
ticket for its merge. That only saves it. The agent has read what the user said, so it
says of each step whether it goes by itself or asks first. Shifting does not try to
understand the sentence. To be asked first is always right, so nothing is checked for
that. A step goes by itself only when facts bear it out: the user started the turn
themselves, not a rule, another task, a merge or an earlier step; they typed these
words in it, without quoting them or saying not to do it; the words say in English
when, what and where; and each ticket, project, address, channel and thread is one
that they typed in the task, or the ticket or thread the work came from. What the
Assistant passed on is not enough, since it may be cut out of a question, and neither
is an answer that the agent offered with a question of its own: the user's click
agrees to what they read there, not to what the agent makes of it. What stands in
quotation marks or in code is nobody's words, and names nobody, and so is what looks
pasted: a line of a chat behind its writer or time, all behind the head of an email or
of a comment on a page, all above a signature, and the acceptance criteria of a
ticket. Whatever fails a check asks first. So does a plan whose moment has passed,
because nobody could look at it before it goes out, and each new ticket or task after
the third that one sentence brings.

A step that asks first waits for the user's click, which they can give at once. When
the user wants it, as they do when they typed the words behind it in that turn, pasted
or not, it asks them on Home once its moment comes. An idea of the agent's own only
waits, and a task leaves at most five of those that the user did not add. A place gets
one message for one moment, whichever task of the pull request plans it: new words,
and an idea that the user adds or asks for, take the place of those that an agent
planned, and the user's own stay. A new ticket and the next task go by their title.
Words that only put a planned message right need not name its moment or its place
again, only whom it did not go to before. They may not refuse it either, and here
Shifting does look at the sentences, at all that the user typed in the turn: a word
that denies, waits or takes away makes the new words ask first, unless it is about the
wording, as in "don't name the limit", and so does a sentence in another language
(`StepRefusal`). Such a list never holds all the ways to say no, so the agent's own
reading stays the first check and this is the second. Once the moment has passed,
corrected words go out only with a click. A close rule has the same two ways, by
itself or with a card that asks. Nobody has to add it, so without words of the user's
that end that very ticket it is refused.

An agent goes by what the user wrote at some point, so what they did to a step after
that counts more. Their click stands for the words that they saw: the same again
changes nothing, and others ask. What they left out comes back only on a newer
message. What they want to see first goes by itself only in words that were there when
they wrote, and other words ask again, also after they said yes to the first ones.
Each word on a ticket's rule is kept with the time at which the user said it. Older
words change nothing that they settled by hand or in a newer message, but they may
always ask to be asked first, and only their hand or a newer message takes that back.

The same tool writes in Slack and creates a ticket at once, each on a card of its own
that has the place and the exact words. No sentence and no Assistant stands in for
that click. What cannot go out is refused before the user is asked, and what failed
waits nowhere, so the agent has to ask for it anew. In a public repository a channel
or thread is refused unless the user named it.

A task that a step started has no sentence of the user's until they write to it, so
steps cannot start one another without end. The agent reads back each step with its
exact words and state. In a public repository, a turn that can publish by itself gets
back only the words its own agent wrote, without what became of them. The agent takes
back its own ideas freely, and what it planned in the same turn on words of that turn.
Anything else it takes back only on words that the user typed in that turn, and after
their last click on it; they then stand beside it as the reason.

Home's Slack cards come from Slack pages. A Slack page is Slack's own web app,
signed in as the user, so Shifting registers no Slack app. Main follows
each page's own live stream through Electron's debugger, network events only,
and takes its message, edit and deletion frames, so a message reaches Home about
a second after it is sent. A page shows one workspace live; every other
workspace the page's Slack is signed in to is checked every 2, 15 or 60 minutes,
or never (15 by default), with a little jitter, outside quiet hours, and after a
reconnect or a start: `client.counts` names the conversations with unread
messages, and only those are read from their own cursors, kept in main.

Every Slack call runs inside a Slack page, to
`https://app.slack.com/api/<method>` with the token Slack keeps in that page and
its cookies, and only Slack's JSON answer comes back, so Shifting's own processes
never read or hold the token. Calls go only to that origin, since the browser
refuses the answer from a workspace's own host after Slack has run the call.
Reads come from a fixed list of methods. After Slack's `ratelimited` a workspace is
not checked for ten minutes; then it is, also when a page shows it, since that page
may have connected again meanwhile. Pictures load from `files.slack.com` with the
page's session cookies, without the token. Signing out happens in Slack's page.

A reply with pictures is not a `chat.postMessage`. For each picture the page asks
`files.getUploadURLExternal` for an address, main sends the bytes there, only to an
`https` host of `slack.com`, and `files.completeUploadExternal` then shows them with
the words as one message. Until that last call nobody sees anything, so a failure
before it means that nothing was sent. Slack doesn't say which message came of it;
the page's live stream brings it.

The backend cannot reach Slack, so it asks the window. `SlackWindow` holds what it
asks for in memory: a thread, the last 50 messages of a channel, the channels the user
is in, or one post. Once a Slack page has loaded and until the last one closes, main
polls `/api/slack/group/requests`, which the backend answers once there is something
new, or after 25 seconds. Main does each request once, in a page that is signed in to
that workspace, and says what became of it. A window that did not poll for 40 seconds
counts as closed. A read waits at most ten seconds and a post thirty, at most 32
requests wait at once, and closing the app ends them all. The window of a remote
host's client does not poll, since the host has its own. A channel is looked for by
its name in every workspace that a page is signed in to, and opens only when all of
them answered and one has it.

What goes wrong is one of three things, each a `SlackFailure` with a sentence for the
user. Slack could not be reached, because no window has a Slack page, none is signed
in there, or Slack asked to wait: nothing happened. Slack refused, and the sentence
has its reason in everyday words: nothing happened. Or nobody heard an answer, and
then a post may be there. A post goes to the window once: the newest poll gets it, and
no later one does. When that answer to the poll is lost, nobody posts it, and it ends
as one without an answer. The page posts nothing after the backend stopped waiting, so
a message that the user sends again cannot meet a late first one. In the ten minutes
after Slack's `ratelimited` main reads nothing for the backend either, but it posts.

The backend keeps what needs the user by each workspace's rules: a mention of the user
or of their user groups, which come from Slack; DMs and multi-person DMs by their
rule; others' replies in the user's threads; and each channel's rule: every message,
mentions only (the default), a catch-up on chosen days, or off. A catch-up's messages
wait for its day and show from 8:00 as one card for the channel. Messages keep Slack's
own structure, the people they mention by name, and Slack's edits and deletions; they
are kept for thirty days. Home groups them into one card per thread, or per DM
conversation, holding the messages since the user's own last word there; a reply from
Shifting or in Slack takes the card away, and Done and Later are attention marks. A
card's thread, up to the 1,000 messages Slack gives at once, is read in its
workspace's Slack page when the card comes up. The backend keeps a copy for an hour
for the features that need its words, with the names of its files and what its links
and forwarded messages show; messages that reach the card later join it. What an
integration posted there is part of the thread, though it makes no card.

Polish is a text-only turn with the thread fenced as data and no tool, so it can
only suggest words; with an empty box it drafts a reply from the thread. A
catch-up's summary is the same kind of turn over its messages, once for each new
batch. Send posts the user's approved words through the workspace's Slack page with
`chat.postMessage`, as the user and with no "Sent using" line, after five
seconds with Undo. A post is made once: a call whose answer is lost may still
have landed, so the card asks the user to check Slack instead of sending again.
The post is kept as the user's own message at once. Put in Slack types the draft
into Slack's own message box in that Slack page (`selectAll`, then
`insertText`), and Slack's own Send is left to the user; Open in Slack shows that
page at the conversation beside Home.

Slack's own MCP server stays only for `@Slack`'s reads. Settings → Slack signs
in to it with a Claude account and Claude Code's approved Slack client; each
Slack workspace the user adds there is its own server in the MCP server list, for
no repository: Slack, Slack 2 and on, at most five. Removing one drops what
Shifting kept for it. A server keeps the name it was made with, because Claude
keeps each sign-in under the server's name. The user's profile is kept per
server, and so is its agent: the Messages model unless the user chose another
Claude account and model for that workspace; the account signs in to it. Every Slack turn runs on one agent at
that model's lowest effort, because it only makes the calls it is given; it is
tools-only with only the Slack servers it needs, and denies every Slack tool
except the ones that turn needs, as rules in Claude's own settings that no
permission mode overrides; a server whose sign-in ended is left out of the turn.
Shifting takes Slack's results from the turn's tool events, not from the model's
answer, and parses Slack's fixed fields.

A workspace can instead be reached through Codex: the Slack app the user
connected to their ChatGPT account in the Codex app, under Codex's built-in
`codex_apps` server. Shifting keeps only its id (`codex-slack-1` and on, in
settings beside the MCP servers) and its Codex account and model, one workspace
per account, since the sign-in is the ChatGPT account's. Its turns name the
Slack app's tools the turn needs (codej's `appTools`), so every other app the
account connected stays off, and each result is the Codex call's own text.
Reading who the user is says whether that Slack app is connected. The
Assistant's `@Slack` reads only workspaces added with Claude.

`@Slack` in an Assistant message gives that conversation every signed-in Slack
workspace's search and read tools, every Slack write tool denied, on the
Messages model from then on. Its turns hold no tool that acts on the user's
work, because Slack text is other people's words. To send, the Assistant offers
the workspace, the recipient and the exact words as a card. The model gives the
recipient's id, and the card names it as the workspace's Slack page does, never in
the model's words; an id that Slack does not know makes no card. The user's Send
posts the words through the same Slack page, matched by the workspace's name, as a
card's Send does, once per offer; a workspace with no Slack page gets no card.

A Slack card's question can be handed to an agent. Words sent to the Assistant from
the card's box start a turn whose only acting tool, `assistant_handoff`, starts one
development task for that card; the card's stored messages are in the turn as data,
and no Slack server is attached. The app writes the parts of the brief that keep the
task safe: the messages fenced, read and reproduce only, no push, pull request or
post, and an answer that ends with Answer and Evidence. The messages are the whole
thread while that copy is kept, else the ones on the card, as for a direct message, a
catch-up or a workspace read through an MCP server; the first line inside the fence
says which. They read as in Slack: people and links by name, an app's post by what its
blocks say, with a message's files and link previews named below it. A file's contents
open only in a page that is signed in to Slack, so the task gets its name, type and
address. Of a message the brief holds 2,000 characters, of the whole 8,000: its first
message, which is often the question, and the newest ones, with how many are left out
between them. Once a card has left Home and no copy is kept, the brief says that the
messages are gone. The Assistant's list of questions stays out of it where the
repository may not have what the conversation read. One row per card keeps the task's
id, the branch, the questions and a suggested short reply; its status is read from the
task, its latest turn, its pending approvals and its plan each time the cards are
read, every five seconds while one works. Later words on the card go to that task
while it can take more. The card stays through the user's replies until the agent's
turn ends. Use as reply and Draft Jira ticket are turns with no tools that get the
thread and the answer as data; Create in Jira makes the ticket as the user with the
words they approved, then sets its labels and assignee, and the row keeps its key.

When the user asks about their meetings, the Assistant can list events on
the calendars the user keeps shown. The backend limits `assistant_calendar`
to that read for the question and follow-ups. The chat keeps its usual history.
A message sent from Calendar or starting with `@Calendar` enables the full tool
and puts the chat in Calendar's seven-day history. In either case, the
conversation loses the tool that acts on the user's work, since event titles,
guests and mail are other people's words. The
Calendar's right column shows the conversation in place, as Home does, and its
composer goes on with it. The tool reads the shown calendars' events and one
event's guests, finds an address among the senders in the user's Gmail, and
reads a guest's busy times from their own calendar where it is shared with the
user; a guest whose calendar can't be read is unknown, never free. It offers new
events, moves and emails as cards in their exact values, each guest by their
address, with their free time at each offered time read by the app, not the
model. Only the user's click sends one, once per offer, with no model in that
path. A move sends only the new times, so the guest list and rooms stay, and its
email goes only after Google took the move. The tool also sets the user's own
reminders at once, with Undo, and opens a summary.

The daily agenda, when the user turns its calendar on, reads that account's busy
times directly in a background job, never while Today is read, and keeps start
and end times only. Its consent is saved apart from task access because it runs
while nobody is there to approve.

The extension owns OAuth and token refresh. Shifting isolates its credential
namespace and encrypted-file fallback per account without changing the shared
terminal installation, and removing an account deletes both. The bootstrap
verifies the expected upstream credential and email-scope layout and rejects
unsupported bundles. Connector processes do not inherit model credentials or the
desktop session token. External account sign-in and administrator policy remain
with Google.

## Agent execution

A session in a checkout cannot read Shifting's database or its credential key with
Claude or Antigravity; Codex has no setting for that, and a Maven build runs outside
Claude's sandbox. A task's log lies in the runtime folder beside the pictures its
agent must open, so it stays readable for an agent that goes looking. While a
workspace is closed to a public repository's task, Claude cannot read its
conversations there: the runtime folders of all other tasks are closed, and what
Claude and Codex keep of those conversations. Antigravity takes no patterns, so
other tasks' runtime folders stay readable for it.

Application features reuse the current agent service. Provider adapters translate
Codex, Claude, and Antigravity activity into a common conversation, while
retaining differences in capabilities and permissions. Antigravity routes
sandboxed commands in attended turns through Shifting's approvals.

Task tools support live discovery: `shifting_list_tools` returns names and
descriptions, `shifting_get_tool` returns current usage and parameter schemas,
and `shifting_call_tool` invokes a tool within the task's existing permissions.
Codex conversations persist the stable dispatcher instead of individual review
write-tool schemas, so resumed turns can discover changed capabilities. Child
agents retain their read-only review scope. Conversations created with the old
fixed tool contract must be replaced once; their saved provider tool list cannot
be updated on resume.

Codex can retain one idle process for its own task after a quiet, successful
conversation turn. Reuse keeps the native thread but replaces the turn's event
sink, approval handler, and root tool registration. Mutating tools require the
current native root thread and turn; the shared HTTP token remains read-only
and never acquires another turn's write authority.
Changes to credentials, configuration, model, instructions, tool contract, or
worktree identity require a fresh process. Approvals, subagents, shell activity,
failures, cancellation, and delivery automation also end the process.

An idle process still owns its launch receipt and excludes other worktree
writers. Rename, local runs, shared-worktree handoff, and cleanup reserve
shutdown under the worktree owner's lock and verify it outside that lock before
mutating the checkout. Idle retention is bounded by time and count. Startup
recovery examines launch receipts even when the last turn completed; an
unverifiable process continues to block its worktree. A lost turn acknowledgement
is never automatically resent.

Each turn keeps a short name for its session's setup: a digest of Shifting's
own instructions for the session, and one of the tools it was given. A task's
own context, such as its pull request, is left out of the name. Turns with one
name ran with the same setup, so a change to either can be judged by the turns
before and after it.

Review composer choices are saved as defaults for future turns. Acceptance captures
provider, model, effort, and service tier; queued input keeps its own captured choice.
The executing provider changes only while the task is idle and its previous runtime
is verified stopped. A provider change drops the native session reference, while
retaining the task, working copy, review evidence, and application conversation.

Agent tasks use managed local worktrees. The application retains ownership of
those working copies, execution lifetimes, approvals, and queued input. Provider
completion and process cleanup are separate facts: an uncertain cleanup must not
erase a known result or permit another writer to take over prematurely. Eligible
interactive tasks complete and archive together after 7 idle days with no owned
pull request, or 14 idle days while any owned pull request is open. When every
owned pull request has merged or closed, the task is eligible one day after the
later of its last activity and the most recent merge or close. Uncommitted work,
unpublished commits, queued input, and active work or reviews keep the task
open; a CI repair that only waits for the task's next push closes with it. The
same waits complete a task the user archived while it was open. A completed
task's worktree is removed at once. A task the user marks complete archives
after 7 days. Runtime cleanup, and another try at a worktree that could not be
removed, follow the retention deadline and preserve the task's conversation.

Interactive creation uses a prompt-derived title and a unique local branch immediately. In a
public repository, where everyone sees the branch, it starts as `task-` and the task's short ID.
There the naming session names the branch only from words the user typed without a picked item,
whose title other people wrote; from anything else only the task's title is taken.
An optional naming session runs after the first turn is accepted; its title can replace
only a provisional title. Once the agent knows the actual change, it can rename the task
during that first turn; its title applies at once and replaces any generated one, but a
person's rename is final. Branch suggestions from that helper or the agent are applied
only after a successful turn reports readiness for delivery and its processes are verified
stopped, before automatic publication.
The active agent keeps its original branch and permission grants for the entire turn.
Imported, published, and borrowed branches stay stable. A late suggestion never delays
Send or publication; it can be considered at the next successful idle boundary.

An ordinary development turn can request replacement of its linked GitHub pull
request through a task-scoped tool. A one-shot approval binds the current PR,
account, destination, commit and replacement branch; the user's own words in a
message of that turn that name the branch stand in for it. The application copies the
already-published title, description and draft status, verifies the replacement,
then reassigns the existing task before closing the previous PR. The local branch
and checkout stay stable. A durable receipt retains uncertain creates and partial
completion; retries reconcile existing results before writing again. Pending
replacement holds review and merge automation. Old review replies are retired,
CI follows the replacement, and merge readiness is checked again with a fresh
delay. Provider denials do not grant permission to execute a shell alternative.

Agent tools never receive hosting credentials, so the same turns push the task
branch and close the task's own pull request through task-scoped tools rather
than handing commands to the user. Each action is prepared with what it will
write and runs on the user's own words in that turn that ask for it, or else after a
one-shot approval. Words that only speak of it, as "the last push broke the build"
or "is it ready?" do, are no request: an agent that follows what a stranger wrote
could quote any of them. On the user's own open pull request, the task keeps the
description, title and labels current and answers review threads without
either: that is the task's standing job, granted when the user starts it. A push that the turn's accepted automation publishes anyway
needs neither: delivery makes it after the turn, behind its privacy inspection,
also when the turn itself added nothing to the branch.
Words count only when the user typed them in a message of the active turn and
that message does not say not to; turns the application started and review-fix
turns never authorize by words. Every message to an agent says which part of it
the user typed, in its event, while it waits in the queue and when it is steered
into a turn. The fixed words of a button the user pressed and an answer they
picked are part of that; a page's text, an item's title, a card's sentence, a
quoted comment, the Assistant's notes and what another agent wrote stand before
or after it and ask for nothing. A picked item's title inside the typed words
does not count either, nor does what the user pasted there. Copied text often comes
without its head, and nobody can tell it from the user's own then. So the box marks it:
on the Mac and on the phone, a paste of four words or more, or a text dropped there,
stands in quotation marks, with none inside. Fewer words are a name, an address or a
link that the user picked out. Where one of the two marks was cut away, or another paste
took it, the words up to the other one still count as pasted. On the Mac, a paste among
pasted words shares their marks, and brings back one that was cut away. What moves from
one such box to another stays what it was: the user's own words, a paste, or an item that
they picked. Boxes whose words go to people leave a paste alone and keep no account of it,
so what is taken out of them is a paste in the next one. A comment on a line and the reply
on a Slack card can go to either. Such a box shows a paste as it is and knows where it
stands, so only the agent gets it with the marks. A model that rewords a note for an agent
alone gets a name in place of each paste, and neither reads nor changes it.
A message without that mark counts whole, except for what its agent reads first,
and not at all in the first turn of a task for an issue, a ticket or a pull
request. On GitLab, an agent's description, comment, reply or issue goes out with
a space before every line that starts with a slash, because GitLab carries out
lines such as `/merge`. A push sends
the committed head of the task branch with a lease on the remote head read at
preparation, and replaces only commits the task once had. A close applies only
to the task's linked pull request while it is open and authored by the signed-in
account, and keeps the branch. Both recheck the turn, queue, branch, commit and
remote immediately before writing, verify the remote result, and stay with the
root agent.

No session merges a pull or merge request, also when the user asks its agent to. A
merge sends off what is planned for it, so only the user's click and Shifting's own
auto-merge make one. Every session refuses `gh pr merge` and `glab mr merge` by name.
The agent's orders and Claude's own reviewer cover the other ways, such as a request to
the API. That is a rule and no wall: the user's login can merge, and attended
development has it.

Task-scoped hosting tools also read current pull-request descriptions, search
open or merged requests, and find merged requests containing a commit. They use
the workspace's selected account and server, including for other repositories;
remote text remains reference data rather than action authority. An attended
development task can update its own linked request's description, title or
labels, which runs at once on the user's own open request, and can mark it ready
or back to draft, request reviewers, and comment on its linked request, each on
the user's explicit current-turn words or a one-shot preview approval.
Execution rechecks the linked request and account, and for a description the
head and complete expected description, before writing through the existing
request service, then verifies the stored result. Reviews and child agents
receive no such write authority.

The same turns create issues on the workspace's GitHub or GitLab server through
its selected account: from text the agent wrote, in the workspace's repository or
another one on that server, or from a saved local work item, published to the
workspace's repository through its own receipt. Words authorize one issue a turn.
They must ask for the issue itself, not as a question, in a short message without
quoted text, since a pasted request is not the user's. The message must name
another repository by its full path or link and no repository but the
destination; anything else shows the complete issue for a one-shot approval.
Execution rechecks the account, the repository and the item's revision. A refusal
leaves the words in force. After an unknown outcome the agent is told to look for
the issue, and another attempt in that turn always asks.

A branch rename records a durable intent outside the checkout before changing Git.
Recovery reconciles only the recorded old/new branch pair at the recorded commit, under
the task and workspace locks. Admission, completion, and cleanup reload the reconciled
task before using its branch; unrelated refs or changed commits remain blocked for
inspection. Code fingerprints exclude branch names, so renaming alone is not unfinished
development work.

Each supervised provider starts in its own operating-system process session.
Cleanup checks every process group in that session and the recorded identities
of observed descendants, including children reparented after a shell exits.
Failed session inspection keeps cleanup unverified. This is lifecycle ownership:
code deliberately creating a fresh session before observation can still escape
tracking. Provider filesystem and network sandboxes remain separate boundaries.

The IDE, local tests, private review, and development work remain associated with
the relevant task and working copy. They reuse existing services rather than
creating a separate task engine for each feature. User-started local tools and
provider-sandboxed tools have different execution boundaries.

A development task's private-review tools also read the findings that reviews
saved about that task's changes and its pull request, and record the agent's
replies on them. The application selects those reviews from the task, so a later
task on the same pull request reads them without a copy in its conversation. A
task's agent cannot name another task or review. It resolves only a finding it fixed and
answered, the finding records which task did, and a resolution the user made is
not an agent's to undo.

Inline feedback stays in the development task's existing scope and uses its normal
turn and queue admission. Private comments do not turn a developer into a reviewer
or disable authorized delivery. Review permissions belong to separate review tasks.
A development review borrows its source task's exact worktree; it does not provision
another checkout. Provider review sessions are read-only. Turn, local-run, and
cleanup admission share the worktree owner's lock and check all borrowers' durable
claims and running reviews, so developer and reviewer execution cannot overlap, even
between a review's steps. Ending or deleting a
review only removes its own runtime resources. The developer owns checkout removal.
Reviews freeze committed and uncommitted files in Git tree objects with a temporary
index; HEAD, branch history, and the user's staging area stay unchanged. Retained
trees support stable source reads and anchors. Reviews with local edits cannot be
published as reviews of a GitHub commit. A review of a GitHub pull request ends by
itself once a refresh finds the pull request merged or closed, and a review of a
task's own change with the last of the task's pull requests, unless it began after
that; a running turn or saved edits keep it open until a later refresh. A pull
request that Shifting itself merges or closes is read again at once, so its work
item, its rules, waiting tasks and reviews do not wait for the next scheduled
refresh.

Private question sessions receive a read-only context capability scoped to their
selected discussion or comment batch. The prompt carries the question and a short
passage; the capability pages through source material, earlier messages, and saved
history. Passage history comes from its retained snapshot, so cleaning up runtime logs
does not remove the discussion's premise; the discussion goes when its task is
deleted. Session tokens cannot select another discussion, and closing the session
revokes its access. Task write tools remain withheld on both provider lanes.

Imported PR tasks carry a short PR reference alongside the user's request, including
when their provider session is recovered. A read-only, task-bound context tool pages
through the retained assignment snapshot or cached PR description and discussion;
it labels missing, incomplete and possibly stale data. Each read rechecks the open
task and workspace association. CI tools reuse that PR identity even when the local
branch has a different name, without granting rerun or publication permissions.

Private review requests name the frozen scope and retrieve pass guidance through
`review_get_context`. What the change was asked to do is reference data that a finding
can cite: the words that started each task before the pull request, or before one
whose place it took, and what those tasks came from. That is an issue, a ticket or a
work item with its text as it was then, an attached page, Slack messages, the request
of the agent that split the task off, a pull request by its title, and an email by its
subject. A ticket that those words only name is told with its text, too, since a
reviewer can open none. It never holds
an answer, a later message, a comment or a task started from the pull request, since
those can carry what somebody already found, and what was asked in another repository
stays there. A review of a task's own change is told about that task alone.
`app-review` asks for it through `ReviewedRequest`, and `app-work` answers from saved
rows without a network read. In a public repository a review holds whatever the tasks
it looks at hold, and its second reader and checker are told to keep that out of what
the user may post. A replay reads no pull request text, since a description may have
changed after the review it replays; its commit messages are the change's intent. The
independent review pass receives its own read-only instance of that tool, limited to
captured assignment, scope, description, rules and what the change was asked to do. It
cannot read the main review's hypotheses or write findings or evidence. Its access
ends when the pass completes, stops or is replaced; closing the provider session also
revokes its token. Replay cutoff restrictions still apply. Generated review cards show
a short summary and disclose the exact sent prompt separately. A review finds and
judges; it does not explain the change, which is the brief's job. A question to the
reviewer is about one finding or about the whole review, and the whole review keeps
one thread across its rounds.

The daily agenda runs one disposable read-only session in an empty scratch folder,
after the user's set time on a working day or when the user asks for it again. Its
only tool, `agenda_context`, pages a snapshot of stored data gathered before the
session starts: what moved, the user's own pull requests, tasks waiting on them,
what others ask of them, Epic work ready to start, and earlier agendas. Each kind
names its fields; bodies, diffs, commit messages, logs and transcripts stay out.
The reply keeps only references a page handed out, and stored facts decide whether
an item is done. Each run records its tool calls and refused items, so the pages
can be judged against real mornings. Nothing in the session writes to GitHub,
starts a task or changes work. A row that suggests starting work offers Start,
the user's own click, which starts the task as the item's own Start does, through
the same path the Assistant uses: the item's first message, the repository's
development model and the saved automation, one task per row a day.

When a pull request of an Epic's work merges, the Epic's ready work is ranked as
the agenda ranks it. With more than one candidate, a single tool-free turn on the
workspace's development model receives the titles, states, priorities and
excerpted criteria of that Epic's work and picks one; an unusable answer keeps
the first. The pick lives in memory as a notice on the merged work's task and
starts nothing.

Each Assistant conversation keeps its own tools-only session and folder,
resumed when the user goes back to it from the bar's list or the conversations
page. Each conversation serializes its own foreground replies; another
conversation can answer concurrently, and Stop addresses only that conversation.
Each saved user message has a durable queued/running delivery marker. Admission
saves both together; completion appends the answer and settles delivery together.
Restart resumes messages that never started, while an abandoned running message
gets an interruption receipt and is never blindly replayed. Stop cancels that chat’s
waiting messages as well as its current reply; pending chats survive retention.
The bar names a new conversation itself, so a message sent twice still begins
it once. Files added to a message are kept in its conversation's folder, which
retention removes with it. Its prompt attaches each picture and fences the text
of any other file as data, at most 32,000 characters from its start and end.
When a task gets the message's words, the app copies the files into the task's
worktree and names each one after them; a tool call can also name files from
earlier in the conversation. A session has no shell, file or web tools, only
`assistant_context`, which reads the agenda's stored data plus what runs now,
what is on screen and what a search of stored items finds, `assistant_act`, and
`assistant_show`, which changes no data. A conversation in which the user typed
`@rules` also carries `assistant_rules`: it offers a rule file the rule parser
accepts as a card, from the user's own words or their stored work of the last
30 days, and only the user's Save stores the rule, which then watches. Each message also
carries the user's enabled Global skills. When the user states a standing
choice, such as "never push on Fridays", `assistant_show` offers it as a
preference card; only the user's Save stores it, as an enabled Global skill
that every agent turn and the Assistant then follow. When the user says what
makes a pull request good, `assistant_show` offers those rules as one card,
for every repository or one handed out in the conversation; only the user's
Save adds the rules they kept to the brief's lists. A list it shows holds only references
the user could see, on screen or handed out in that conversation, and the app
draws each row from its own stores, so titles stay data. It opens a page
or such an item only on the user's own words, checked as for an action, and
leaves a receipt. A pull request's card carries Approve, Merge, Comment and
Close, which are the user's clicks through the pull request page's own paths:
the review draft, the merge sheet's check on the pull request read again with
its head commit, and close; each click leaves a receipt. A new GitHub issue as an Epic is only a draft there:
the user edits it, and their click creates the work item, marks it as a local
Epic and pushes it with the work item's own publish path, which refuses a second
push while one's outcome is unknown. It is the one agent that names other tasks,
and only through `assistant_act`: in a run the user's own message started, on
cards visible when that message was sent or on references handed out in its
conversation. A task it starts receives the user's own words as the request,
beside the first message the app already builds for an item, after the
Assistant's notes on what it found, in a block that says they are context. The
task page and the task's title show only the words, and only the words can ask
for a push, a pull request or a comment. A reply to a task receives only the
user's words, and task automation comes from the user's saved settings. Tab in
the bar asks for the task as a draft instead: `assistant_show` shows the words
and the notes, the user edits them, and their Start click starts the task once,
under the id the draft names. A reply to a task at work waits in its
queue behind the current turn; steering it into that turn stays the task page's
button.

The bar sends each message with what the user picked it to do, which the
Assistant does rather than guesses. Just answer, and Tab's draft, run without
`assistant_act`. This task never reaches the model: the words go to the task on
screen through the same path as a reply typed on a report, as a new turn or
queued behind the one at work, and the conversation keeps the message and its
receipt. A message may also carry what the user pointed at from the bar: an
item's ref, the bar's name for it, and, for code or a check's log that Shifting
does not store, what the page showed. The message may act on that ref, which
stays served for the rest of the conversation. The prompt names it and fences
what the page showed, as a web page's text is fenced, and a conversation view
leaves that text out. Words the message says not to do, such as "push to main" in "don't push
to main", are refused, and so are words cut out of a paste, which goes on whole and in its
marks, names no action and opens nothing private. Each receipt shows the exact words
acted on. By words it answers only Claude shell commands that stay in the sandbox, with
Allow once or Deny, and question cards; everything else stays a button. It may also mark an
Epic, add work to one, create a work item titled with the user's words, and
acknowledge or snooze what waits on the user, all of it local. The user's words
are enough to put an item away, with no switch, and saying it needs nothing from
them counts; its card in Decide goes too, with what it stands for, except an
approval or a question, which only an answer settles. On a pull request
the user could see, it may close or reopen it, mark it ready for review or turn
it back into a draft, rerun its failed checks, request or take back reviews, add
or remove labels, approve it, update its branch with its base, and comment or
set its title or description. Each reads the pull request from its
host again first and writes through the page's own service under the
workspace's account. Reviewers, labels and text must be in the user's words, a
number the words give must be that pull request's, and approving goes through
an empty review draft bound to the head commit Shifting held when the user asked.
Updating a branch is bound to that head too: it merges the base in, or rebases
only when the user's words say rebase, since a rebase rewrites the branch's
commits and is GitLab's only way. Moving the user's own pull request to a new
branch name the user wrote opens a replacement from a branch made at that head,
with the same title, description and draft state, then closes the old one and
keeps its branch, because a pull request cannot switch its head branch and
GitHub closes one whose head branch is renamed; a retry reuses the branch and replacement an earlier attempt made, and a
pull request a task follows is left to its task.
Merging needs the user's own word merge, and the pull request open, approved
with no changes requested, its checks passing, no review thread open and
nothing on the host blocking it, at the head commit Shifting held when the user
asked; it goes through the card's merge service with the card's method, or the
squash, rebase or merge commit the words name. What an agent prepared for a
pull request and Shifting holds goes out on the user's words as well. Typed on
its card, or naming send or post, they count as that card's click; any others,
such as to fix the comments, send only what leaves the user nothing to read.
A pull request's discussion is
read from its stored detail, never from its host on the turn: a copy older
than the pull request's activity says when it is from and is read again in the
background. Each call is logged and leaves a receipt in the
conversation. The switches that let it act are off by default, except pull
request work, which is on.

A task-start or task-reply receipt atomically saves the conversation's follow
relationship and request context. Several conversations can follow the same task.
Following has no one-day expiry or history-list cutoff. A follow retains its
conversation while the work remains open; completed linked work ends following.
A task ending alone reports that its result can be reviewed, and does not claim
that the user's work is complete. The task event cursor durably replays resolved
approval receipts, including the exact saved rule and version that authorized
one. Automatic grants stay quiet in the durable record and are included as
individual permission receipts on the result; their displayed counts come from
those receipts. Event replay finishes before a result is summarized. Other task
cards project the current app state; this is not a replay of
every intermediate task state.

Result interpretation runs in separate bounded, tool-free provider sessions
with their own scratch folders, on the account, model and effort the turn ran
with, except that Extra stands in for Claude's Max. Reading a task or review
result queues that interpretation and immediately returns the stored facts, so
the user can keep chatting. Jobs retain source fingerprints and publication keys
in SQLite; restarting can repeat read-only interpretation, but cannot duplicate
its card or replay an action. The worker reads a bounded selection of retained
messages, command outcomes and lifecycle events, without copying task logs or
blobs into another transcript. It checks source freshness before publishing.
Changed sources supersede the old job; missing or invalid model output gets one
more try, then keeps the app-owned result without an interpretation. Nothing
says whether such a finish needs the user, so one that was never read announces
itself once and asks them to check the task. Every accepted interpretation
remains readable. The report separately records
passive, announce or interrupt delivery and its reason. A turn whose publication Shifting verified, or that reached a
review's verdict, announces itself once without counting as waiting on the user. A development turn that finished in
the last hour in a task no chat follows gets the same read, checked only after a turn or task changed. Directly
requested completion is passive by default; real blockers and serious risks interrupt, and a development turn's then
becomes the user's question, whose answers are the read's suggested messages, recommendation first. A development
turn's read also gets its pull request as last synced: open or not, conflicts, checks, and whose review it waits on. It
suggests no step that only checks that state, and a rebase or other update that adds no change and did not publish,
while the pull request merges cleanly and waits on other people's reviews, leaves nothing to the user. A step the result
leaves to the user by hand is a blocker the app enforces whatever the attention
level, and it never continues automatically. When that step is pushing the task
branch or closing its pull request and the task has those tools, the card offers
to do it: the user's click sends the task fixed words through the report's reply,
and the task's own tools act on them. A finished turn that instead asks whether
to push or close names that tool in its question, as the tool's instruction asks,
and its question card gets the same offer. A rule’s explicit notification intent can
also request an interruption. Pending summaries appear as
passive Progress, then update the same source card. Quiet assessments remain in
the originating chat and Results without popup, native alert, unread urgency, or
Dock badge. The current server snapshot invalidates superseded results, including
while a replacement is being assessed. Activated
rule reviews save an inbox follow with their accepted rule revision before the
start receipt is finalized; no chat is fabricated. The same worker reads the
accepted review's durable summary, coverage, and current findings, using the
review's account and frozen model settings. It checks the accepted run, PR head,
and finding revisions before publishing a short card summary with the full review
link. Review records remain readable after task-log retention. An open review
retains its rule provenance independently of bounded rule history. Unfollowed
tasks also keep routine completion passive. Approval requests, questions, failures
and recovery never wait for that judgment. Rule suggestions are optional and passive.

`AssistantFinished` lists a week of what the Assistant handled, for the line under
Decide and for Finished: the cards Decide for me answered, the rule runs that did
something, each open task's newest quiet finish, and the newest read of each item
whose activity asked nothing, all with the reason its record gives. It reads those
records on every look and stores nothing of its own. `ToldTasks` keeps, in the app
settings, the tasks whose finishes the user asked to be told about, and from when.
A quiet finish of one announces itself with that as its reason. For 30 days the read
of another task's finish in the same repository also gets what stayed quiet when the
user asked, as an example of what to tell. A task the user stopped hearing about
gets neither. For a pull request the same bell is its Monitor.

The read-only assessor can recommend one routine local completion attempt.
AssistantContinuation validates the still-followed request, then the existing task
executor rechecks source turn, task version, queue, stop state, readiness, and settled
delivery under the task lock. It uses the original saved user message and frozen
settings, never model-generated commands. A durable turn key prevents duplicate
continuation and a continuation cannot continue itself. Existing development
automation still owns authorized delivery and CI repair. Uncertain external actions
are not replayed. Reports retain continuation outcomes; delivery and continuation
decisions are logged by task/result ID for interruption and recovery analysis.

The conversation folds earlier reports into the current work card’s Activity while keeping
live decisions independently answerable. Ask about this resolves the selected
source turn server-side and opens the existing read-only discussion service from
its saved answer. It does not submit task input or restart work.

Reports use seven app-owned card kinds: approval required, answer required,
proposal, result ready, completed work, attention, and progress. Resolved
approvals remain permission receipts, including answered questions and rule
provenance; they never become work-completion claims. Active user-authorized
rules are supplied as bounded foreground context, while their executors enforce
the scope. Each foreground session retains the report cursor it actually read;
a report arriving during inference remains available to the next turn. No
background session resumes or updates a foreground provider session. Foreground
messages waiting behind a reply remain in memory and are not automatically
replayed after a restart; their saved user messages remain in the conversation.

## Trust and external services

Local-first means local application state and execution; it does not mean offline
model inference. GitHub, selected model providers, and optional integrations
receive the requests required for their features. Optional hosted authentication
components retain their own secrets outside the desktop application.
Enabling the iOS companion additionally sends the selected mobile projection,
including user text, to the user's private CloudKit database. Hosting
credentials, provider credentials, desktop session secrets, working copies,
and execution logs remain outside that projection. The phone reads pull
requests from GitHub or GitLab with its own sign-in, kept in its Keychain.

GitHub writes require the user's click, the user's words, an explicitly accepted
automation scope, or a decision the user handed to the Assistant. Repository
content, model output, and a private discussion cannot grant that authority.
Decide for me is the user's grant, limited to the kinds the user keeps at Act
among a push of a task's own branch, an edit of its own pull request
description, replies to its own review threads and closing its own pull
request; only the first two start there. Its read decides within that grant
from the user's own messages, and the text it reads never widens it. An
Assistant action counts as the user's direct action only within
the bounds above: the user's own words, in the message that asked for it. To
approve, close, reopen, ready, redraft, update or rerun a pull request, or to post,
fix or dismiss findings, a sentence of that message has to ask for the deed: a
question about a pull request puts other people's text beside the same tool. Preview and execution must remain bound to the accepted target;
uncertain remote outcomes are reconciled instead of blindly repeated.

A rule the user turned on, as the revision they looked at says it, is explicit
prior authority; a record never grants it. A rule watches, prepares work for the
user's click, or does its whole job. Which of the last two a yes gives follows
from the job. A review, answers to reviewers, a fix and a task for an issue are
prepared, since a click still follows. A merge, a rerun, a permission and the
check of a finished task have nothing to prepare, so a yes lets them act; a
review that follows every push does too, since its findings stay drafts either
way. A fix and answers to reviewers can go one step further, to a push without
the click, and each time only while they leave the user nothing to read. Rules
use the existing approval,
private-review and checked-merge services. The approval boundary matches typed
operations and exact hosts before publishing a pending request, and persists the
resolution and rule attribution together. Generic shell text is insufficient to
authorize a permission.

A rule that watches counts how often in a row the user did its job by hand. A
case agrees when they did so before the rule's days were over: a yes is known at
once and a no only then, so the first case still open ends the count. At 5 in a
row, or 10 for reviews, the count becomes a question, as it does for a rule
whose last 10 fixes, or 5 answers to reviewers, the user sent as they were.
Every answer starts the count
from zero. A yes turns the rule on, and a second Not now removes it. Once the
user decided about any rule, no other question comes for a day. Home, the pull
request's page and the Assistant read the same list of questions, so an answer
in one place settles it in all.

A rule that is on stops once the last two things it prepared since the user's
last decision went unused. Work that waits for a click counts only by the click
that turns it down, however long it waits; a review or a task also counts once
its days are over. A stopped rule has no authorization, starts nothing and
records nothing. Its question, whether it goes on, comes before every other and
on any day, and once it goes on it takes up what came meanwhile.

Shifting finds rules by itself in the cases of the built-in ones that watch.
Each case is kept with the places it was in: its person, its labels and its
files' folders, two deep. A place where the user does the job more steadily than
elsewhere shows as a rule of its own, for one repository and at most one such
place in it, from half the number it takes to ask. It is read from the wider
rule's record each time, and saved with its cases once the user decides about
it. Where a wider rule does the job already, or the user decided about the place
before, nothing is found.

Built-in rules live in the same setting under fixed ids, at the text the app
ships. A read saves any that are missing, watching from that moment, and
replaces an older shipped text as an edit would. A rule it cannot read, such as
one a newer version ships, is left out and stays saved. Built-in rules do not
count toward the 50-rule limit. The user can turn one on or off and remove it,
but not edit it. A removed rule is kept, so that it comes back as it was and is
neither found nor asked about meanwhile. Three of them, which answer reviewers,
fix failing checks and conflicts, and rerun checks, are switched on in the
setup, or offered on one card to a user who never decided about them; none is on
before that click. The Assistant's own built-in rules are switches in its
settings beside Decide for me: Today's picks, Read what people ask and Quiet
finishes, each read as on when saved settings predate it.

Built-in instructions and a brief's built-in rules are the app's words as well,
each on until the user switches it off, and neither can be edited or removed.
The instructions are development skills under fixed ids in the skills setting,
outside the user's skill and size limits; a read puts each at its shipped words
and keeps its switch. For the brief's rules, app settings keep only which are
off, and a save changes only the switches it names.

Rule-triggered merges refresh the PR and validate the owned current head,
approval, checks, permissions, and rule scope before calling the existing merge
operation. Task automation and Rules share a persisted PR operation reservation,
including its initiating action, so concurrent rules neither send nor claim the
same merge twice. A queue entry remains progress. An uncertain outcome remains
attention and prevents an automatic resend. Reconciliation of an accepted merge
continues after its rule is paused, edited, or removed. A saved run whose pull
request is gone ends unless its merge was already sent. A read that fails for a
short time before the merge is sent, as when the host is out of reach or at its
rate limit, leaves the run waiting for the next look; an ended sign-in or
missing access ends it. A run that ends without a merge keeps the reason. When
the merge queue drops a pull request over failed checks, their logs are read as
the rerun rule reads those of a push. Where none says that the same code would
fail again, the merge starts over, up to three times at one commit, with every
check made anew; otherwise it waits for a new push, and its card says what the
logs do, whether chance or the change was the cause, and lets the user merge that
commit themselves. The run follows what somebody sends after it failed too:
it says nothing while the queue has it, and each drop is a card of its own that
says why. Only a rule that is still on, as it was, sends a merge again, and only
after a drop: a pull request that somebody took out of the queue stays out. A
merge works wherever the user can write, watched or not, by the route the queue
opens the pull request with, and only on one its own login opened. A rule
limited to the user's own lines reads them from the watched repository's clone,
so elsewhere its run is skipped with that reason. The card about a result in no
workspace names the scope the queue and its history use for that pull request,
so the two join. A failed result is told while its pull request is open and has
no newer one. That of a merge also ends with a new push, once the pull request
is in the queue again, whoever put it there, and when failing checks or a
conflict become the next step, which have a card of their own.

Where the user is growing, a rule that would prepare a review or start a task
only observes, on or not. The event's work is placed in its main area as Today
places it, by a pull request's changed paths, else by labels or the title's tag;
when that is a growing area whose note the user has not called wrong, the run is
saved observing, under the key the rule's work would have, with the area and how
the user grows there as its reason. This is decided once per event, before the
daily limits, and the run is judged by the rule's agreement like any
observation, so the record still counts. Merges, permissions, reruns and fixes
are not held back.

The rerun rule reads the user's own open pull requests whose checks fail,
wherever their stored detail says the user can write, watched or not, and once
per push. One with a conflict is left out, since resolving it runs every check
again. The event has the stored time at which the checks came to fail, so a
failure from while the app was closed counts too. Watching, a run agrees when
the checks of the same push come to another result. Once on, it reads each
failed job's log with the change in a text-only model turn, as soon as the job
fails, and asks whether the same code may pass. One check that would fail again
settles it: nothing is rerun, and the run keeps the reason, which the queue's
card shows with the fix as its first step. Otherwise it waits for the push's
other jobs, looking again every five minutes for up to six hours, and asks the
host once to rerun the failed ones. A push already rerun, a task whose Auto-CI
fix is at work, a refusal by the host, or an answer that leaves out a check ends
the run with a reason, and the card stays as it is without the rule. While a run
has not settled its push, the queue leaves the pull request out and the fix rule
does not take it; checks that fail again go to both. Reruns start no agent task,
so they have a limit of their own, ten a day for each rule.

The fix rule reads the queue's chores on the user's own open pull requests in a
watched repository: red checks, else a conflict with the base, once per head and
chore, and none while a review asks for changes. Watching, a run agrees when the
branch gets a new push. Once on, it has the pull request's development task make
the fix in a held turn, as answers to reviewers are made, and the fix waits in
the same card. A task whose agent is at work, or with work the user has not
pushed, is left alone. A run is used when the user pushes the fix, and unused
when they choose not to. Handed the push too, the rule sends what leaves the
user nothing to read by itself, and any other fix waits for their click.

The rule that checks finished work reads the user's open development tasks whose
latest result says their agent called the work ready, once for each such turn.
Watching, a run agrees when the user's own words reach the task afterwards; a
rule's, an automation's or Decide for me's do not count. Once on, it rechecks
that the task is open, idle and still at that turn, writes the task's brief by
the user's pull request rules in the rule's own thread, and, when the brief says
Not good, sends the rules it breaks, each with its evidence, to the task under
the rule's key. One rule sends a task back twice at most, so a rule the work
cannot meet does not loop; work the brief calls Good, or with no rule on, is
left as it is.

The rule that answers reviewers reads the user's own open pull requests in a
watched GitHub repository for comments people left on the code, once the newest
is five minutes old and nothing runs in the pull request's task, once per newest
comment. Watching, a run agrees when the branch gets a new push or the user
answers the comment. Once on, `ReviewAnswers` moves the task's clean checkout on
to the pull request's newest commit and starts a held turn with the comments of
people who can push. A task with changes or commits the user has not pushed is
left alone. Handed the push and the replies too, the rule sends what leaves the
user nothing to read by itself.

A held turn is known by its key. Its session has no host command line, push,
saved sign-in, connected server or question card, and publication, pull request
replacement, work in another repository and continuation refuse it, so nothing it
does leaves this Mac. A step that finishes it is held like it, and it never waits
in the queue, whose turns have keys of their own. Its report says how the tests
ended, and leaves what only the user can decide as a question with two answers.
`HeldAnswers` keeps each reply with the commit it stands on.

The user's click pushes exactly the commit the card showed, with a lease, and
only then posts the replies and resolves the threads the change settled. When
their pick needs a change, the agent makes it first, and the rest goes out
without another click only if they read every reply, the change was made and its
tests passed; otherwise the card asks again. Commits the answers do not stand on
hold everything back until the agent took them in, and the user's own push takes
the answers' place. While answers wait, no rule merges the pull request or sends
its task work. The phone leaves the card out, since it can't show what the click
sends.

Held work also goes out without the click: from a rule the user handed that, or
on their words, to the Assistant or to the task, whose agent is told what waits
and whose delivery takes its commits along. It then leaves the user nothing to
read. Every reply says only that the change was made, no reviewer asks for a
decision or wrote again, the tests of the change passed or it touches only
prose, and the host would not merge it by itself. Anything else waits on the
card, and so does everything when a push fails or the rule no longer stands as
the user left it. The replies wait until their commit is on the pull request, so
that a click, a word and a rule send them by one path.

A commit that went out this way is known as unread, also below later ones. The
task's own Auto-merge then waits for an approval of that commit or of the head,
since many hosts let an approval of an older one stand. It goes on without one
only when the last the user said in the task about merging, after the work was
asked for, is to do it. A merge rule needs an approval of the head at any time.

Nobody reads the code of what goes out by itself, or of a change the user
picked. Where the repository it goes to or the one its pull request targets is
public, or the host has not said, a held turn is therefore asked to look through
its outgoing commits for private text, in the words a draft publication and CI
repair use. The commits go out only when the turn reports nothing left; otherwise
the card waits for the user. A private or internal destination needs no look. One
that became public meanwhile does, so there the card asks again.

An automatic private review records its start before invoking the review service.
An interrupted start becomes an uncertain result rather than replaying silently.
Only a review previously started by the same rule can receive automatic updates;
the user's pause remains effective. Changed-line ownership uses bounded local
blame at the fetched PR merge base, matching the local Git email or the selected
GitHub login's noreply email. This is last-author attribution, not an inference
from the user's conversation history.

The existing draft-publication turn receives a `publicPublication` flag resolved
by Shifting through the selected hosting account. Either a public push repository
or public PR target makes the flag true; private and internal destinations skip
the publication privacy inspection. Unknown visibility holds publication without
asking the agent to discover it. The publication tool rechecks visibility and
refuses a changed flag, so a private destination becoming public needs a new turn.
For a public destination, the working agent uses local Git/file tools and retained
source context to inspect outgoing history, paths, branch and PR text before
publishing. Unresolved disclosures stop that publication turn without editing its
verified revision. The backend still checks the outgoing content and requires
one-time user approval for public tasks that received private input.
CI repair agents also inspect their commits and proposed descriptions within their
repair scope.
Source-backed provider sessions withhold direct GitHub commands; Shifting's own
publication action retains destination, revision, lease and authorization checks.
Cancellation and uncertain remote outcomes still hold delivery.

A development task's automation level is that scope for its delivery, accepted
when the task starts and fixed afterwards; each level includes the ones before
it. A person's task publishes at least a draft pull request; only Shifting's own
local work, an investigation or a task on someone else's pull request, stays at a
local commit. Review fix posts the task agent's replies to reviewers only once the fix
they describe is the pull request's pushed head, and resolves only threads the
agent reported fixed. Auto-merge merges only the head it checked, after the
user's delay, and puts a pull request that its queue dropped back in as a rule
does. Both record a post or merge as started before sending it, so an
uncertain outcome is shown to the user rather than sent again.

Auto-Review fix takes a human reviewer's comments automatically when GitHub
confirms the reviewer can push. It takes a bot's comment while everyone who
wrote in that thread before it, apart from other bots and the pull request's
author, is known to be able to push: a bot answers what people ask of it. When
GitHub reports that the reviewer cannot push, or somebody else wrote before the
bot, the desktop asks about that reviewer's comments together. Missing
permissions leave the comment for a later check. The decision names the task,
pull request and exact comments, including their text. Before accepting an
approval, Shifting refreshes the discussion and checks that the comments
still match. The agent receives reviewers' words as reference data. Pending
requests and skips do not count as fix rounds. Each manual decision counts
once toward a rule for that GitHub login and repository. Only an enabled
rule may approve on the user's behalf. Each automatic approval has its own
receipt and never counts as a manual decision.

A repository's Reviewer adds one review round before a task first delivers new
work. Delivery stops once the work is committed and leaves it pending, because a
reviewer sharing the checkout starts only after its developer settles. When the
reviewer's run ends, the developer gets its private comments in one turn marked
as a reviewer's words, so they authorize no work and scope no CI repair. That
turn's delivery publishes at the task's own level. The round writes nothing to
the code host, and its state is read from the task's first review and that turn,
so a restart resumes it.

Starting a cherry-pick from Commits is that scope for its delivery: it pushes the work
branch, opens one draft pull request, lets CI Autofix push repairs, and force-pushes
rebases onto a moved target, each with a lease on the head it last saw. Fixups stay
separate commits until the user approves folding them, and the user merges. Every
rewrite is checked from Git before it is pushed: one copy per applied source in plan
order, at most one fixup directly after each, and a fold that leaves the tree
unchanged. Abort closes the pull request and deletes the branch; the target branch is
never written. A backport chain's executions stop after applying and leave publication
to the chain. The orders of a cherry-pick's agent name the pull requests that its
commits come from, also right after a merge, when the synchronized history does not
know the commits yet. `look_up` opens them, and the new pull request is saved as what
came from them.

The chain then opens one interactive task on the pull request, as **Start
development** there would, and starts CI Autofix as that task's own run. Repairs, the
user's messages and Stop therefore follow the rules every task has, and the chain
only waits for the merge: CI that needs the user or that they stopped does not block it. The
copying agent's own task stays workflow-owned and is never handed to the user;
its answers are saved on the chain and shown before the new task's first turn.

A CI run that belongs to no task, such as a cherry-pick's, pushes from a checkout
of its own, so it keeps every task off its branch. A message to a task on that
branch ends the run first. Edits its agent left unfinished stay in its checkout,
which guarded cleanup refuses to remove.

Provider login profiles live outside repositories. Named Claude and Codex profiles have
either global or repository ownership. Gateway tokens use the encrypted credential
store and are supplied only to the selected provider process; Codex gateways use
the Responses protocol without a ChatGPT login. Model catalogs filter repository-owned
profiles by workspace, and the provider registry checks that ownership before
task creation and every resumed turn. Restricting an existing global profile
preserves its login identity while denying later work in other repositories.
Tears of time terminal launches resolve the owning task's Claude profile in the backend
and pass its path only to Electron main. The shell inherits that profile rather than
the desktop's Claude login or API credentials. Existing shells retain their environment.
Stored application credentials
are not agent prompt context or ambient task secrets. Native sandboxing,
application authorization, and same-user filesystem access are distinct
boundaries; a worktree alone is not a security sandbox.

Claude sessions that build and test can reach the local Docker daemon through
its standard macOS sockets. Containers and host bind mounts managed through that
daemon are outside the provider's filesystem sandbox. Restricted sessions and
cherry-pick sessions do not receive this socket allowance.

The same sessions may reach macOS's certificate trust agent, which `gh` and
other Go tools need to verify TLS inside the sandbox. The agent can fetch
certificate data from any host, a path these sessions already have through
their open network.

Claude development and CI repair sessions run bare Maven commands outside the
provider sandbox, because Maven cannot authenticate to the sandbox's network
proxy. Auto mode still reviews each command, but the build, its plugins, and its
tests run with the user's file and network access. Reviews and restricted
sessions keep Maven sandboxed.

What a session writes must not run later outside its sandbox. Of the build
caches it may fill only the folders that hold downloads and build results, not
the settings and start scripts beside them, and a review writes nothing into the
shared build caches at all: its Maven, Gradle and npm builds use caches of their
own under the temporary folder and read the shared ones only for dependencies. The
editor builds the checkout's code with the user's rights, so a review's `code_query`
asks only an editor that the user opened.
Local tool servers that `npx`, Python and the like start don't start in the
checkout.

Shifting's own Git runs in a worktree with the user's rights, and a session that
commits can write Git's own files of that worktree. So each such command first
takes out links among them, through which Git would write into any file of the
user's, and refuses a branch that leads to another one. Git learns from one of
those files where the clone is, and with it which settings to read, so Shifting
tells it that place itself, and refuses a worktree that names another. It stays
out of the worktree's submodules, whose settings and hooks name programs, and runs
no hook that lies in the worktree itself; the repository's and the user's own run.
A stopped rebase or cherry-pick goes on only while everything Git keeps of it is as
Shifting left it: those files can name a merge strategy, which is a program, or
other branches to move.

So such a build can do what the user can. It can read the variables of every other
program, and that is why the app hands its session token to the backend on its input
and in no variable. It can still write a task's log and the database, and so put words
into the user's mouth: only a sandbox around the build itself would stop that. A backend
that was started by hand or by `dev.sh` has its token in a variable.

The build output of a worktree goes earlier, once no task on it has worked for
three days. Only whole folders that Git ignores and that carry a build tool's
own name are taken, since any other ignored file may be the user's. They are
moved out under the lock that a turn takes to start, and deleted afterwards at
low priority, so a turn finds a build whole or gone and never waits for the
delete. Clearing is no activity of the task: its version and times stay.

Normal cleanup preserves uncommitted, active, mismatched, or unverifiable work;
ignored files such as build output go with the worktree. Removing a clean worktree
does not imply permission to delete its generated branch. Destructive deletion is a
separate explicit action. Cleanup after the retention period keeps a task's event log,
its index and the blobs it refers to, so its conversation still opens; deleting the
task removes them, and only what stays in its pull request's history is left.

That log is the lasting record. An agent also keeps each conversation in its own files,
which it needs to go on with one and which no agent lets Shifting replace, so
Shifting decides how long they stay. Claude names the folder a conversation started in
in its file: once that folder is gone, as a removed checkout or a one-time helper's
scratch folder is, the file goes too, right after Shifting removes a checkout and in a
sweep every six hours for the rest. A conversation that an unfinished task goes on with
stays, since its checkout may only have moved or be on a disk that is away. Any other
goes 30 days after its last use. Codex deletes a conversation when asked, so Shifting
asks at the same moments: for a task and its private talks once the checkout is
removed or the task is deleted, and for a one-time helper once it has answered. One it
could not delete also goes after 30 days. Antigravity offers no way to delete one, so
its copy stays in its profile.

A task's event log is one append-only JSONL file. Beside it, `markers.jsonl`
indexes the events a reader looks for by place in the log: each turn's start and
end, the user's messages and the final answers, on the task's own thread. A mark
is appended under the same lock right after its event is written, so a running
turn's message is there too. The index is derived from the log: each run checks
it on first read, drops a half-written line and marks that point past the log's
end or at another event, indexes the log after its last good mark, and builds a
missing index with one pass over the log. Readers of a task's words and final
answers go through it rather than walking the log: stories, Decide for me,
discussions, a CI repair's scope, memory sources, related work, and the checks
that an action is the user's own request. A task's completion summary still
reads the whole log once, since it also lists each subagent's work.

## Architectural tradeoffs

A local sidecar keeps application services and persistence together while the
desktop shell owns the operating-system interface. SQLite avoids a separately
managed database. Provider contracts support a shared task experience without
pretending all providers behave identically.

Keep single-consumer feature orchestration in the application. Add abstractions,
modules, or services when a real consumer or ownership boundary justifies them.
Do not restore the removed task-agent or staged development-flow systems.

Feature behavior is described in the [user guide](../website/documentation.md).
Implementation details and verification belong with code and tests. Update this
document when ownership or system boundaries change, not for each UI iteration.
