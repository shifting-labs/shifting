# Shifting design

Shifting is a macOS desktop app for GitHub work and local coding agents. Its
purpose is to keep repository context, implementation, review, and delivery in
one workspace, so people can spend more time understanding and deciding.

As agents write more code, keeping up with the details and judging the next
change can become harder. Shifting lets agents build and guide while the person
chooses how deeply to explore. Any part of the work can become a discussion:
understand the change and its assumptions, then merge with confidence.

“Review is all you need” describes that direction. The person keeps control of
the goal, accepted work, and publication.

This document describes the product at a high level. [Architecture](architecture.md)
explains the system boundaries. The [user guide](../website/documentation.md)
describes features and everyday usage. Detailed implementation contracts belong
with the source and tests rather than a separate public specification per feature.

## Product experience

Start with a repository and the work that needs attention. Open a pull request,
start a development task, or organize a larger outcome. Keep the source context
and the resulting changes close enough to inspect together.

| Feature | What it helps people do |
| --- | --- |
| Home and workspaces | Follow repositories, activity, and work that needs attention. |
| Today | Start each working day with a few things worth doing first, each with its reason, picked by fixed rules from your own work; see what finished work gave and where to grow next. |
| Assistant | Ask about your day, start or steer tasks, and point at what you mean, from one bar on every page; follow its tasks from pills beside it. |
| Dictation | Speak into any composer, in your language or translated into another, and have it sent when you stop talking, after a countdown you can stop. |
| Development tasks | Give Codex or Claude a request, follow its progress, inspect changes, and continue the conversation. |
| Pull-request review | Understand the purpose of a change, read patches and checks, discuss findings privately, and choose what to publish. |
| Cherry-pick | Select commits, inspect their destination and order, then follow one task from local conflicts through build, CI fixes, rebases and the approved squash to the merge. |
| Artifacts | Ask about a repository in a conversation, then keep what you learned as an interactive page beside it. The brief of a pull request, or of a task's work before it has one, is such a page: what it wants, where it stands, and whether it is good by the user's own rules. |
| Epics | Group related work, break it into useful items, follow attempts, and review progress toward a shared result. |
| Tears of time | Inspect and edit the task's working copy, run supported development tools, and examine their output. |
| Work items | Read GitHub issues, Jira tickets, and private local work together; retain their context through development and optional publication. |
| Memory and specifications | Retain useful repository guidance and compare code with its intended behavior. |
| Related workspaces and backports | Follow changes across related repositories and choose where they should be carried next. |
| Google Workspace (experimental) | Read and search Gmail and every account's calendars by day or week, and send mail or change events after reviewing them; agents use the same sign-in when a task picks it, and any development task can send an email once you allow the exact message. |
| Slack (experimental) | A web page of type Slack holds Slack's own web app, signed in as the user; a workspace with such a page is read as its messages arrive, and the rest on a schedule. Groups keep up to eight pages of any type together in the column. Mentions of the user or their groups, DMs, replies in their threads, and the channels they choose (every message, or a catch-up on chosen days) wait in Decide as one card per thread, laid out as Slack shows them. The user replies there with words the Assistant can draft or polish; Send posts as them through the workspace's Slack page, Put in Slack leaves Slack's own Send to them, and nothing posts before they click. `@Slack` lets the Assistant read Slack and offer a message as a card the user sends. From a card, `@Assistant` hands a question that needs the code to one agent task; the card leaves Decide while it works and comes back when the agent needs the user or answers, and the answer becomes a reply or a Jira ticket on the user's click. |
| Circles | Keep a personal view of the people and work that matter to you. |
| Chats | Message other GitHub users on the same [Shifting Remote](../remote/README.md) server: friends ask and accept, people without a request wait apart, and each person chooses who may write to them. A group has admins, an invite link, and a topic for each pull request, issue or subject; a message can start a thread, and `@` reaches a person even in a group they muted. A reply in a thread about a review comment also goes to GitHub when its writer ticks the box. A link to a pull request, issue or review comment shows as a card, read with the reader's own GitHub access, and a pull request or review comment can be shared to a chat. Anyone can report a message or a person to the server's admins, who delete the message, suspend the account or dismiss the report. What a person reported, what someone they blocked writes in a group, and offensive words from people who aren't friends stay hidden until they ask to see them. |

