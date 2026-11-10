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
stored result visible on the phone. The Assistant UI is integrated into main.
Successful live Assistant and PR-action checks, production deployment, and
physical-iPhone verification remain outstanding.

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
  actual shared wire, validation, crypto, and storage code in `ByteQuaySync`.
- [ ] Complete visual and accessibility review of connected screens as their
  real data and actions replace preview content.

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
- [x] Supply the existing ByteQuay brand as an opaque 1024-pixel app icon;
  validate its generated bundle metadata with Apple's asset compiler.
- [ ] Finalize release metadata and distribution/privacy descriptions.

## 2. Apple signing and CloudKit storage

- [x] Configure the shared CloudKit container, separate app identities,
  development signing, and Development/Production environment selection.
- [x] Build the signed Mac helper, signed simulator app, and physical-device
  app product; resolve Apple's iPhone/container registration failure.
- [x] Verify independent live private-CloudKit write/read/delete checks from
  the Mac and signed iPhone simulator.
- [x] Implement shared-zone atomic content/budget updates, conflict retries,
  bounded records, account checks, and uncertain-write/delete reconciliation.
- [x] Implement expiry sweeps for current record types, with protected active
  snapshots and confirmed deletion before reclaiming their storage charge.
- [x] Keep unsigned builds and automated tests from constructing CloudKit.
- [ ] Verify multi-writer budget behavior under live CloudKit contention and
  failure injection; unit checks alone do not establish this behavior.
- [ ] Deploy and verify the production CloudKit schema and distribution setup.

## 3. Pair Macs and show current task status — in progress

- [x] Implement persistent Mac opt-in, short-lived invitations, verified phone
  claims, explicit Mac approval, revocation, and renewable grant receipts.
- [x] Implement desktop Settings → Personal → iPhone access, including code
  transfer, fingerprint comparison, paired phones, storage, and errors.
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
- [ ] Exercise two independent Macs, including identical repository names,
  offline Macs, and switching the selected Mac without redirecting work.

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
- [ ] Finish user-facing resolution of outcomes that cannot be established
  automatically; acknowledging uncertainty must not claim execution succeeded.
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

## 5. Assistant, tasks, and work items — in progress

- [x] Sync bounded Assistant conversations and latest replies: at most 50
  display messages per chat, excluding inactive chats after seven days from
  the mobile view without deleting the Mac's source conversation.
- [x] Connect typed Assistant messages to the existing Mac Assistant, with
  stable conversation ownership, original phone context, and request keys.
- [x] Complete bounded Assistant Today/cards, proposals, linked references,
  and action-result presentation beyond display-text messages.
- [x] Carry mobile-origin authorization through eventual Assistant actions;
  PR writes must use the head shown on the phone and the original deadline.
- [x] Add explicit visible PR context attachment to the Assistant composer;
  browsing Recent must not silently authorize another PR as chat context.
- [x] Start tasks, steer running work, and stop the named task/turn
  or Assistant reply without affecting another Mac or newer execution.
- [x] Send follow-ups to idle interactive tasks after a turn completes, with
  the composing task version and pairing held fixed until explicitly reviewed.
  Finalized tasks remain closed; follow-ups expire after five minutes.
- [x] Start tasks from linked work items using their owning source and revision;
  recheck pairing, expiry, and source state before task admission or a Jira write.
- [x] Show bounded work/task cards, latest stored results, current turn,
  queued input, and stored subagent summaries without historical tool activity.
- [x] Load older stored task results by Mac and repository in Completed;
  exclude duplicate snapshot cards and disclose a truncated selection.
- [ ] Supply authoritative compact current goals/prompts/plans and live subagent
  state where the Mac does not yet store them; do not infer them from titles.
- [x] Show exact pending approvals and questions; deliver answers with their
  source task/turn, choices, deadlines, and resolution state.
- [x] Connect work-item lists to real data.
- [x] Complete bounded requested work-item detail and its linked task/PR views,
  retaining the original Mac, workspace, and hosting-account scope.
- [x] Keep navigation results on the requesting phone; do not change the
  desktop's active screen implicitly.
- [x] Verify task start, a completed provider turn, and the latest stored result
  end to end using the signed phone and a controlled provider.
- [ ] Verify successful Assistant replies, task follow-ups, steering/stopping,
  and approval/question answers end to end using controlled providers.

Typed, signed read requests and bounded responses connect the native helper
and phone screens to fixed backend routes.
Browsing uses a separate replaceable cache rather than the durable action queue.
An old response cannot satisfy a newer request for the same view.

