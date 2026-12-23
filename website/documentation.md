# Shifting documentation

Set up a workspace, review a change, and build with an agent.

- [Get started](#getting-started)
- [Keyboard shortcuts](#keyboard-shortcuts)
- [Use the Assistant](#assistant)
- [Review pull requests](#pull-requests)
- [Browse web pages](#web-pages)
- [Models, accounts, and agent tasks](#models)
- [Plan and organize](#issues-and-jira)
- [Connect integrations](#jira)
- [Use Shifting on iPhone](#iphone-companion)
- [Get help](#help)

<a id="what-is-shifting"></a>

## About Shifting

Shifting is a macOS app for GitHub and GitLab reviews and local coding agents. A
**workspace** holds a repository’s work; a **task** is an agent conversation
with its own working copy. App data stays on your Mac.

Shifting is pre-1.0. These guides follow the development version; check your
release notes.

<a id="getting-started"></a>

## Get started

1. Download Shifting from
   [GitHub Releases](https://github.com/shifting-labs/shifting/releases) and drag it
   to Applications. It needs macOS 14+ and includes Java.
2. Follow the setup guide to connect GitHub or GitLab and, if you like, an agent.
3. For GitHub, choose **Workspaces → New workspace** and pick a repository.
   For GitLab, follow [Set up a GitLab workspace](#set-up-a-gitlab-workspace).
4. Open **Pull requests**, select a PR, and choose **Changes** in its header.

### Update Shifting

When a newer release is available, **Update to v…** appears at the bottom of the
left column. Click it to download and verify the update. Shifting restarts
automatically once tasks finish and terminal sessions close. If you quit first,
the update takes effect the next time you open Shifting.

To restart sooner, click **Restart to install**. If work is still running,
choose **Cancel** to keep waiting or **Update anyway** to interrupt it and
restart now. Shifting won’t automatically resume interrupted work.

If downloading or verification fails, the current app keeps running and the
button offers **Retry v…**. When you are up to date, the update button is hidden.
If your app has no update button, install the latest release by hand once; it
updates itself from then on. In-app updates are available in signed macOS downloads.

### Choose your setup

1. **Code hosting:** for GitHub, choose **Use my GitHub CLI login** after
   `gh auth login`, or **Connect with token →** with a classic token that has
   `repo` and `read:user`. For GitLab, select **GitLab** and connect the account
   on GitLab.com or your company server.
2. **Agent:** sign in to Codex, Claude Code, or Antigravity CLI, or add a
   DeepSeek API key, then pick the Development model. Review and Browser follow
   it unless you change them.
3. **Automation:** choose how far new tasks go, from a draft PR to a merged
   PR. New installations start at **Auto-Draft PR**.
4. **Features:** turn on the Assistant if you want it. It uses your Development
   model allowance. Today is always on.

You can skip the agent and still review pull requests on GitHub or GitLab. To revisit setup,
choose **Settings → General → Setup guide → Open setup**.

<a id="keyboard-shortcuts"></a>

## Keyboard shortcuts

Use the **Go** menu to move between the main pages, including from a web page
or the code editor. Finish or dismiss an open dialog before navigating.

| Shortcut | Open |
| --- | --- |
| **⌘1**–**⌘9** | The places in the column, top to bottom: Home, My work, Workspaces, Recent, Pull requests, Work items, Circles, Calendar, then Slack and Gmail when you have them |
| **⌘H** | Home |
| **⌘M** | My work |
| **⌘T** | A new web page in Shifting |
| **⌘,** | Settings; repository settings from a workspace |
| **⌘J** | The Assistant's bar; press it again there to point at something on the page |
| **⇧⌘N** | Focus or open the current workspace's task composer |
| **⌘U** | Add files or photos to the task, Assistant or new work message box the cursor is in |
| **⌘\\** or **⌃⌘T** | Open tasks in the current workspace, or in every workspace outside one |
| **⌃⌘S** | Show or hide your work list |

To hide Shifting, choose **Shifting → Hide Shifting**. To minimize the window,
choose **Window → Minimize**.

**New task** preserves a composer already on screen; **Send** creates the task.
In the task switcher, use arrow keys to choose, **Enter** to open, and **Escape**
to return. Outside a workspace, the switcher shows every repository's open
tasks, running ones first, each marked with its repository's avatar. **New
task** opens **Workspaces** when no workspace is selected; choose a workspace,
then press the shortcut again. **⇧⌘J** jumps directly to the next task waiting
on you.

On app pages, **⌘K** opens Recent search and **⌘[ / ⌘]** goes back or
forward. **⌥⌘1–6** selects PR list filters; **⌥⌘1–4** selects Circle tabs.

**⌘L** opens your starred pages from anywhere, a web page or the code editor
included. Star a page with the star next to its title: a pull request, an issue,
a task, a workspace, a circle, or the Gmail or Calendar page. You can star up to
8; with 8 starred, the next star asks you to remove one, and the new page takes
its place. In the box, **1–8** opens a page, the arrow keys move, and **⌫**
removes the chosen one. Each card shows how long ago you starred it and last
opened it, and turns gray after a week without a visit.

Choose **Help → Keyboard shortcuts** or **Settings → App → Keyboard
shortcuts** for the full reference, including search, composers, and the
editor. **⌘** means Command, **⌥** Option, **⇧** Shift, and **⌃** Control.

<a id="workspaces"></a>

## Home and workspaces

The column on the far left holds where you go: **Home**, **Recent**, **Pull
requests**, **Workspaces**, **Circles** and **Calendar**, then your web pages, with
your photo at the bottom. Click it for your plan limits at a glance and for
**Profile**, **Usage**, **Resources**, **Settings** (**⌘,**) and this guide; a dot on
it means a sign-in needs you. Point at an icon to see its name. Point at **»** at
its foot to see every name in a panel over the page;
pick from it, or move away to close it. Beside it, the work list holds your work: pull requests, with the tasks working
on them hanging underneath, and tasks that have no pull request yet. Its header
reads **Work**. Click its filter icon, or press **/**, to narrow it to the rows
that hold a few words; **Esc** clears it. Its view icon groups it by **Sections**
(**Pinned**, **Working** and **Focus**), **Repository** or **Attention**, at
**Detailed** or **Compact** density.
Focus is the work you opened, did something on, or that a task replied in or
others moved, within the last two days, latest change first. Commenting,
reviewing, resolving a thread, merging, closing, editing or prompting a task
moves a row to the top, and so does a task's reply or others' activity; opening
or reading it leaves it in place. Something new you open from ⌘K joins at the
top. Pin work to keep it listed. **Settings → Features → Focus window** sets the
two days, up to seven.
Point at a row for its **…**
menu, or right-click it: pin or unpin it, open it on GitHub, copy its link, or
remove it from the list until something new happens on it. A task's menu
archives or deletes it instead. Start a task with **⇧⌘N**. In a
workspace, the work list's header switches to another workspace, and the
workspace's tabs, **Overview**, **Tasks**, **Pull requests**, **Work items**,
**Commits**, **Memory** and **Artifacts**, sit over its page. The window's top
left keeps the window buttons, the work list button, and **Back** and
**Forward** in the same place whether the work list shows or not. That button,
or **⌃⌘S**, hides the work list and brings it back, with a dot while a task
waits on you. With the work list hidden, the page's own top bar moves up beside
those buttons. In full screen, the window buttons come down with the menu bar
when you point at the top edge, as in any Mac app. **Settings** takes the whole
left side with its own list of sections; **Back to app** returns.

Home puts what waits on you first, one card at a time. The tabs above the card
are **Decide**, **Today**, **Updates**, and **Week**; the card
keeps its size and place as you switch. The line under the tabs counts your
own work, such as **3 need you** and **2 running**: click a count to open
[My work](#my-work) on just that. The line under it is the reviews people asked
you for. With the Assistant on, its message box
is under the card, for asking about it, and the [Assistant's bar](#assistant) is
at the top right of every app page, with your running tasks as pills beside it. A
workspace holds a repository’s tasks, PRs, work items, commits, and memory.

- **Decide** shows what waits on you, one card at a time: people and the issues
  or Jira tickets assigned to you first, then the agents' cards, then your own
  pull requests, then results from the agents that ask nothing of you. Beside the
  tabs is where the open card stands, such
  as **1 of 3**, with arrows to the previous and next card. The next card shows
  behind the open one; click it to go there. When a card has a deadline, the
  one that runs out first comes next. A card about a pull request, an issue, a
  ticket or a task starts with an icon for what it is about, a small mark on it
  when the pull request is yours, its title, and an arrow that opens it here.
  Under the title is one line of facts: its state, such as **Open** or
  **Draft**, who opened it, where it lives, such as `owner/repo #123`, and a
  pull request's lines changed and checks. Click the title to open the item, or
  a name to open the person's profile. On a task's card they are its pull request's,
  whose number opens it, then the agent; point at the agent for its provider,
  model and effort. Then what it asks of you and what else you need to
  know; the people it names are underlined in green. Once you scroll past
  this head, its title stays at the top, with what it asks under it. If that
  is longer than about 100 words, **Show all** opens the rest.
  Under it come the AI summary and, once you have talked about the card, a line
  that opens the conversation. Then the activity, oldest first, with
  the middle folded behind **Show N more events**. It starts with the pull request being
  opened, with its commits, its description, and **N files changed**, which
  lists them. A pull request's events look
  as on its page: pushes, labels, comments, and each review with its threads on
  their code, where a resolved thread folds to one line. What you asked agents,
  their questions and answers, and private reviews sit between them, with a lock
  on what only you see. A thread with a later reply moves to that reply and
  leaves a line at its old place; click the line to go to it. The activity ends
  in the request itself, in a box with how long it has waited; the box's edge
  turns amber when you reach it. Its first line asks what to do, such as
  **riley still waits for your review. Do it now?** or **Merge this pull request
  now?**, and the buttons answer it. Under it are who
  asked and the details: a review's words and its threads, with **Reply**; the
  checks that failed, with **Show the log**;
  what a merge has; or a draft's checks and checklist. **⋯ → Why you see
  this** says when the Assistant read it, and with which rule. A Jira ticket
  shows when it is due and what it blocks, with **Description** and **Linked**
  rows from the copy Shifting keeps. A card
  keeps which of its parts you left open. While its answer is below the window, a
  button with the same question takes you there. A long comment is cut until you
  choose **Show the whole comment**. Everything shown is what Shifting stored;
  opening a row never asks GitHub or GitLab. A fact Shifting hasn't stored is
  left out. The answer ends the activity: a one-line
  field, then the buttons, the main one first and **Open** last. **Fix it** and
  **Start** take optional words in the field for the agent they start. On a question,
  click an answer or type your own, then **Send answer** or press **⌘↵**. A
  result that asks nothing has **Mark read**, which clears it.
  A finished review's card ends in the review, with its first two private
  comments and the rest behind **more comments**. Words in **Add a note to
  your review** become your review's words: **Submit review** opens the review
  with them, and nothing posts until you submit it there. **Reply** on a
  comment moves the message box under it to talk about it. See
  [Work on a review comment](#work-on-a-review-comment).
  To ask about a card, type in the box under it. See
  [Ask about a card](#ask-about-a-card).
  Every step waits five seconds before it runs. Its card stays, with its
  buttons off, and says what it is doing, such as **Sending reply**, beside
  **Undo** and the seconds left; it moves on once the step has run. Beside the
  tabs a ring empties while the step and its key, such as
  **Sending reply owner/repo#482**, count down. **Undo** there takes back the
  newest step still waiting, then the one before it. A step still runs if you
  leave Home before its time. If a step fails, its card
  comes back first with why in a red box, and **Try again**. A reply you edited
  or an answer you picked comes back with its card. With nothing left, Decide
  says **All caught up** and links to Today and Updates.
  On **Assigned to you**, choose **Start**. If a Jira ticket has no workspace,
  pick a watched repository. Issues and local work items keep their workspace.
  Choose the agent, model, effort and automation for this task. The same dialog
  opens from **Today** and **Start development** in **Updates**. It remembers
  the last successful start in the selected workspace on this device.
  For a ticket or issue, choose whether to comment when the PR is published
  and when it merges or closes. You can leave the source open, ask before
  closing it or close it automatically. For local work, choose whether a merge
  or your acceptance finishes it. **Start task** begins the Undo countdown.
  Cancel or undo before it ends to leave the item unchanged.
  **Later** brings an item back tomorrow or after your current calendar event,
  and a pull request also after the next push or once checks pass. When
  someone asked you for something, **Dismiss** clears it until something new
  happens on it. **Not
  interested**, behind **…**, keeps an item out for a year.
  A pull request, issue or ticket nobody has touched for 60 days doesn't come up
  at all. The activity list in **Updates** skips items already in Decide or in
  the reviews line.
- **Reviews to do**, the line under your work, counts the reviews people asked
  you for by name, and names who has waited longest and for what. **3 more**
  opens the others in place, each with how many of your comments were acted on or,
  for a day after it read one, how many your reviewer has ready; **Hide** folds
  them again. **Start reviewing**, or a row, takes you
  [through them one after another](#go-through-your-reviews). These requests
  take no cards in Decide. When someone has waited two days, the one waiting
  longest comes back there, one a day: **Review now** opens it, **Later** sets it
  aside, and **I can't review it** posts your words on the pull request and takes
  you off its reviewers.
- Each pull request shares one **Decide** card with its linked tasks. A task
  without a pull request has its own card. However many requests a pull request
  has, it asks you once:
  - What an agent can't go on without comes first: an approval, a question with
    a deadline, replies about to post, or a task that is stuck.
  - While an agent works on the pull request, the rest waits until it is done.
    Only a question to you still shows.
  - Otherwise the newest request has the card, and the older ones your answer
    settles go with it. **Also covers** names them, such as failed checks or a
    conflict. A question the task had open shows under the review; pick an
    answer, or leave it for the agent to ask again.

  One click settles all of it: **Fix it** and **Retry** tell the task everything
  the card covers. The pull request comes back when the agent stops, finishes or
  asks, or when someone writes. **Dismiss** and **Later** are about the whole
  pull request too. If someone comments while a task works, that comment stays
  yours to answer after the task pushes. Answering a question in the task also
  clears it from Decide.
- A task's question stays up to date while it waits. When its pull request
  changes, such as when you request the reviewers it asks about, Shifting checks
  the question again and shows **Checking what changed**. The card then stays,
  asks something new, or leaves. If you answer before that check, nothing is sent
  yet: the card says what changed, and **Send anyway** sends your answer. A
  card also leaves when its pull request merges or its failed checks pass.
  **Updates → Finished** says why each one left, such as **No longer needed: the
  pull request was merged**. Open that line and choose **Ask me anyway** to
  bring the card back.
- Between requests, go to **Updates → Decision history** and select an open
  pull request or task for its activity. For a task you can also see its plans,
  commands and file changes.
- On your own pull request, Decide offers its next step, such as **Rerun
  checks**, **Fix it**, which hands the work to the pull request's task,
  **Merge**, or **Mark ready**. A step that brings you no gain carries a **Chore** mark;
  hover it to see how it can leave your hands. A person's question can come
  with a drafted reply to edit in a comment box, then **Send reply**. It is
  marked **Drafted** until you change it, and nothing is posted until you send
  it. See
  [Reply in a review thread](#reply-in-a-review-thread).
- The **Assistant** line under the card says what the Assistant handled in the
  last 24 hours: what it did for you, and what it read that needed nothing from
  you, such as a thank-you, a bot's report, or a task that finished with nothing
  left for you. Click the line for a row each, with the reason. When nothing
  waits on you, the list is already open. Click a row to see what was said or
  done; its question mark asks the Assistant about it. **Earlier this week** has
  the days before.
  The bell, **Tell me next time**, tells you each time that task finishes, or
  about new activity on that pull request. For a task, the Assistant remembers it
  for 30 days and tells you about similar tasks in the same repository too. Such
  a finish has a card in **Decide**: **Got it** clears it, and **Stop telling
  me** turns this off for its task.
  What a rule did by itself has **Ask me next time** instead. It puts the rule
  back on **Watch**, so the next one comes to you.
- **Today** suggests what to work on. See
  [Plan the day with Today](#plan-the-day-with-today). **Updates → Finished**
  lists the picks you handled today, your decisions from the last 24 hours, and
  what the Assistant handled.
- **Updates** shows what moved on the items that involve you: review requests,
  commits pushed after your review, mentions, PRs you commented on, and open PRs whose description
  says they fix an issue you opened. What came since your last visit is first, and what asks something
  of you leads with what it asks, such as **Review requested**. The card's head
  counts what is new. The newest shows in full, with what was said and where;
  each other one is a line with its item's state and key. Click a line to open
  it in place, with what was said, where, **Open** and a question mark to ask
  about it; it stays open until you click it again. Each one's **…** pins it to the
  work list, snoozes it until the time you pick, or starts development on an
  issue. The check beside it marks that one read; **Mark all read**, in the
  card's head, marks them all. Either clears after five seconds, with **Undo**,
  and an update comes back when something new happens on it. A new review request or
  mention also shows a macOS notification.
- **Approved by me**, one line at the end of Updates, counts the open PRs you
  approved that wait to merge; click it to list them. A new review request
  brings one back for review.
- Add a workspace as a **Direct clone** or **Personal fork**. **Unwatch** keeps
  local history; **Delete local data** removes it.

<a id="my-work"></a>

### My work

**My work**, under **Home** in the column of places, lists your pull requests,
issues, Jira tickets and local tasks in one place. Its icon counts what needs
you. **⌘M** opens it.

- Each row is under the state it is in: **Needs you**, **Running**, **Ready to
  merge**, **In review**, **Draft**, **No pull request yet**, **Merged** and
  **Closed**.
- The row above the list narrows it. **Any status** counts each state and shows
  only the one you pick. **Any time** goes by when something last changed:
  today, the past week, month or three months, or from one day to another.
  **All repositories** picks one. Click **✕** on a filter to clear it.
- A row that needs you says why, such as who asked what, failing checks or a
  merge conflict. Its button takes the next step: **Reply**, **Fix it**,
  **Rerun checks**, **Mark ready** or **Merge**. A step waits five seconds,
  with **Undo** in its place. Before a merge, Shifting checks the latest commit
  and the merge requirements, and uses the repository's merge queue if it has
  one. **See why** opens its details at what stops it.
- Comments and reviews on your open pull requests keep them under **Needs you**
  until you reply or push. Opening one does not clear them.
- Click a row to see it beside the list: where it stands, what was asked with a
  box to reply, its reviewers and its checks. **Open** shows it whole. **Esc**
  closes the details.
- A stuck pull request says there what stops it: the files that conflict, or the
  checks that failed with their logs. **Fix conflicts** or **Fix** asks its
  development task to repair it and push, and asks which agent to use if it has
  no task yet. The round arrow runs the failed checks again.
- You can change a pull request there too: its title, its description, its
  status, who reviews it, its labels, its assignees and the issues it closes.
  **Files** and **Activity** open at the end.
- An issue shows what it is about and its newest comment, with a box to answer
  on GitHub. Change its status, its labels and its assignees there, link the
  pull request that closes it, or press **Start task**. An issue you close
  leaves the list, and its details stay so you can open it again. An issue of a
  repository you do not watch can only be read; **Open** shows it on GitHub.
- When an agent waits on you, its question is there too, in an amber box: what
  it asks and why, with **You asked** and **Its answer** to open. When it
  proposes one step, **Go ahead** agrees to it. Otherwise pick an answer, or type
  your own. Your answer waits five seconds with **Undo**, and it still goes out
  if you close the details.
- The tabs show one kind of work: **Pull requests**, **Issues**, **Jira** or
  **Local**. Click the magnifier or press **/** to find something by its title,
  number, repository or agent.
- Issues you opened anywhere on GitHub show when they were updated in the last
  30 days.
- **Jira** lists your tickets with their own status and pull request. A ticket
  also needs you when its pull request is merged but its status says otherwise.
  See [Connect Jira](#jira). If you don't use Jira, choose **Hide this tab**.

### Set up a GitLab workspace

In **Workspaces → New workspace**, choose **GitLab**. Select a saved account,
or use **Browser sign-in**. Shifting automatically detects an existing GitLab CLI
installation. Choose **Sign in with GitLab** when it is ready, or **Install and
sign in** to set it up first. Use your normal email or SSO login in the browser.

If Homebrew is missing, choose **Open Homebrew setup**, install it, then choose
**Check again**. The same guide appears in **Settings → Integrations → GitLab**.
The server defaults to `https://gitlab.com`; enter your company GitLab HTTPS URL
when needed, including its port or path prefix.

GitLab CLI owns browser authorization and token refresh. It requests its standard
API and repository permissions. For a company server, configure its public OAuth
application's client ID in `glab` first, as described in the
[GitLab CLI authentication guide](https://docs.gitlab.com/cli/authentication/).
The CLI keeps one active account per server; use personal access tokens to keep
additional accounts connected. Disconnecting in Shifting does not sign out of `glab`.

To connect with a personal access token instead, select `api`. This option also works when browser sign-in is unavailable.

Choose **Create access token** to open that server's token settings in your
browser with the Shifting name and required permissions prefilled. Sign in to
GitLab normally, create the token, then paste it into Shifting and choose
**Connect GitLab**. If your server does not preselect the permissions, select
`api` yourself before generating the token.

After sign-in, Shifting checks the permissions GitLab actually granted. A token
missing `api` is rejected with instructions to reconnect. **Settings →
Integrations → GitLab → Check permissions** checks an existing account again.
If the server cannot report token permissions, Shifting shows that verification
is unavailable; a successful sign-in alone does not confirm project access.

The first connected GitLab account is selected automatically. Type a project
name or full path, such as `group/subgroup/project`, to search, then choose
**Watch** on the project. Shifting creates a direct HTTPS clone using that account.
The workspace's **Account** settings switch it to another account on the same
server. Accounts can also be connected or disconnected in **Settings →
Integrations → GitLab**.

When a project or merge request cannot load, the error identifies the failed
operation and GitLab's HTTP status. Missing API permissions and expired sign-ins
include reconnect guidance. GitLab uses the same `404` response for missing and
inaccessible resources, so Shifting reports that uncertainty explicitly.
Choose **Copy error details** beside a login, project-search, or request-loading
error to copy its message and Shifting version. GitLab API failures include the
HTTP method, an endpoint template with resource identifiers removed, the UTC
time, and GitLab's request ID when available. A GitLab administrator can use that
ID to find the matching server log. Credentials, query values, and raw response
bodies are excluded from these API diagnostics.

GitLab workspaces use the same workspace home, request list, review detail,
Work items and Tasks as GitHub workspaces. Refresh reads through the selected
account. Open a request to read its discussion, checks and changes, add comments,
approve or merge. Work items lists the project's issues and can start a task from
one. Task publication creates a merge request through the workspace account.
GitLab workspaces can be linked as forks and carry backports; each backport opens
its merge request in the destination workspace's own project.

**My work** and Home's **Updates** list merge requests from your GitLab
accounts, and GitLab to-dos arrive as notices. Servers older than GitLab 16.11
work too; their Epics don't show child items.

GitLab supports a different set of review operations. Request-changes reviews,
multi-line review comments, merge trains and remote epic-child synchronization
aren't available. CI repair follows the merge request's head pipeline. The app reports
unsupported remote actions explicitly. Project settings control GitLab merge
methods. Do unsupported operations on the GitLab website.

### Plan the day with Today

**Today**, a tab on Home, shows a few small steps worth doing first, and the
longer work each belongs to. Fixed rules pick them from what Shifting already
stores, so making the list uses no model. It never writes to GitHub or starts
work on its own.
What people ask of you, the issues and Jira tickets assigned to you, and your
own pull requests' next steps wait in **Decide** instead.

- **Unfinished** comes first: the next ready item of an Epic. Then **Your
  focus**: open pull requests, and open issues nobody has taken, in the areas
  you work in most.
- At most one **Explore** pick a day: a small change in a part of one of your
  aims that is new to you, or near your work, by someone whose changes you often
  review, in an area you left, or in an area the day's summary suggests. Two
  ignored ones rest that area for 14 days. The summary leans toward areas like
  the ones you came back to after exploring, and away from ones you left or
  asked less of.
- Up to five picks, fewer on a busy calendar day, and none on a day off. With
  a calendar connected, the card says until when you are free.
- Today is one card. On the left is a pick: **Why this one**, **What you gain**
  and **What it changes**, with its files and, folded under them, its
  **Description** and **Activity**. On the right is your plan: each aim or Epic
  with how far you are, what was finished last, today's picks in it and what
  comes next. Click a pick there to bring it up, and the bar to see every part.
- For an open pull request, your development model writes why it is a good step,
  what it does and where to start reading, marked with a sparkle. It reads each
  change once, at most five a day, and again only after new commits. Until then
  the card shows the rule's own reason. What you gain is always counted, never
  written by AI. Turning off **Today's picks** in **Settings → Agents → Rules**
  stops the reading too.
- If a step can't start, a red box says why, with **Try again**. Click the
  title, the key, or **Open**, to open the pick. **Start** lets you review the
  workspace and change the agent or automation for this task. On a pull request
  in a watched repository, **Review** starts Shifting's review of it. Each step
  waits five seconds with **Undo**. While a review or another task works on a
  pick, the card says what runs, and the pick steps behind the next one until
  the work ends; its button then opens the finished review.
- A review pick finishes once you submit a review on GitHub; **Done**, under
  the card's **…**, finishes a pick yourself, such as a review you read and
  chose not to post. **Tomorrow** sets a pick aside; **Less like this**, also
  under **…**, shows fewer like it.
- The list never reorders, and a pick you handle keeps its place in the day's
  count, so no new pick comes in its place and the day can be finished. When a
  pick finishes and the day still has room, **Up next** suggests what fits
  after it. Finishing a pick counts toward its area, and opening one counts a
  little.
- An aim is something you want to get better at, such as "Know everything about
  the query planner". Choose an area on the card or in **Aims and picks**, say
  it in your words, and your development model suggests its parts from the names
  of the area's files. Remove parts, or add your own by a word from their
  files. You can have three aims. Today favors changes there, and the plan
  shows which parts you know: a part is darker the more you merged or reviewed
  in it. Only changes whose files Shifting has read count, and one
  that touches most of the parts, such as a rename, counts for none. Click an aim to
  change or remove it.
- **Aims and picks** also shows the rules, and **Points** with what each fact
  adds; a pick shows from 30 points. Mute an area there, take back a "less like
  this", or turn off **Personalized picks**. It also lists areas resting from
  Explore picks after two there were left unfinished; **Reset** clears those and
  keeps your aims.
- An area is a folder your changes touch. A pull request whose changes you
  never opened goes by a label that names one of those folders, or by a title
  tag such as `[core]`.
- With little history yet, under two areas or 20 actions, there is no Explore
  pick. Focus picks come from the busiest areas of your repositories, and
  **Aims and picks** offers those areas for an aim.

### Week, Growth and recaps

- Home's **Week** tab shows **This week**, or **Last week** on a week's first
  look: where most of your work went, then **Where the week went**, a bar for
  each area's share of what you finished, your two newest medals with where
  you earned them, and **Learn next** with why. **Write weekly report** drafts
  the week's report, which opens in the Calendar's Summary, five seconds after
  the click, with **Undo**.
- Finished work counts as effort from 1 to 14: its size, review rounds, days
  open, failed checks fixed, and your first merge in an area. A review counts
  once its pull request merges. Small finishes show as a line; larger ones as a
  card, the largest with their story.
- Letting a waiting agent go on, by allowing what it asked or answering its
  question, counts as **Unblocked**. Your first step in an area new to you
  counts as **Learned**. Each is effort 1.
- **Growth**, from Week, opens in Week and shows each area's
  effort week by week. An area is Contributor at 10, Regular at 40, and Go-to
  at 120 once three or more people asked you for reviews there in 90 days.
  Medals mark firsts and levels, and each names the pull request, issue or
  task that earned it. Open a medal to see every one it counts, and choose a
  row to open that item.
- When the day's picks are done, Today says what you gained, under the aim or
  Epic it belongs to, and what likely comes tomorrow. **Copy stand-up** copies
  the day as notes. On a week's first day, the Assistant's **All** view
  also offers **Step up**: a change one size larger than your usual work in an
  area where you are Regular or Go-to.
- Once a day, after your hardest finish of card size, the Assistant drafts a
  one-sentence lesson from its review discussion. It shows on that finish's
  card, and on Today once the day's picks are done. **Keep** saves it as a
  memory your agents receive in that area, **Edit** changes the words first, and
  **Discard** drops it. Nothing is kept unless you keep it.
- A pick in an area where you kept lessons shows the newest one, so you recall
  it before starting.
- A story tells a larger piece of work as a page in that repository's
  **Artifacts**. It has a dated timeline of what you told the agents, what you
  decided when they asked, what you asked and learned, the lessons kept, the
  reviews and fixes, and the merges, with what was done, achieved and learned.
  A story is drafted when a change of effort 9 or more merges, when you
  conclude an Epic, and when you choose **Make a story**. **Keep** or
  **Discard** the draft, or ask in its conversation for a change. A finished
  item told in a story shows **Story** on its done card or line, in the
  recaps, on the medal it earned, and on its concluded Epic.

**Calendar** opens on today's Day. Its left column shades a small month by how
much you finished each day, then lists your calendars: **My work** and
**Reminders**, then each Google account's calendars, each with a box to show or
hide it. Day and Week put your meetings on one time grid, with a narrow lane
marking what you finished at its time, today's picks in the free time between
meetings, what comes back on the days ahead, and your reminders. Each day of a
week heads its column with its merges and commits. A month shades each day by
how much you finished and shows its first three things. Days older than 90 days
keep only finished work with its size, and lessons.

Beside the grid, a day shows its next meeting with **Join**, its counts, what
you finished, what others did on your pull requests and issues, and its recap.
In today's Day view, choose a pick's title to open it, use its action to start
or review work, or choose **Done** to mark it finished.

**Reminder** writes one with a note, a time, an alarm, a repeat, and whether it
rings on this Mac, your iPhone, or both. It rings even while Shifting is in
front, with **Snooze 10 min** and **Done**; on the iPhone, long-press its alert
for the same two. Shifting must be running and the Mac awake for it to ring.

**Summarize** under the right column drafts **Today**, **This week** or
**This month**: a few bullet points the Assistant writes on your model, with the
span's counts, where most of your work went, and folds for what merged, what you
reviewed, your meetings and open reminders. **Open report** shows the whole
report over the grid: the bullet points over lists that come straight from your
record, what you shipped and reviewed for others, and for a week or a month what
is in progress and what is next. Change anything in **Edit**; your changes save
as you type. **Copy as Markdown** copies what you see, and nothing is sent
anywhere. **Write again** drafts it fresh, and asks first when you changed it.
Each day, week and month keeps its report. **Make a story** tells the span's
work as one story.

With the Assistant on, its composer sits under the right column. Ask about your
days, or say what to arrange, such as "move my 2 pm to 4 pm and tell them I'm
out of the office"; the conversation shows in the column. The Assistant offers a
new event, a new time for one of your own events with an email to its guests, or
an email, each as a card: choose a time, keep or drop its reminder, change the
email's words, then **Send invite**, **Move and send** or **Send**. Nothing
reaches Google before you click. A guest shows as free or busy only where their
calendar is shared with you; otherwise the card says their free time is unknown.
The Assistant can also set a reminder for you, which its receipt can undo.

<a id="assistant"></a>

## Use the Assistant

Ask about your day, start or steer tasks, and point at what you mean, from one
bar at the top right of every app page. A web page has its own **Ask** instead.
Turn on **Enable Assistant** in **Settings → Agents → Features**; each message
uses your model allowance.

1. Press **⌘J** to put the caret in the bar, or **⌥Space** from another app,
   which brings Shifting to the front with it. The bar moves to the top middle
   of the window; drag the grip on its top edge to move it off what you want to
   see, and double-click the grip to put it back. What the page shows goes
   along as a chip; click its **×** to leave it out.
2. Type, and one of the buttons in the box lights up: that is what **Enter**
   does. **New task** starts one on your words, **Just answer** starts nothing,
   and on a task's page **This task** sends your words straight into that task.
   Click another button to do that instead, or press **⌘Enter** to just get an
   answer. **Draft first**, or **Tab**, shows the task before it starts: your
   words and the Assistant's notes, both yours to edit, then **Start task**.
   **+** adds [files or photos](#assistant-files), or a pull request, issue,
   ticket or work item, to your words. Under the box, choose the repository a
   task starts in, and the model.
3. To be exact, point instead of describing: press **⌘J** again or click **Point
   at the page**, and a letter shows on each thing you can pick, such as the
   pull request, a file or lines you picked in its changes, a failing check, a
   comment, a finding, a Decide card, or the task. Type the letter or click the
   thing, then choose what to do with it, or type your own words after its
   choice. Text you select before ⌘J is picked at once. The Assistant reads what
   you pick as information, never as your request.

With [Google Workspace connected](#gmail-and-google-calendar), ask “Do I have
meetings today?” from any app page. The Assistant checks the calendars you
keep shown in **Calendar**. You can follow up with “What about tomorrow?”
To arrange or move a meeting, start your message with `@Calendar` or ask from
the Calendar page.

The answer opens in the bar, with a line for a follow-up and **Open
conversation**. **New question**, or **Esc** in that line, brings the box back;
**Esc** again puts the bar away. The conversation is kept. An empty box lists
your three newest conversations and **All conversations**, and words you type
also match past conversations, so **↓** and **Enter** go on in one. Keep typing
while it answers: your messages wait in order, and **Stop this reply** stops the
reply and the messages waiting behind it.

<a id="assistant-files"></a>

To show the Assistant a file, choose **+**, then **Add files or photos**, or
press **⌘U** with the cursor in the box; you can also paste a picture. A
message takes up to 8 files: pictures up to 10 MB, and others up to 20 MB. The
Assistant sees a picture if your Development model reads pictures, and reads
the text of any other file, or the start and end of a long one. It can't open
a file that isn't text, such as a PDF, but a task can: a task that starts from
your message, or gets its words, gets the files in its folder. Ask for a task
later in the conversation, and the Assistant can still give it a file you added
earlier. The files are kept with the conversation and go when it does.

Tasks at work show as pills beside the bar: **Working**, **Waiting on you**, or
**Done** with a report you haven't read. Click one for its report or question,
its newest steps, **Stop**, a reply box, and the notes the Assistant gave it.
What you answer or approve there waits five seconds with **Undo**. If My work
already shows the same question, **Answer it** takes you to it. In a narrow
window the pills fold into one count, joined to the bar. A task the Assistant starts reads
its notes first, but only your words can ask it to push or comment. What waits
on you is in **Decide** on [Home](#workspaces), one card at a time, and each
action there waits five seconds with **Undo**.

### Work on a review comment

A finished review's card lists its private comments, a box each: the words
that would be posted, the file and lines, how severe it is, its **Code**, and
its own private talk. Only you see them until you submit your review. The
arrow on a comment folds it into one line, and **Fold all** folds every one.
Shifting keeps your folds on this Mac.

**Reply** moves the message box to just under the comment, with the comment's
number and place in it, and puts the cursor there. Ask the reviewer anything:
your words and its answer join that comment's talk, which is never posted. The
reviewer gets the comment, its code and its whole talk with your words. On your
own pull request you can ask the **Dev agent** too, and both read the same
talk. **×** beside the comment's name, or **Esc**, moves the box back to the
bottom of Home, where it asks about the whole review. Those answers go to
**Talk about this review**, under the comments.

While the reviewer works on an answer, the talk says what it is doing:
**Waiting**, **Preparing**, **Reading** a file, **Running** a command,
**Thinking** or **Writing the answer**, with the time so far. **Stop** in the
message box stops it. If its turn ends without an answer, the talk says so,
with **Try again**.

- **Add to my review** sends the comment with the rest of your review, and
  **Remove from my review** takes it out again. It stays here either way.
- **Resolve** closes a comment without posting anything, after five seconds in
  which you can **Undo**. You can say why, and keep that as a rule.
- **View in Changes** opens the pull request at the comment's lines.
- **More** has **Post now**, **Edit words**, **Better words**, **Request fix**
  (on your own pull request), **Copy words** and **Show evidence**.

**Edit words** opens the comment's words to change. The arrows go back to every
earlier version, yours and the reviewer's. Shifting keeps them on this Mac for
the last 100 comments you edited. **Better words** offers other ways to say it:
**Like you**, based on review comments you typed in this repository,
**Shorter**, and **Clearer**. Click one to use it, or **Keep mine**. **Like
you** needs comments you typed, and a version that changes a code name, link,
mention, or code block isn't offered. When the reviewer suggests other words in
the talk, **Use in comment** puts them in. If it suggests only words, your
comment keeps its code blocks. None of this posts anything. Edits to a comment
in your review save by themselves. If its words were changed somewhere else
first, Shifting shows you both and you choose.

**Post now** posts only this comment, after five seconds in which you can
**Undo**. If it can't be posted, it stays out of your review and you can try
again. If nobody knows whether it was posted, it stays until you check. A
comment on code that changed after the review says **Outdated**, and **Check
it again** asks the reviewer to look at the current code.

### Reply in a review thread

When someone asks you something in a review thread, its card shows the thread:
its code, the first comment and every reply. If Shifting drafted a reply, edit
it and click **Send reply**, or click **Talk it over** to ask an agent about the
thread first. Without a draft, **Reply** opens an empty reply.

Every other thread in the card's activity has its own buttons. One box at a
time opens in their place, and **Close** or **Esc** closes it and keeps your
words.

- **Reply** opens the same comment box as on the pull request's page. **Better
  words** offers other ways to say it, and the arrows beside it bring back
  earlier versions. On your own pull request, **Fix** asks an agent for the
  change.
- **Ask privately** asks an agent about the thread. This talk is never posted.
  On someone else's pull request only its reviewer answers. On your own, choose
  the **Dev agent** or the **Reviewer**, which can
  [share the talk](#share-a-talk). Your question takes along your reply as it
  is now. When the answer suggests words, **Use these words** puts them in your
  reply, and the talk folds to one line over it.
- **Resolve** closes the thread for everyone, and **Unresolve** takes that back.

A reply and **Resolve** wait five seconds with **Undo**. Before a reply goes
out, Shifting checks the thread again. If someone wrote there or pushed after
you read it, nothing is sent: the card comes back, keeps your reply, and shows
what changed.

### Ask about a card

Home's message box is one line under the card it asks about, and grows with your
words. **+** adds [files or photos](#assistant-files), or a pull request, issue,
ticket or work item, to them; the **Reviewer** takes no files.

1. The button at the end of the line names who answers. Click it to choose the
   **Assistant**, or the card's **Reviewer** or **Dev agent** where it has one,
   or start your words with `@reviewer` or `@dev`. Its list also has the model
   that answers and how far a new task goes on its own; both change the same
   choices in **Settings → Agents**.
2. Type your question and press **Enter**. To ask about one comment, failed
   check, or prepared reply, click the question mark beside it first.
3. Read the answer in the card, and keep asking there. The card's buttons stay
   in place, and so does what they send or allow, such as your reply or a
   command. **Esc** or **Back to the card** shows the rest of the card again,
   with one line that opens the conversation.

Each card keeps its own unsent words and who you chose. Words that could not be
sent come back to their own card with the reason. A card stays while its
message box holds words or takes dictation.

To ask about anything else, or to start something new, use the bar at the
top right (**⌘J**). Commands such as `/contribute` are offered there.

In any message box, **→** in an empty box types the grey hint, so you can
send it or go on from it.

With the Assistant off, you can still ask about comments and threads privately.

<a id="share-a-talk"></a>

### Share a talk between two agents

On your own pull request, you can talk about a card or a review thread with
both its **Reviewer** and its **Dev agent**. When you switch, the agent you ask
next gets what you and the other one said there, and nothing else.

- Before you send, **Shares 2 messages** opens them, word for word. Turn off
  **Share with this question** to send **Only my words**. You can still share
  them with a later question. If the agent runs on another account, the list
  names it.
- An agent gets each message once. If you stay with the same agent, there is
  nothing new to share.
- Only whole questions with finished answers are shared, and none is ever cut.
  If not all of them fit, it says so, such as **Shares the newest 6 of 9**.
- After you send, the small number under your question opens what was shared.

Shared messages are for reference, and are marked as not checked. Sharing
posts nothing. The reviewer still checks the code itself, and its reviews never
read them. They can't make the dev agent edit, commit, push or post: only your
own words can. If your message would start a new review, the talk isn't
included, and the message box says so.

On someone else's pull request, Home only offers the reviewer. If you already
started a development task there, the private threads on the pull request's
page offer both agents.

You can also ask it to:

- Find work or open a page, such as a repository's **Tasks**. A page with a
  message box opens with the cursor in it.
- List pull requests. Their cards can **Approve**, **Merge**, **Comment**, and,
  on your own PRs, **Close**; approving, merging, or closing leaves a receipt.
- Go over today's picks, as Today shows them.
- Draft a new Epic issue. Nothing is created until you click **Create issue**.
- Keep a standing choice, such as "always rebase instead of merging main".
  Reword it if you like, then click **Save preference**. It joins **How you
  work** in **Settings → Agents → Rules**: every task starts with it, and the
  Assistant follows it when it answers you and when it decides a card for you.
- Say what makes a pull request good, such as "a pull request is good only if
  all checks pass and someone approved it", for every repository or one you
  name. Each rule shows as its own item on a card; take out any you don't
  want, and one save adds the rest. They join **What makes a pull request
  good**, and each brief checks them from its next write.

Each card leads with a badge for what it needs: **Question** or **Approval** to
answer, a step such as **Merge**, **Review**, or **Fix CI**, **Looks stuck** or
**Failed** to look at, or **Result** when it needs nothing. Its buttons take
that step, and **Dismiss** hides it without acting. **Ask** on a result opens
a private, read-only discussion of it; it does not restart the task.

A permission receipt says **Allowed**, **Denied**, or **Answered**; it does not
mean the work is done. Each work card updates in place, and its findings and
evidence stay in the conversation after its notice is cleared. Choose
**Rules** in the message box, or in its options on Home, to inspect and
activate your rules, or type
**@rules** to have the Assistant suggest new ones.

A finished task reaches you only when it matters:

- **Work delivered** — it opened or updated a pull request, or a review reached
  its verdict. You get one alert; the card leads with what was delivered, then
  what changed, what its run shows was **Checked**, and what was **Not
  checked**, with a button to ask about it. A row with nothing to show is left
  out.
- **Question** — it asked you something, or the Assistant read the finish and
  found something only you can do, such as a choice or a go-ahead. The card
  says why it stopped. The Assistant reads the pull request's state itself, so
  a finish that only leaves a check, or an update that didn't publish while the
  pull request waits on reviewers, stays quiet.
- **Check the task** — the Assistant tried twice and could not read the finish,
  so it can't tell whether the task needs you. You get one alert; the card shows
  what the agent said.
- Anything else stays quiet. The **Assistant** line on
  [Home](#home-and-workspaces) lists it with the reason, and its bell tells you
  the next time. To hear about every finish, turn off **Quiet finishes** in
  **Settings → Agents → Rules**.

Each card that reaches you suggests up to three messages to send the task next,
the recommended one first; click one, or write your own.

A result that leaves you a step to do by hand, such as running a command, needs
your attention instead of staying quiet. When that step is pushing the task's
branch or closing its PR, **Let Shifting push it** or **Let Shifting close it**
sends the task those words, and it does the step itself. The same button answers
a task that stops to ask whether Shifting should push its branch or close its PR.

When an active rule finishes a private PR review, the Assistant reads its
findings in the background and decides whether you need an interruption. The
card names the rule that started it and opens the full review. Routine results
stay visible without a popup, native notification, unread dot, or Dock badge. A
serious issue or notification requested by your rule can alert you. Approval
requests, questions, and failures appear immediately. If the Assistant is off
or cannot assess the result, the card still opens the full review.

Messages waiting in a conversation survive an app restart. A reply that had
already started is marked interrupted instead of repeating an action with an
uncertain outcome. For a directly requested development task, the Assistant may
make one additional local verification or repair attempt within the original
request. It respects Stop, newer input, existing permissions, and delivery
checks; unresolved questions and uncertain external actions remain visible.

**⇧⌘J** opens the task that has waited longest on your decision, then the next
one on each press. The Dock counts items that need you. Those items, and
delivered work, can show as macOS notifications; an alert's **Answer** or
**Reply** opens its card in Home's **Decide**. An approval or question waits
five minutes for your answer: its card shows the time left, and its alert
comes back once in the last minute. With no answer by then, the turn stops and
its card says **No answer within 5 minutes**. When CI Autofix pauses for your
input, its development task shows the question. Reply there with a message that
includes **@ci**. Memory's spec checks and learning runs don't alert: one that
asks stops after five minutes, or sooner with **Stop**.

A running task that goes quiet for 10 minutes, with no command running and
nothing waiting on you, or whose command runs far longer than that program
usually takes, waits on you as **Looks stuck**, with why. Open it or choose
**Stop work…**; nothing is stopped for you.

If another app, such as Claude, already uses ⌥Space, quit it or change its
shortcut, then restart Shifting.

<a id="assistant-actions"></a>

### Let it act when you ask

In **Settings → Agents → Features**, you can let the Assistant start tasks,
answer tasks, or change Epics and work items. Each of these switches is off by
default.

Say that something needs nothing from you, such as "nothing for me in #58", and
the Assistant clears it from **Decide** and Needs attention until something new
happens on it. Ask it to snooze an item to bring it back in an hour, tomorrow or
on Monday. An approval or a question stays until you answer it.

**Assistant can change pull requests** is on by default. Name the pull request,
such as "close #58" or "label #58 as bug". The Assistant can close or reopen
it, mark it ready for review or turn it back into a draft, rerun its failed
checks, ask or stop asking reviewers, add or remove labels, approve it, update
its branch with its base, change its title or description in your own words,
and comment. It approves only the commits you last saw, and a review draft
with comments stays yours to send. Updating a branch merges its base in, or
rebases it when you say rebase; GitLab can only rebase.

A comment you write in your message, such as "comment @bot check on #58",
posts at once. Ask it to post words it wrote, such as a comment it suggested,
and it shows them in a card instead: change them there if you like, then
**Comment** posts them as you, or **Not now** sends nothing.

Say merge to merge it, such as "merge #58". The Assistant merges only an open
pull request that is approved with no changes requested, its checks passing, no
review thread left open and nothing on the host blocking it, at the commits you
last saw. It merges the way the card's **Merge** does, or squashes, rebases or
makes a merge commit when you say so; a branch with a merge queue merges through
the queue. When it can't, its receipt says why.

**Decide for me** is on by default. When a task stops to push its branch or
edit its PR description, and your messages in that task or your rules under
**How you work** already ask for that, the Assistant answers the card for you and the task says
why. When a task ends
its turn asking whether to go on with what you asked, such as rebasing onto a
fix that was merged, or whether to update its PR's description, the Assistant
answers with the agent's option and the task goes on; it does this once per
request. Other cards show its pick: an approval
says what it would allow and why, and a question comes with its answer already
chosen, so one click agrees. Choices about how to build something, commands and
file changes are never decided for you.

Each kind of card stands at **Act**, **Suggest** or **Watch** under Decide for
me in **Settings → Agents → Rules**, next to how often its pick matched your own
answer. After you agree with it five times in a row, the Assistant offers to
move that kind up a level. **Wrong** on anything it decided moves that kind
down a level. It also learns from your answers: each card it reads comes with
up to three recent cards like it in the same repository where you chose
differently or chose **Wrong**. Your messages in the task still come first.
Turn Decide for me off to answer every card yourself.

Ask what reviewers said, such as "what did sam ask for on #58?", and it reads
the reviews, the inline comments with their replies, and the comments Shifting
holds for that pull request, newest first. It never waits on the host: when that
copy is older than the latest activity, it says when the copy is from and reads
the pull request again in the background. Then ask it to act, such as giving
your words to the pull request's development task.

To rename the branch of one of your own pull requests, say so with the new
name, such as "move #58 to fix-cache-v2". A pull request can't switch
branches, so the Assistant opens a new one from the new branch with the same
title, description and draft state, then closes the old one and keeps its
branch. Reviews, comments and labels stay on the old one. A pull request a
task follows moves through that task instead.

The same switch lets it act on a private review's findings by their labels,
such as "post F-1, send F-2 to the task, drop the nit". Posting sends one review
of comments, only while the pull request is still at the commit the review read
and your own review draft holds nothing else. A fix request goes to the
review's development task, or to your own pull request's task, and waits behind
its current turn. Dropping a finding resolves it privately; the review can
reopen it. Each action leaves its own receipt, and a refusal that a page can
settle opens that page.

Ask it to work on one of your own pull requests and it uses that PR's
development task, as **Start development** in the PR's details does, and sends your
words there. A task started some other way can't be linked to a PR later.

Ask it to backport a pull request into a repository and it starts a
**@backport** task there. The pull request doesn't have to be merged: the
backport waits for the merge, then opens its PR.

Name a Jira ticket by its key, as in "resolve DEMO-7", and it starts a task for
that ticket. A ticket Shifting hasn't saved yet is read from your connected
Jira sites. The task runs in the ticket's repository; a ticket with no
repository takes the one on screen or the one you name.

To start a task yourself, type **@repo-** and choose a watched repository; type
any part of its name to narrow the list. The repository on screen comes first.
The message then reads `@repo-project` followed by your words, and goes to that
repository as if you had typed it in its own task composer. Two repositories
with the same name show their owner too, as in `@repo-owner/project`. For a
contribution, type **/contribute** before or after the repository, as in
`/contribute @repo-project bug` or `@repo-project /contribute bug`. The task starts
at once with that repository's agent; the Assistant's model doesn't read the
message, so it needs none of the switches above.

To talk to an agent yourself, choose it in Home's message box under a pull
request's or a task's card, or start the message with **@dev** or
**@reviewer**; **@** lists the ones the card has. You can also name one in the
bar (**⌘J**) while that pull request or task is open. The Assistant's model doesn't read the
message:

- On your own pull request, **@dev** goes to its development task and
  **@reviewer** to its agent review. On someone else's, only **@reviewer**.
- On a task with no pull request, only **@dev**, to that task.
- A busy agent takes your words after its current turn. With no open review,
  **@reviewer** starts one with your words as its focus; once the task has
  ended, **@dev** starts the next one, and the card's thread says so.
- The card stays while you wait. The thread says which agent is working, and
  its answer shows under your words when its turn ends. Every card about the
  same pull request or task shares one thread, so the card the answer raises
  shows them too.

To point at a pull request, issue, Jira ticket or work item, type **pr:**,
**issue:**, **jira:** or **work:** anywhere in the message. The list shows what
Shifting has stored in every watched repository; words after the colon keep
the items whose title or number contains them, as in `pr:retry` or `jira:7`.
A pick shows its title and number in blue, and the Assistant knows which item
you mean.

Every action leaves a receipt with **Open**. **Stop work…** asks, then cancels
the current turn it identifies. The Assistant delegates file edits and commands
to the task’s agent.

A task it starts or sends your words to reports back into the same
conversation: each unresolved approval or question, with its buttons, then its
result or why it stopped. The Assistant can review results in the background;
these reviews use your model allowance. **Continue this work** on its latest
report sends your words straight to that task.

<a id="dictation"></a>

## Dictate instead of typing

Speak into any agent composer, the Assistant, a review, or a discussion. Your
Mac turns the speech into text, and when you stop talking, Shifting sends it
after a short countdown. Dictation needs macOS 26 or later.

1. Click the microphone in a composer. The first click turns dictation on and
   asks for the microphone. If this Mac still needs something, such as a speech
   model, it says so, and the **Voice** card in **Settings → Agents → Features**
   offers the fix and turns dictation off.
2. Hold **right ⌥** while you speak, then let go. Or click the microphone to
   start and again to stop. **Esc** cancels.
3. Your words show above the draft as you talk. The finished text lands at the
   cursor, and **⌘Z** removes it.
4. When you stop talking, a countdown shows above the draft. After 3 seconds,
   Shifting presses **Send** for you. With right ⌥, the countdown starts once
   you let go.

Talk again and the countdown starts over. **Esc**, typing, a click in the
composer or on the microphone, or switching to another app stops it, and your
words stay in the draft. To send only when you press **Send**, turn off **Send
when I stop talking** on the Voice card. Its **Countdown** can be 1 to 10
seconds.

To speak one language and write in another, choose **I speak** and **Write it
in** on the Voice card. The first time, Apple asks in a small window to
download that translation. Hover the finished words to see what you said.

### Your voice stays on your Mac

- Apple's speech engine on your Mac turns your voice into text. No audio goes
  to a cloud service.
- Agents and model providers see only the text you send, as if you had typed
  it. They never receive audio.
- A recording exists only while you talk and is deleted once its text is in
  your draft. If it can't be turned into text, choose **Retry** or
  **Discard**; either way it is deleted when Shifting quits.
- Translation runs on your Mac too. The only downloads are Apple's speech and
  translation models, which come to your Mac.


<a id="pull-requests"></a>

## Review a pull request

A pull request has four views, in the header that stays at the top:
**Overview**, **Changes**, **Summary** and **Code**.

1. Open **Pull requests** and filter, or search by title, `#number`, or
   `@author`. The bell on a row (**Monitor PR**) follows its updates.
2. Read activity in **Overview**. Inspect files in **Changes**.
   In **Overview** and **Summary**, the short marks on the left edge are the
   open comments, one mark each. Point at them for the list, and click a comment
   to go to it. **N** and **Shift N** go to the next and the previous one.
3. Select diff lines, choose **Add to review**, then the green **Submit** in the
   header. On someone else's PR it is always there, to approve, comment or ask
   for changes.
4. Choose **Merge** in the header. It says what merging waits on: checks,
   approvals and any conflicting files. **Merge** asks once before
   merging. **Merge when ready** uses GitHub auto-merge when available.
   **Queued in Shifting** means you need to keep Shifting running while it
   waits for checks. Once they pass, Shifting adds the PR to the target
   branch's merge queue. If the branch has no queue, Shifting checks CI again
   before it rebases and merges. A failed check, a new commit or a change of
   target branch stops the local request. Choose **Cancel** to stop waiting
   or **Remove** to take the PR out of GitHub's queue.

When the branch conflicts with its base, **Fix conflicts** asks the developer
agent to rebase it and resolve them. Without a developer task, pick the
provider, model and effort that start one on your own pull request.

**Comment now** and **Reply** publish at once; **Add to review** keeps comments
pending until you submit.

Every box that posts to a pull request or issue works like GitHub's: **Write** and
**Preview** tabs, and buttons for bold, code, lists and mentions. **Better words**
under your words rewrites them, and **Discard** brings yours back. A private
question to an agent has a one-line box marked **Private** instead. Files can't be
added from Shifting; add them on the PR's GitHub page.

The details beside the page list its reviewers, checks, tasks, labels, linked
issues and pull requests, and its assignees, milestone and Epic. They show on
every view while the page is wide enough. The panel icon in the header hides them
until you leave the page, and opens them over a narrow one. **+** on a part adds
to it, and a check shows its log and opens in the browser.

The button under the title says where the pull request stands. Click it to make
it a **Draft**, **Open** or **Closed**; a merged one can't change.

To update **Reviewers** or **Assignees**, search and select each person (or
reviewer team), then choose **Save changes** to apply the selection together.
**Cancel** or closing the picker discards unsaved selections. Linking an issue
adds a line such as **Closes #123** to the description.

### Go through your reviews

1. On Home, choose **Start reviewing**. The first pull request opens on its usual
   page, and the list of reviews takes the work list's place.
2. **Overview** starts with who asked you and since when. On a first look, the AI
   summary and the comments your reviewer has ready follow, which only you see:
   tick the ones to send. On a second look, you see what became of your own
   comments, with **Resolve** and **Reply**, and only what is new since your
   review. **Show in Changes** opens just those commits.
3. Choose **Submit**. Its button says where you go from there, such as **Approve
   and go to next**. After the last one, a page says what you did.

**1 of 4** and its arrows in the header step through the list without submitting.
**Later** sets one aside until tomorrow, the next push or passing checks, and its
menu has **Dismiss** and **Not interested** too. **×** over the list goes back to
Home.

In a watched repository, your reviewer reads the pull request you are on, then the
next one. You can start without waiting for it. It stops reading once you submit or
dismiss that review; one you set aside is ready when it comes back.

**Nobody asked**, folded under the list, holds pull requests that changed after
your review and those that ask your team but not you. Each says why it is there.
One you approved comes back only when someone asks you again.
**Tell me next time** follows one, as its bell does, and its next commits then
count as asking you.

<a id="explore-locally"></a>

## Explore code and tests

For a watched PR, open **Code** and choose **Create worktree to explore**.
Choose **Start editor** if prompted to launch Tears of time. Exploring
code does not start an agent.

- **Shift twice** or **⌘⇧F** searches everywhere; **⌘F** searches the file.
- Select a file in the left tree to preview it; double-click to keep its tab open.
- Scroll the file tree horizontally to read long names. **Locate current file**
  switches to **All files**, expands its folders, and brings it into view.
- **⌘B** jumps to a definition, **⌥F7** finds usages, **⌃⌥H** shows callers,
  and **⌥⌘←** / **⌥⌘→** go back and forward between code locations with the
  IDEA keymap.
- Edit and save files, then use a test’s play button to run it. **Run** shows
  results and output; **Terminal** opens a shell in the task’s working copy.
- **Blame** shows line authorship; **Git history** shows commits and changes.
- Click a colored gutter marker to preview added, updated, or deleted code
  compared with the branch’s base. **Escape** closes the preview. It shows saved
  changes; save your edits to include them. **Show Saved Change at Cursor** is
  also available in the editor’s context menu and command palette.

The editor keeps its IDEA-style layout and VS Code navigation and test support.
Debugger controls, automatic completion, and inlay hints are disabled. Rust
checks run with your tests or terminal commands rather than on every save.

Java, Go, and Rust language extensions are included. Viewing and editing Go or
Rust files uses the same editor, file tree, Git history, and terminal. Project
navigation and test runs also need the language's local tools: Go and `gopls`
for Go projects, or Rust's `cargo`, `rustc`, and `rust-src` for Rust projects.
Open the project root containing `go.mod`/`go.work` or `Cargo.toml` so the
language service can resolve its packages and dependencies.

The selected editor stays running while Shifting is minimized, so returning
does not restart its language service. This keeps more memory in use for a
faster return. Other unused editors can release their runtime after about two
minutes out of view. Returning to one of those editors restarts it and restores
its tabs; language navigation may take a moment to become ready.
Unsaved edits, running tests, pending operations, and open terminal sessions
keep the runtime alive. A silent terminal is still protected; use `exit` when
you are finished with its shell.

A pull request's tasks are listed in its details: one develops it, one reviews
it. Open one and its conversation takes the left side, with the pull request in a
tab on the right. **+** beside the tabs opens another pull request or an issue
there, and each closes with its own **×**. Close the task to read the pull
request alone, or the pull request to give the task the page.

While the agent runs, the line above the message box says how long it has taken
and the tokens in and out. Click the branch under a pull request's title to copy
its name.

The code and eye icons in the header, like **Task** in the details, open the
development task and the review. A green dot means there is one. Without one, a
dialog asks which provider, model and effort to start on, and how far development
may go by itself. On someone else’s PR the agent works on its own local branch and
pushes nothing unless you ask. **…** in the header holds the rest: opening the PR
on GitHub, the title, private threads and **Refresh**. The task's own **…** has
**Rename**, **Mark complete** and **Archive**.

A development task's **Summary** shows the [brief](#pull-request-brief) of its
work beside the task's reviewer.

<a id="pull-request-brief"></a>

## Get a brief of a pull request or a task

Watch the repository and pick a ready Development model first.

1. Open the **Summary** of a pull request, or of a development task, and
   choose **Write brief**. Nothing is written until you ask, and writing takes
   a minute or two.
2. The page opens beside the review, or below it in a narrow window or panel:
   what the work changes, where it stands, and what to look at first. For an
   agent's work it also says what you asked, and where the work goes beyond
   that or falls short. Drag the divider to resize it. The expand icon gives
   the page the whole area, the panel icon folds it away, and **Index** lists
   its sections.
3. The refresh icon, **Update**, writes it again from the work as it is.
   **Behind** marks a brief older than the newest commit, and the version
   button, such as **v2**, lists the earlier ones. On a task, edits that are
   not committed do not mark it.
4. Choose **Rules** to add what a good pull request does, such as "At least
   one approval", beside the rules Shifting has built in. **Add a rule** shows
   what a rule does to the brief and offers suggestions; pick as many as you
   like, or write your own and press **Enter**, for every repository or for
   this one alone. Each joins the list as its own rule, and one save adds them
   all. With rules, the brief opens with **Good** or **Not good** and shows
   how each rule scored and why. Rules count from the next write, and
   **Settings → Agents → Rules** lists them under **What makes a pull request
   good**. You can also tell the Assistant what makes a pull request good, and
   save the rules it offers.
5. The chat icon, **Ask about it**, opens the brief's conversation in
   Artifacts.

A pull request's brief is written from the pull request as Shifting has it
stored: its description, changes, commits, comments, reviews and checks, and
your private agent review when one ran. A task's brief is written from what
you asked its agent and what the agent answered, the task's working copy, what
was run there, and its reviewer's findings. When the task opens a pull request,
the same brief is that pull request's: its versions stay, and the next write
adds the pull request's discussion and checks. A brief reads nothing else and
stays on this Mac.

<a id="pr-guide"></a>

## Learn how a pull request works

Watch the repository and choose a ready Development model. The guide is a short
book about one pull request, written from its description and a sample of its
patch. It runs no code: a test it shows tells you what the test checks, not
whether it passed.

1. Choose **Summary → Guide me**. The cover draws the changed files by size,
   and the stronger bars are the files the guide quotes. Writing the first
   chapter can take a few minutes, and you can leave the page.
2. Open the contents and pick a chapter. Its text is on the left and its figure
   on the right. Pick an idea, and the text, the figure and the code under it
   move together. Some ideas ask you a question before you read on. Choose
   **Write this chapter** on a page that isn't written yet.
3. Turn pages with their outer edge, the marks under the book, or ← and →. Use
   ↑ and ↓ for the ideas of a chapter. In a narrow window, or beside the review,
   one page shows at a time.
4. To ask, pick a box or arrow in a figure, or a line number, or choose **Ask**.
   Use **+** to add files or photos to the question. For a smaller example, the
   guide folds an extra page out beside the figure. Every answer stays under
   **Questions** at the back.
5. **Sources** holds what the guide quotes and what else it read. To turn a line
   into a review comment, choose **Draft comment** there. Review and submit your
   comments separately.
6. Write private thoughts in **Your notes**; the guide never reads them. What you
   save in **What to keep** shows on the Summary and goes with your next questions.

When new commits arrive, the guide you are reading stays open and shows **New
commits**. You can finish reading it, but not ask in it. **Write a new guide**
starts one for the new revision, and offers what you kept and your notes from
the last one.

**Listen** reads the chapters aloud and turns the pages. Beside it, choose the
speed, the language and the voice, or have pages change without turning. The
guide can be read in English, Chinese, Japanese or Korean. On macOS 26 or later
it is translated on this Mac; choose **Download** if the language pair is
missing. The original stays below the idea being read, so you can check code
terms. For more voices, open **System Settings → Accessibility → Read & Speak**.

<a id="private-review"></a>

## Ask for a private review

Watch the repository and pick a ready Review model first.

1. Choose **Summary → Start review**, or **Review changes** in a
   task. If the task's agent is working, the review starts when it finishes.
   Before starting a pull request's first review in Summary, choose its provider,
   model, effort, and fast mode where supported. These choices apply only to that
   review; leave them unchanged or click the reset icon (**Use global review
   settings**) beside the selectors to use your global Review configuration.
   To review only some commits, pick them in **Commits** and click **Save** first.
   The same picker in **Changes** applies selections only after **Save**;
   **Cancel** discards changes to the selection. **Review again** later covers
   the whole pull request.
2. Read the findings; the brief explains the change itself. Each finding
   appears as soon as the agent confirms it and stays Provisional until the
   review finishes. The counts in the review's head filter by severity, and the
   icons beside them open **Activity**, with the review's coverage and
   warnings, and **Evidence**.
   A finding's comment is the short ask that would be posted under your name,
   worded after review comments you typed yourself on that repository when
   Shifting has some stored. The reasoning is in **Walkthrough**, which follows
   one example input through the code, step by step, to the result that goes
   wrong, then shows the fix; it is never posted.
   **Ask** on a finding opens a private discussion about it; the chat icon in
   the review's head asks about the review as a whole.
   Above the findings, and behind **Merge** in the pull request's header, the
   review says whether to merge: **Not yet** (an open Critical,
   High or Medium finding, a comment of yours not addressed, failing checks,
   conflicts, or tests that pass with the change undone), **Needs your look**,
   or **Ready**. The arrow lists its reasons and the reviewer's own sentence.
   It never approves or merges; that stays your click.
3. A completed pull request review adds its eligible inline findings to the
   pending review; **Add to review** adds one it left out. Points the review
   found but judged not worth posting wait in the same fold, under
   **Set aside**, each with the comment it would be and why it was left.
   **Make it a comment** adds one to the review's findings; **Drop** hides it,
   and the reviewer learns you don't want that kind of comment there. Comments you
   write join those findings in the same saved draft, and **My draft review**
   in Summary lists them. Home, Changes, Summary, and Tears of time show the
   draft's contents. You can edit or remove a comment from the draft, then use
   **Submit** to preview and publish its comments and summary. A
   finding's **More** menu has **Edit text before posting**, **Post now** for
   that one comment, and **Request fix → Send to developer**, which asks the
   development agent to fix it instead.
4. **Review latest** checks new commits. Once a review has run more than once,
   the **Round** menu shows one round or all of them.

The code icon on a finding, **View in Changes**, opens it on the displayed diff. Findings from an
earlier review stay inline when the code at their saved lines is unchanged.
Otherwise, their cards appear below the file with the original code and discussion.
Findings on files outside the diff appear after the changed files.

If a review could not finish, use **Try again**.

<a id="ask-from-review"></a>

## Ask from a review card

1. On someone else’s review comment, choose **Ask** and ask about it.
   Where the pull request has both agents, choose who to ask. They can
   [share the talk](#share-a-talk).
2. **Draft with agent** writes a reply that stays private until you choose
   **Comment**.

**Resolve locally** closes only the private discussion. On your own open PR,
**Fix** sends the comment to the PR’s development task. Without an open task,
pick the provider, model and effort that start one. **Open task** then shows its
work. Inside a development task, **Fix** sends the comment to that task’s agent.

<a id="link-previews"></a>

## Preview PR and issue links

Hover a PR or issue link to see its title, status, and description. Drag the
card to keep it open; **Escape** closes it.

<a id="web-pages"></a>

## Browse web pages

Press **⌘T** anywhere in Shifting or choose **New page** in the left column.
Enter an address or type words to search Google. While you type, the address bar suggests your open
pages, then pages from your history, then the search itself; use the arrow keys
and **Return** to pick one. A thin line under the toolbar shows a page loading,
and **Reload** becomes **Stop** until it finishes. Pointing at a link shows where
it goes at the bottom of the page. Click a page’s icon in the left column to
open it. Right-click the icon to choose **Pin page**, **Unpin page** or
**Close page** without switching pages. You can also copy the link or mute a
page playing sound. A pinned page stays at the top of the column.
**Minimize page** hides it and keeps the pin. To close it, unpin it first.
Drag a page to move it, or into the pinned group to pin it. **⌥↑** and **⌥↓**
move it too.
A page opens beside your work list, so a task that waits on you stays in sight;
choosing anything in the work list or the column brings the app back.
**⇧⌘T** brings back the last closed page, including one closed automatically.
A page playing sound shows a speaker. Click it to mute that page. **⌘F** finds text on
a page. The button at the left of the toolbar names the place you came from,
such as **Pull requests**; it, or **Esc**, takes you back and keeps the page
open.

**Show beside the app**, in the page's toolbar or its menu, puts the page on the
right and keeps the app live on the left, so you can read a ticket or a doc
while you work on a pull request or task. Drag the edge between them to resize;
the choice stays until you switch back with **Show over the app**. A window too
narrow for both shows the page over the app. Beside the app, a pull request link
in the page opens on the app's side and the page stays. **⌘F**, **⌘[** and
**⌘]** act on the side you're in; the other page keys, such as **⌘W**, act on
the page.

A page you haven't looked at for an hour sleeps: it frees its memory and shows
faded in the column. Picking it loads it again where you left it, with its back
history. When your Mac is short on memory, pages sleep after ten minutes. A page
playing sound, a site you allow to send notifications, and a page you typed in
stay awake. Change the time, or turn sleeping off, under
**Settings → Browser → Sleep unused pages**.

Open pages come back after a restart. By default, Shifting closes unpinned
pages after two days without a visit, including time while the app is closed.
Private pages, live Slack pages and pages kept awake for sound, notifications
or unsent text stay open. To keep unused pages, turn off **Settings → Browser →
Close unused pages**. This works independently of page sleep.

**⇧⌘P**, or **New private page** in the page menu, opens a private page. Private
pages sit in their own group at the end of the column and share one session that
ends when you close the last of them: its cookies, sign-ins and site data go, and
none of its pages are kept in History or come back after a restart. Bookmarks you
make and files you download stay. A private page never asks to send
notifications or know your location, and Ask, Pin and Pop out are off there.
Sites, your network and your internet provider can still see what you visit.

**Attach picture to a task…**, in the page menu or the page's right-click menu,
holds the page still so you can drag a box over the part you mean; drag past the
bottom edge and it scrolls, up to three screens. **Return** takes what's on
screen and **Esc** cancels. **Attach page text to a task** takes the whole page's
text instead, for docs, tickets and logs; for all of a long CI log, open its raw
view and attach that page's text. Either goes to the task you can see, beside or
under the page, or to a new task in the workspace you used last, and the menu
names it first. It waits in the composer as a chip, and nothing is sent until you
press Send; click a text chip to read the text. Text over 8,000 characters is
saved as a file in the task's folder, which git ignores, and the agent reads the
parts it needs. Sign-in pages are never read.

The link button at the end of the address copies it. When a page is zoomed, its
zoom shows there too; click it to go back to your default, which you set under
**Settings → Browser → Page zoom**. Each site keeps the zoom you give it. The
page menu (**⋯**) holds the rest: copy the page as a Markdown link, pop it out
into its own window, open it in another space or your default browser, zoom,
find, print or save as PDF, reopen a closed page, History and Browser
settings. PDF links open in the page. Right-click a link, an image, selected
text or a text field for what you can do with it, such as opening a link in the
background or in another space, copying it as a Markdown link, saving an
image, searching Google for the selection, or fixing a misspelled word.

Files you download go to your Downloads folder, marked as downloaded from the
internet so macOS checks them before they first open. The download button in
the toolbar fills while a file arrives; its list opens a finished file, shows
it in Finder, cancels one in progress or retries one that failed. Choose
another folder, or have Shifting ask each time, under **Settings → Browser →
Downloads**.

When a site asks to show notifications or to know your location, a bar under
the toolbar asks you: **Allow**, **Allow this time** (until you close the page
or leave the site) or **Block**. The lock at the start of the address opens the
site's panel, where you change those answers, see its space and zoom, or
**Clear this site's data** to sign out of it. Camera and microphone stay
blocked, so video calls belong in your other browser. **Settings → Browser →
Site permissions** lists every site with its own answers or zoom. **Clear
browsing data**, in History or Settings, clears history from a time you pick,
and site data and cached files for all time; saved passwords and passkeys stay.

After you sign in on a site, a bar offers to save the password: **Save**,
**Never for this site** or **Not now**; a changed password offers **Update**.
Next time, the key in the address bar, or **⌥⌘\\**, lists the site's saved
sign-ins; pick one and it fills on exactly the site it was saved for, once
macOS's own box allows it: Touch ID, an Apple Watch, or **Use Password…** and
your Mac password. Saved passwords are shared by every space and kept only on
this Mac, in Shifting, encrypted with a key in your Keychain.

**Settings → Browser → Import from…** brings passwords over. It lists each
Chrome, Edge, Brave, Arc and Vivaldi profile on this Mac: pick one, and macOS
asks once to let Shifting read that browser's key (type your Mac password and
click **Allow**). Passwords saved on this Mac and in the browser's account come
in, https sites only; a site and name you already have keep Shifting's copy,
and the browser can stay open. Apple lets no app read Safari's passwords, so
**Safari** walks you through the Passwords app's **File → Export All
Passwords…**, then reads the file; **A CSV file…** takes an export from
1Password, Firefox or another app. After a file, **Move to Trash** removes it,
as it holds every password in plain text.

**Manage** lists every sign-in to search, show, copy, edit or delete. Showing or
copying asks macOS first, as filling does; once you allow it, the page doesn't
ask again for a minute, and **Lock now** ends that sooner. A copied password
leaves the clipboard after a minute, unless you copied something else since. If you send a page a password you saved for another
site, a bar says which site it belongs to. **Change password on** that site
opens its change-password page, **This site is fine** stops the warning for this
site, and **Not now** hides it. The Passwords page's check-up counts passwords
that are **Reused** on other sites or **Weak**; click a count to see just those,
and **Change** opens that site's change-password page. **Check for leaks** sends
only the first 5 characters of each password's SHA-1 hash to Have I Been Pwned
and compares the answer on your Mac; leaked passwords stay marked until you
change them. Sites you allowed with **This site is fine** are listed there too,
with **Remove**.

Internal tools that ask for a name and password in a box, such as Jenkins,
get Shifting's sign-in dialog, which can save the sign-in or use a saved one
once macOS allows it. Over plain http the dialog says the name and password are sent
without encryption, and offers no saving. A site's sign-in window, such as
**Sign in with Google**, names its site in the window's title bar. A page opens
a new window or page only right after you click or type in it, one per click,
so pages can't open pop-ups on their own. When one is blocked, **Pop-up
blocked** shows in the address bar; click it to open that address as a new page.
A site whose certificate has expired or isn't trusted stops at
a warning instead of loading; **Go back** leaves, and **Continue** under
**Details** trusts that one certificate for that site until you quit, with the
address marked Not secure. A plain http address is marked Not secure too, unless
it is on this Mac, such as `localhost`. A plain http link loads over https when
its site has it; otherwise it loads over http within 3 seconds. Addresses on your
own network, such as `http://jenkins/` or `printer.local`, load as they are. The
installed Shifting takes no launch options: opened with one, such as
`--remote-debugging-port`, it says so and quits, since some let another program
read your signed-in pages.

**Ask** in the toolbar, or **⇧⌘A**, opens a column beside the page; the page
stays live and narrows. Ask about the page you are on: **This page** sends its
address, title and text when you send the question. Remove that chip and only
the address goes. Text you selected, or picked with **Ask about this** on the
right-click menu, goes as a quote. Closing Ask keeps a question you haven't
sent. Type **@**, or click it in the box, to ask about up to five open pages at
once. Sign-in pages are never read, and a PDF or a page that didn't load sends
only its address; a very long page sends its first part. Answers come from the
Assistant, in the same conversations as **⌘J**, and say what they read. While
one is written, a small log under it shows each call the Assistant makes, with
what it asked for, and the words as they come. Write the next question
meanwhile: it is answered after this one. Each
page keeps its own conversation: Ask stays open as you
move to another page and shows that page's conversation instead. Under an
answer, **Open owner/repo#123** opens a pull request it names, **Start a task
with this** drafts a task, and **Copy** copies it. Because a page's words could
ask for things, the Assistant only reads and answers in a conversation about
pages; acting is your click. With words in the box, **Start a task** under it
starts one from your question and the page's address instead of asking. The
model beside it is the
**Browser** model in **Settings → Models**, which follows Development until you
choose another. In a narrow window Ask takes the page area, with **Back to
page**.

On a Jira ticket, **Jira DEMO-7** shows which connected account Ask can use.
Remove that chip to use just the page. The chip appears for a ticket link
like `/browse/DEMO-7` when one connected account matches the site. If the
account can't read the ticket, Ask uses the page alone.

Under an answer, **Start task for DEMO-7** opens the same start dialog as
**Start development** in Jira. Clear **Include the question and answer from
Ask as notes** to leave out that exchange. The task can still read the ticket.

While a page is in front, **⌘T** opens another page in the same sign-in space.
If the page is private, the new one is private too. Use **⌘W** to close the
page, **⌘R** to reload it,
**⌘[** and **⌘]** to go back and forward, **⌃Tab** for the next page and
**⌥⌘1**–**⌥⌘9** for a page by its place. **Help → Keyboard shortcuts** lists them
all. Swiping back and forward works when macOS is set to swipe between pages
with three fingers; Shifting can't follow the two-finger swipe. A video played
full screen fills the window.

To stay signed in to two accounts on one site, such as a work and a personal
GitHub account, add a sign-in space in **Settings → Browser → Sign-in spaces**.
Each space keeps its own sign-ins and site data; the sign-ins you already have
are in the first space, Work. With more than one space, the left column
groups pages by space, where clicking a space's name folds it to one line that
still shows the page in front, the toolbar names the page's space, and a New page asks
which space to open in. Links from Shifting and from other apps open in the
last space you used, or in the one you pick under **Links open in**; a link on
a page stays in that page's space. A Touch ID passkey works only in the space it
was made in. Deleting a space closes its pages and signs you out of every site
in it.

A group keeps up to 8 pages together, with sign-ins of its own, and you can
have 5. Make one with **New group** on a new page or in
**Settings → Browser → Groups**, and tick the pages to put in it; a page from
history goes into a group with its **Add to group**. In the left column a group
is a small square of its pages. Open it and its pages sit as tiles down the left
of the page: right-click a tile to change its type or remove it. The dashed
**+** opens a new page with the group's sign-ins; go anywhere, then choose
**Add to group** in the toolbar, or **Add as Slack** on a Slack page. Until
then the page's tile is dashed, and leaving the group asks which of those pages
to add; the rest close. You can also drag a page from the column onto a group:
it moves in still signed in, since that site's cookies are copied to the
group. Each page is **Plain**, only shown, or **Slack**, which
Shifting reads for Home; see [Answer Slack messages](#slack).

**New page** also shows your groups, then the pages you viewed in the last 3
days. Choose one to go back to it; a site you are still signed in to opens signed in. **Clear**
forgets those 3 days. **All history** (or **⌘Y**) shows every page of the last
30 days by day; search it by title or address, and choose **Clear history…**
to forget the last hour, today, 7 days or all of it. History stays on this Mac
and leaves out sign-in pages and addresses that carry a one-time code or token.

Click the star in the address bar, or press **⌘D**, to bookmark a page. It goes
in the folder you used last, and the box that opens renames it, moves it to
another or a new folder, or removes it. **Bookmarks** in the page menu (or
**⌥⌘B**) lists folders, then pages; search finds pages in every folder, and with
more than one space, **Open in** picks where a bookmark opens. The address bar
suggests bookmarks as you type, and every space shares them.

**Import from…** on the Bookmarks page, or in **Settings → Browser**, brings
another browser's bookmarks over as a folder named after it; importing it again
adds only pages you haven't bookmarked.

- **Chrome and Firefox:** pick a profile and Shifting reads it on this Mac. The
  browser can stay open.
- **Safari:** macOS keeps Safari's bookmarks from other apps, so it takes a file.
  In Safari, choose **File → Export Browsing Data to File…**, tick only
  **Bookmarks**, save, then choose that file in Shifting. If the file also holds
  passwords or other exported data, Shifting offers to move it to the Trash.

Sites that support passkeys, such as GitHub, can sign you in with Touch ID.
The browser keeps its own passkeys on this Mac, so a passkey saved in iCloud
Keychain, a password manager, or on your phone isn't offered here. Sign in
another way once, then add a passkey from the site's security settings inside
Shifting; on GitHub that's **Settings → Password and authentication → Add a
passkey**. When a site has more than one of these passkeys, Shifting asks which
account to use.

To open links from Slack, Mail, the terminal and other apps here too, choose
**Settings → Browser → Make Shifting the default** and confirm when macOS asks.
They open in the space you pick under **Links open in**.

Links you open in Shifting, from a check, an email, an event, Jira or a guide,
open as a page here. A video call link still opens in your other browser, since
pages here have no camera or microphone. When a site opens its sign-in in a
small window, such as **Sign in with Google**, that window closes by itself
when you're done. A page that closes itself, as some sign-ins' last page does,
closes here too. The page menu's **Open in another browser** lists the
browsers on your Mac.

A link to a pull request on github.com, from a page, another app or the
address bar, opens Shifting's own pull request page instead of GitHub's, as
long as Shifting can read it. Type `owner/repo#123` in the address bar to open
that pull request the same way. **Open on GitHub** in Shifting still shows
GitHub's page, and a link to a single comment stays on GitHub.

<a id="models"></a>

## Choose your model

Open **Settings → Agents → Models**.

- **Codex, Claude Code, or Antigravity CLI:** choose **Sign in**. Codex comes
  with Shifting. If Antigravity CLI (`agy`) is missing, choose **Install**. If
  Claude Code is missing or too old, run the command shown, then choose
  **Check**.
- **API key:** choose **Add API key** and a provider, such as DeepSeek.
  DeepSeek tasks run through Shifting's Codex, with no Codex account.
- Once it shows **Ready**, pick your Development, Review and Browser models.
  Browser answers Ask about this page. Repository **Model overrides** can choose
  differently for Development and Review.

Keys are stored encrypted on your Mac.

<a id="mcp-servers"></a>

## Use an MCP server in a task

Your agents connect to MCP servers themselves: Claude Code, Codex, a DeepSeek
key, and Antigravity each use their own connection and their own sign-in.

1. Open **Settings → Agents → MCP servers** and choose **Add server**.
2. For a remote server, choose **Remote URL**, enter its address, and pick how it
   signs in: **Browser**, **Header token**, or **None**. For an application your
   administrator registered, open **Advanced** and enter its client ID and
   callback port; register the addresses shown there. For a server that runs on
   your Mac, choose **Local command**, enter the command, one argument per line,
   and any secrets as variables, one `NAME=value` per line. They are saved
   encrypted and given only to that command.
3. Choose **All repositories** or **Chosen** ones, then **Add server**.
4. The server's page lists each of your agent accounts. Choose **Sign in** on
   each one that needs it and finish on the page that opens; every account signs in
   once and keeps it. If a sign-in fails after that page, the account's row says
   why, such as the server refusing the client ID; fix the server's settings and
   choose **Sign in** again. Antigravity can't sign in through a browser, so it uses
   servers with a header token, no sign-in, or a local command.
5. In a task, click the plug under the composer or type `/mcp`, and tick the
   server. The number beside the plug says how many are on. The list shows what
   the task's account can use, with **Sign in** where it still needs one. Changes
   apply from your next message. Tool calls follow the agent's own approval
   settings, like its other tools.

On the server's page, **Reconnect** checks an account again, **Sign out** ends
its sign-in, and a connected account shows its tools. **Edit** changes the
server; **Remove** signs every account out of it and deletes it.

<a id="claude-accounts"></a>

## Keep Claude Code accounts separate

1. In **Models → Claude accounts**, choose **Add Claude account** and sign in.
2. Pick the account for Development or Review.
3. To keep an account to one repository, add it in that repository’s **Model
   overrides**, or choose **Use only here**.

For a company gateway such as LiteLLM, choose **Gateway token** and enter its
URL and token instead of an email. The token is stored encrypted on your Mac.

Existing tasks keep the account they started with.

## Keep Codex work and personal logins separate

1. In a repository's **Model overrides → Codex accounts**, choose **Add Codex account**.
2. Select **Codex login**, enter a name and your work email, then choose **Add and sign in**.
3. Choose your work account and workspace in the browser. Shifting verifies the email.
4. Select that account for **Development** and **Review**.

Each login has a separate profile. Accounts added in repository settings cannot
run in other repositories; accounts added in global **Models** settings are shared.
Existing tasks keep their original account. Removing an account from Shifting
preserves its Codex-owned login and session files.

## Keep Antigravity accounts separate

1. In a repository's **Model overrides → Antigravity accounts**, choose **Add Antigravity account**.
2. Enter a name, such as Work, then choose **Add and sign in**.
3. Follow the terminal, then choose the Google account in the browser.
4. Select that account for **Development** and **Review**.

Each account has a separate Antigravity profile. Antigravity doesn't report
which Google account signed in, so name each account after the one you chose.
Accounts added in repository settings cannot run in other repositories; accounts
added in global **Models** settings are shared. Existing tasks keep their
original account. Removing an account from Shifting keeps its profile, with its
sign-in and conversations, on your Mac.

## Use Codex through a company gateway

1. In **Models → Codex accounts**, choose **Add Codex account**, then **Gateway token**.
2. Enter a name, the Responses API base URL (including `/v1` when required),
   and your gateway token.
3. Choose the account and a standard Codex model your gateway supports for
   Development or Review, such as `gpt-6-astra`.

Tokens are stored encrypted on your Mac; no ChatGPT sign-in is needed. Add an
account in a repository's **Model overrides**, or choose **Use only here**, to
limit it to that repository. Existing tasks keep their account. The model list
comes from Codex; gateway access is checked when a task runs. Native web search
is unavailable through gateway accounts.

## Sign in before work

Some repositories can only build after a browser sign-in, such as a daily login
to a company package server. Without it, a task cannot run its tests.

1. In the repository's **Model overrides → Workflow**, enter the command that
   signs in under **Sign in before work**, such as `./scripts/login.sh`, and how
   many hours a sign-in lasts.
2. Choose **Save**, then **Run now** to try it.

Before an agent starts, Shifting checks when the repository last signed in. If
it is older than that, Shifting runs the command and the agent waits: your
browser opens, you sign in, and the task goes on. The task shows the command
and what it printed. Tasks that start together share one sign-in.

- The command runs in your login shell from the repository's own checkout, not
  the task's copy, with your full access, as if you typed it in Terminal.
- It cannot ask you to type anything. It can print a link or a code, which the
  task shows.
- If it fails, or nobody signs in within 10 minutes, the message is not sent.
  Send it again.
- If a sign-in ends sooner than the hours you set, tests fail. Choose
  **Run now**, then ask the agent to continue.

<a id="agent-tasks"></a>

## Start an agent task

1. Open **Tasks → + New task** and describe the outcome and how to check it.
2. Under the box, check the repository, the automation, the agent and the model.
   Another repository takes your words to its own new task.
3. Press **Send**. The task gets its own branch and working copy.

Tasks and Home share the agent, model, effort and automation level from
your last successful start in this workspace on this device. The composer
also restores **Fast mode** when the selected model still offers it.
**Reset to default** in the automation list returns to the level in Settings.
Select MCP servers and attach files separately for each task.

**+** adds files or photos, or press **⌘U** with the cursor in the box. It works
in a new task and in a running one, with up to 8 pictures and 8 files at a
time. The agent sees a picture with your message if its model reads pictures.
Any other file, up to 20 MB, is copied into the task's folder, where the agent
reads the parts it needs. Git ignores the copy, so it's never committed. In a
new task, **+** also adds a pull request, issue, ticket or work item.

Choose **Backport** in the composer, or type **@backport** followed by a
space. The picker lists 20 items at a time; scroll down for more. It lists
recently merged PRs of this repository's upstream in its repo line, or of this
repository at the top of the line. Type a word of a title, or a number, to
search them. Matching
ignores capitalization, and a number also finds items that mention it. Only the
first word after the command is searched; adding a space after it closes the
picker so you can continue
writing instructions. Click a result, or use the arrow keys and Enter or Tab,
to insert its title and number as blue text in the composer. Titles longer than
40 characters are shortened. Hover over the blue text to see the full title;
click it to open the PR. Add any instructions, then send when ready.
Escape dismisses the picker.

Type **pr:**, **issue:**, **jira:** or **work:** anywhere in a message to pick
one of this repository's pull requests, open issues or work items, or a Jira
ticket linked to it (every cached ticket when none is). Words after the colon
keep the items whose title or number contains them. A pick shows its title and
number in blue; Backspace right after it removes it. When you send, the
task's agent also gets each picked item's stored title, link and description,
including Jira tickets and work items it can't read itself.

To contribute to a repository, start the message with **/contribute**, choose
**Contribute** on workspace Home, or ask the Assistant to find a contribution
there. The task reads the code itself as well as open issues, picks one small, worthwhile
change, makes it with the evidence that kind of change needs, and fills the
repository's PR template with only what the title leaves out: the problem, why
it matters, and how the change solves it. To ask for one kind,
put a focus right after the command: **bug** (with a regression test),
**performance** (with before and after measurements), **cleanup** (same
behavior, simpler code), **tests**, or **docs**, as in `/contribute performance`.
The composer lists them after the command; type a letter or use the arrow keys
to pick one, or press Enter to send without one. Add more words to narrow the
search. If nothing qualifies, the task says so instead of making a change. Your
automation setting decides how far it goes. Leave **Auto-merge** off for these
tasks: review and confirm the change yourself before it merges, so the
contribution is your work, not only the agent's.

While a task starts, one line under your message names the step it is on and how
long it has taken. Click the line to see every step. You can already type:
**Run next** lines up a message for after the first turn, and words you have not
sent move to the task when it opens. **Stop** ends the start and gives your words
back; nothing of the task stays. If the agent already has your message, the task
opens with that turn stopped. If the start fails, the page says why;
**Try again** sends the same message, and **Edit message** takes you back to it.

While a task works, **Steer** adds guidance to the turn, **Run next** lines up
your words for the one after, and **Stop** interrupts. Check **Changes** and the
tests before **Mark complete** in the task's **…** menu.

When the agent works to a plan, a small line above the composer shows how far it
is: one piece for each step, green when done. A light runs along it while the
agent works. The current piece turns amber when the agent waits for you and red
when its turn failed. Click the line to see the steps, and click it again or
press Escape to close them. It stays until your next message; an earlier plan is
in its turn's log.

Idle tasks with no local changes move to **Tasks → Archived** automatically.
The wait is 7 idle days with no pull request, 14 idle days with an open pull
request, or 1 day after both the task is idle and all its pull requests have
closed or merged. Tasks with uncommitted changes or unpublished commits stay
open. If you choose **Mark complete**, the task archives after 7 days.

To give part of the work its own pull request, start a message in the task
with **@split-work** and name the work, or just ask, as in "split the logging
change into its own PR" or "create a task to do it". The task starts a new task
in the same repository, with its own branch from the default branch and its own
pull request. Work already committed carries over; when you ask to move it out,
it leaves this task's branch. The new task goes no further than this task's
automation, but it still opens its own draft PR when your default does. Its card
and pull request show under **Started from here**, marked **Same repo**.

To have one task drive several of your open PRs, name them or link them with
**Link pull request**, then ask, as in "get #101 and #102 green and landed".
The task starts one task per PR. Each takes over its PR, with the same branch
and the same PR, instead of opening a new one, and drives it as far as this
task's automation goes. Each PR shows under **Started from here** with its
checks, so you follow them all from the first task. Only your own PRs can be
taken over this way.

When an agent finds work outside its task, such as a bug on the default branch
that its pull request needs fixed first, it suggests a task instead of starting
one. The card shows the request, the agent that would take it, and whether this
task waits for it. **Edit request** changes the request, **Not now** folds the
card to one line, and **Start task** starts it. Nothing runs before you click.

To finish a task only after the fix lands, say so, as in "start a task to fix
it on main; when that merges, rebase and finish this PR". The task then waits.
A row above the composer says what it waits on, with **Continue now** and
**Stop waiting**, and the header shows **Waiting on a fix**. When the fix's
pull request merges, the task runs again by itself: it rebases onto the default
branch and continues. Shifting sees the merge when it next reads that pull
request, within about half an hour, or at once when you open it. A fix that
closes without merging only ends the wait. A task that waits is not archived
while it is idle. The two pull requests say **Waits on** and **Unblocks**, My
work lists the fix under the pull request it unblocks, and Recent names the
link on each line.

The work list's **Working** section keeps tasks visible while they run or need
your attention. Finished work moves to **Focus** eight hours after an agent last
ran on it or you last changed it: a prompt, a comment, a review, an edit or a
merge. Only those bring it back to **Working**; opening it leaves it where it is,
and so does someone else's update. Tasks linked to the same pull request and
tasks split from one another move together. Pinned items stay in **Pinned**.

**Detailed** shows each row's repository and number, then the author of
someone else's pull request or what started your work: an issue, a Jira ticket
or a Slack thread. A pull request's own tasks sit at the end of that line as
small buttons, one for its development task and one for its review, each with
its mark; hover one to see the task's name. **Compact** shows one line per row
with its most urgent mark; click the mark to open the task it is about. Select
the pull request title to open the pull request, or a task's button to open that
task: its row is highlighted and its button turns green.

An amber dot marks a task waiting for you. A blue dot marks a task that
finished since you last opened it, and a red dot one that failed; either clears
when you open it. A spinner marks a running task. A task started from another
sits indented under the row it came from, at the same size: as itself until it
opens a pull request, then as that pull request, with its own buttons. Finished
tasks remain available in **Tasks**.

A pull request, issue or task picked in the work list opens as the page beside
it, with the list still in view; **Back** returns to the page you were on, such
as Home. Inside a task's own workspace, the task opens in **Tasks**. **Settings
→ Appearance → Open from the work list → Card** opens a card over the page
instead; the setup guide offers the same choice. A link or a comment always
opens a card.

A row's **…** menu, also on right-click, pins, renames, marks complete,
archives or deletes the task, and right-clicking a task's button opens that
task's menu; deleting asks first and names what goes. A pull
request row's menu opens the pull request on GitHub, copies its link, or opens
its task. A finished review, backport or CI fix has **Remove from list**, which
hides its row until it runs again. The **Working** heading's menu archives every finished task at once.
To keep an older task in the work list, pin it from its menu, its title menu or
**Recent**: a pinned task keeps its row, with the tasks split from it, under
**Pinned**, and so does a pinned review.

<a id="delivery-and-ci"></a>

## Deliver changes and repair CI

The icon under the composer shows how far Shifting takes a new task on its own,
between your messages. Click it for the list of steps and pick the last one it
should do. Each step includes the ones before it. Once the task starts, a light
runs around the icon while any step works; it turns green when every step is
done and red when one needs you. Click it to see how each step stands:

- **Auto-Draft PR:** commits on the task’s branch, pushes and opens a draft PR.
  Every task goes at least this far.
- **Auto-CI fix:** reruns flaky jobs, repairs failures the PR caused, and marks
  the PR ready once checks pass.
- **Auto-Review fix:** answers review comments and pushes fixes, at most three
  rounds per thread. Replies are short and worded like the comments you type
  yourself, often just “done”. They wait 25 minutes before they post: one alert
  says they are ready to check, and a second counts down the last five minutes.
  Choose **Post now** or **Don’t post** on the card to end the wait.
- **Auto-merge:** merges after the delay in **Settings → Agents → Workflow**,
  once GitHub allows it and no review thread is open. Where your account can't
  merge, the task says so and doesn't try.

To have every task reviewed before it publishes, turn on **Reviewer** under
**Workflow** in a repository's **Model overrides**. Once a task's work is
committed, a reviewer reads the change with the repository's Review model and
leaves private comments. The developer gets one message with them: it fixes what
is right, answers every comment and resolves the ones it fixed. Delivery then
goes on as the task's automation allows. If the reviewer stops or fails, the
developer is told and delivery goes on. Each task is reviewed once; later
changes publish without another review.

When the agent rewrites pushed commits, for example by splitting or squashing
them, the next push replaces them with a lease. It stops instead when the PR
branch has commits the task never had. When automation stops on an error, your
next message retries the delivery, even if that turn changes nothing.

Before a task publishes to a public repository, its agent checks the outgoing
commits, files, branch name and PR text for credentials and private source
details. If it finds one, it holds the publication and says why without showing
the private value. Private and internal destinations skip this check; when
Shifting can't tell a destination's visibility, it holds publication.

To replace a task's GitHub PR with one from a different branch, ask the agent in
that task's conversation and give the new branch name. When your message names
the branch, Shifting starts at once; otherwise choose **Allow once** on the
**Replace task pull request** card after checking its PR, branch and commit.
Shifting copies the current PR's title, description and draft status, verifies
the replacement, connects it to the same task, then closes the previous PR.
Your conversation, working copy and enabled CI/review automation stay connected;
GitHub reviews remain on the previous PR and the replacement gets fresh checks.
Existing branches are kept. The checkout must be clean at the PR's current
commit, and queued messages must be finished or removed first. If a step fails,
ask the agent to retry with the same branch name: Shifting checks the saved
result and continues without blindly creating another PR. No terminal command
is needed.

Ask the agent to push the task's branch or close its PR, and Shifting does it
with your account, so you never run a command yourself. When your message in
that turn says push or close, it runs at once. When the task's automation
includes **Auto-Draft PR**, a push never asks: Shifting pushes after the turn,
the same way it publishes any draft PR. Otherwise a **Push task branch**
or **Close task pull request** card asks first. A push sends only committed work
and stops if the branch has commits the task never had. Closing keeps the
branch.

For a task that only commits, such as one a rule started, ask the agent to
open a PR for the task, and Shifting pushes its committed work and opens a draft
PR with the agent's title and description. When your message asks to open or
create the PR, it runs at once; otherwise a **Create task pull request** card
shows the complete PR first. A branch that already has a PR doesn't get a
second one.

The agent can reply to and resolve review threads on its PR. It reads the open
threads from GitHub first. On your own open PR it posts at once. On someone
else's PR it posts at once when your message says reply or resolve; otherwise a
**Reply on task pull request** card shows every reply and asks first. Words that
ask only for replies don't resolve threads. A long reply goes back to the agent
to be shortened, unless you dictated it.

The task's agent can look up current PR titles and descriptions, search open or
merged PRs, and find merged PRs containing a commit. These reads use the
workspace's selected hosting account, including other repositories on that same
server, so you can ask it to find the source PR for a backport.

On your own open PR, the agent keeps the description, title and labels current
without asking, such as adding a source PR link or a backport label. Shifting
reads the current description before writing and stops if someone changed it
meanwhile. The agent keeps the other sections and verifies what was saved.

Ask it to mark its PR ready for review or turn it back into a draft, ask people
or teams to review it, or comment on it. When your message says ready, draft, or
comment, or says review and names each reviewer, it acts at once; otherwise a
card such as **Mark task PR ready for review** shows the change and asks first.
Only a comment can go on a PR someone else opened.

Ask it to create a GitHub or GitLab issue, such as “Create an issue for this
bug” or “Post the drafted bug report to owner/project”. It can use this
workspace's repository or another one on the same server; give another
repository's full path. “Publish this work item” turns a **Local** item into an
issue here and keeps its history. One request creates one issue. For a second
issue, or when your message is unclear, long, or quotes someone, a **Create
issue** card shows the full text and asks for **Allow once**. To keep work private, ask for a local
work item instead; that needs no approval. Agents don't create Jira tickets.

Every step writes to GitHub or GitLab, and repairs use your model allowance. A
task on someone else's PR stays local until you push it. The stop square above the composer halts automation and keeps
your draft. CI watching runs while Shifting is open and resumes after a
restart.

<a id="commits-and-backports"></a>

## Cherry-pick and backport

Link related repositories once under **Related workspaces** in repository
settings. Fork links form a repo line that every workspace in it shows.
Tasks can read the code and memory of every watched repository; a link adds
guidance and lets a task start work there.

When a task starts work in a related repository, its card leads with that
task's pull request, checks and description; **Open task** opens the task over
the current one, and Esc returns. **Linked pull requests** in a pull request's
details lists those around its task: those of tasks it started or that started
it, those its messages mention, and ones you add with **+**. Links stay in
Shifting; nothing is written to GitHub.

1. In **Commits → History**, pick upstream commits or a merged PR.
2. Choose **Cherry-pick**, check the **Dry run**, then **Start cherry-pick**.
   This lets Shifting push a work branch, open a draft PR, and fix CI.
3. Follow the task as the agent resolves conflicts, builds, and tests. Message
   it at any time.
4. When CI is green, choose **Approve squash**, then **Merge pull request**.

**Pause** holds the task; **Abort** closes the PR and deletes the work branch.
**Backport** carries a PR down the line, one cherry-pick per repository.
To ask before a PR merges, type **@backport** and its number or link in the
destination's task composer. Each step waits for its PR to merge.
Each backport PR uses the destination repository’s template and title conventions
from recently merged PRs. Without a clear convention, its title is
**Backport: _source PR title_**.

## Your account

Your photo at the foot of the left column opens your menu, with your plan limits at
a glance. **Profile** shows the name and photo GitHub gives you, every service
Shifting is signed in to as you, and this Mac with its paired iPhones; a sign-in
that expired says so on its row, and each row opens its settings. **Usage** shows
each plan's limits and the tokens your tasks used; **Check resets** on a Claude
account opens Claude's own usage page, where any limit resets you hold are.
**Resources** and every settings page sit below them in the same window.

<a id="rules"></a>

## See what your tasks use

**Resources**, in the menu under your photo, shows what Shifting uses on this Mac and what each
task costs you. CPU and memory are live while the page is open; the page reads
nothing while it's closed, and measuring disk runs below your other work.

Each task shows its CPU, memory and disk now, and for the period you pick:
the time its agent worked, your time on it, its tokens and its cost. Your time
counts while the task's page, editor or terminal is in front and you're using
the Mac. Cost is at API prices, as Claude reports it, so a plan may cost less;
Codex reports no price and shows **—**. Open a task to see its processes, its
worktree and build output, and where your time went. **Stop** ends a running
turn and **Close editor** frees the editor's memory.

**Free up disk space** lists what can go: worktrees of finished tasks, folders
an older Shifting database left, editor data of closed tasks, and the web page
cache. **Move to Trash** keeps everything recoverable until you empty the Trash;
a worktree with uncommitted changes or commits not pushed starts unticked.
Each task keeps its transcript and branch.

**This Mac**, at the top right of the page, shows the whole Mac: its load
against its cores, how busy the CPU is, the memory still available and macOS's
memory pressure, and free disk space. Below that, every app with what its
processes use; a process counts under the app that started it, so the builds a
Claude session runs count under Claude. Open an app to see its busiest
processes.

## Let rules watch and act on your work

**Settings → Agents → Rules** keeps three kinds of rule. **Add a rule** under
each section says what that kind does and offers suggestions to start from:

- **What the Assistant does**: something happens, such as a review requested
  from you, and the work Shifting could do then.
- **What makes a pull request good**: what a brief checks before it says
  **Good** or **Not good**, for every repository or for one alone.
- **How you work**: instructions in your own words, such as "Ask before
  adding a dependency", for every agent and the Assistant, for development
  tasks, or for reviews. They apply from the next turn.

There are two ways to add one:

- In **Add a rule**, start from a suggestion or write your own. For what makes
  a pull request good, pick as many suggestions as you like, or type a rule and
  press **Enter**: each becomes its own item, **×** takes one out, and one save
  adds them all.
- Or tell the Assistant in your own words, such as "a pull request is good only
  if someone approved it and the changelog is updated", or type `@rules` and
  the rule you want. It offers the rules on a card for you to save.

**What makes a pull request good** and **How you work** start with rules
marked **Built in**, all on. A switch on each row turns one off. Their words
are Shifting's: to change one, switch it off and add your own.

- Every brief checks that all CI checks pass, new behavior and bug fixes come
  with tests, no test is deleted or skipped unless the code it tested is gone
  too, no review thread is left open, no keys, tokens or passwords are in the
  changed lines, and the pull request does one thing.
- Development tasks follow **Done means tested**, **When an old test breaks,
  decide who's right**, **Fix failures, don't hide them**, **Say when a
  failure isn't yours**, **Fix bugs test-first**, **Follow the repository's
  guide**, **Stay on the task** and **Keep secrets out**. **View** shows the
  words each one gives the task.

A rule for the Assistant only watches at first: it records what it would have
done, and whether you then did that work yourself.

Shifting comes with nine of them, listed first under **What the Assistant
does**, each marked **Built in**. A drop-down on each row turns it **On** or
**Off**, or, for a rule file, picks its level:

- **Today's picks** picks a few things to do first each morning. Off, Today
  lists only what waits on you.
- **Read what people ask** reads new activity that may ask something of you,
  says whether it needs you, and drafts the reply.
- **Decide for me** answers a task's cards as you would, as far as each kind
  goes.
- **Quiet finishes** keeps a finished turn quiet when it delivered nothing and
  asks nothing. Off, every finished turn tells you, and one that needs you
  still asks you.
- **Prepare reviews**, **Start on assigned issues** and **Merge when ready**
  start at **Watch**, so they only record what they would have done until
  their record earns a move up, as your own rules do. **Prepare reviews** counts
  a request that names you, not one that asks only your team.
- **Hand off chores** also starts at **Watch**: when checks fail or a conflict
  waits on your own pull request, it records whether you pushed the fix. Once
  you choose **Act** and confirm, it sends the chore to the pull request's task as
  **Fix** does; the task still asks before it pushes, unless Decide for me
  allows pushes.
- **Check finished tasks** also starts at **Watch**: when a development task's
  agent says its work is ready, it records whether you then asked the task for
  changes. Once you choose **Act** and confirm, it writes the task's brief by
  your pull request rules and sends the rules the work breaks back to the
  task, twice at most for each task. Work that is Good stays as it is.

Where you're growing, as **Memory → Outcomes** lists, a rule that would prepare
a review or start a task only watches, whatever its level, and its record says
why. **That's wrong** on that area's note lets it act there again.

**View** shows a built-in rule's text and what it says. Its text can't be
edited and the rule can't be removed; to change what one does, write your own.

A card a rule shaped names it and its level in small text, such as **Today's
picks · Suggest** on a pick. Click the name to see what happened, why, what the
rule did and your answer so far, with a link to **Rules**. On a request in
**Decide**, choose **⋯ → Why you see this** to see the same. A card no rule
touched, such as your own pull request there, names none.

The **Assistant** line on [Home](#home-and-workspaces) lists what the Assistant
did on its own: the cards Decide for me answered, and the work rules did or
prepared. Open a row to see what happened and which rule it acted on. Choose
**Wrong** on an answer Decide for me gave so it asks you about that kind next
time, or **Ask me next time** on what a rule did to put the rule back on
**Watch**.

1. Choose **Rules** in the Assistant's composer or in the options of Home's, or
   open **Settings → Agents → Rules**. Choose **Add a rule** under **What the
   Assistant does**.
2. Pick a suggestion to fill the form, or choose **When** and then **Do**,
   which offers only the work that fits. Limit it to repositories, folders, or
   labels if you like, and say how in your own words.
3. Choose **Save rule**. It starts at **Watch**.

To write the rule file yourself, choose **Paste a rule file** in the same
dialog. Between two `---` lines, name the event (`when`), the work (`does`),
and what you do when you agree (`agrees-when`), with the instructions below
them. **Check rule** shows what it reads.

To have the Assistant write rules for you, type **@rules** in the Assistant,
alone, with what to look at, such as `@rules my reviews`, or with the rule you
want, such as `@rules review pull requests that touch src/storage`. It writes
the rule you describe, or reads the last 30 days of your work that Shifting
keeps on this Mac: reviews, tasks you started, and merged pull requests with
their backports. It offers up to three rules, each on a card with the reason
behind it. Change the rule on its card if you want, then choose **Save rule**
or **Not now**. A saved rule starts at **Watch**. Say what makes a pull request
good and it offers those rules instead, as items on one card.

A rule’s row shows its record, such as **12 runs · 83% agree**, and **Edit**
lists each run. A run agrees when you review the pull request, start a task,
update the branch, or open the backport in time. Records keep 30 days, and
changing the header starts a new one. Its drop-down sets its level: **Off**
pauses it, **Watch** only records, **Suggest** prepares the work for you to
check, and **Act** does it on its own once you confirm. Each choice says what it
means, and a rule offers only the levels it can reach.

When a rule’s record shows you agree with it (at least 5 answered runs, 80%
agreeing), the Assistant asks whether it should start preparing that work, and
**Suggest** opens in its drop-down. Until then Suggest is greyed out and says how
far the record is, such as **3 of 5 so far**. The card shows what the rule does
now and what it would do. Choose **Let it start** to move it to Suggest, or
**Keep watching**; nothing moves up by itself. Choosing **Watch** moves it back.

In Suggest, a review rule reviews the pull request with its instructions as the
focus and keeps the findings as drafts, and an issue rule starts a task that
only commits on your Mac. The result waits in **Decide** on Home: **Open** it
to publish, push, or continue it, or **Dismiss** it. A
finding published as written agrees; changing the work first counts as edited.
Suggestions and automatic private reviews share a limit of 3 starts per rule
and 10 total per local day. Merges and permission resolutions
are outside that budget. Skips and their reasons appear in the rule’s history.

### Activate a rule

A rule acts only once you activate it, and its row then shows **Act**. A good
observational record never grants permission on its own.

When a review rule in Suggest has 5 answered suggestions and you used at least
4 in 5 as written, the Assistant asks whether to activate it. A rule that has no
Suggest, such as **Hand off chores**, earns the same question from **Watch**,
once you did what it would have done in 4 of 5 runs. A merge can't be undone, so
**Merge when ready** asks only after 10 in a row. **Activate in Settings** opens
the rule's Activate dialog; nothing changes until you choose **Activate rule**
there. **Keep watching**, or **Keep asking me** for a rule in Suggest, asks again
after as many more.

1. Save and check a rule, then choose **Act** in its drop-down.
2. Review its event, repositories and other scope, instructions, and the action
   it authorizes. For merge and permission rules, prose notes add no enforced
   conditions. Choose **Activate rule** to authorize that saved revision.
3. Matching actions run without another approval card. Their results name the
   rule; expand its receipt to inspect each action. A summary such as **Allowed
   3 requests under Build access** records permission, not whether the work
   succeeded.
4. Choose **Off** to pause a rule; choosing **Act** again asks again. Editing an
   active rule returns it to **Watch**; review and activate the saved revision
   again.

Active review rules prepare findings without posting them. A
`pull-request-ready` rule with `does: merge` can merge your own approved PR
once its checks pass; Shifting rechecks the current head before acting. A
`permission-requested` rule with `does: allow` needs exact `hosts` and explicit
`operations` (`network-access` or `github-read`). Requests outside that scope
still ask you. When an action's outcome is unknown, an Assistant card says so;
inspect the work before retrying.

With `owned-lines: true`, a rule checks the last author at the fetched merge
base, using your configured Git email or GitHub noreply identity. Only deleted
or replaced existing lines establish ownership; additions-only files and
renames do not.

<a id="issues-and-jira"></a>

## Start from a work item

Open **Work items** in the left column for every repository, or in a
workspace for that repository alone. One list holds **Local** items, GitHub or GitLab issues,
and Jira tickets, including tickets that have no repository yet; the tabs narrow
it by source. Search and the filters under the title narrow it by state,
label, assignee, kind or Epic, and by repository on the page for every
repository. They search every stored open issue, not only the ones on screen.
**Sync** reads the newest issues.

1. Choose **New → Draft with agent** and say what should change. The agent asks
   what is missing, then shows a draft. Ask for changes, or choose **Edit** to
   write in it yourself. Nothing is created until you choose **Create issue**.
   What it becomes and its repository are at the top: name them in your words,
   as in “an issue for owner/name”, or pick them there. **+** adds files or
   photos for the agent to read; they are not added to the issue. Open another
   item and the draft waits at the top of the list until you create it, cancel
   it or quit. To write it alone, choose an issue, a Jira ticket, a local item
   or an Epic under **New**.
2. Choose **Start development** on a local item, issue or Jira ticket to open
   the same **Start task** dialog as on Home. Confirm the workspace, agent,
   model, effort and automation. Choose when to finish local work or which
   updates to post to the issue or ticket as the PR progresses.
   The next start in that workspace uses the same agent, model, effort and
   automation. Shifting remembers comment and closure choices separately for
   Jira and issues. An item's existing close rule takes precedence. New local
   items use your last local completion choice. Canceling or undoing a start
   leaves these preferences unchanged.
   **Start task** sends the prepared instructions immediately.
   **Edit instructions…** opens the composer with your settings so you can
   change the request or add attachments before sending.
   A ticket's agent also reads up to ten related tickets from its parent,
   Jira links and description as they were when the task started.
   The **Tasks** list and **Open tasks** cards show the local work item,
   issue or Jira ticket under the task title. Click the source to open it
   without leaving the list. Inside a task, the same source appears above
   the composer. Hover over an issue there to preview the description the
   agent received.
3. Under **Linked pull requests and tasks**, **Link** adds pull requests and
   tasks from any repository; the **×** on a row removes it.
4. **When to close** decides what happens once the work is done and linked
   pull requests and tasks finish. **Ask me first** puts a card in Decide.
   **Close automatically** moves the ticket to Done or closes the issue.
   Closing every PR without a merge leaves the source open unless you
   explicitly include unmerged PRs. That option closes only the source.
   The local work item still needs a merge or your acceptance.
5. **Push to remote…** publishes a local item as an issue or a Jira ticket.

**Link work item** in an item's **Context** references other work.

An issue's page looks like a pull request's. The button under its title is its
status on GitHub, from **Draft** and **Backlog** to **In review** and **Done**.
**Done**, **Not planned** and **Duplicate** close the issue, and **Duplicate** asks
which issue it repeats. GitHub lets people with triage access change it, and moves
it itself when a pull request is linked. A repository without statuses, and an
issue you may only close, offer **Open** and the three ways to close. On GitLab an
issue is **Open** or **Closed**.

Its details list who it is for, who took part, its task, labels, linked work items
and pull requests, type, milestone and Epic. On a narrow page the main ones are
under the title. Linking a pull request adds **Closes #123** to that pull
request's description; linking a work item stays in Shifting. **Start task** opens
the task with the issue in a tab beside it.

<a id="epics"></a>

## Organize an Epic

An Epic groups related work items and their tasks. Any Local item, GitHub issue,
or Jira ticket can be one; the grouping stays on your Mac.

1. Choose **New → Epic** in Work items, **Create Epic** in the **Epics** drawer
   on workspace Home, or **Mark as Epic** on a work item. **Talk it through**
   lets an agent draft it.
2. Add work with **Add existing** or **Suggest work**.
3. Track **Planned**, **Working**, and **Done**. **Run** starts a task.
4. When a PR merges, **Next in Epic** suggests what to start next; nothing
   starts by itself. When all its work is done, choose **Conclude Epic** and
   check the outcome it records.

<a id="artifacts"></a>

## Learn with Artifacts

1. Open **Artifacts** and ask in **Ask about this repository**. Answers cite
   files and end with a question card. A card waits five minutes; if it times
   out, an alert opens the conversation so you can reply there.
2. Choose **Make the page** when offered, or ask for one at any time.
3. Use **Index** to jump to a page or section. Scroll down to keep reading the
   next page; the reader shows your current page and section as you go.
4. Ask for changes in the same conversation. Each page's version selector keeps
   earlier saves available without replacing the other pages in the reader.

The agent reads the repository but never changes it.

<a id="memory-and-specs"></a>

## Build repository memory

1. In **Memory → Learn from PRs**, choose **Learn from my PRs**, or choose
   **Learn from this PR** on a closed or merged PR.
2. In **Memories**, check **Rules**, **Recipes**, and **Specs**, and edit or
   delete entries.
3. Choose whether **Reviews**, **Development tasks**, or both use memory.

A rule that maintainers asked for on three or more PRs is enough for a review
to leave a small comment, such as a nit about a name, a comment or the docs.
Without such a rule, reviews leave out points of style.

**Memory → Guidelines → Read guides** reads the project's own guides: agent
instructions such as `AGENTS.md` and `CLAUDE.md`, contributor and developer
docs, and lint and test configuration. It saves their conventions as specs, and
their commands and where tests go as recipes, each linking its file. A later
read reads only the guides that changed and replaces what it saved from them;
a spec you edited is yours and stays. A workspace you add reads its guides once
on its own in its first week, while agents use its memory.

Each day Learn also reads, on its own, the PRs closed the day before in every
workspace whose agents use memory, one day a run. A day with more than 30
closed is skipped, and **Learn from PRs** names it. **Settings → Usage → Daily
learning** caps the input tokens those runs, folds and a new workspace's guides
read use in a day; 0 turns them off.

Your own decisions teach memory too. A finding under one of your line threads
on GitHub adds your comment as a source of each memory it cited, also when you
posted it from another Shifting. When you resolve three or more findings of one
kind in an area without posting them, across two or more PRs, memory gets a
rule not to raise them there; delete it if that's wrong, and it stays deleted.

Learn reads the threads a maintainer took part in. On a merged PR it also
reads what the author changed afterwards, and learns only the asks those
changes carried out. It skips asks that Shifting's own review of that PR
already found, since reviews catch those without a rule.

When a newer ask contradicts a rule Learn saved, Learn replaces the rule, and
**Restore** brings the old one back. Learn never changes your own rules, rules
from your words in a task, or specs. When a newer ask contradicts one of them,
or a rule that more PRs back, Learn flags it under **Needs you** with the newer
ask: **Keep as it is** drops the ask, and **Edit** takes it in.

A workspace keeps up to 300 memories. When it is full, each new memory retires
the rule Learn saved from a single PR that no finding cited and no one reported,
and that maintainers asked for longest ago. **Learn** lists the rules its last
run retired. When no rule can retire, Learn says memory is full: delete
memories you no longer need, and its next run reads the unsaved asks again.

Once a month, and weekly while a workspace holds 270 memories or more, Learn
folds its rules: rules it saved that ask the same thing become one general rule
with all their sources, and rules that 20 agent turns received without any
finding citing them retire. **Memory → Learn from PRs** lists each fold and
retirement with **Undo**, and **Fold now** runs one. Your own rules, rules from
your words, and specs are never folded.

**Memory → Outcomes** shows what agents learn from how your work went over the
last 90 days:

- **Reviews** learn which findings you use, by kind: each severity of defect,
  suggestions, nits and questions. A kind you mostly post or have fixed says
  **Keep doing**; one you mostly leave says **Change**. It takes five settled
  findings of that kind. When a later review round finds what authors did with
  five findings you posted, that outweighs your own choice: mostly acted on
  says **Keep doing**, mostly not says **Change**.
- **Development tasks** learn how your merged changes went in the areas they
  change. Changes that mostly merged after the first review round, with no
  failed check, say **Keep doing**; two of the latest five that needed more
  rounds or a check fix say **Change**. It takes three merged changes.
- **Growing areas** are where your recent work is new or rising and you are
  not yet the go-to person. Reviews and development tasks there explain the why
  behind what they do and leave design decisions to you. Rules that prepare a
  review or start a task only watch there, whatever their level; their record
  says why.

Choose **That's wrong** to stop agents getting a note, or **Show again**.

**Memory → Check against spec** has an agent compare code with a spec and
reproduce failures.

<a id="circles"></a>

## Follow a Circle

Choose **Circles → Create a circle**, then pick people and repositories. It
sends no invitations, and **Insights** cover only what Shifting has collected.
Each circle belongs to one signed-in GitHub or GitLab account and holds people
from that account's server; with several accounts, switch in the page header.
GitLab activity comes from your watched GitLab projects.

<a id="jira"></a>

## Connect Jira

1. Open **Settings → Integrations → Jira → Add account** with your site, email,
   and API token.
   **My work → Jira** can also start this with **Connect Jira**.
2. Open **My work → Jira** to see tickets assigned to you across all boards and
   sprints, in the same groups as the rest of your work. **All boards** opens the
   site, **Board** and **Sprint** filters, and the button beside it picks whose
   tickets show. Each site reopens with the ones you last picked. Click **Done**
   for finished tickets, including those from closed sprints. To open any ticket
   on the site, type its key or paste its link and press **Enter**.
   Click a ticket's status to move it. If Jira refuses, the status goes back and
   the row says why.
3. To assign a ticket before starting work, choose **Assign workspace** in
   the ticket's **Shifting** section. The
   workspace's **Work items → Jira** lists its assigned tickets across boards,
   sprints, sites, and assignees, under **Open** or **Completed**.
4. Choose **Start development** to work on a ticket. If it has no workspace,
   choose one in **Start task**. Canceling the dialog or closing the composer
   before sending leaves the ticket unassigned. **Refresh tickets** updates
   the workspace's saved tickets. A failed refresh keeps them visible.

Starting development moves a **To Do** ticket to **In Progress**; stopping the
start doesn't move it back. If Jira requires fields or a workflow choice, change
its status first and retry. After the task
publishes its PR, Shifting posts a link on Jira and says the work is still
in progress and waiting for review. In **Start task**, you can turn this off or
request a separate comment when the PR merges or closes. Repeated pushes do not add
duplicate comments.

In Ask or the linked development task, try “What changed in the replies?
Check the log and screenshot.” Both can read the description, fields,
comments and replies available to your Jira account, including details
collapsed on the page. They can also read directly related tickets on the
same site and inspect attachments up to 16 MiB. UTF-8 logs can be read in
parts. Screenshots need an image-capable model and have a 10 MiB limit.
Parquet previews show the schema, available first row group statistics and
up to five sample rows for small, flat files.

In the linked development task, ask which status changes are available.
“Mark this Jira ticket Done” can run immediately when there’s one way to reach
**Done** and Jira needs no other fields. Otherwise, **Change Jira status**
shows the proposed move and any required choices, such as a resolution, for
**Allow once**. Complete other required fields in Jira. To add a comment, ask
the agent to post it and review the full text on **Comment on Jira ticket**.
Changing the ticket leaves the Shifting task open.

In a development task you started without a Jira ticket, you can also ask
“Shorten that update and post it on DEMO-7.” If you already discussed the
ticket, you can refer back to it. Check the ticket, account and comment,
then choose **Allow once** to post. You can change a ticket’s status there too.
“Move DEMO-7 to Done” can run immediately, as in a linked task, because it
names the ticket. If you don’t name it, or have several Jira sites connected,
**Change Jira status** shows the move for **Allow once** first.

With several Jira sites connected, give the ticket’s full link. If you have
several accounts on the same site, use the ticket’s linked task. That task
can comment on and move only its original ticket, using its original account.

Choose **Unlink task** beside **View task** to release the ticket for a fresh
attempt. The old task keeps its conversation, checkout, PR and saved ticket
context. It loses live Jira access and its future PRs no longer post to this
ticket. Then choose **Start development** again.

**Open in Jira** handles anything Shifting doesn’t.

<a id="gmail-and-google-calendar"></a>

## Connect Gmail and Calendar

**Experimental.** Gmail and Calendar work, with the limits below, and may change
or be replaced by a different approach.

1. In **Settings → Integrations → Google Workspace**, choose **Install**, then
   **Add account** and finish signing in to Google in your browser.
2. Open **Gmail** or **Calendar** in the left column.
3. Sending mail, answering an invite, and creating, changing or deleting an
   event each show what will happen first; nothing reaches Google before you
   confirm.
4. **Ask about this** on an email starts a task about it, with that account's
   **Google Workspace** MCP server picked. On an event, it names the event in
   the Calendar's Assistant composer.
5. In any development task, ask the agent to send an email, such as “Draft that
   question for the mailing list and send it.” **Send email** shows the sender,
   recipients, subject and full text; choose **Allow once** to send it. With
   several accounts, say which one sends. It sends plain text without
   attachments and can't reply in an existing thread.

Mail and events stay in memory until you quit. Google's connector gives no
profile photos or calendar colours, and doesn't email guests when you change or
delete an event, so the Assistant offers an email with a new time. In place of a photo, mail from a company shows that company's
site logo; mail from a personal address shows a plain person mark.

<a id="slack"></a>

## Answer Slack messages

**Experimental.** Slack works, with the limits below, and may change or be
replaced by a different approach.

1. Open Slack's web app as a Slack page. Make a group with **New group** on a
   new page or in **Settings → Browser → Groups** and open it. Go to
   `slack.com` in its new page, sign in, and choose **Add as Slack** in the
   toolbar. Or drag a Slack page you're signed in to onto the group, or set any
   page's type with **⋯ → Type → Slack**. It is Slack's
   own web app signed in as you, so it needs no Slack app and no admin's
   approval. Add a page for each workspace you want live.
2. A workspace with a Slack page is live: its messages reach Home about a
   second after they're sent. The other workspaces Slack's page is signed in to
   are checked every 15 minutes; in **Settings → Integrations → Slack** choose 2,
   15 or 60 minutes, or **Off**, or **Check now**. Slack pages never sleep, and
   each uses about what a Slack tab does in a browser. A Slack page's tile is
   ringed blue while Slack shows new messages in it, and amber while it needs
   you to sign in again; so is its group in the left column.
3. In **Settings → Integrations → Slack**, the workspaces are listed by the group
   that holds their page. Pick one to choose what comes to Home: DMs,
   multi-person DMs, and each channel: **Every message**, **Mentions only** (the
   default), **Catch-up** on the days you pick, or **Off**.
   Mentions of your Slack user groups count as mentions of you. **Find**, the
   filters and **Set to** change many channels at once.
4. Messages for you come to **Decide** as one card per thread, beside people's
   asks, as Slack lays them out: lists, quotes, code, forwards, files, and
   pictures that open full size. A catch-up is one card for its channel on its
   days from 8:00, with a few lines on what was decided or asked and its
   messages folded.
5. Write a reply under the card. With the box empty, **Draft a reply** writes
   one from the thread for you to change; with words in it, **Polish** suggests
   better ones, following a short last line such as `more formal`. **Send**
   posts it as you after five seconds with Undo, with no “Sent using” line.
   **More → Put in Slack** puts your words in Slack's own box, shown beside
   Home, for you to finish and send there; **More → Open in Slack** shows the
   conversation.
6. **Done** clears a card until someone writes again; **Later** brings it back
   when you say.
7. To ask about Slack beyond what came to Home, add Slack in **Settings →
   Integrations → Slack** with **Add Slack**, which signs in with the Claude
   account Messages uses in **Settings → Agents → Models**, or with **Add with
   Codex** after connecting Slack in the Codex app's Apps. Then start an
   Assistant message with `@slack`, such as `@slack what did the release channel
   decide?`. That conversation reads every workspace added there from then on,
   and it can't act on your work. To send something, it shows the message and
   who it goes to as a card; nothing posts until you click **Send**, which
   posts it as you through the same workspace's Slack page.
8. When a question needs the code to answer, type `@` at the start of the
   card's reply box and pick **Assistant**, then say what you want found out.
   The Assistant starts one task for it and the card shows the task's steps;
   the card leaves **Decide** while it runs, and a chip beside the tabs shows
   how far it is. It comes back when the agent asks you something or answers.
   **Use as reply** drafts your reply from the answer, and **Draft Jira ticket**
   drafts a ticket you can change before **Create in Jira** makes it as you.

Shifting never holds your Slack token: every call it makes runs inside Slack's
own page. A post is made once; if Slack's answer is lost, the card
asks you to check Slack before sending again. Reading for Home marks nothing
read in Slack; opening a conversation in its Slack page does, as in Slack.
Slack's terms may treat a session an app drives as automated use. `@slack`'s
reads through **Settings → Integrations → Slack** are short agent turns on your
subscription, and each workspace's admin must allow that Slack app. Done and
Later stay in Shifting. A hand-off is a full development
task on your subscription. Its brief tells it to read and reproduce on this Mac
only, to ask before starting containers or touching anything outside its
worktree, and never to push or post.

## Take a companion break

Break reminders are on by default, with **Chubby orange cat** as the default
companion. Open **Settings → App → General → Focus breaks** to turn
**Break reminders** off or change your **Break companion**.

The cat walks into Shifting first. When it reaches the
center, it blocks interaction with your work while your current page stays
visible behind it. The orange cat plays a smooth video: it lies down, rolls onto its
side, yawns, then sleeps with closed eyes and gentle breathing for the remainder of the break.
When the break ends, the cat wakes up and walks offscreen. Reduced motion skips
the walk and shows a still cat. If the cat video cannot play, the break uses
its resting image.

Choose **Windows update** in the same picker to fill Shifting with a blue
Windows-style update screen, spinning dots, and a percentage that advances with
your break. Reduced motion keeps the dots still. This is a playful animation:
it does not install updates or restart your Mac.

Choose your focus and break times; the default is 25 minutes of focus followed
by a 5-minute break. The break fills only the Shifting window, and your agents
keep working.

Use **Pause timer** or **Take a break now** in the same settings. The break
shows your selected animation and a small **Dismiss** button with the remaining
break time, such as **Dismiss · 4:59**. Choose **Dismiss** or press **Esc** to
open the confirmation. Choose **End break** to return
to work, or **Keep taking a break** to close the confirmation. During the cat's
walk out, choose **Dismiss** or press
**Esc** to return immediately. The next focus session starts when the companion leaves.

Settings stay on this Mac; reopening Shifting or
changing the times starts a fresh session. Changing your companion keeps the
current timer and pause state. Focus time pauses while the window is hidden
or minimized. A due break waits until you finish an open form or confirmation.
If you open one during the walk, your companion waits before locking the app.
Switching native pages during the walk restarts the entrance over the new page
and keeps the full break time.

<a id="iphone-companion"></a>

## Keep your Mac running with the lid closed

While a task runs, Shifting keeps your Mac from sleeping when you leave it
alone. Closing the lid still puts a Mac to sleep, which pauses tasks and cuts
off your iPhone. To change that, open **Settings → General → Lid closed** and
pick what happens when you close the lid:

- **Sleep:** the Mac sleeps as usual.
- **Finish tasks:** it stays awake until running tasks are done, then sleeps.
- **Stay awake:** it stays awake while Shifting is open, so your iPhone can
  reach it at any time.

The first time you leave **Sleep**, macOS asks for your administrator
password once. It adds a rule that lets Shifting switch sleep on and off and
nothing else. **Remove…** beside **Sleep permission** takes the rule away and
asks for the password again.

Shifting lets the Mac sleep at 20% battery or when it gets too hot, and
quitting Shifting puts sleep back to normal. Keep in mind:

- While the Mac is kept awake, it doesn't sleep at all, lid open or closed.
- A closed Mac still warms up, more so in a bag, and a MacBook Air, which has
  no fan, slows down when it is hot.
- The battery runs down even when nothing runs.
- It needs an administrator account, and a Mac your company manages may not
  allow the rule.
- The setting Shifting uses isn't documented by Apple, so a macOS update could
  change how it works.

## Use Shifting on iPhone

Install Shifting on your iPhone from the
[App Store](https://apps.apple.com/app/id6834653549). Sign in to the same iCloud
account on every device. To look around first, open **Settings → Explore with
sample data**.

### Pair each Mac

1. On the Mac, open **Settings → App → iPhone access**. Give it a
   recognizable **Mac name**, then turn on **Allow iPhone access**. You can
   rename it later; paired iPhones show the new name after their next refresh.
2. Under **Pair an iPhone**, choose **Create code** to display a six-digit code.
3. On iPhone, open **Settings → Pair a Mac** and type the six digits on the
   keypad. If several Macs show codes, pick the one you are pairing. The phone
   shows **Pairing…** until the Mac approves.
4. On the Mac, choose **Approve iPhone** in the prompt that appears. Its work
   appears on the phone after sync. iOS shares most phones' names only as
   "iPhone", so to tell phones apart, click the name under **Paired iPhones**
   and type another; it stays on this Mac.

Codes expire after five minutes; create another if needed. Repeat these steps
on each Mac. Keep each Mac awake with Shifting running to receive requests and
send updates.

After the first pairing, choose **Continue** on **Faster on the same Wi-Fi** and allow
Local Network when iOS asks. On the Mac's Wi-Fi, taps reach it right away;
elsewhere they go through iCloud and take a few seconds. Under the title of
**Assistant**, **Work** and each task, the phone shows which Mac it talks to and
how, such as **Wi-Fi link** or **iCloud**. Tap it to see why each way is or
isn't in use, then a Mac to see what to fix. **Settings** shows the same for
each Mac.

Through iCloud, Home's list takes about half a minute to arrive. Meanwhile a
row says which step it is on, and a list saved hours ago stays, faded, until
the new one comes.

Allow notifications when the phone asks. On a locked phone a notification names
only the Mac and the kind, such as **Travel Mac · Approval**; on an unlocked
phone it also says what happened. Press and hold it to see the facts and answer
with the recommended option, or tap it to open Home at its card. **Settings →
Notifications** chooses **Decisions**, **Results**, and **Stopped tasks**. A
result notifies only when it would reach you on the Mac. Alerts answered or
handled elsewhere, or out of time, leave on their own; results and stopped
tasks also leave after a day. If notifications are off, **Assistant** and
**Settings** show **Turn on**.

### Sign in to GitHub, GitLab or Jira

The phone reads pull requests straight from GitHub or GitLab, so they load
while your Macs sleep. Open **Settings → GitHub** or **GitLab**. Tap **Use
Travel Mac's sign-in**, named for a paired Mac, to have that Mac send its
sign-in, encrypted for this phone. Or paste a personal access token, change the
server if needed, and tap **Sign in**: a GitHub token needs `repo` and
`read:org`, a GitLab token `api` and `read_user`. Sign in as the account your
Mac uses; **Work** lists a Mac's repositories only for that account. The
sign-in stays in the phone's Keychain; one a Mac sent is deleted when you
forget that Mac or it removes this phone. A pull request or issue link opens in
the app when a Mac lists its repository or you signed in to its host.

Approve, merge, comments and other changes on GitHub go to the repository's Mac
when it's on the same Wi-Fi or your server, and that Mac makes them. When the
Mac is asleep or out of reach, the phone makes the change with its own
sign-in, so a merge never waits for the Mac to wake.

The phone reads Jira tickets straight from Jira too. Open **Settings → Jira**
and tap **Use Travel Mac's sign-in** to have that Mac send its Jira accounts,
encrypted for this phone. A ticket on **Assistant** then opens with its current
status and comments, and **New work** lists that Mac's Jira sites. A ticket you
create from the phone is still made by that Mac.

### Work from your phone

The round button at the bottom left of each page switches between
**Assistant**, **Work**, and **Settings**. A dot on it means a task is running
or a request is on its way to a Mac.

- **Assistant:** Home shows **Decide**, **Today**, and **Finished**, with your
  tasks under them. Cards from all your Macs appear together,
  each naming its Mac. A card says what happened, the facts that matter, and
  its options, the best one marked **Recommended**; tap one to act. An answer
  waits five seconds with **Undo** before it goes; while its Mac sleeps,
  **Cancel** takes it back, and one that fails offers **Retry**. Swipe a card
  sideways to dismiss it, or a pick to set it aside until tomorrow; questions
  and approvals need an answer. Type at the bottom to ask the Assistant, or
  press and hold the message to talk; **+** starts a task, attaches an issue or
  pull request, or picks another Mac. **Chats** at the top left opens earlier
  conversations.
- **Work:** **Pull requests**, **Work items**, and **Tasks** open their lists;
  a repository opens its **Pull requests** and **Work items**; **Recent** shows
  what you opened on this phone. The top-right button shows work from **All Macs** or one, and
  **+** at the bottom starts a **New task**. Tasks are grouped as **Needs you**,
  **Running**, **Open**, and **Done today**; **Open** loads older tasks 20 at a
  time, and search covers all of them.
- **Work items:** the Macs' local items, GitHub or GitLab issues, and Jira
  tickets, under **All**, **Local**, **GitHub**, and **Jira**; the GitHub tab
  lists the issues assigned to you, that you created, or that mention you.
  An item shows its **Linked work** from any repository, with **Link** and ✕ to
  unlink, and **When to close** its issue or ticket: **Off**, **Ask first**, or
  **Automatic**. When its work is done and the rule asks first, the item and
  Home's **Decide** both ask before the Mac closes it.
  **+** drafts new work with the Mac's model: choose **Local**, **GitHub
  issue**, or **Jira ticket**, describe it, ask for changes, then **Create**;
  a Jira ticket also needs its site, project, and work type.
- **Pull requests:** switch between **Review requested**, **Yours**, **All**,
  and **Recent**, and filter by state, repository, or Circle. A pull request
  shows its **Conversation**, **Checks**, and **Files**. **Review** sends your
  review as a comment, an approval, or, on GitHub, a request for changes. **…**
  holds **Merge**, **Update branch**, **Close**, and ways to share the link.
  These go straight to GitHub or GitLab after you confirm, and only for the
  version you see; GitHub merges by rebase. A queued merge or automatic merge
  is not merged yet. **AI review** asks the Mac for a private review of all
  commits or a range you pick.
- **Issues and tasks:** an issue's **Start task** starts it on its Mac; edit
  or say its first message first. A task shows its decision or result; guide
  it while it runs, follow up after, or stop it.
- **Voice:** press and hold **Hold to talk**, or a message field, and speak;
  release, and the words send after 3 seconds unless you tap **✕**, **Edit**,
  or **Send**. Slide away before releasing to cancel. **Settings → Voice** sets
  3 or 5 seconds or **Review before sending**, and **Read replies aloud**.

**Settings → Usage** shows each Mac's plan limits and the tokens your tasks
used. **Settings → Appearance** picks **Automatic**, **Light**, or **Dark**.
**Settings → Requests** shows each request from this phone and whether it is
waiting, delivered, working, or done. **Settings → Recent history** keeps
Recent for 7, 30, or 90 days, or clears it. Full task history and tool logs
remain on the Mac.

To remove access, open that Mac's **iPhone access** settings and choose
**Remove** beside the phone. **Forget on this iPhone**, on the Mac's page in
**Settings**, only removes the local connection; it does not revoke access on
the Mac.

<a id="help"></a>

## Get help

- **GitHub unavailable:** in **Settings → Integrations → GitHub**, choose
  **Update…** and paste a new token, or **Disconnect** and connect again from
  the setup guide.
- **Agent unavailable:** choose **Check** in **Settings → Agents → Models**.
- **Review could not finish:** use **Try again**, or **Recover runtime**
  when shown.
- **Queue paused:** fix the cause shown, then choose **Resume queue**.
- When you see **Delivery unconfirmed**, choose **Submit** in the header.
  Shifting checks GitHub for the whole review and marks matching comments as
  posted. **Check again** repeats the check. **Return all to pending** restores
  missing items after another check. If a rebase dropped the original commit and
  all selected lines still match, **Move to current commit** restores those
  comments on the new commit. Review the wording before posting. Neither action
  sends anything. If the result is unclear or you use GitLab, check the pull
  request before choosing **Confirmed posted** or **Confirmed not posted**.
- **Check failed:** in the pull request's checks, choose **Show log**, or
  **Open in browser** for the full log.

To build from source, read [CONTRIBUTING](../CONTRIBUTING.md). For product
intent, read the [design](../docs/design.md) and
[architecture](../docs/architecture.md).
