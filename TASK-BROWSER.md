# Local task browser handoff

## Goal

In an attended development task on this Mac, ask the agent to test a
frontend. Watch the actual page beside the conversation. Take control at
any point, then explicitly hand it back or close it. Keep one isolated
localhost page per task. No external browser, desktop control, or shared
sign-ins.

## Plan and progress

- [x] Check ownership and existing capabilities. Electron owns native
  views and input. The backend owns tool permissions. The Slack reader
  provides a precedent for requests from the sidecar to the desktop.
  The tool SDK returns text, so use named controls and page state for
  assertions while the person sees the live page.
- [x] Add a development task tool, request/answer endpoints, bounded waits,
  cancellation and tests. Never accept the task identity from the model.
- [x] Implement an isolated Electron page with limited navigation and
  input, fresh target references and visible feedback for clicks.
- [x] Connect the task view and Electron. Show the requested origin before
  loading, give the person persistent control buttons and suspend input
  whenever the page is no longer visible.
- [x] Test across the tool, transport, Electron and task screen, including
  isolation, handoff during a command, and failure paths.
- [x] Update the user guide and architecture. Record checks and open issues here.

## Browser tab and live Codex follow-up

- [x] Put Browser in the task side panel's **+** menu alongside the other
  tabs. Let the person open a local address, switch tabs and close it.
  An agent request should select the same tab and require permission.
- [x] Exercise the running Shifting task service, real Codex provider and
  Electron task screen against a disposable localhost frontend. Record
  the agent's actions and confirm it loses access during a manual edit.
  Use a temporary profile and project, without touching existing tasks.
- [x] Investigate the first live run. The frontend accepted two adds and
  one completion. Electron blocked Codex's first completion attempt during
  takeover. The second turn read the manual edit and completed the right
  item, then Shifting rejected the separate development report because
  session reuse had kept the first turn's handler.
- [x] Verify the retained-session fix in agent-core with the same two-turn
  Codex scenario. Preserve each tool's access checks and reload its handler
  only when the whole session contract matches.
- [x] Check navigation, visibility, handback and isolation, rerun the
  affected checks and update the guide and this record.

## Compact browser header

- [x] Use the local page's document title when available. Keep the
  origin in the consent prompt and keep the tab's accessible name stable.
- [x] Fit the open tabs, close buttons and **+** into the task strip,
  with the selected tab joined to the address bar below it. Keep the
  owner and **Take over** visible even in a narrow panel.
- [x] Check the native page bounds, title changes, tab switching and
  handoff in Electron. Capture the revised header.
- [x] Shorten the toolbar. Keep the address and handoff controls
  on one row down to 400 px. Check the height at both sizes in Electron.
- [x] Keep native task tabs unchanged. Only the browser tab displays
  the page title. It fits the title up to 156 px, with the full text on
  hover.
- [x] Keep the native PR strip height when switching tabs. Verify both
  tab labels, both close buttons and **+** stay in the same positions.

The browser uses the same `--window-row-height` as the PR. Electron
measured the strip at 40 px in both views. The browser adds a 29 px
toolbar for a total of 69 px in both the 779 px and 435 px panels. Below 400 px
the control row wraps. Both themes were checked. The sample PR window
opened a local page using **+**, handed control back and forth twice
on the same native view, switched to the PR and back, then closed and
reopened the page from a pasted address. The earlier live Codex
recording predates this layout. The new screenshots are from Electron
with the same local checklist and no running provider.

In the sample task, Electron measured the original PR strip at 40 px
high and the number-only PR tab at 75 px wide. Both measurements matched
when switching from Browser to PR and back. The five buttons had identical
positions and sizes throughout. The sample page
title used 151 px and a longer title stopped at 156 px. See
`agents/fixtures/workbenchBrowser.tsx` for the PR regression check.

After restoring the PR header, the task browser, agent browser scenarios,
workbench and task screen suites passed all 136 tests. TypeScript and changed-file lint
passed. The layout test checks the 700 px and 440 px panels and leaves
at least 160 px for the address while taking over or giving back control.

`agents/TaskTopBar.tsx` and `taskBrowser/taskBrowser.css` handle the
strip. `host.ts` passes explicit document titles to the renderer.
The globe stays local. No site icon requests are needed. While a new
address is being edited the handoff button stays disabled until the
person opens the address or cancels the edit with Escape.

## Decisions and resumption

Keep the page out of ordinary browsing history, sign-in spaces and the
password helper. Use a fresh memory partition. Only the explicitly allowed
local origin is in scope. Do not expose arbitrary JavaScript or debugger
commands. Reject stale actions and never replay a click. On takeover,
leave the live page available for the person and require fresh observations
before the agent can act again.

Start by reading Shifting.md, CONTRIBUTING.md and this file. Inspect
`git status --short` before editing. Existing unrelated work includes CI
and Apple workflows, CI scripts, CONTRIBUTING.md, the status menu, backport and pull
request views, styles and fixtures. Preserve it. Work on this feature has
no database migration or provider configuration step.

## Implementation map

The native `browser` tool lives in `app-work` in `TaskBrowser.java`.
`ToolGroup.BROWSER` limits it to development sessions. The root tool
checks the active user turn on each call because a provider can keep
the same session across turns. The HTTP boundary lives in `app` in
`TaskBrowserController.java`. Electron long-polls `/api/task-browser/requests`.
An answer goes to that path plus the request ID. The pending list cancels
requests even while a page is loading. See `frontend/src/taskBrowser/contracts.ts`
for both the action vocabulary and the renderer bridge. The first request ID
also identifies this instance of the tab so an old Allow cannot approve a
different page.