Work-item starts use the Mac's canonical source context and a five-minute
request lifetime. Existing open tasks are linked instead of duplicated. Local
items may begin a new attempt after a finalized task; source-backed replacements
remain on the Mac. Epics, completed/dropped items, missing source context, and
incomplete eligibility checks cannot start. Display-only truncation does not
disable an otherwise valid start. Connected screen review and successful live
execution remain part of the end-to-end checks below.

Assistant navigation carries the original phone, grant, Mac, account, and
request identity. The phone offers an explicit Open action only for its own
matching request and current pairing; desktop chat does not automatically follow
phone-origin navigation. Unsupported desktop destinations are identified as
Mac-only. Component checks pass; live navigation verification remains part of
the successful Assistant end-to-end check.

Assistant Today projects the Mac's stored agenda and current notices, with at
most 20 items of each kind. Structured replies retain the 50-message display
limit and original reference scope. Account-less desktop PR list links are
omitted with truncation disclosed; draft creation and rule saving remain on the
Mac. Loading, empty, failed, stale, and offline views remain distinct. Opening
cards only navigates and does not authorize or execute an action.

## 6. Pull requests, repositories, Circles, and Recent

- [x] Sync bounded real PR lists and identities from each Mac/account.
- [x] Show paired Macs, watched repositories, and phone-local repository
  visibility using real catalog data; support pairing and forgetting a Mac.
- [ ] Add any approved watched-repository and Circle edits through the owning
  Mac; current catalog settings are read-only apart from phone-local visibility.
- [x] Connect Circle display and filters to real Mac/account-scoped data;
  “All circles” remains the union of received complete Circle predicates.
- [ ] Show catalog/list truncation, including omitted whole Circles; do not
  imply the phone has every Mac entry when its bounded response is incomplete.
- [x] Connect the existing phone-local Recent behavior to real PR visits,
  with retention controls and explicit clearing.
- [x] Load PR descriptions, observed head, checks, permission checks, and
  requested-reviewer data, with freshness/unavailable states.
- [x] Show author, state, draft, requested reviewers, head/base branches,
  viewed commit, and scoped linked task/current private-review navigation.
  Disclose incomplete links and hold navigation scope fixed after selection.
- [x] Load paged discussion, selected changed-file patches, and requested
  review findings; do not replicate entire task investigations.
- [x] Wire starting a review and reading its current status and bounded result.
  The current projection covers the current open private review.
- [x] Wire explicit approve, merge, and close actions with fresh permissions,
  exact phone-visible head checks, durable receipts, and stale-state handling.
- [x] Distinguish merged, merge queued, automatic merge enabled, closed,
  approved, rejected, expired-unsent, and unknown outcomes in durable receipts
  and the phone outbox. Queue acceptance never claims the PR has merged.
- [x] Keep PR confirmation on its displayed commit, repository, and pairing;
  refuse stale/replaced context before enqueue and disable draft merges.
- [ ] Verify connected browsing, review execution, and confirmed PR mutations
  end to end with controlled fixtures and explicit action authorization.
- [x] Add explicit PR overview/section/patch refresh, visible-screen polling,
  and stale/unavailable explanations. A failed read does not claim deletion.
- [ ] Finish refresh/retry controls and connected-screen review elsewhere in
  the app, including accessibility and actual navigation/action interactions.

## 7. Voice — in progress

- [x] Implement supported on-device speech recognition,
  microphone/recognition permission handling, and clear unavailable states.
- [x] Put recognized text in a bounded per-Mac Assistant draft.
  Cancel/background/account changes stop capture and discard partials.
- [x] Send the accepted voice draft through the same immutable Assistant
  command outbox as typed text.
- [ ] Keep audio and partial transcription off CloudKit and out of persistent
  task history; test lifecycle and failure paths on a real iPhone.
- [ ] Add optional local spoken replies and their stop/play controls.

## 8. Complete retention and storage pressure handling

- [ ] Apply each retention policy when its data type enters real sync: latest
  results active + seven days; read/resolved notifications seven days; compact
  completed/closed cards 30 days; requested PR detail 24 hours.
- [x] Enforce the 100 MB requested-detail cache inside the total content cap,
  with a separate counter updated atomically with the account budget.
- [x] At 500 MB, evict expired data, then oldest reconstructible detail and
  completed copies; stop growth when safe eviction cannot admit a write.
- [x] Reserve 10 MB against ordinary projection growth for control traffic;
  preserve pending input, unresolved decisions, and uncertain receipts.
- [x] Keep settled receipts beyond replay expiry and for 30 days; retain
  uncertain outcomes until reconciliation.
- [ ] Propagate source deletion, retain deletion markers for 30 days, and
  rebuild stale clients before they can write or restore deleted content.
- [ ] Test stale-data cleanup across multiple Macs and interrupted deletion;
  mobile eviction must never delete the original Mac work.