These are feature descriptions, not fixed screen layouts or promises about every
provider and release. The app, source, tests, and release notes describe the
available behavior. The website provides short guides and representative app views.
Experimental features work but have known limits, and they may change or be
replaced by a different approach.

## iOS companion direction

The native iOS companion is approved product direction; this section does not
describe a shipped feature. It brings the Assistant, work items, current task
state, and pull-request decisions to the iPhone. The Mac continues to execute
agent work and owns its repositories, credentials, conversations, and reviews.

The person can talk or type to the Assistant, start and continue tasks, stop
work, answer questions and approvals, and read the latest results. Pull-request
views include descriptions, checks, discussion, changed files and patches, with
actions to start a review, approve, merge, or close. The phone reads pull
requests from GitHub or GitLab with its own sign-in, so browsing stays quick
and works while the Macs sleep. Approve, merge, close, comments and the other
GitHub changes go to the repository's computer when the Wi-Fi link or the
server reaches it now, and it makes them with its own sign-in; a Mac nothing
reaches now leaves them to the phone's own sign-in, and none waits in iCloud.
Each names the version the person saw. Starting a review goes to the Mac that
will run it. A task links to the pull request it opened. A
mobile approval must show the exact action being authorized; a short result
summary cannot stand in for that decision.

The phone presents current work. A task keeps its goal, state, current request,
and latest answer or result. Older task turns, tool-activity history, expandable
execution logs, and provider traces are outside the mobile experience. The
Assistant can use retained context on the owning Mac to answer a question
without sending that history to the phone. Recent Assistant messages provide
conversational continuity within a bounded display window.

Voice input becomes text on the iPhone, using on-device transcription where
supported. The person sends the recognized text through the same Assistant
path as typed input. Recordings and partial recognition results are not synced.
Optional spoken replies are generated from the returned text on the phone.

Multiple Macs are part of the first version. A combined inbox labels every
task, result, and decision with its source Mac, and a computer selector narrows
the view. Each Assistant conversation and task belongs to one Mac. New work
names its destination before sending; later actions always return to the owning
Mac, even after the person selects another computer. Two Macs using the same
repository retain independent local work. An unavailable Mac never causes a
command to move silently to another one.

Mac settings show paired computers and their watched repositories. Pull-request
lists can be filtered by Mac, repository, and the Mac's account-scoped Circles.
Circle matches preserve the desktop's meaning: the author, or the person who
explicitly requested the viewer's review, belongs to that Circle. Combining
Circles preserves each complete account, server, repository, and member rule.
Recent pull requests reflect browsing on the phone, with local retention and
clear controls; desktop viewing history is separate. A repository whose hosting
account is not signed in on the phone asks for that sign-in. Company servers the
phone cannot reach are not available on the phone.

Chats works on the phone as it does on the Mac: the same friends, requests,
groups, topics and threads, on the server the phone's computers use. The phone
talks to that server itself, so chat works while every Mac sleeps, and it draws
a link's card with its own GitHub sign-in. A notification for a message or a
request opens the chat it names. An admin looks at reports on the Mac. The App
Store's build leaves Chats out until a closed iPhone hears about messages on
every server, not only one that holds Apple's push key; a group's link opened
there says to open it on the Mac.

Remote access is enabled and paired separately for each Mac. Setup presents a
six-digit code on the Mac for entry on the iPhone. A new verified phone request
opens a Shifting approval popup even outside Settings, naming the phone and Mac
and offering approval or deferral. Settings retains the pending request as a
fallback. Completed pairings reconnect without entering another code; adding a
Mac requires its own one-time setup. Long invitation payloads and device
fingerprints are not part of ordinary setup. Removing a pairing
withdraws future command authority when the Mac receives the revocation and
clears that phone's local views when it reconnects. Disabling remote access for
a Mac schedules its shared cloud views for cleanup without deleting work on
that Mac; removing one pairing does not remove views another pairing still
needs. This does not revoke access to the underlying iCloud account or erase
copies already downloaded by another device. Names can change without changing
a computer's identity. Windows and Linux hosts are outside this companion's
approved scope.

