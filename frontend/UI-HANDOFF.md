# Shifting desktop redesigns

Copy one block into a new agent session. Each prompt stands alone. The
order reflects the impact on everyday review and navigation.

1. [Pull request review](#1-pull-request-review)
2. [Work item creation](#2-work-item-creation)
3. [My work across Home and All my work](#3-my-work-across-home-and-all-my-work)
4. [Workspace navigation and task composer](#4-workspace-navigation-and-task-composer)
5. [Memory library and attention queue](#5-memory-library-and-attention-queue)
6. [Recent navigation and previews](#6-recent-navigation-and-previews)

## 1. Pull request review

```text
Read AGENTS.md, Shifting.md and CONTRIBUTING.md in full before starting.
Use a new worktree from current local main. Apply Interface Design and
Impeccable to this one redesign. Inspect the running flow, then implement
and verify it. Paths below are relative to frontend/src.

Redesign the pull request detail view so a reviewer can see what needs
attention, inspect a change, and submit a review without losing their place.
Trace PullDetailHeader and SubmitReviewButton in pulls/PullsScreen.tsx,
pulls/PullChanges.tsx and pulls/MergeBox.tsx.

Keep one stable header with the pull request identity and Submit review.
Build on the existing labelled Pull request, Changes, Summary and Code
views. Put a compact checks result and failed-job count within reach of
the diff. Open the underlying checks and job links in context. Keep merge
eligibility and its explanation tied to the merge action. Move secondary
utilities out of the reading path. Avoid repeating the full title and
toolbar when a preview expands or the available width shrinks.

Prove that switching views, following a finding, opening a failed check
and returning preserves the selected commit range, file, scroll position,
pending comments and review text. Cover pending, failed, passing and
unavailable checks, stale heads and disabled submission. Keep existing
account, repository, permission and confirmation checks. No implicit writes.

Reuse Slate controls and existing CSS tokens. Prefer concise labels,
clear focus and a visible selected state over instructional copy. Check
icons, tooltips, disabled states and keyboard access in light and dark,
at normal and enlarged zoom, in a wide window and with the browser docked.
Use local fixtures and make no live writes.

Extend the relevant tests. Run these checks from frontend.
  npx tsc --noEmit
  npx vitest run \
    src/pulls/pullsScreenBrowser.test.ts \
    src/pulls/pendingReviewBrowser.test.ts \
    src/workListPageBrowser.test.ts

Return before and after screenshots, checks run, and any remaining gaps.
```

## 2. Work item creation

```text
Read AGENTS.md, Shifting.md and CONTRIBUTING.md in full before starting.
Use a new worktree from current local main. Apply Interface Design and
Impeccable to this one redesign. Inspect the running flow, then implement
and verify it. Paths below are relative to frontend/src.

Unify manual creation and agent-assisted drafting in one editable work
item flow. Trace workitems/WorkItemsPage.tsx and workitems/NewWork.tsx.

Open directly into a draft with a title, body and clear destination.
Keep agent help optional and in place. Let the user review, apply or
discard a suggestion without overwriting newer typing. Reveal only the
fields required for the chosen destination. Keep the final action explicit,
such as Save locally or Create issue. Starting a task stays a separate
choice. Remove duplicate introductions, mode pickers and instructions.

Exercise local items, local Epics, GitHub, GitLab and Jira, including a
missing connection, empty workspace, changed repository and failed draft.
Preserve compatible input, parent links, close rules and local recovery
when the destination changes. If publication is uncertain, make the saved
item and recovery action clear and prevent a retry from creating a duplicate.
Use mocks to prove no publish or task start happens just by drafting.

Reuse Slate controls and existing CSS tokens. Prefer concise labels,
clear focus and a visible selected state over instructional copy. Check
icons, tooltips, disabled states and keyboard access in light and dark,
at normal and enlarged zoom, in a wide window and with the browser docked.
Use local fixtures and make no live writes.

Extend the relevant tests. Run these checks from frontend.
  npx tsc --noEmit
  npx vitest run \
    src/workitems/workItemsBrowser.test.ts \
    src/workspaces/browserScenarios.test.ts

Return before and after screenshots, checks run, and any remaining gaps.
```

## 3. My work across Home and All my work

```text
Read AGENTS.md, Shifting.md and CONTRIBUTING.md in full before starting.
Use a new worktree from current local main. Apply Interface Design and
Impeccable to this one redesign. Inspect the running flow, then implement
and verify it. Paths below are relative to frontend/src.

Make Home's My work and All my work feel like the same list at two
densities. Trace home/MyWorkCard.tsx, home/MyWork.tsx, home/UpFront.tsx,
home/work.ts and home/hold.ts.

Give each row one title, a short source, an intelligible stage and one
next action in consistent positions. Let Home retain its grouped summary.
Keep the full view's newest-first order, filters and history. Reduce
competing badges and repeated status text. Make the row destination
distinct from its action.

Resolve the difference between Home's five-second Undo and immediate
merge in the full list. Use one visible five-second hold before dispatch
where merge is offered. Undo must cancel a pending operation. Never
promise to undo a submitted merge. Switching views must carry the pending
state and prevent duplicate dispatch. Recheck head, account, eligibility
and existing confirmations before sending. Test with fake time and mocked
writes, including double activation, cancellation, a changed head, lost
permission, failure, retry and successful completion.

Reuse Slate controls and existing CSS tokens. Prefer concise labels,
clear focus and a visible selected state over instructional copy. Check
icons, tooltips, disabled states and keyboard access in light and dark,
at normal and enlarged zoom, in a wide window and with the browser docked.
Use local fixtures and make no live writes.

Extend the relevant tests. Run these checks from frontend.
  npx tsc --noEmit
  npx vitest run \
    src/home/MyWorkCard.test.ts \
    src/home/myWorkBrowser.test.ts \
    src/home/upfront.test.tsx

Return before and after screenshots, checks run, and any remaining gaps.
```

## 4. Workspace navigation and task composer

```text
Read AGENTS.md, Shifting.md and CONTRIBUTING.md in full before starting.
Use a new worktree from current local main. Apply Interface Design and
Impeccable to this one redesign. Inspect the running flow, then implement
and verify it. Paths below are relative to frontend/src.

Give the editor and task conversation more space in a workspace. Trace
workspaces/WorkspaceShell.tsx, agents/AgentTasksView.tsx,
agents/TaskTopBar.tsx, agents/TaskSidePanel.tsx and
agents/TaskSourceAttachment.tsx.

Audit which rows identify the workspace, switch tasks, change the view
or act on the current task. Group related controls in a compact header.
Show one clear selected task and one active view. Keep urgent approvals,
Stop and recovery actions findable. Move infrequent controls into a
labelled menu with keyboard access. Collapse the idle composer to one
line and grow it with input up to a sensible limit. Keep attached sources
visible and removable without repeating their titles in the header.

Test a prepared task with sources, typed draft, attachments, multiline
input, queued follow-up, approval, interruption and recovery. Check task
switching, related pull requests in their own workspace, panel resizing,
unsaved editor guards, focus return and scroll anchoring. No draft,
attachment or queued message may move to a different task.

Reuse Slate controls and existing CSS tokens. Prefer concise labels,
clear focus and a visible selected state over instructional copy. Check
icons, tooltips, disabled states and keyboard access in light and dark,
at normal and enlarged zoom, in a wide window and with the browser docked.
Use local fixtures and make no live writes.

Extend the relevant tests. Run these checks from frontend.
  npx tsc --noEmit
  npx vitest run \
    src/agents/workbenchBrowser.test.ts \
    src/agents/taskListLifecycle.browser.test.ts \
    src/workspaces/WorkspaceShell.test.tsx

Return before and after screenshots, checks run, and any remaining gaps.
```

## 5. Memory library and attention queue

```text
Read AGENTS.md, Shifting.md and CONTRIBUTING.md in full before starting.
Use a new worktree from current local main. Apply Interface Design and
Impeccable to this one redesign. Inspect the running flow, then implement
and verify it. Paths below are relative to frontend/src.

Replace Memory's seven competing top-level destinations with two clear
entry points, Library for finding knowledge and Needs you for decisions.
Trace memory/MemoryPage.tsx, memory/MemoryDrawer.tsx and
memory/ReplaysSection.tsx.

Make the library a searchable list with compact kind and source filters,
a one-line summary and a detail drawer. Give each pending decision a
specific action and just enough evidence to judge it. Show a count only
when something needs attention. Keep outcomes, guidelines, spec checks,
replays and Learn discoverable through contextual views or a secondary
menu. Keep agent enablement and the explicit Learn action separate.
Opening, filtering or navigating must never trigger learning.

Check every existing destination and deep link. Cover zero results,
loading, failed requests, pending and resolved decisions, long histories,
replay progress and unsaved edits. Verify returning from details retains
filters, selection and scroll, and closing the drawer restores focus.
Keep existing permissions and confirmation behavior.

Reuse Slate controls and existing CSS tokens. Prefer concise labels,
clear focus and a visible selected state over instructional copy. Check
icons, tooltips, disabled states and keyboard access in light and dark,
at normal and enlarged zoom, in a wide window and with the browser docked.
Use local fixtures and make no live writes.

Extend the relevant tests. Run these checks from frontend.
  npx tsc --noEmit
  npx vitest run \
    src/memory/MemoryPage.test.ts \
    src/memory/MemoryDrawer.test.tsx \
    src/memory/replays.test.tsx

Return before and after screenshots, checks run, and any remaining gaps.
```

## 6. Recent navigation and previews

```text
Read AGENTS.md, Shifting.md and CONTRIBUTING.md in full before starting.
Use a new worktree from current local main. Apply Interface Design and
Impeccable to this one redesign. Inspect the running flow, then implement
and verify it. Paths below are relative to frontend/src.

Make opening an item predictable in Recent and its palette. Trace
recent/RecentPage.tsx and recent/RecentPalette.tsx.

A title always opens the underlying item. When there is a snippet, add
a separate disclosure button with an accessible name and expanded state.
Only that button toggles the preview. Keep pin, copy and open-in-browser
as independent controls. Avoid nested interactive elements. Align source
and time consistently, reserve space for actions, and truncate long titles
without sacrificing the identifier. Remove text explaining how to click.

Exercise pointer and keyboard navigation on rows with and without
snippets. Verify Enter opens the selected item, disclosure activation
only toggles the snippet and actions fire once without navigating.
Cover long titles, missing targets, empty search, pagination and returning
from a detail page. Preserve filters, loaded rows, scroll and focus. Check
the palette still dismisses on Escape and restores focus to its opener.

Reuse Slate controls and existing CSS tokens. Prefer concise labels,
clear focus and a visible selected state over instructional copy. Check
icons, tooltips, disabled states and keyboard access in light and dark,
at normal and enlarged zoom, in a wide window and with the browser docked.
Use local fixtures and make no live writes.

Extend the relevant tests. Run these checks from frontend.
  npx tsc --noEmit
  npx vitest run src/recent/RecentPage.test.tsx
  npx vitest run src/browserScenarios.test.ts -t 'preserves Recent'

Return before and after screenshots, checks run, and any remaining gaps.
```