The enforced cap measures app-owned content and accounting reserves. Apple's
storage overhead is outside that counter, so an exact iCloud-reported 1 GB
maximum cannot be guaranteed. The 750 MB admission cap supplies headroom.

## 9. Reconnect, notifications, and release verification

- [ ] Build the bounded cross-Mac notification/attention inbox for task results
  and pending decisions, including read/resolved state and source-Mac labels.
- [x] Bound metadata-only change scans and persist each page with pending
  request identifiers; reset invalid/expired cursors without losing pending work.
- [x] Continue backlog scans in yielded bounded rounds while inbox capacity
  remains, processing requests between rounds and stopping on failures.
- [x] Honor CloudKit retry delays across the helper and desktop host using
  monotonic clocks, while keeping local disable and revocation immediate.
- [x] Implement change subscriptions and push-driven refresh, including
  receive-only phone background handling and Mac wake recovery.
- [ ] Verify signed APNs delivery, cold/locked iPhone refresh, and actual Mac
  sleep/wake behavior; local subscription and lifecycle checks are insufficient.
- [ ] Test foreground/background transitions, Mac sleep/wake, network loss,
  iCloud sign-out/change, full storage, and service throttling.
- [ ] Finish end-to-end Assistant/task/approval/review/PR-action checks with
  controlled fixtures; real GitHub writes require direct user action.
- [ ] Review connected screens in light/dark modes, large text, VoiceOver,
  keyboard interactions, and permission/error states.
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
Whole-app accessibility, actual VoiceOver and keyboard interaction, physical
devices, and live delivery remain open; these fixtures prove no remote execution.

## Verified evidence so far