Sync is opt-in through the user's private CloudKit database in Shifting's app
container. The iPhone and paired Macs use the same iCloud account; users do not
operate a separate cloud service unless they use
[Shifting Remote](../remote/README.md). The synced content is a bounded view of local
work and explicit commands. A Mac must be running Shifting and able to receive
the request to execute it. The phone distinguishes unsent input, cloud delivery,
Mac acceptance, and the operation's outcome. Cached views show their freshness;
remote control does not promise immediate delivery or execution while a Mac is
asleep. Pending decisions retain their deadlines.

Synced content stays small by design: every record has a size limit and an
expiry, and lists keep only recent items, so ordinary use with several Macs
takes a few megabytes of the person's iCloud storage. Old results, inactive
Assistant display messages, resolved notifications, and requested details
expire. Tool logs and historical task turns do not enter the cache. Each device
clears expired copies daily; an unexpectedly large total removes rebuildable
copies and shows a warning. Pending input, unresolved decisions, and uncertain
action outcomes are protected; when iCloud storage is full, new input stays
visibly unsent instead of replacing them. The
[companion architecture](architecture.md#ios-companion) defines the limits and
stale-data cleanup.

Mobile eviction removes a copy, not the source work. Explicit source deletion
also removes the mobile copy, and reconnecting devices must not restore deleted
history or replay expired actions. A detail evicted from the phone can be read
again only when its Mac is reachable and still retains it; desktop retention
continues to apply.

## Git hosting direction

GitLab support keeps one Shifting workspace, review and work-item
experience across GitHub, GitLab.com and company-operated GitLab servers. A
workspace identifies its hosting connection. Its request page uses the provider's
familiar pull-request or merge-request wording. Work items lists Local work,
hosting issues and connected Jira tickets together, in a workspace and, from
the left column, across every repository.

Local work, private reviews and agent tasks belong to Shifting. Connecting a
provider supplies remote context and explicitly authorized delivery operations;
it does not create a separate task system. Shared screens disclose unavailable
capabilities, incomplete data and partially completed writes. The
[hosting boundary](architecture.md#git-hosting-boundary) defines how the
implementations can evolve without changing that ownership. Provider-specific
limitations are recorded there; shared screens remain the product boundary.

## Design principles

### Keep context connected

Repositories, source requests, tasks, commits, and pull requests should be easy
to move between. A conversation and its code belong to the same work. Switching
views should preserve useful context and unfinished input.

New work created by Shifting starts as a private local work item, including agent
follow-ups, Epic subtasks, and confirmed specification findings. GitHub issues and
Jira tickets share its workspace view and agent reading tools. Starting development
keeps the description, source, accepted criteria, and attempts connected. Publishing
a local item to GitHub, GitLab or Jira is a separate explicit action and preserves
its local identity; delivering a pull request does not require publishing the item.
A user can also ask a task to publish a local item as an issue, or to create an issue
in its workspace's repository or another one on the same server. Without that
request, the complete issue waits for their approval.

Epics are Shifting's local planning groups. A user or agent can mark a local work
item as an Epic and assign related work to it. A GitHub issue or Jira ticket can
also provide an Epic's context; its classification and work membership remain
local and do not change the remote issue, ticket, or hierarchy.

One change often needs pull requests in several repositories, such as an
open-source fix and the internal repository that uses it. A work item can link
pull requests and agent tasks in any of the user's repositories while it lives
in one workspace. Its close rule says what happens to its issue or ticket once
that linked work is done: by default a card asks the user, and the user can let
one item close by itself.

A local work item can also link other work in its workspace as context. Users and
agents can add or remove these references to local items, GitHub issues, or Jira
tickets. Context links keep related requests discoverable without making them
subtasks, blockers, or sources of the current item. Agents see direct linked
summaries and can read each target when needed.

### Make the change understandable

Show intent, code, evidence, and discussion together. Distinguish an agent's
explanation from a verified result. Keep missing information and unresolved
questions visible instead of presenting uncertainty as success.

A reviewer can know the goal and still need to learn how to judge the change.
The PR Guide leads them through one concrete example, the decision in the
code and the test that would distinguish two outcomes. A question can pause
any step, replay a path or open a smaller example. The reviewer keeps their
place and decides what to save in Recall. Their judgment and the agent's
opinion remain separate. Learning requires neither a brief nor an agent review.

### Keep the person in control

Reading and private discussion do not publish anything. GitHub writes need the
user's click, the user's words, an explicitly accepted automation scope, or a
decision the user handed to the Assistant. A completed
agent task does not by itself prove that the user's goal has been achieved.

### One Assistant, independent work

The Assistant is one place to ask, decide, and understand results. Independent
tasks and result interpretation can run in parallel behind it. A slow result
review must not occupy the user's conversation, and stopping a reply is separate
from stopping the work it describes.

It is one bar at the top right of every page. Used, it lifts to the top middle
of the window, where the user is looking, and a grip moves it off whatever it
covers. The user says what they want, and the bar offers what Enter will do before anything is sent: only an answer, a new
task, or the next turn of the task on screen, guessed on the Mac with no model
call. To be precise, the user points instead of describing: a second ⌘J puts
letters on what the page holds, such as lines of a change, a failing check, a
comment or a card. What is picked goes to the Assistant as a reference, and its
words or code as data, so only the user's own words can ask for anything. A task
the Assistant starts gets the user's words as its request and the Assistant's
notes as context, and the user can look the task over before it starts. Running
tasks follow as pills beside the bar, and what waits on the user stays in
Decide.

A pull request and its linked tasks share a single place in Decide. A task
without a pull request has its own place.

People, the host and several agents can each ask something about one pull
request, so Shifting settles those requests with each other before the user
sees any. What an agent cannot go on without leads, the soonest deadline first.
While an agent works on the pull request nothing else shows, except a question
to the user. Otherwise the newest request leads and stands for the older ones
its answer settles. Where the pull request itself stands, such as failing checks
or a conflict, never takes the place of what someone asked; it goes with the
same answer. A request the answer does not settle, such as findings beside a
person's question, waits its turn instead of being dropped.

Reviewing other people's changes is work the user does in sittings, so a request
for a review is not a decision to put in front of everything else. Home gives
these requests one line: how many wait, and who has waited longest for what. From
there the user goes through them one after another on each pull request's own
page, and submitting one leads to the next. Decide asks about a review only once
someone has waited two days, and about one a day, so a backlog never turns into a
row of cards. Only a request that names the user counts. What changed after their
review without one is listed apart, folded, with its reason, and becomes a request
only when the user says to tell them next time. The user's reviewer reads the pull
request on screen and one ahead, never the whole backlog.

One answer settles everything the card stands for, and the agent that takes it
hears all of it. The pull request comes back only for something new: the agent
stops, finishes or asks, or someone writes. Dismiss and Later are about the
whole pull request. A push a task made never answers words that came while it
worked, because the task did not see them.

The timeline shows the requests, decisions, private exchanges and cached pull
request activity together. Between requests the same history is under Updates
until the work closes.

Follow-up belongs to a durable relationship between a chat and its work. History
provides evidence; explicit follow state determines what needs attention. The
Assistant keeps useful results readable without demanding attention. Routine success,
progress, and rule approvals stay quiet. An unresolved decision, serious risk, or
notification explicitly requested by a rule can interrupt the user. A finished turn
reaches the user only when it delivered work, which it announces once, or asks
something; the Assistant reads any other finish and asks only when the user must
act, saying why it stopped. A finish it tried twice and could not read asks the user
once to check the task. It reads the pull request's own state rather than asking
anyone to check it, so a finish that leaves only a check stays quiet. Every finish that reaches the user suggests what to send
next, recommendation first, so the user never rebuilds the context to decide. Card state and
notification delivery are separate: a result can be ready without requiring action.
One work card shows the latest result; Activity preserves earlier reports, evidence,
and permission receipts. Asking about a saved result opens a read-only discussion. Source
state determines whether approval or an answer is still needed, a result is ready,
or a work item is complete. The seven card families are Approval required, Answer
required, Proposal, Result ready, Completed, Attention, and Progress. A permission
approval is a receipt for that operation, never proof that the whole task succeeded.

Rules share that same execution and reporting path. Observation and suggestions
do not grant automatic authority. Activating a displayed rule revision grants
its explicit scope; edits require activation again, and pause revokes future
actions. Routine local completion can continue once per original user turn, within
the task’s accepted scope and frozen settings. New input, Stop, uncertain delivery,
or a missing readiness report prevents automatic continuation. Supported exact permissions can then proceed without another approval
card. The result retains the rule's name and revision so the user can understand
what was done on their behalf. Actions whose remote outcome is uncertain remain
visible and are not silently retried.

Built-in rules make the concept visible from the first day rather than after a
month of history. They cover what Shifting already does unasked, Today's picks,
reading what people ask, Decide for me and quiet finishes, and rule files that
start by only watching: preparing reviews, starting on assigned issues,
merging when ready and handing chores to a pull request's task. Each can be
turned off. Shifting owns their text, so a user
changes what one does by writing their own rule.

Rules leave the user's growth to them. Where the user is growing, a rule that
would prepare a review or start a task only watches, whatever its level, and
its record says why; calling that area's growth note wrong lets it act there
again.

### Reward finished work

Picks come from the user's own actions by fixed rules, so the list works
without a model; a model only names areas and suggests where to explore, and
code checks what it says. Rewards follow finished work,
sized by the effort behind it, never time spent or items opened. Mastery never
fades, and nothing counts down to the next level. Each moment of reward ends in
a next step, and a new level or medal is shown once. The same outcomes tell
agents, as counted facts and never as scores, what went well and what did not:
which findings the user uses, how merged changes went in each area, which of
the hand-over's picks the user corrected, and which explored areas they came
back to. The notes reviews and development tasks get are listed for the user,
who can stop any of them.

### Keep work local

Each Mac owns its application state and execution, including conversations,
reviews, settings, and working copies. The approved iOS companion adds opt-in,
bounded CloudKit copies and remote requests without moving execution off that
Mac. Hosting and Jira tokens leave it only when the user asks the phone to use
the Mac's sign-in, sealed so only that phone can read them. Development tasks use separate local worktrees so
their changes can be inspected independently. A task’s reviewer shares that
task’s checkout and can inspect uncommitted changes. Its conversation and review
permissions remain separate, and ending review preserves the checkout. Desktop
dictation turns speech into text on the Mac, so agents and model providers
receive only the text a person sends, never audio. GitHub, model providers,
CloudKit when enabled, and optional integrations remain external network services.

### Keep the interface coherent

Use the same navigation, review, conversation, and status patterns across
features. Support readable light and dark appearances. Prefer focused surfaces
with clear next actions over exposing internal machinery to the user.

### Keep the system proportionate

Extend the current application and agent services when adding features. Introduce
new modules or durable state only for a real ownership, recovery, or dependency
boundary. Preserve uncertain user work rather than discarding it automatically.

## Documentation boundary

`docs/` contains only this document and [architecture.md](architecture.md).
Keep these two files focused on durable intent, responsibilities, data flow, and
tradeoffs. Describe individual capabilities as features in the
[user guide](../website/documentation.md), with instructions that match the app.
Do not add implementation plans, per-feature design documents, progress logs,
verification captures, or prototype collections here. Use Git history for past
decisions and GitHub Releases for published release notes.
