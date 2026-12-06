# iPhone companion implementation checklist

This is the working checklist for the approved iPhone companion, maintained
alongside the implementation. Product intent and trust boundaries remain in
[design](../docs/design.md#ios-companion-direction) and
[architecture](../docs/architecture.md#ios-companion). Build and signing
instructions are in [README](README.md).

Checked items are implemented with the verification stated below. An unchecked
item marked **in progress** has code or investigation underway but has not met
its completion checks. Preview screens and data contracts do not count as a
working remote feature.

The app is under development, not ready for everyday remote use. Pairing,
status delivery, real read requests, command delivery/deduplication, a signed
rejection receipt, and revocation have passed a live signed simulator check.
Controlled backend tests now cover successful task execution/follow-up, PR
merge/queue/automatic-merge/close, and review start. A controlled task now also
completes through the signed phone, CloudKit, Electron, and Mac backend, with its
stored result visible on the phone. Signed Assistant checks also cover its reply,
linked navigation, approval, task follow-ups, guidance, question answers, stopping,
a linked local work-item start, proposal display, and reply cancellation. All nine
remaining controls passed with duplicate delivery causing no second execution.
The signed PR flow now also verifies completed private-review findings, approval,
merge, queued/automatic merge, close, and distinct rejected/unknown outcomes with
controlled hosting. Physical installation and six-digit pairing have passed;
remaining physical-iPhone checks, interrupted live delivery, and production
deployment remain outstanding.

**Current checkpoint:** the clean signed iPhone build (`d1884ae1a6`) and
Mac update (`84edb0afc6`) are installed without an app-data reset. The Mac
restarted with its existing database; the previous app and a private database
snapshot are retained for rollback. Post-fix phone checks retain the saved Mac
and chats, show compact Results, and load a fresh conversation, task result, PR
list/detail, and selected patch. Returning from the patch shows no false refresh
error. Recent retains the visited PR across a phone-app restart without loading
its repository list. The user confirms audible Listen playback and physical-phone dictation that
leaves recognized text as an unsent draft.
The preceding physical-phone check verified the saved
Mac, exact Assistant reply, PR overview/checks/discussion/files/patch, and an
existing task with its stored result. Navigation reproduced a false refresh
error caused by cancellation; the updated build fixes it, duplicate Back
controls, and completed results burying Chats. The Mac now catches up queued
reads without waiting a full polling interval between each result.

Current desktop companion checks pass 141 tests; read/sync checks pass 44 tests,
and voice/background checks pass 42 tests. Recovery coverage passes all 102
shared tests. Six-digit input checks pass 24 model tests, one hosted render,
and one UI test. Dense-home and reference-layout regressions pass in light and
dark large text. Audio interruption/route changes, APNs delivery, live interruption recovery,
and two physical Macs remain unverified.

The earlier integrated signed app passes the compact Assistant
check: proposal, guidance, and successful reply cancellation within the unchanged
three-minute runtime. All three backend effects and signed receipts match, the
phone shows the proposal and stopped reply, and duplicate delivery causes no
second execution. Revocation clears the phone; independent cloud/process cleanup
passes. This completes the remaining Assistant confirmation after the earlier
eight-action task/Assistant run. The integrated signed PR run now passes all eight
outcomes and duplicate checks, including completed private-review findings and
local inspection of an unknown write outcome. Final list/catalog checks and phone
revocation pass. An independent scan confirms empty cloud accounting after removal
during the lease phase; both owned process groups and the helper have exited.
The Host finalize stage did not complete. The integrated two-Mac Inbox run now
also passes its phone outcomes, original-Mac decision routing, and unchanged
duplicate counters. Both phone revocations, independent cloud accounting, and
owned-process cleanup pass. Representative Assistant, PR, and two-Mac main
flows are verified. Retention/source-deletion implementation and the small-record
live storage check are complete; physical feature verification remains open.
Earlier runs remain separate evidence below.

Earlier ordinary Assistant/task, PR, and foreground two-Mac
Inbox flows have passed controlled live checks. The same signed phone connected
to two isolated Mac identities, showed their separately labeled results in All
Macs, filtered each Mac and All/Unread correctly, and opened each original task.
One Allow once decision per Mac completed with the exact result visible on the
phone; signed receipts and unchanged duplicate-execution counters verified both
actions. Both pairings are revoked, their phone caches are cleared, and all test
processes have exited. An independent scan confirms the empty 8 KiB accounting
baseline with zero requested-view bytes; normal desktop settings are unchanged.
This proves two isolated Mac instances on one physical Mac, not two physical
computers, background delivery, or the latest integrated build.

Adding the second Mac exposed a usability bug: a slow status refresh disabled
pairing during setup, and the first invitation expired before connection. The
committed fix lets explicit pairing
supersede that refresh without a late response overwriting newer state. Fourteen
sync-service tests and the native consumer build pass. That two-Mac run used the
earlier signed build. Pairing succeeds in the integrated signed build;
deliberately delayed-refresh overlap remains covered by the focused tests.

**UI status:** the approved presentation is integrated across PR browsing and
details, Assistant, Work/Inbox, and Settings, including Macs, watched repositories,
Circles, and Recent. Review preserved the working actions and found one linked-PR
regression: Discussion and Files inherited disabled overview polling. Their
queries now load independently, with a hosted regression checking the original
Mac. The [UI handoff](UI-HANDOFF.md) records the integrated slices and verification.
The live integration check also found overflowing toolbar controls for long Mac
names and saved-request labels that kept saying “Waiting for Mac.” The bounded
Mac picker and clearer local-save labels are fixed and checked in four compact,
large-text, and Assistant renders. Remaining current-build live checks, actual
VoiceOver, and physical devices stay open.

**Main features first:** finish ordinary-flow verification and fix bugs that
prevent using the primary screens and actions. Xcode UI tests are authorized for
the test simulator where native computer controls fail. Retention and source
deletion are integrated on main and checked together. A live small-record check
also verifies two-writer accounting and obsolete-view cleanup. Forced conflicts,
interrupted cleanup, pressure thresholds, and physical-device checks remain open.

An earlier remaining-controls run paired successfully, displayed Today links and the
task's initial result, then exposed a navigation defect before any control
command was sent: catalog refresh could replace an open task and discard its
draft. The destination now retains its verified scope through stale or failed
catalog refreshes; first-time opening still requires fresh data, and actual
pairing or repository changes invalidate it. Eighteen focused model tests and
an app-hosted regression passed, including preservation of the same editor and
draft in light and large-text dark mode. The partial run's revocation, phone
cache clearing, independent empty cloud baseline, and process cleanup passed.
The corrected signed build has now passed all nine ordinary controls in `live-05`,
followed by verified revocation, phone cache clearing, and cloud/process cleanup.

| Order | Work to finish | Completion evidence |
| --- | --- | --- |
| **1 — ordinary flows verified** | Assistant and task controls passed; interrupted-delivery verification remains open | All nine backend effects and receipts verified with no duplicate execution; phone showed question/work-item results, the proposal, and the stopped reply; independent cloud/process cleanup passed |
| **2 — ordinary flows verified** | PR browsing/review and approve, merge, queued/automatic merge, close passed | Completed finding and linked review task, selected patch/discussion, all eight outcomes, Circle/Recent/catalog scope, and unchanged duplicate-execution counters |
| **3 — foreground flows verified** | Two-Mac attention Inbox and original-Mac task decisions passed | Matching repository names, All/Unread/Mac filters, exact results, and one completed decision per origin; offline/reconnect and physical Macs remain open |
| **4 — UI integrated; main flows verified** | Assistant, PR, and two-Mac foreground flows and independent cleanup pass | Both Macs show exact results and original-Mac Allow once completions, correct All/Unread/Mac filters and read marks, with unchanged duplicate counters. Phone revocations, empty cloud accounting, and owned-process exit pass; the separate PR Host finalize limitation remains recorded |
| **5 — implementation, local recovery, and small-record live check verified** | Complete remaining live storage stress and recovery checks | Combined scoped tests and live two-writer accounting/stale-view cleanup pass. Deterministic interrupted-cleanup tests pass; signed-path interruption, forced server conflicts, and pressure thresholds remain open within the 1 GB product target |
| **6 — physical browsing verified; fixes installed** | Verify updated phone behavior and remaining device flows | Saved Mac and exact Assistant reply passed. PR overview, checks, discussion, files, patch, and an existing task result were inspected on the phone. Queue delay, cancellation error, duplicate Back, and crowded Results fixes are installed. Post-fix saved pairing/chats, conversation/task/PR refresh, patch return without false error, and audible playback and unsent dictation pass; background delivery remains open |

The signed app is installed and paired with the user's Mac. The next
milestones are to check ordinary real-phone features, pair additional real Macs,
then pass real-device voice, notifications,
background delivery, sleep/wake, and reconnect checks. Storage implementation is
integrated; interrupted cleanup, forced conflicts, and pressure scenarios remain
separate verification items. Device signing and installation are now verified;
ordinary physical-device use is not established by the simulator checks.

Follow the detailed [completion order](#completion-order-and-finish-criteria).
The numbered feature sections below are an inventory, not separate requests for
permission to continue. Each verified implementation change is committed before
moving on; missing device access leaves that check open while independent work
continues.

## 0. Design and development contract

- [x] Record the approved mobile scope: Assistant, work items, tasks, and PRs;
  the Mac retains execution, credentials, repositories, and full history.
- [x] Review the hosted iPhone prototype and establish the native four-tab
  layout: Assistant, Work, Pull requests, Settings.
- [x] Include multiple Macs, watched repositories, Circles, and Recent PRs in
  the design; preserve Mac and hosting-account scope on references.
- [x] Define the 1 GB per-account product budget, stricter 750 MB content
  admission, 500 MB cleanup threshold, and data-specific retention.
- [x] Research and pin Ice Cubes as the Swift style/development reference;
  record Swift 6, Observation, native controls, and formatting conventions.
- [x] Keep the iPhone target and native Mac helper in this repository, with
  actual shared wire, validation, crypto, and storage code in `ShiftingSync`.
- [x] Review supported screen layouts against the prototype in light/dark and
  large text, including connected PR/task/Inbox fixtures and keyboard interaction.
  Actual VoiceOver and physical-device checks remain in section 9.

## 1. Native app and shared foundations

- [x] Create the iPhone Xcode target, native SwiftUI navigation, preview mode,
  model tests, UI smoke tests, and Apple CI checks.
- [x] Create the separate sandboxed native Mac helper target.
- [x] Implement bounded request contracts, originating-Mac/account binding,
  operation expiry, decision deadlines, and phone-visible PR-head validation.
- [x] Implement P-256 device identities, device-local Keychain storage,
  domain-separated signatures, and cross-language Swift/Java verification.
- [x] Implement native preview screens for task/work detail, PR overview,
  Mac settings, watched repositories, Circles, and Recent history.
- [x] Implement and test scoped Circle filtering and bounded phone-local
  Recent history; sample preview history remains separate.
- [x] Supply the existing Shifting brand as an opaque 1024-pixel app icon;
  validate its generated bundle metadata with Apple's asset compiler.
- [ ] Finalize release metadata and distribution/privacy descriptions.

## 2. Apple signing and CloudKit storage

- [x] Configure the shared CloudKit container, separate app identities,
  development signing, and Development/Production environment selection.
- [x] Build the signed Mac helper, signed simulator app, and physical-device
  app product; resolve Apple's iPhone/container registration failure.
- [x] Package the desktop with the complete signed Development helper,
  preserving its signature and profile. Correct the architecture-check argument
  order that rejected valid signed helpers; four script tests, actual helper
  preparation, and a clean desktop package build pass.
- [x] Verify independent live private-CloudKit write/read/delete checks from
  the Mac and signed iPhone simulator.
- [x] Implement shared-zone atomic content/budget updates, conflict retries,
  bounded records, account checks, and uncertain-write/delete reconciliation.
- [x] Implement expiry sweeps for current record types, with protected active
  snapshots and confirmed deletion before reclaiming their storage charge.
- [x] Keep unsigned builds and automated tests from constructing CloudKit.
- [x] Verify live small-record writes from two independent Mac identities,
  overlapping client calls, exact account/view charges, and conditional refunds.
  Server-side conflict retries were not instrumented.
- [x] Remove the account-wide byte budget and its pressure cleanup, as the
  revised [storage design](../docs/architecture.md#storage-limits-and-cleanup)
  describes: per-record caps, expiry, a daily sweep on every client, and a
  100 MB size check. Shared package, helper protocol, phone, and desktop checks
  pass; a live run against iCloud remains open.
- [ ] Deploy and verify the production CloudKit schema and distribution setup.

## 3. Pair Macs and show current task status — in progress

- [x] Replace long invitation text with six-digit entry on
  iPhone. Keep the code and plaintext invitation out of CloudKit; preserve Mac
  approval, five-minute expiry, device ownership, and remembered pairings.
  Signed Mac discovery and the encrypted exchange pass shared, helper, native,
  and desktop checks. Updated device installation and the user-operated live
  pairing check pass.
- [x] Implement a native Shifting approval popup for a new verified phone
  request, including outside Settings. It names the phone and Mac, defaults to
  Not now, retains the Settings fallback, and does not repeat for the same claim.
  The captured request is rechecked before approval. All 127 scoped desktop
  tests, types, lint, and package assembly pass. The user completed the live
  popup check outside Settings; post-approval saved state is observed below.
- [x] Complete physical-iPhone six-digit pairing with the normal installed Mac.
  The user confirms the requested code-entry and popup-approval sequence.
  The Mac visibly retains the iPhone, consumes the invitation, and continues
  syncing. The popup itself was user-operated, not captured by automation.
- [x] Implement persistent Mac opt-in, short-lived invitations, verified phone
  claims, explicit Mac approval, revocation, and renewable grant receipts.
- [x] Implement desktop Settings → Personal → iPhone access, including code
  transfer, one-time Mac approval, optional connection details, paired phones,
  storage, and errors.
- [x] Implement Electron helper supervision, trusted-main-frame-only IPC,
  bounded framing, timeouts, account-change suspension, and cleanup retry.
- [x] Package the complete unsigned helper; support an explicitly supplied
  signed local development bundle and reject development helpers in signed
  releases.
- [x] Project bounded current task cards from existing backend services,
  excluding logs, task history, provider traces, and local paths.
- [x] Implement signed Mac status snapshots and shared validation of identity,
  signature, expiry, size, task state, and publication time.
- [x] Implement and test phone pairing, approval-wait state,
  multiple-Mac status display, replay rejection, and account-change handling.
- [x] Implement protected, bounded phone status caching and
  removal on expiry, confirmed cloud deletion, forgetting, and revocation.
- [x] Run the complete signed phone → CloudKit → Mac/backend
  pairing and status test, then verify revocation and cloud cleanup.
- [x] Exercise two independent Mac instances with identical repository names,
  source labels, All/Unread/Mac filters, original-task navigation, results, and
  one completed decision per Mac through the signed phone and CloudKit.
- [ ] Verify offline/reconnect and two physical Macs, including changing the
  selected Mac while an existing conversation or task retains its owner.

## 4. Remote command delivery and durable outcomes — in progress

- [x] Add the bounded phone outbox, Mac inbox, and signed command receipts.
- [x] Persist local unsent input and display cloud submission, Mac acceptance,
  and terminal or uncertain outcomes as distinct states.
- [x] Verify the current local pairing grant and signed request at backend
  admission, including origin, destination, expiry, and operation scope.
- [x] Persist admission and deduplication before execution; reuse existing
  service request keys and recover safely after process restart.
- [x] Reconcile stable local task/message outcomes using read-only checks;
  preserve unknown external outcomes without replaying GitHub writes.
- [x] Let users inspect an uncertain request's original source and mark it
  reviewed locally. Preserve unknown status, signed receipts, protected
  retention, and original request identity; never resend or infer success.
- [x] Enforce five-minute limits for PR writes, stop/steer, and decisions;
  enforce 24-hour unaccepted Assistant/task-start limits and source deadlines.
- [x] Recheck authorization after provider preparation and rate-limit waits,
  immediately before remote writes; cover delayed task preparation too.
- [x] Cover duplicate delivery, lost acknowledgement, revoked phones, expired
  requests, clock differences, account changes, and restart recovery in scoped
  shared, host, and backend tests.
- [x] Verify live signed phone command delivery, backend deduplication, a
  provider-disabled rejection receipt on the phone, and access revocation.
- [x] Verify a task started on the phone completes through CloudKit, Electron,
  and the Mac backend, returns its stored result to the phone, and remains a
  single execution after duplicate delivery.
- [ ] Exercise process interruption and lost responses during successful work
  through the complete signed phone/CloudKit/Mac path.

The earlier live command fixture runs the production desktop host classes in
a Node harness with an isolated backend and providers disabled. It proves
delivery and safe refusal, not the full Electron process/UI, successful
provider execution, or a GitHub mutation.

A later signed run uses the production host classes in an actual Electron main
process with an isolated backend and deterministic provider. The phone loads the
repository catalog, submits the fixed task, shows its completed card, and reads
the exact stored result. A duplicate request leaves the completed turn count at
one. Revocation removes the phone's cached connection; an independent read-only
scan confirms the 8 KiB accounting-only cloud baseline after cleanup, and all
owned processes exit. This does not exercise the desktop renderer or real
hosting writes. Cleanup shortens only the already-revoked test grant's expiry;
it does not prove production retention timing. The signed run used the companion
verification checkout; the combined main build still needs its own live
Assistant and PR checks.

A separate controlled backend fixture uses real signed HTTP admission,
SQLite receipts, task services, and a deterministic provider with isolated local
Git. It verifies successful task start/follow-up and duplicate delivery, plus
immediate merge, queued merge, accepted automatic merge, close, and exact-head
private-review start against recording hosting ports. Review completion and
the phone/CloudKit path are outside this fixture.

The final-write checks carry the original phone authority through merge,
close, and empty approval operations. A refusal before any HTTP write can be
reported as rejected and releases an unsent approval reservation. A later failure
after a write attempt stays uncertain. Generic task starts recheck pairing after
worktree preparation, before task persistence and the initial turn; accepted
long-lived starts retain their existing transport-expiry policy.

## 5. Assistant, tasks, and work items — ordinary flows verified

- [x] Sync bounded Assistant conversations and latest replies: at most 50
  display messages per chat, excluding inactive chats after seven days from
  the mobile view without deleting the Mac's source conversation.
- [x] Connect typed Assistant messages to the existing Mac Assistant, with
  stable conversation ownership, original phone context, and request keys.
- [x] Generate new conversation IDs in the Mac's canonical UUID form so a
  phone-started conversation can read its reply under the same cache/query key.
- [x] Complete bounded Assistant Today/cards, proposals, linked references,
  and action-result presentation beyond display-text messages.
- [x] Carry mobile-origin authorization through eventual Assistant actions;
  PR writes must use the head shown on the phone and the original deadline.
- [x] Add explicit visible PR context attachment to the Assistant composer;
  browsing Recent must not silently authorize another PR as chat context.
- [x] Start tasks, steer running work, and stop the named task/turn
  or Assistant reply without affecting another Mac or newer execution.
- [x] Preserve a task guidance draft's original turn, Mac, workspace, and
  pairing. Require explicit use of the current turn after a replacement;
  ordinary refreshes and grant lease renewals keep the existing draft binding.
- [x] Send follow-ups to idle interactive tasks after a turn completes, with
  the composing task version and pairing held fixed until explicitly reviewed.
  Finalized tasks remain closed; follow-ups expire after five minutes.
- [x] Start tasks from linked work items using their owning source and revision;
  recheck pairing, expiry, and source state before task admission or a Jira write.
- [x] Show bounded work/task cards, latest stored results, current turn,
  queued input, and stored subagent summaries without historical tool activity.
- [x] Load older stored task results by Mac and repository in Completed;
  exclude duplicate snapshot cards and disclose a truncated selection.
- [x] Show the authoritative active-turn plan, bounded to 32 steps and 2,000
  UTF-8 bytes per step, with explicit omissions and cached-turn labeling.
- [x] Show bounded original request text and the current turn's initial input
  or latest confirmed delivered guidance from indexed Mac records. Exclude
  failed/uncertain steering, validate queued retries, and label unavailable or
  shortened text without inferring requests from task titles.
- [x] Supply bounded current-turn subagent state from authoritative Mac
  records, excluding replayed history and preserving child identity. Mark
  unfinished children unknown when their parent ends; disclose omissions.
- [x] Show exact pending approvals and questions; deliver answers with their
  source task/turn, choices, deadlines, and resolution state.
- [x] Connect work-item lists to real data.
- [x] Complete bounded requested work-item detail and its linked task/PR views,
  retaining the original Mac, workspace, and hosting-account scope.
- [x] Keep navigation results on the requesting phone; do not change the
  desktop's active screen implicitly.
- [x] Verify task start, a completed provider turn, and the latest stored result
  end to end using the signed phone and a controlled provider.
- [x] Verify a successful Assistant reply, explicit linked-task navigation,
  exact approval answer, and completed task result end to end using a
  controlled provider, with duplicate delivery causing no second execution.
- [x] Verify task follow-ups, steering/stopping, question answers, linked local
  work-item starts, Today/proposals, and Assistant reply cancellation end to end.

The signed `live-05` run used source `8e231168741a` for the phone, helper, and
isolated backend. All nine remaining controls produced their actual effects and
receipts; redelivering their original requests left execution counters unchanged.
The phone showed the exact question result, linked local work-item result, draft
proposal, and stopped Assistant reply. The task-stop action and receipt were
confirmed, with the actual stop verified on the backend; its task source was not
reopened to observe the stopped state on the phone.

The phone visibly cleared its revoked connection and returned to Home. Independent
verification found the cloud empty except for 8 KiB of accounting records, with
zero requested-view bytes. All owned process groups and helpers exited; the
normal desktop's companion authority remained unchanged at zero. The backend's
one live fixture test finished with no failures or errors. Source-backed/Jira
work-item execution, interrupted acknowledgements, and real-provider behavior
are not established by this fixture.

The earlier signed Assistant run used source `86cac904b6` for the phone, helper,
and isolated backend. Its deterministic provider returned the expected reply
and typed task link through CloudKit and the production host inside Electron.
Opening the link reached the correct task; Allow once invoked the actual
decision callback within its ordinary five-minute deadline. Exactly one task
turn completed, and the phone displayed its exact stored result. Both command
receipts and duplicate no-replay checks passed. This proves the controlled
remote flow, not real-provider quality or the full Electron renderer.

Revocation visibly cleared the phone and all owned processes exited. The final
cleanup attempt shortened the revoked test grant, then stopped before its
expiry sweep because its ownership proof aged out. The original journal is
preserved. A separate exact-grant inventory and expiry-only recovery completed;
an independent scan restored the empty 8 KiB accounting-only baseline. The
earlier expired-approval attempt remains partial evidence, with its own
independently verified cleanup.

Typed, signed read requests and bounded responses connect the native helper
and phone screens to fixed backend routes.
Browsing uses a separate replaceable cache rather than the durable action queue.
An old response cannot satisfy a newer request for the same view.

Work-item starts use the Mac's canonical source context and a five-minute
request lifetime. Existing open tasks are linked instead of duplicated. Local
items may begin a new attempt after a finalized task; source-backed replacements
remain on the Mac. Epics, completed/dropped items, missing source context, and
incomplete eligibility checks cannot start. Display-only truncation does not
disable an otherwise valid start. Signed local work-item start and linked-result
navigation passed. Source-backed/Jira live execution and the remaining connected
screen review are still open.

Assistant navigation carries the original phone, grant, Mac, account, and
request identity. The phone offers an explicit Open action only for its own
matching request and current pairing; desktop chat does not automatically follow
phone-origin navigation. Unsupported desktop destinations are identified as
Mac-only. Component checks and the live linked-task navigation check pass;
other navigation destinations remain part of the remaining end-to-end checks.

Assistant Today projects the Mac's stored agenda and current notices, with at
most 20 items of each kind. Structured replies retain the 50-message display
limit and original reference scope. Account-less desktop PR list links are
omitted with truncation disclosed; draft creation and rule saving remain on the
Mac. Loading, empty, failed, stale, and offline views remain distinct. Opening
cards only navigates and does not authorize or execute an action.

## 6. Pull requests, repositories, Circles, and Recent

- [x] Sync bounded real PR lists and identities from each Mac/account.
- [x] Display the requested PR page independently of the accumulated card
  cache, including older pages beyond its 500-card limit. Keep Recent intact
  and allow scoped refresh/retry without reviving a view after navigation.
- [x] Show paired Macs, watched repositories, and phone-local repository
  visibility using real catalog data; support pairing and forgetting a Mac.
- [ ] Add any approved watched-repository and Circle edits through the owning
  Mac; current catalog settings are read-only apart from phone-local visibility.
- [x] Connect Circle display and filters to real Mac/account-scoped data;
  “All circles” remains the union of received complete Circle predicates.
- [x] Show catalog/list truncation, including omitted whole Circles; do not
  imply the phone has every Mac entry when its bounded response is incomplete.
  Display source-Mac warnings in watched repositories, Circles, and PR browsing.
- [x] Connect the existing phone-local Recent behavior to real PR visits,
  with retention controls and explicit clearing.
- [x] Preserve received content and Recent after transient read failures,
  without renewing action authority. Only confirmed missing items or changed
  source scope/head invalidate the affected view; missing cache evidence does not.
- [x] Load PR descriptions, observed head, checks, permission checks, and
  requested-reviewer data, with freshness/unavailable states.
- [x] Show author, state, draft, requested reviewers, head/base branches,
  viewed commit, and scoped linked task/current private-review navigation.
  Disclose incomplete links and hold navigation scope fixed after selection.
- [x] Load paged discussion, selected changed-file patches, and requested
  review findings; do not replicate entire task investigations.
- [x] Wire starting a review and reading its current status and bounded result.
  The current projection covers the current open private review.
- [x] Send approve, merge, and close from the phone to GitHub or GitLab with its
  own sign-in, after reading the PR again and confirming its short head; each
  write names that head. They no longer go through a Mac.
- [x] Distinguish merged, merge queued, automatic merge enabled, closed,
  approved, refused, and unknown results on the PR screen. Queue acceptance
  never claims the PR has merged, and an unknown result is settled by reading
  the PR again, never by sending the write twice.
- [x] Keep PR confirmation on its displayed commit, repository, and pairing;
  refuse stale/replaced context before enqueue and disable draft merges.
- [x] Verify connected browsing, review execution, and confirmed PR mutations
  end to end with controlled fixtures and explicit action authorization.
- [x] Add explicit PR overview/section/patch refresh, visible-screen polling,
  and stale/unavailable explanations. A failed read does not claim deletion.
- [x] Add scoped manual refresh/retry for Assistant, Work, task/work-item
  detail, Requests, watched repositories, and Circles. Bypass completed-read
  throttling while reusing pending reads; cancel when the visible scope changes.
- [x] Review connected screens and preserve navigation/action bindings while
  integrating the approved presentation. Dedicated simulator checks cover
  light/dark, large text, search, filters, composers, and confirmation controls;
  actual VoiceOver and physical-device checks remain open.

The integrated signed run at source `50119777fe`, in
`/tmp/shifting-next-smoke/pr/live-01`, now verifies all eight command outcomes and
unchanged duplicate counters. The private review completes two task turns and
one review run, yielding one accepted finding without publishing it. The phone
shows that finding, its original review task, and the selected README patch.
PR #7's empty Discussion matches the fixture's empty timeline; it is not evidence
of a populated discussion. Author, requester, other-repository, and All circles
filters, both list pages, Recent visits/retention controls, and the exact watched
repository and Circle catalog details are observed. PR #14 remains **Outcome
unknown** after the phone inspects its now-merged source and marks it reviewed
locally; no resend occurs. Revocation clears the phone. The 30-second test grant
expires during the 14-call lease phase, which returns 8 KiB; an independent scan
confirms empty accounting and zero view bytes. The later singleton scanner refuses
`missingGrant`, so the Host does not complete its finalize stage. That refusal is
preserved; no retry or successful Host finalize is claimed. Both owned process
groups and the helper have exited, local authority is disabled/revoked, and the
backend fixture test passes once with no failures, errors, or skips. Controlled
hosting and providers do not establish real GitHub writes or physical-device use.

The first signed PR run used source `8e231168741a`. The phone showed 30 rows on
page 1 and the remaining row on page 2, without repeats. Authors, Requesters,
another-repository, and All circles filters selected the expected fixture rows.
PR #7 displayed its author, branches, viewed commit, description, and checks
section. Review was submitted, but the fixture stopped while the request was
executing; neither review completion nor a hosting mutation is claimed. Its
coordinator now waits for a terminal state, and a full local rerun plus independent
review passed. The replacement signed run completed all eight stages: the real
review pipeline completed investigation and validation, and the phone showed its
accepted finding and linked task. Approve, merge, queued merge, automatic merge,
and close had the correct distinct phone outcomes. The prepared head-change case
was rejected without a hosting write; the lost-response case retained an unknown
outcome after current-source inspection and a local review note. All eight original
requests were redelivered without changing execution counters. The phone also
showed a selected README patch, a populated discussion on PR #30, Recent visits
and retention/clear controls, watched repositories, and scoped Circle settings.
These are controlled hosting/provider checks, not real GitHub writes or evidence
that the visual design is finished.

## 7. Voice — in progress

- [x] Implement supported on-device speech recognition,
  microphone/recognition permission handling, and clear unavailable states.
- [x] Put recognized text in a bounded per-Mac Assistant draft.
  Cancel/background/account changes stop capture and discard partials.
- [x] Send the accepted voice draft through the same immutable Assistant
  command outbox as typed text.
- [ ] Keep audio and partial transcription off CloudKit and out of persistent
  task history; test lifecycle and failure paths on a real iPhone.
- [x] Add explicit local **Play reply** / **Stop playback** controls for received
  Assistant replies, with no recordings or provider/cloud calls. Reply/context
  changes, navigation, backgrounding, and interruptions stop playback; dictation
  and playback stop each other. Conversation changes also cancel dictation.
  Focused simulator checks passed: 19 Swift tests, one hosted light/dark-large
  render/lifecycle check, and two existing reply-composer UI regressions.
- [ ] Verify microphone and speaker output, audio routes, interruptions, and
  installed speech-language availability on a physical iPhone.

## 8. Complete retention and storage pressure handling

- [x] Keep latest result text while its task is active and for seven days after
  the task's terminal timestamp. Renames and transport refreshes cannot extend
  that deadline. Signed cloud records and phone reads enforce it while keeping
  current controls and compact identities. Expired signed cache files are
  removed while the app runs, or on its next activation after OS suspension or
  termination; this does not claim immediate disk removal while the app cannot run.
- [x] Expire compact completed task and closed PR cards after 30 days from
  their source completion/closure timestamp. Expire cached Assistant display
  after seven days of inactivity, preserving pending input and active references.
  Source refreshes cannot renew those deadlines.
- [x] Remove loaded and signed raw requested-view caches, including PR detail,
  after 24 hours from their signed generation time, or an earlier source deadline.
  Timers run while the app is active; activation enforces expiry after suspension.
- [x] Compact read/resolved Inbox display after seven days, keeping the small
  read watermark until source expiry. Prune before cloud refresh guards and
  account reads, so offline failures cannot retain old display indefinitely;
  pending decisions remain intact.
- [x] Enforce the 100 MB requested-detail cache inside the total content cap,
  with a separate counter updated atomically with the account budget.
- [x] At 500 MB, evict expired data, then oldest reconstructible detail and
  completed copies; stop growth when safe eviction cannot admit a write.
- [x] Reserve 10 MB against ordinary projection growth for control traffic;
  preserve pending input, unresolved decisions, and uncertain receipts.
- [x] Keep settled receipts beyond replay expiry and for 30 days; retain
  uncertain outcomes until reconciliation.
- [x] Journal task, workspace, and conversation deletions transactionally;
  publish signed deletion markers for 30 days with a source checkpoint.
  Bind snapshots and requested views to that checkpoint, persist phone cache
  generations, and rebuild stale clients before writes or cache restoration.
  Rebuilds retain pending/uncertain requests and other Macs' data.
- [x] Remove obsolete same-Mac requested-view bodies in bounded helper cleanup,
  rechecking their signature, exact payload, and current checkpoint. Existing
  atomic account/view accounting protects replacements and newer generations;
  commands, receipts, other Macs, and original Mac work are not deletion targets.
- [x] Verify live stale-view cleanup across two independent Mac identities:
  delete two obsolete views while preserving the current view and the other
  Mac's replacement, with exact account/view accounting and final empty cleanup.
  This uses small synthetic records on one physical Mac.
- [x] Verify cleanup continuation and restart after deterministic failures
  before and after deletion, without duplicate refunds or removal of current
  views, other Macs, pending requests, or uncertain receipts. Cover transient
  reads and distinct conflict, lost-response, and quota classifications.
  The fake transport does not establish server atomicity or live retry behavior.
- [ ] Verify interrupted deletion through the signed live path; mobile
  eviction must never delete the original Mac work.

The enforced cap measures app-owned content and accounting reserves. Apple's
storage overhead is outside that counter, so an exact iCloud-reported 1 GB
maximum cannot be guaranteed. The 750 MB admission cap supplies headroom.

## 9. Reconnect, notifications, and release verification

- [x] Build the bounded cross-Mac notification/attention inbox for task results
  and pending decisions, including read/resolved state and source-Mac labels.
  Keep at most 200 references and 64 KiB per snapshot, with no duplicated
  result/decision bodies. Phone read marks survive repeated snapshots and
  offline Macs; read/resolved rows leave the list after seven days. Foreground
  delivery from two isolated Mac instances passed; physical-device notifications
  and background delivery remain open.
- [x] Prune expired/read Inbox display before cloud access even while offline;
  retain read watermarks and pending decisions. Stop polling already-revoked
  pairings while keeping their Settings row and clearing their cached work.
- [x] Bound metadata-only change scans and persist each page with pending
  request identifiers; reset invalid/expired cursors without losing pending work.
- [x] Continue backlog scans in yielded bounded rounds while inbox capacity
  remains, processing requests between rounds and stopping on failures.
- [x] Honor CloudKit retry delays across the helper and desktop host using
  monotonic clocks, while keeping local disable and revocation immediate.
- [x] Implement change subscriptions and push-driven refresh, including
  receive-only phone background handling and Mac wake recovery.
- [x] Remove a decision's notification once its own Mac's status shows it
  answered, denied, cancelled or expired, or once no decision could still wait.
  The app does this with each status it shows. The notification extension does
  it when a new alert arrives, by age alone while the phone is locked. A missing
  or cut-short status removes nothing.
- [x] Remove a result's notification once its own Mac's status shows it cleared
  from Home, on that Mac or a phone (`clearedAt`), and a stop's once that task
  started again; both after a day.
- [ ] Verify on a signed iPhone that the extension may remove notifications, and
  how soon an answered decision or a cleared result leaves a closed phone.
- [ ] Verify signed APNs delivery, cold/locked iPhone refresh, and actual Mac
  sleep/wake behavior; local subscription and lifecycle checks are insufficient.
- [ ] Test foreground/background transitions, Mac sleep/wake, network loss,
  iCloud sign-out/change, full storage, and service throttling.
- [x] Verify ordinary Assistant/task/approval/review/PR actions through signed
  phone, CloudKit, Electron, and controlled backend fixtures at source `8e231`.
  Real GitHub writes require direct user action.
- [x] Repeat representative Assistant, PR, and two-Mac foreground flows after
  UI integration with byte-matching signed phone/helper inputs and controlled
  backend/Host source `50119777fe`. The role helpers use separate fixture
  identity/inbox namespaces. Later storage and polling changes are verified
  separately; they were not part of these live products.
- [x] Review light/dark and large-text layouts, keyboard interaction, and
  connected fixture states across the supported screens.
- [ ] Verify actual VoiceOver and physical-device permission/error interactions.
- [x] Install and launch the matching local desktop build with the signed
  CloudKit helper. Preserve existing data, confirm the previous session is idle
  before restarting it, and verify the real Mac's iCloud connection. Real-phone
  access remains a separate user-approved pairing step.
- [x] Provision, install, and launch the signed Development app on the physical
  iPhone 15. Verify its exact device registration, signature, CloudKit container,
  and APNs entitlement; this does not establish live phone sync or APNs delivery.
- [ ] Test signed physical iPhone behavior; simulator success is insufficient
  for microphone, background delivery, and distribution verification.
- [ ] Finish production signing, provisioning, privacy descriptions, release
  packaging, and the intended personal-device/TestFlight installation path.
- [ ] Update the user guide and remove obsolete preview-only explanations as
  each real feature becomes available.

Assistant screens have been inspected in light/dark appearance and accessibility
XXXL text on a dedicated unsigned simulator, using clearly labeled in-memory
signed fixtures. This includes linked task/work navigation, proposals, action
results, composer controls, and loading/empty/stale/offline/failure states.
The integrated UI adds simulator keyboard/navigation checks across Assistant,
Work, PRs, and Settings, plus connected PR/Inbox/task renders. Actual VoiceOver
and physical devices remain open. Those fixtures prove no remote execution;
the separate signed live runs above establish the stated controlled flows.

## Verified evidence so far

| Area | Last completed check |
| --- | --- |
| Clean updated apps | Phone production `d1884ae1a6`: signed build, strict signature, existing exact-device profile, Development CloudKit/APNs and background mode pass; all 167 production input hashes are unchanged and diagnostic instrumentation is absent. In-place installation passes. Mac production `84edb0afc6`: all 3,292 tracked source hashes, exact signed helper, bundled assets, and isolated backend/Codex startup pass. The Mac is installed, relaunched, and its local backend is ready with zero interrupted tasks/replies. `/tmp/shifting-finish-installed-products.json` links product, installation, and rollback evidence. The clean phone launches through Mirroring; saved Mac/chats, compact Results, fresh conversation/task/PR data, selected patch and return without false error, Recent restoration after phone-app restart, audible Listen playback, and user-confirmed physical dictation retaining an unsent draft pass. The attempted extra text check was cleared as an unsent draft after Mirroring keyboard input failed; no new message or PR write was submitted. |
| Physical browsing and refresh diagnosis | On the paired physical phone, PR overview, checks, discussion, changed files, and a selected patch load from the original Mac. An Assistant result opens its original task and stored result. A temporary diagnostic build records only read kinds, stages, and error classes; navigating away records `CancellationError`, and returning exposes the false refresh-error banner. No PR write or new task is sent. This observation predates the fixes below; the diagnostic build is replaced by the clean signed build. |
| Refresh and navigation fixes | `84edb0afc6` drains queued reads through yielded bounded helper batches after each published result; 141 companion tests, TypeScript, ESLint, and independent review pass. `a911162313` preserves data without a false error after cancellation; all 44 read/sync tests pass. `c86da90ce0` keeps waiting/error reference screens within the existing detail layout; six scoped tests pass and the regression fails against the original duplicate navigation bar. |
| Assistant chat access | `d1884ae1a6` previews two completed results and adds Show all / Show fewer, preserving Needs you, Running, and original-Mac routing. Two UI tests pass in light/default and dark accessibility text, including 17 results, expansion/collapse, chat navigation, and the composer. Screenshots and independent review pass. The existing received-reply UI tests also verify the visible Listen control. |
| Earlier physical iPhone update and Assistant | Production source `81d512f24f`, including UI commit `0e51e6cbd7`: signed device build, strict signature verification, exact-device profile, CloudKit Development, development APNs, and remote-notification mode pass. `devicectl` confirms in-place installation and launch without an app-data reset. Afterward, the user confirms the saved Mac appears and the harmless Assistant request returns exactly “iPhone connection verified.” This is user-observed physical-phone evidence, not automated UI capture. Product, install, and launch evidence are `/tmp/shifting-finish-phone-product.json`, `/tmp/shifting-finish-phone-install.json`, and `/tmp/shifting-finish-phone-launch.json`. Voice, task/PR actions, and background delivery remain separate checks. |
| Earlier desktop and voice/background checks | Source `81d512f24f`: all 138 desktop companion tests across 11 files pass. Focused native checks pass 41 model tests and one hosted light/dark large-text playback test, with 46 executions including parameters and no failures or skips. Permission cancellation, partial-text disposal, stale callbacks, playback interruption, background deadlines, and public-identity-only refresh are covered. `/tmp/shifting-finish-voice-tests-retry.xcresult` retains results. No physical audio or APNs result is implied. |
| Interrupted cleanup regression | Commit `16655534c9`: all 102 shared package tests pass. Cleanup continues or restarts after simulated failures before/after deletion, without duplicate refunds, and preserves current/other-Mac views, pending requests, and uncertain receipts. Transient reads and conflict/lost-response/quota error classification are covered. SwiftFormat 0.64.6, whitespace checks, and independent review pass. `/tmp/shifting-finish-recovery-swift-test.log` records the run. Fake transport accounting does not verify live CloudKit atomicity, conflict retries, or pressure thresholds. |
| Six-digit pairing regression | Commit `043d2ff27f`: 24 model tests, one hosted pairing render, and one unsigned UI test pass with no skips in the selected run. Six malformed codes publish no exchange or claim; the real text field filters pasted input, preserves leading zeroes, and enforces six ASCII digits in light/dark large text. The obsolete long-invitation UI test is removed. SwiftFormat 0.64.6 and whitespace checks pass. `/tmp/shifting-finish-pairing-ui-tests.xcresult` retains results; no live pairing operation is performed. |
| Integrated signed two-Mac Inbox | Source `50119777fe`, `/tmp/shifting-next-smoke/inbox/live-01`: one signed phone pairs with independently scoped A/B helpers and isolated backends using the same generic repository. All Macs initially shows two distinct results; opening each shows its exact original-Mac task and result. Unread becomes empty after both reads, All retains both rows, and each Mac filter shows only its own row. Each pending decision opens its original Mac/task; one Allow once plus the exact-Mac confirmation yields the exact completed result on the phone. Each backend records two task turns and one approval callback; both signed receipts pass and fresh duplicate counters remain unchanged. Both phone revocations visibly clear cached sources and Home is observed. Each role completes 14 revocation calls and 14 lease-phase calls. The exact 30-second test grant expires during its lease phase; fresh joint scans independently prove targeted absence, so no extra expiry helper is launched. A finishes at 13543 bytes with B's exact revoked grant preserved; B finishes at 8192 bytes. An independent 14-page baseline scan confirms empty 8192-byte accounting and zero view bytes. Both backend tests pass once with no failures, errors, or skips; all four owned process groups and helpers exit, and normal desktop authority remains zero. `root-final-verification.json` preserves the actual phone, counter, absence, accounting, and exit evidence. The test uses two isolated identities on one physical Mac, not two physical computers, signed APNs, background delivery, or the unintegrated storage changes. An expiry banner from an older revoked pairing was diagnosed separately; `aab3e2c4ba` stops polling terminal revoked grants while preserving immediate clearing of newly observed revocation. Its 18 sync-service tests and consumer build pass, but that fix is not in the live signed build. |
| Integrated signed PR flows | Source `50119777fe`, `/tmp/shifting-next-smoke/pr/live-01`, with byte-matching signed phone/helper production inputs: all eight signed receipts and actual effects pass, and a fresh duplicate sample leaves every counter unchanged. The real private review completes two task turns and one run with one accepted, unpublished finding; its finding and original task are visible on the phone. Approve, merge, queue, automatic merge, and close each record one write; stale-head refusal records zero writes; the lost-response fixture records one write and retains an uncertain receipt. The phone inspects that merged source and saves a local reviewed note without resending or changing the unknown outcome. Circle predicates, pagination, Recent, exact watched-repository/Circle catalog scope, overview, checks, and the README patch are observed. Discussion is empty as seeded. Revocation clears the phone after 15 calls. The 30-second test grant expires during the following 14-call lease phase, which returns 8192 bytes; an independent 14-page scan confirms empty 8192-byte accounting with zero view bytes. The expected-singleton scanner then refuses `missingGrant`, and the Host stays short of its finalize completion. Its refused report is preserved, with no retry or fabricated Host success. Both owned process groups and all helpers exit; backend authority is disabled/revoked, and the isolated backend test passes once with no failures, errors, or skips. `root-final-verification.json` records the feature results and independent cleanup without claiming normal Host finalize completion. |
| Integrated signed Assistant controls | Source `50119777fe`, `/tmp/shifting-next-smoke/assistant/live-01`: the matching signed phone (`0aa268f2a7`) and helper (`bfee043cf4`) have byte-identical production Apple inputs. The fixed existing-conversation prompt produces an actual proposal, one guidance reaches the running reply, and Stop interrupts that exact reply within the unchanged three-minute runtime. The phone shows the proposal, dispatched guidance, stopped reply, and completed Stop receipt. All three signed receipts and a fresh duplicate-counter sample pass with one turn, one steer, and one interrupt. Revocation visibly clears cached work; final cleanup takes 24 bounded calls across its two phases. An independent scan confirms 8 KiB accounting only and zero view bytes; both owned process groups exit, normal desktop authority remains zero, and the backend live test passes with no failures/errors/skips. `root-final-verification.json` records completion. The initial navigation drivers needed manual keyboard/menu navigation; both fixed draft-entry checks pass. PR, two-Mac, physical-device, and real-provider behavior are separate checks. |
| Integrated signed Assistant/task check — partial | Phone/helper source `bfee043cf4`, byte-matching backend/Host source `a0944a03c9`, `/tmp/shifting-current-main-smoke/controls/live-01`: eight actual effects and completed receipts pass. The phone shows the question result, stopped task card, linked work-item result, and Assistant proposal; follow-up and guidance are delivered. The final Stop was created after the existing three-minute Assistant timeout and returned uncertain; the fixture stops with one failed assertion. No successful cancellation or duplicate verification is claimed for this run. Cleanup uses the actual stopped backend’s persisted revocation; the phone clears its pairing, all owned processes exit, and an independent scan confirms the empty 8 KiB accounting baseline with zero view bytes. The test-only scanners and finalizer needed larger bounded pagination for 11 pages of metadata history; ownership checks remain unchanged. Normal desktop authority stays at zero. `root-final-verification.json` preserves the partial outcome and cleanup evidence. Earlier complete runs remain separate evidence. |
| Ended Assistant reply outcomes | Commit `939f9994be` converts only the service's known exact-reply/readiness conflict to a clear rejected receipt for stop/guidance. Other provider failures remain uncertain and protected. Test-free install and `mvn -T 2 -pl :app -amd verify` pass 614 tests with no failures/errors/skips, Checkstyle, and packaging; independent review passes. The runtime limit is unchanged. Successful live cancellation now passes above; deliberate ended-reply refusal remains covered by the scoped tests rather than an additional live failure scenario. |
| Compact toolbar and request labels | Commit `0aa268f2a7` keeps long Mac names from hiding Work/Assistant controls and makes local-save messages direct users to Request status. One additional hosted test supplies four inspected renders: 375/430-point Work, large-text dark Work, and 375-point Assistant. Existing guidance rendering and SwiftFormat pass. The updated signed simulator app builds, its actual CloudKit Development/APNs entitlements verify, and it is installed in the test simulator. The live partial run used the preceding UI source. |
| Integrated approved iPhone UI | Four presentation slices plus linked-PR section polling fix pass one combined unsigned iPhone 17 Pro run: 149 model tests, 10 connected rendering/regression tests, and 17 UI tests pass; one signed-pairing test is intentionally skipped. No failures. SwiftFormat 0.64.6 passes all 22 changed Swift files. Source review and light/dark large-text screenshots cover PRs, Assistant, Work/Inbox, Macs, repository visibility, and Circles. CloudKit is disabled for these checks. Results: `/tmp/shifting-iphone-ui-integration-tests.xcresult`; captures: `/tmp/shifting-iphone-ui-integration-screens`. Matching signed delivery, VoiceOver, and physical devices remain separate checks. |
| Current backend/Host smoke preparation | Source `a0944a03c9`: fresh isolated copies of the existing fixtures pass all nine Assistant/task stages, eight PR stages, and one approval/result stage on each of two Mac instances, with actual HTTP effects and unchanged duplicate counters. All four fixture processes exit. All 164 Host/policy tests pass. The public SDK imports are adapted to the current standalone modules; no production code changes are needed. `/tmp/shifting-current-main-smoke/manifest.json` records provenance and evidence. This verifies local compatibility; no native helper, simulator, or CloudKit delivery is exercised by these preflights. |
| Foreground two-Mac Inbox | Source `8e231168741a`, Inbox fixture `live-01`: one signed phone pairs with independent A/B identities using separate local backends, Keychain services, and helper inbox files. Both use `example/companion-fixture`; combined Inbox, individual Mac filters, All/Unread, read marks, original-task links, exact results, and one Allow once completion per Mac are observed. Both signed receipts and unchanged duplicate counters pass (two task turns, one approval callback per Mac). The second invitation required renewal while the older phone build was refreshing. Both revocations and phone cache clearing pass; normal paginated cleanup and an independent scan restore the empty 8 KiB accounting baseline with zero view bytes. Each backend live test passes with no failures/errors/skips, all owned processes exit, and normal desktop authority stays unchanged. This is two isolated identities on one physical Mac, not two physical computers, APNs, or the latest integrated build. |
| Pairing during slow status refresh | Commit `87135108e4` lets explicit pair/retry supersede a waiting refresh; refresh ownership prevents older completion from clearing newer state. Both pairing buttons remain usable during refresh. Fourteen sync-service tests pass, including delayed-read overlap and same-claim retry; final native consumer build, SwiftFormat, and independent review pass. The integrated signed build pairs successfully; a deliberately slow live refresh remains unverified. |
| Successful signed PR workflows | Source `8e231168741a`, corrected PR fixture `live-01`: all eight requests have actual backend effects and signed receipts, and duplicate delivery leaves counters unchanged. The real private review completes two turns and produces one accepted finding, shown with its linked task on the phone. Phone checks cover author/branches/head/description/checks, selected README patch, populated discussion, distinct approve/merge/queue/automatic-merge/close/rejected/unknown outcomes, local uncertainty inspection, requester Circle filtering, watched repositories, Circle definitions, Recent visits, and retention/clear controls. The preceding run also verifies pagination and all Circle predicates. Revocation clears the phone; final independent accounting is 8 KiB with zero view bytes, all owned processes/helpers exit, and normal desktop authority remains unchanged. Cleanup required a fresh read-only reconciliation after the temporary combined page cap; the original journal is preserved. The backend's one live test has no failures/errors/skips. Hosting/provider ports are controlled fixtures: real GitHub writes, physical devices, two-Mac delivery, and the later UI integration are not implied by that historical run. |
| Latest task-result retention | The affected app gate passes 612 tests with no failures/errors/skips after a test-free install. Shared Swift: 82; focused native models: 37 across five suites; frontend transport: 19. Native app/helper builds, full TypeScript, scoped lint, SwiftFormat, and independent review pass. Checks cover terminal-time boundaries, renames, active old results, fallback text, signed lease renewal, offline reads, cache restoration, and timer-driven deletion. No live cleanup timing is inferred. |
| Retention and source-deletion integration | Five isolated commits combine 24-hour read-cache expiry, 30-day cards/seven-day Assistant display, offline Inbox pruning, source-deletion checkpoints, and revoked-pairing polling. On base `899f35b41b`, the combined checks pass 408 backend tests across four affected modules, 111 desktop Host/transport tests, and 66 native models across seven suites, plus full TypeScript, scoped lint, and formatting. The source-deletion slice's prior required gate reported 6,031 tests (6,030 passed, one opt-in skip), followed by 1,548 passing tests for its final affected consumers. Its unchanged shared package passes 90 tests and its unsigned helper passes 78 protocol checks. The integration retains the offline prune hook alongside persistent source fences and preserves pending requests during rebuild. No live CloudKit deletion, concurrent-writer budget check, or physical-device result is claimed by these local gates. |
| Live small-record storage accounting | Shared source `941b11266e`, byte-matching integrated storage source `b5236715ff`, run `31b01f53-5931-4b9b-946e-28ed32aab5a8`: eight keys and ten writes from two in-memory Mac identities pass. Initial account/view bytes are 43413/20704; deleting two stale views preserves current A and replacement B at 33601/10804. A short-lived interest raises account bytes to 38499, then its exact refund restores 33601. Three different-Mac client-call intervals overlap, at most 4152 ms; server conflicts are not instrumented. Final cleanup and an independent 15-page scan confirm 8192 account bytes and zero view bytes. The owned process and helpers exit; normal desktop authority remains zero. `root-final-verification.json` records completion. No pressure-threshold fill, interrupted deletion, physical-device, or end-to-end phone source-deletion claim is made. |
| Shared Swift contracts, crypto, storage records, snapshots, commands, and reads | 54 tests pass in the committed follow-up checkout, including exact decision deadlines |
| Standalone backend and affected consumers | Isolated staged sources pass all 17 affected modules: 6,413 tests pass, zero failures/errors; one opt-in log benchmark is skipped. Checkstyle, license checks, and packaging pass. |
| Current backend command/read/Assistant consumers | The complete isolated run includes app 544, app-work 924, app-review 849, and persistence 380 tests; scoped companion/navigation checks also pass. |
| Task follow-up admission and recovery | The isolated nine-module affected-consumer gate passes 5,036 tests, with zero failures/errors and one optional benchmark skipped; app 550 and agent-core 510 tests are included. The final app rerun also passes Checkstyle and packaging. Frontend transport: 16 tests, lint, and full TypeScript checking pass. |
| Desktop host/settings/helper contracts | 37 focused tests, 2 Chromium interaction scenarios, and 4 build-script tests pass |
| Desktop assembly | Full unsigned app package succeeds from the isolated committed desktop sources with JDK 25; its bundled helper passes all 43 framing, EOF, correlation, and disabled-cloud protocol checks |
| Current native helper | Build succeeds; 43 framing, bounds, disabled-cloud, and correlation checks pass |
| Current desktop integration | 51 focused tests across companion transport, settings, and Forge configuration, plus 4 build-script tests pass; full TypeScript checking and scoped lint pass |
| Sync recovery and service throttling | The isolated recovery-only checkout passes 65 shared Swift tests and 61 desktop companion tests. The native helper builds and passes all 43 protocol cases; full TypeScript, scoped lint, SwiftFormat, and whitespace checks pass. Coverage includes invalid/expired cursors, retained pending IDs, page checkpoints, backlog continuation, full inboxes, and cooldown/revocation guards. Live throttling and physical-device recovery remain open. |
| Push and app-lifetime refresh | The isolated push-only checkout passes 70 shared tests, 76 native model tests, and 70 desktop tests; the Mac helper builds and passes 43 protocol cases. TypeScript, scoped lint, and formatting pass. The combined native run passes 83 model tests and 5 UI cases, with one expected signed-only skip. Background tests cover receipt/partial-Mac failures, prompt revocation, deadlines, cancellation, public-only identity, and pending-request preservation after unlock. Signed delivery remains unverified. |
| Native app models and UI | 57 model/service tests and 5 UI cases pass, with 1 expected unsigned-build skip. Final attachment/navigation guards and native composer rerun pass; SwiftFormat lint is clean. |
| Native task follow-ups | All 67 model tests in 12 suites pass in the isolated committed checkout without pending recovery/runtime edits. This includes 8 follow-up tests covering task changes, revoked/replaced grants, lease renewal, and explicit draft review. The Work navigation UI case and SwiftFormat lint also pass; controlled live follow-up verification subsequently passed in `live-05`; actual VoiceOver and physical-device checks remain open. |
| Work-item detail and source-aware starts | The isolated affected backend modules pass 1,606 tests: Jira 118, app-work 929, and app 559, with zero failures/errors/skips; Checkstyle, license checks, and packaging pass. Desktop read transport passes 15 tests, scoped lint, and full TypeScript checking. The isolated native slice passes 69 shared tests, 74 model tests, the Work navigation UI case, both consumer builds, and SwiftFormat lint. Coverage includes changed source/revision, duplicate admission, recovery, and authorization after Jira credential preparation. The subsequent signed local-work-item start passed; source-backed/Jira execution and physical-device checks remain open. |
| Connected PR details and durable outcomes | Shared Swift: 74 tests pass; native models: 91 tests pass, with focused confirmation/outcome reruns after final changes. Five UI cases pass, with one expected signed-only skip. App-hosted PR and request-outcome rendering checks pass and screenshots were inspected in light/dark and large text. iPhone and Mac-helper consumer builds pass. Coverage includes repository/pairing changes, scoped navigation, immutable queued outcomes, original-action validation, expiry, and uncertain delivery. Subsequent controlled signed PR navigation and mutations passed; VoiceOver, real hosting, and current-build delivery remain open. |
| Controlled backend execution | Five signed HTTP/SQLite integration scenarios pass: task start and follow-up complete through a deterministic provider; PR merge, queue, automatic merge, and close produce explicit receipts; exact-head private-review start reaches the provider. Duplicate requests do not repeat operations. Hosting ports and Git are isolated fixtures; this does not verify CloudKit delivery, completed review analysis, or real hosting writes. |
| PR workflow affected consumers | The isolated `core -amd verify` run passes all 17 affected modules: 6,450 tests reported, zero failures/errors, and one opt-in benchmark skipped. Checkstyle, license checks, and packaging pass. Desktop read/request/host transport: 44 tests pass; full TypeScript, scoped lint, and SwiftFormat pass. |
| Authorization after preparation | All 147 focused checks pass, followed by the isolated 17-module `core -amd verify`: 6,460 tests reported, zero failures/errors, and one opt-in benchmark skipped. Coverage includes revocation during provider lookup/rate-limit waits, denial during a merge fallback after a write attempt, unsent versus uncertain approval reservations, and pairing checks before free-text task persistence/initial-turn admission. Independent review found no actionable issues. |
| Current signed native products | The PR/outcome iPhone simulator app and native Mac helper build with the existing signing configuration. CloudKit Development and development APNs configuration are verified; the Mac helper signature/profile also verify. These products were used for the successful controlled task run below. |
| Signing and live service access | Signed Mac and simulator CloudKit checks pass; isolated backend pairing, signed status delivery, phone cache revocation, and cloud cleanup pass |
| Live command/read delivery | Actual phone Assistant request reaches the production desktop host classes in a Node harness and an isolated backend; duplicate is deduplicated, signed disabled-Assistant rejection is visible on phone, catalog/conversation reads reach backend, revocation clears phone data. Fixture cleanup restores the 8 KiB accounting-only baseline and stops the isolated backend. This did not run the host inside Electron or prove successful provider work. |
| Interrupted live task attempt and recovery | A separate actual Electron process, signed helper, and isolated backend paired with the signed simulator. No task was submitted. The helper reported CloudKit network-failure and network-unavailable errors until the fixture deadline. The owned processes exited and local authority was revoked. An independently reviewed recovery check verified the exact test grant, snapshot, and read interest against the existing Mac key and phone fingerprint. Atomic cleanup published revocation, the phone visibly cleared its connection, and the final scan returned to the 8 KiB accounting-only baseline. Two cleanup attempts failed before any write; read-only reconciliation and a later attempt completed cleanup. This does not verify successful task execution. |
| Interrupted fixture evidence | The updated local Spring fixture passes its full preflight and preserves the exact revoked state in a private file before disposable database cleanup. Both owned processes exit, and the archive survives the removal of application tables. Eleven host checks and focused file-permission/atomic-write checks also pass. This changes temporary verification tooling, not production behavior. |
| Successful signed task execution | The real simulator UI loads the catalog and submits the fixed task through CloudKit, the production host in Electron, and an isolated backend. The provider completes one turn; completed receipt, duplicate no-replay, task-detail publication, and the exact result text on the phone are verified. Revocation visibly clears the phone connection; cleanup and an independent full cloud scan restore the 8 KiB accounting-only baseline, and owned processes exit. Some controls required direct user taps because Simulator accessibility automation did not expose them reliably. |
| Successful signed Assistant approval flow | Source `86cac904b6`: actual phone message, returned reply, explicit linked-task navigation, Allow once, actual decision callback, and exact completed result are verified. One Assistant turn and one task turn execute; both receipts and duplicate no-replay pass. Revocation clears the phone. Reviewed recovery of an expired test grant and an independent scan restore the empty 8 KiB accounting baseline; all owned processes exit and normal Mac opt-in remains unchanged. This uses a deterministic provider and the production host inside Electron, not real provider/hosting traffic or the full desktop renderer. Later native guidance, refresh, and request-inspection changes were verified separately and were not in this signed build. |
| Successful signed remaining controls | Source `8e231168741a`, run `live-05`: two task follow-ups, task guidance, the actual question answer, task stop, linked local work-item start, Assistant proposal, reply guidance, and reply cancellation all have verified effects and receipts. The phone displayed the exact question and work-item results, the draft proposal, and “The reply was stopped”. All nine original requests were redelivered with unchanged execution counters. Task stopping was verified by its backend effect and receipt; the stopped task source was not reopened on phone. Revocation visibly cleared the phone, an independent scan confirmed the empty 8 KiB accounting-only baseline with zero view bytes, and all owned process groups/helpers exited. Normal desktop companion authority remained unchanged at zero; the backend's one live fixture test passed without failures/errors. This uses deterministic providers and local fixture data; it does not verify source-backed/Jira writes, PR actions, two Macs, physical devices, or APNs. |
| Live concurrent diagnostic writes | Three simultaneous probes fail closed on conflicting content; a following check confirms the 4 KiB accounting baseline is restored. The small-record check above verifies distinct-document writers; forced conflicts and failure injection remain open. |
| Combined main integration: backend | The 17-module affected-consumer gate plus the final app rerun report 6,484 tests: 6,483 pass, one opt-in benchmark is skipped, and no failures/errors remain. Checkstyle, license, and packaging pass. Two test fixtures were adapted to main's current runtime API; production behavior was unchanged by those fixes. |
| Combined main integration: Apple | Shared Swift: 75 tests; native models: 96 tests; app-hosted rendering: 2 tests; UI: 11 pass and one expected signed-only skip. Unsigned iPhone Debug tests, Release simulator build, Mac-helper build, and 43 helper protocol cases pass, explicitly using `SHIFTING_CLOUDKIT_ENABLED=NO`. SwiftFormat 0.64.6 passes. Assistant light/dark and accessibility XXXL screenshots were inspected. |
| Combined main integration: desktop | All 107 unit tests, two Chromium settings interaction scenarios, and four helper build-script tests pass. Full TypeScript and changed-file ESLint pass. Desktop packaging and live CloudKit were not rerun for this integration. |
| Current task plans | The affected app gate passes 586 tests with zero failures/errors/skips after a test-free install; Checkstyle and packaging pass. All 81 desktop companion tests, scoped ESLint, and full TypeScript pass. Native: 15 model tests and one app-hosted plan-render test pass; light/dark large-text screenshots and SwiftFormat are checked. Tests bind plans to active turns, validate states/bounds, and disclose budget omissions. Live delivery of this added projection remains unverified. |
| New Assistant conversations | A native UI regression sends to two newly created conversations and receives canonical lowercase-ID replies through the real outbox/read UI with a signed in-memory cloud. The corrected fixture fails with the original uppercase-ID generation and passes with the fix. Combined native checks pass 97 model tests, three app-hosted render tests, and seven Assistant UI tests. The fixture uses its own durable outbox while read caching is disabled; other display fixtures still cannot enqueue. This is local regression evidence, not a successful live CloudKit reply. |
| Current-turn subagents | The affected backend gate passes 5,767 tests, with one existing opt-in benchmark skipped and no failures/errors. All 89 companion frontend tests, scoped lint, and full TypeScript checking pass. Native: nine model tests, one app-hosted rendering test, a generic build, and SwiftFormat pass; light/dark large-text screenshots were inspected. Checks cover atomic lifecycle persistence, replay exclusion, resumed child turns, parent termination/recovery, bounds, and exact active-turn projection. Signed live delivery remains unverified. |
| Task guidance drafts | Fourteen model test methods pass, including the existing parameterized follow-up checks. An app-hosted test edits the actual task composer, replaces its signed current-turn projection, and verifies the draft remains editable without submitting a command. The native build, formatting, and light/dark large-text layout inspection pass. The subsequent signed nine-control run verifies live steering; its exact scope is recorded above. |
| Scoped manual refresh | Twenty-one read/sync model tests, one task guidance render test, and two Assistant UI tests pass. The native consumer build, formatting, and independent review pass. Tests verify bypass of the completed-read throttle without replacing a pending request, and cancellation during identity loading without a late read interest. Task/work-item and Assistant toolbar screenshots were inspected, including large dark text. Work-item list/text omissions are disclosed. No live delivery is inferred from these fixtures. |
| Uncertain-request inspection | Thirty model tests and two app-hosted rendering tests pass; the native build, SwiftFormat, and independent review pass. Inspected light/dark large-text screens retain unknown status after a local review note. Checks cover original Mac/account/pairing/repository binding, missing source metadata, receipt changes, storage failure, and protected capacity. The subsequent signed PR run verified current-state inspection and the local reviewed marker while retaining its unknown outcome. |
| Cross-Mac attention inbox | The isolated source checks pass 80 shared tests, 37 Host tests, 48 helper protocol cases, and 30 native model tests plus one app-hosted rendering test. Independent source review and light/dark large-text inspection pass. Two synthetic Mac keys verify separate identities, saved/offline filtering, new-result unread state, read-mark persistence, revocation, and capacity priority. The final combined source `b623182368` passes the nine-module affected backend gate: 5,196 tests pass and one existing opt-in benchmark is skipped. All 90 desktop companion tests, full TypeScript checking, 136 native model tests, and seven app-hosted rendering tests pass. Matching signed simulator/helper builds and CloudKit Development entitlements verify. Subsequent foreground Inbox delivery and separate running Mac instances passed as recorded above; physical Macs and APNs remain open. |
| Latest companion integration | The seven preceding companion changes pass the integrated affected backend gate: 5,177 tests pass, one existing opt-in benchmark is skipped, and no failures/errors remain. All 106 affected frontend tests and full TypeScript checking pass. The subsequent current-subagent gate is listed above. Matching signed phone/helper products build and pass strict signature verification; building them does not establish live delivery. |
| Earlier partial signed Assistant reply and task navigation | The actual phone receives the fixed Assistant reply and opens the correct task and pending approval. The approval expired before an answer in this earlier attempt; decision completion, final result, and duplicate verification subsequently passed in the successful signed runs recorded above. The phone visibly clears the revoked connection. Recovery preserves its original partial-cleanup journal, reconciles exact run ownership, completes paginated cleanup, and independently confirms the 8 KiB accounting-only baseline with all owned processes stopped. Temporary expiry shortening applies only to the already-revoked test receipt. |
| Personal desktop installation | Clean source `b1dbecb2b4` plus helper-packaging fix `fb2ffc8712` builds successfully and is installed as `~/Applications/Shifting Development.app`. All seven helper files and the app archive match the verified package; strict helper signing passes. The old dev session had zero active task turns and exits through its cleanup handler. The installed app displays existing Home data and verifies its real iCloud connection. No database reset occurs. Evidence: `/tmp/shifting-physical-desktop-installed.json`. Enabling real-phone access and pairing require the user's one-time approval. |
| Physical iPhone installation | Source `4fdae218c6` with production Apple inputs matching `b1dbecb2b4`: Developer Mode, exact-device automatic registration, a fresh device build, and strict signature verification pass on iPhone 15 / iOS 26.3. The actual profile includes this phone; CloudKit Development, the expected container, development APNs, and remote-notification background mode verify. `devicectl` confirms installation and launch of `io.github.shifting-labs.shifting.iphone`. Evidence: `/tmp/shifting-physical-phone-device-ready-product.json`, `shifting-physical-phone-install.json`, and `shifting-physical-phone-launch.json`. Real-Mac pairing, live phone sync, voice, and background delivery remain unverified. |
| Six-digit pairing implementation | Shared package: 98 tests; helper: seven lifecycle tests and 78 protocol checks; native: 26 model tests with 27 parameterized executions; desktop: 141 focused tests, types, lint, and workspace build pass. Independent review and formatting pass. Desktop light/dark and native light layouts were inspected; native number-pad and six-digit input assertions pass before a removed unsupported test lookup. The render retry encounters a simulator IPC failure, so a passing hosted-render result and dark large-text phone capture are not claimed. Fresh signed physical-phone and Mac-helper products pass signature, profile, and CloudKit entitlement checks. Evidence: `/tmp/shifting-short-pairing-native-tests-manifest.json`, `shifting-short-pairing-helper-manifest.json`, `shifting-short-pairing-signed-phone-product.json`, and `shifting-short-pairing-signed-helper-manifest.json`. Installation and live six-digit pairing remain separate checks. |
| Six-digit pairing app updates | Source `95b53d7775`: the signed phone product matches all 88 production source inputs, passes its signing/profile checks, and is installed and launched on the physical iPhone. The desktop package matches the same committed production inputs; all 8,650 files and 217 symlinks match after staging, including the exact 17-file signed helper. With zero active task turns, the old app exits normally and its bundle is retained as a backup. The updated `~/Applications/Shifting Development.app` launches, displays synced iCloud status, and retains the saved iPhone connection. No app-data reset occurs. Evidence: `/tmp/shifting-short-pairing-signed-phone-product.json`, `shifting-short-pairing-phone-install.json`, `shifting-short-pairing-phone-launch.json`, `shifting-short-pairing-desktop-product.json`, and `shifting-short-pairing-desktop-install.json`. Fresh six-digit pairing and the popup outside Settings await the physical-phone check. |
| Physical six-digit pairing | Both installed products match `95b53d7775`. The Mac displays an actual six-digit code without exposing it in the evidence. The user reports completion of the requested phone code-entry, return-to-Home, and popup-approval sequence. Afterward, the Mac visibly shows the saved iPhone, the consumed invitation's Create code state before its original expiry, and a current iCloud sync. The native popup was user-operated rather than captured by automation. `/tmp/shifting-short-pairing-desktop-install.json` records this boundary. This verifies setup, not real-phone task/Assistant/PR actions, voice, background delivery, or a second physical Mac. |

The earlier companion checks ran in isolated checkouts while the runtime work
was in progress. An earlier combined run hit approval/start, queue-restart, and
agent/CI failures; the isolated companion gates passed those functional tests.
Test counts above describe separate runs, some overlapping; they are not a total
of unique tests.

Combined integration logs are under `/private/tmp/shifting-main-integration-*`.
The backend gate log records the initial fixture failure; `app-final.log`
records the corrected final application gate. The native result bundle is
`/private/tmp/shifting-main-integration-tests`, with exported screenshots in
`/private/tmp/shifting-main-integration-screens`. These local artifacts are not
live remote-execution evidence.

## Completion order and finish criteria

The target is a usable personal iPhone companion for the user's Macs, using
their existing Apple account. Public App Store launch, a separate hosted
service, full logs, and remote repository/Circle editing are not prerequisites.
The approved settings scope is paired Macs, watched-repository visibility,
Circle display/filtering, and Recent controls. The conditional editing item in
section 6 remains outside this delivery unless explicitly approved.

Finish the following steps in order. Independent implementation can run in
parallel, but a passing build or fixture never substitutes for a required live
or physical-device check. Fix failures in the current step before marking it
complete; keep its verified evidence and remaining limits separate.
First prove the normal Assistant/task and PR paths below. Extended interruption,
recovery, and retention checks follow those working flows rather than delaying
their implementation and basic verification.

### 1. Assistant and task control — ordinary flows verified

All nine controls in `live-05` have matching backend effects and receipts, with
duplicate delivery causing no second execution. The phone showed the question
and work-item results, draft proposal, and stopped Assistant reply. Phone
revocation, independent cloud accounting, and owned-process cleanup passed.
Interrupted acknowledgement verification remains open in section 4. Ordinary PR
and foreground multiple-Mac/Inbox flows have also passed. UI integration is
complete; the current-build smoke has passed eight Assistant/task actions and the
separate compact proposal/guidance/Stop conversation. Its phone outcomes,
duplicate prevention, revocation, and independent cleanup pass. The current PR
flow and its independent cleanup also pass. The integrated two-Mac foreground
flow and its joint cleanup also pass. Storage integration and its small-record
live accounting check are complete. Continue with the remaining physical-device
feature checks.

- Matching signed iPhone/helper builds and current-runtime fixture preflights
  are complete. The compact live check includes the committed ended-reply fix;
  preserve the earlier successful task-run evidence.
- Verify typed Assistant request, returned structured reply, Today/cards,
  proposal/result display, explicit linked navigation, and reply cancellation
  through the signed phone, CloudKit, Electron, and real backend services.
- Verify free-text and linked-work-item task starts, follow-up, steering,
  stopping, exact approval/question answers, latest result, and current state.
- Complete compact goal/current-request/plan/subagent fields from authoritative
  Mac state where missing. Never synthesize them from task titles or sync logs.
- Keep a guidance draft bound to the task, turn, and pairing it was composed
  for. If they change, preserve the draft and require explicit review before
  using the current turn.
- Verify duplicate delivery and an interrupted acknowledgement without repeating
  execution. Keep uncertain outcomes visibly distinct from success.

**Finish:** every supported Assistant/task action has an observed phone outcome
and backend evidence for the same request and owning Mac; scoped tests pass.
This closes the remaining Assistant/task work in sections 4 and 5.

### 2. Pull requests and catalog completion — ordinary flows verified

The historical signed controlled run passed all eight requests, completed private
review, phone-visible outcomes, catalog/Recent browsing, and duplicate checks.
The integrated signed run now also passes all eight outcomes, the completed
finding and linked task, Circle/Recent/pagination checks, and duplicate prevention.
Its final catalog checks, phone revocation, and independent empty cloud accounting
also pass, with both owned process groups and the helper exited. The grant was
removed during the lease phase; the Host finalize stage itself did not complete.
Real hosting accounts and physical devices remain separate checks.

- Verify connected PR overview, checks, discussion, selected patches, private
  review execution through completion, and bounded findings on the phone.
- Verify approve, merge, queued/automatic merge, and close with controlled
  hosting fixtures; stale-head and duplicate delivery must not repeat writes.
- Finish the user-facing path for uncertain actions: inspect current state or
  acknowledge uncertainty without silently resubmitting or claiming success.
- Complete catalog/list truncation notices, scoped Circle filters, watched
  repository visibility, Recent, and refresh/retry on the affected screens.

**Finish:** the phone shows the correct confirmed or uncertain result for each
action, and navigation/filtering retains Mac, repository, and account scope.
Real GitHub mutations occur only after a direct action authorizing that write.
This closes sections 4 and 6 within the approved settings scope.

### 3. Multiple Macs and the attention inbox — foreground flows verified

Both the historical and integrated signed two-instance runs verify combined and
per-Mac Inbox views, local read state, exact task results, and completed Allow
once decisions with no duplicate execution. In the integrated run, All retains
the two read result rows while Unread is empty; A/B filters and task links keep
their original Mac despite identical repository names. Both decision results
are visible on the phone and each backend records one callback. Both revocations,
phone cache clearing, independent empty accounting, and owned-process cleanup
pass. Offline/reconnect, APNs, and two physical Macs remain open.

- Implement the bounded combined inbox for task results and pending decisions,
  source-Mac labels, and read/resolved state without duplicating result bodies.
- Verify independent Mac identities, identical repository names, selection
  changes, an offline Mac, revocation, and reconnect. Existing commands and
  conversations must retain their original owner.
- Connect inbox refresh to the existing subscription/foreground mechanisms;
  pending decisions keep their exact content and expiry.

**Finish:** two isolated Mac instances demonstrate correct routing and inbox
behavior. Two physical Macs and signed notification delivery remain explicit
device checks in step 6, not implied by a multi-instance fixture.
This completes the missing inbox implementation in sections 3 and 9.

### 4. Complete the phone experience

- The approved visual design is integrated across the functional screens.
  [UI-HANDOFF.md](UI-HANDOFF.md) records the reviewed slices, scoped regression
  fix, native adaptations, and remaining device checks.
- Representative signed Assistant/task, PR, and multi-Mac happy flows pass
  against the pinned `50119777fe` products, including pairing. Verify subsequent
  storage/polling integration separately before the physical-device build;
  do not mix older fixtures with newer wire contracts.
- Review all connected screens against the approved design. Finish consistent
  loading, empty, stale, offline, error, refresh, and retry behavior.
- Verify local spoken replies and voice draft cancellation/permissions on a
  physical iPhone, without persisting audio or partial text.
- Check light/dark appearance, large text, VoiceOver, keyboard behavior, and
  accessible controls across Assistant, Work, PRs, Settings, and the inbox.

**Finish:** all supported screens and actions are usable with real projections,
and the remaining physical microphone/background checks are identified for
step 6. This closes the UI work in sections 0, 6, 7, and 9.

### 5. Retention, deletion, and recovery

- Retention ceilings and offline Inbox pruning are implemented and pass combined
  checks. Keep pending input, unresolved decisions, and uncertain receipts.
- Transactional source-deletion propagation, 30-day signed markers, persistent
  cache generations, and stale-client rebuilds are implemented. Bounded cleanup
  removes obsolete same-Mac view bodies without deleting original Mac work.
- The live small-record check verifies distinct writers, exact account/view
  charges, obsolete-view removal, expiry refunds, and final empty accounting.
  Client-call overlap is observed; server conflict retries are not instrumented.
- Exercise interrupted deletion, lost responses, full iCloud storage, and
  service throttling.
- Verify account changes, network loss, and process restart preserve ownership
  and request state. Reconcile before replaying anything.

**Remaining:** interrupted cleanup and full iCloud storage need verification
beyond the completed bounded tests and small-record live check. No mobile
cleanup deletes original Mac work. Physical-device checks follow below.

### 6. Device verification and personal installation

- Run the complete flows on the user's signed physical iPhone and two actual
  Macs, including microphone, locked/background refresh, missed notifications,
  Mac sleep/wake, disconnect/reconnect, and revocation.
- Prepare the matching signed Mac helper and iPhone installation, production
  CloudKit schema/provisioning where required by the chosen distribution path,
  release/privacy metadata, and concise pairing/update/recovery instructions.
- Install and verify the intended personal-use build. Xcode installation is
  the initial path; TestFlight is an alternative distribution choice, not a
  requirement to submit a public App Store app.
- Repeat affected checks after integration, record the exact build/commit and
  evidence, and update the user guide. Clean up owned test data and processes.

**Finish:** the user can install/update, pair each Mac, talk to the Assistant,
control work, review/act on PRs, and recover from ordinary interruptions on the
intended devices. No required checklist item is represented as complete solely
because a simulator or controlled fixture passed. Production distribution is
not complete until its schema, profiles, and signed build have been verified.

### Execution and progress contract

- Continue from a completed step to the next without asking the user what to do.
  Commit each coherent verified implementation change, update this checklist,
  and report what finished, what is running, and what comes next.
- Keep changes isolated from other active work. Integrate completed changes
  with the current main branch and verify their affected consumers.
- Ask only for an actual missing dependency: account authentication, device
  access or direct device interaction, an explicitly authorized external write,
  or a concrete required approval. State the exact action, why it is needed,
  and the work that will continue independently.
- If one device-dependent check is blocked, continue independent implementation
  and verification. Keep that check pending; do not claim the step passed.
- For live fixtures, establish ownership of the Mac identity and cloud records
  before writing. Preserve revoked state before disposable database removal,
  confirm phone cache clearing, and verify cloud/process cleanup.

Update this checklist when a feature or its verification changes. Do not mark
the companion complete merely because a connection probe, preview, or build passes.