| Area | Last completed check |
| --- | --- |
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
| Native task follow-ups | All 67 model tests in 12 suites pass in the isolated committed checkout without pending recovery/runtime edits. This includes 8 follow-up tests covering task changes, revoked/replaced grants, lease renewal, and explicit draft review. The Work navigation UI case and SwiftFormat lint also pass; connected follow-up action/UI verification remains open. |
| Work-item detail and source-aware starts | The isolated affected backend modules pass 1,606 tests: Jira 118, app-work 929, and app 559, with zero failures/errors/skips; Checkstyle, license checks, and packaging pass. Desktop read transport passes 15 tests, scoped lint, and full TypeScript checking. The isolated native slice passes 69 shared tests, 74 model tests, the Work navigation UI case, both consumer builds, and SwiftFormat lint. Coverage includes changed source/revision, duplicate admission, recovery, and authorization after Jira credential preparation. Live phone/provider execution and connected detail-screen review remain open. |
| Connected PR details and durable outcomes | Shared Swift: 74 tests pass; native models: 91 tests pass, with focused confirmation/outcome reruns after final changes. Five UI cases pass, with one expected signed-only skip. App-hosted PR and request-outcome rendering checks pass and screenshots were inspected in light/dark and large text. iPhone and Mac-helper consumer builds pass. Coverage includes repository/pairing changes, scoped navigation, immutable queued outcomes, original-action validation, expiry, and uncertain delivery. Connected navigation taps, VoiceOver, and live mutations remain open. |
| Controlled backend execution | Five signed HTTP/SQLite integration scenarios pass: task start and follow-up complete through a deterministic provider; PR merge, queue, automatic merge, and close produce explicit receipts; exact-head private-review start reaches the provider. Duplicate requests do not repeat operations. Hosting ports and Git are isolated fixtures; this does not verify CloudKit delivery, completed review analysis, or real hosting writes. |
| PR workflow affected consumers | The isolated `core -amd verify` run passes all 17 affected modules: 6,450 tests reported, zero failures/errors, and one opt-in benchmark skipped. Checkstyle, license checks, and packaging pass. Desktop read/request/host transport: 44 tests pass; full TypeScript, scoped lint, and SwiftFormat pass. |
| Authorization after preparation | All 147 focused checks pass, followed by the isolated 17-module `core -amd verify`: 6,460 tests reported, zero failures/errors, and one opt-in benchmark skipped. Coverage includes revocation during provider lookup/rate-limit waits, denial during a merge fallback after a write attempt, unsent versus uncertain approval reservations, and pairing checks before free-text task persistence/initial-turn admission. Independent review found no actionable issues. |
| Current signed native products | The PR/outcome iPhone simulator app and native Mac helper build with the existing signing configuration. CloudKit Development and development APNs configuration are verified; the Mac helper signature/profile also verify. These products were used for the successful controlled task run below. |
| Signing and live service access | Signed Mac and simulator CloudKit checks pass; isolated backend pairing, signed status delivery, phone cache revocation, and cloud cleanup pass |
| Live command/read delivery | Actual phone Assistant request reaches the production desktop host classes in a Node harness and an isolated backend; duplicate is deduplicated, signed disabled-Assistant rejection is visible on phone, catalog/conversation reads reach backend, revocation clears phone data. Fixture cleanup restores the 8 KiB accounting-only baseline and stops the isolated backend. This did not run the host inside Electron or prove successful provider work. |
| Interrupted live task attempt and recovery | A separate actual Electron process, signed helper, and isolated backend paired with the signed simulator. No task was submitted. The helper reported CloudKit network-failure and network-unavailable errors until the fixture deadline. The owned processes exited and local authority was revoked. An independently reviewed recovery check verified the exact test grant, snapshot, and read interest against the existing Mac key and phone fingerprint. Atomic cleanup published revocation, the phone visibly cleared its connection, and the final scan returned to the 8 KiB accounting-only baseline. Two cleanup attempts failed before any write; read-only reconciliation and a later attempt completed cleanup. This does not verify successful task execution. |
| Interrupted fixture evidence | The updated local Spring fixture passes its full preflight and preserves the exact revoked state in a private file before disposable database cleanup. Both owned processes exit, and the archive survives the removal of application tables. Eleven host checks and focused file-permission/atomic-write checks also pass. This changes temporary verification tooling, not production behavior. |
| Successful signed task execution | The real simulator UI loads the catalog and submits the fixed task through CloudKit, the production host in Electron, and an isolated backend. The provider completes one turn; completed receipt, duplicate no-replay, task-detail publication, and the exact result text on the phone are verified. Revocation visibly clears the phone connection; cleanup and an independent full cloud scan restore the 8 KiB accounting-only baseline, and owned processes exit. Some controls required direct user taps because Simulator accessibility automation did not expose them reliably. |
| Live concurrent diagnostic writes | Three simultaneous probes fail closed on conflicting content; a following check confirms the 4 KiB accounting baseline is restored. Distinct-document multi-writer and failure-injection checks remain open. |
| Combined main integration: backend | The 17-module affected-consumer gate plus the final app rerun report 6,484 tests: 6,483 pass, one opt-in benchmark is skipped, and no failures/errors remain. Checkstyle, license, and packaging pass. Two test fixtures were adapted to main's current runtime API; production behavior was unchanged by those fixes. |
| Combined main integration: Apple | Shared Swift: 75 tests; native models: 96 tests; app-hosted rendering: 2 tests; UI: 11 pass and one expected signed-only skip. Unsigned iPhone Debug tests, Release simulator build, Mac-helper build, and 43 helper protocol cases pass, explicitly using `BYTEQUAY_CLOUDKIT_ENABLED=NO`. SwiftFormat 0.64.6 passes. Assistant light/dark and accessibility XXXL screenshots were inspected. |
| Combined main integration: desktop | All 107 unit tests, two Chromium settings interaction scenarios, and four helper build-script tests pass. Full TypeScript and changed-file ESLint pass. Desktop packaging and live CloudKit were not rerun for this integration. |
| Physical iPhone | App product builds; no physical-device run verified |

The earlier companion checks ran in isolated checkouts while the runtime work
was in progress. An earlier combined run hit approval/start, queue-restart, and
agent/CI failures; the isolated companion gates passed those functional tests.
Test counts above describe separate runs, some overlapping; they are not a total
of unique tests.

Combined integration logs are under `/private/tmp/bytequay-main-integration-*`.
The backend gate log records the initial fixture failure; `app-final.log`
records the corrected final application gate. The native result bundle is
`/private/tmp/bytequay-main-integration-tests`, with exported screenshots in
`/private/tmp/bytequay-main-integration-screens`. These local artifacts are not
live remote-execution evidence.

## Current next steps

1. Verify a successful Assistant conversation using the integrated build through
   the signed phone/CloudKit/Mac path, including replies, linked navigation, and
   approval/question interactions. The parallel Assistant UI is already integrated.
2. Exercise connected work-item screens, source-aware starts, task follow-ups,
   review/PR flows, and lost-response recovery. Establish safe ownership of the
   Mac identity and cloud records before each run; the normal helper shares its
   Mac Keychain identity. Preserve final revoked fixture state before removing
   its disposable database.
3. Exercise two Macs, finish deletion propagation and notification/reconnect
   behavior, and complete live storage-pressure/failure-injection checks.
4. Finish connected UI/accessibility review, optional spoken replies, app assets,
   physical-iPhone checks, and production/distribution setup.

Update this checklist when a feature or its verification changes. Do not mark
the companion complete merely because a connection probe, preview, or build passes.