The frontend connects `main.ts`, `preload.ts`, `types.ts` and
`agents/AgentTaskBody.tsx`. The Browser tab uses the existing tabs,
**+** menu and kept pages in `agents/TaskSidePanel.tsx`. A person can
also choose **Open browser** from the task menu or paste the local URL
directly into **+**. A manual page starts under the person's control.
Entering a different origin creates a new partition and page ID.
Under `frontend/src/taskBrowser/`, `host.ts`
owns consent, lifetime and cancellation. `TaskBrowserPanel.tsx` reports
visibility and bounds. `page.ts` and `controls.ts` own the native view,
isolated observations and input. The user guide is in
`website/documentation.md#task-browser` and `website/dist/guide-agents.html`.

The six actions are `open`, `snapshot`, `click`, `type`, `press` and
`scroll`. Each successful action returns a fresh snapshot. Use the latest
target IDs. The deadline is 90 seconds for open including consent and
20 seconds for other calls. Takeover cancels pending input and an
unfinished navigation. It cannot undo a submitted form. A hidden page
pauses and closes after five minutes. The view stays available for manual
inspection at the end of a turn.

In `agent-core`, `DefaultAgentTurnService` prepares a retained session
only for the same worktree and setup. `TaskSessions` keeps the provider's
registered tool contracts and switches to the current turn's handlers
as a unit when the ordered contracts match. This lets the new turn
report its own result without accepting a previous turn's receipt.
See `TestTaskSessions` and the expiry tests in `TestDevelopmentTools`.

## Verification completed

Backend verification including `agent-core` and Checkstyle passed
across 11 modules. Maven reported 8,690 passed, two skipped and zero
failures or errors. All 38 task HTTP tests passed. These tests include
a simulated provider call through the running Spring service and
authenticated request and answer endpoints.

```sh
mvn -q -T 2 install -DskipTests -Dcheckstyle.skip -Dlicense.skip
mvn -T 2 -pl :agent-spi,:agent-core,:app-work,:app -amd verify
```

From `frontend/` with the Node version in `.nvmrc`, all 393 focused
tests passed. TypeScript and changed-file lint passed. Host lint
reported two unrelated warnings in `src/chat/model.test.ts`. The socket
listener warnings in the main process test run did not fail any tests.
Electron scenarios need a local test server and temporary windows.

```sh
npm run lint
npx tsc --noEmit
npm test -- src/taskBrowser src/main.test.ts src/main.notifications.test.ts \
  src/agents/AgentTaskScreen.test.tsx src/agents/AgentConversation.test.tsx \
  src/agents/browserScenarios.test.ts src/agents/workbenchBrowser.test.ts \
  src/browserTabsBrowser.mac.test.ts src/browserTabs.test.ts
```

`pageBrowser.mac.test.ts` uses Electron against two real local servers.
It checks trusted input, form submission, scrolling, isolation, stale
references, takeover during a click and interruption of a slow navigation.
`host.test.ts` covers consent, turn ownership, expiry and rejected replays.
`hostBrowser.test.ts` exercises navigation and changing document titles
through real Electron IPC. `liveTaskBrowser.tsx` covers manual navigation,
permission, hidden pages, switching tabs and stable page bounds during
title and status updates. `workbenchBrowser.tsx` checks returning to the same
PR editor with its draft intact. The Markdown and HTML guide links were checked.

## Live test and repeat procedure

The local smoke test used Shifting's signed-in Codex runtime through the
Spring service, a temporary SQLite database and disposable task checkout.
An Electron test window ran the real task screen, browser host and native
page. The harness supplied the local checklist, automated the person's
clicks and typing, and polled real task history. Unrelated repository views
and hosting were fixtures. No GitHub access or model credentials are
needed by the checklist. Never check in login data or session tokens.

The rerun passed both turns on the same Codex session. The harness
opened **+ → Browser**, entered a localhost address, closed the tab
and sent the first message. Codex requested the tab, opened it after
**Allow**, typed “Test checkout” and clicked **Add item**. The harness
clicked **Take over**. The agent attempted **Complete** and received
the manual-control response. No completion reached the site.

The harness added “Check mobile layout” by typing in the native page,
switched to Changes and back, and gave control back. Hiding the test
window paused the page again, so the harness repeated **Give back**
and sent the follow-up. Without being told the new item's name, Codex
took a fresh snapshot, completed only that item and verified 2 of 3
done. The server recorded two adds and one completion with trusted
input. Both development reports succeeded. No delivery action ran.

An additional Electron check used a sample PR with a real local page.
Both **+ → Browser** and pasting the URL in **+** worked. Switching
to the PR removed the native view and switching back restored it.
The sample PR harness needed forced cleanup after its assertions
completed. The live Codex test window and backend shut down normally.
The screen
recording and event log are local artifacts outside the working tree.
This test exercised Shifting's task UI and service in isolation. It did
not install a build into the user's regular desktop app.

To repeat from the desktop, start a local development task in a web
project. Ask it to start the server, open the task browser, edit a
field, save and verify the result. Keep
the task visible and check the requested host and port before choosing
**Allow**. Choose **Take over**, edit the same field, then **Give back**.
If the turn ended, ask the agent to read the page again. It should see
the edit and use fresh targets. Close the page and confirm a new open
requires permission.

The supported origin is HTTP on localhost or 127.0.0.1 with an explicit
port of 1024–65535 excluding the sidecar. Separate API origins need
a development proxy. The tool sees main-frame text and controls.
Pixel inspection, sign-in flows, uploads, pop-ups, remote hosts and
general desktop control are outside this slice.
