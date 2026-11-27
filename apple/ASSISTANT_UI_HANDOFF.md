# Assistant UI integration handoff

This records the original isolated Assistant branch and its source commit IDs.
The integration retains the parallel PR work and main's runtime changes; see
[the implementation checklist](IMPLEMENTATION.md) for combined verification.

This branch starts at `371a52d00c` and is intended for integration by the main
agent. It does not change PR detail screens, PR mutation outcome handling,
signing, provisioning, CloudKit configuration, or agent execution.

## Implemented behavior

- Assistant Today reads the Mac's stored agenda and current notices. Each
  response contains at most 20 agenda items and 20 attention cards, with the
  existing serialized read budget and explicit truncation.
- Recent conversations retain the 50-message ceiling and seven-day source
  inactivity policy. Stored lists, draft/rule proposals, action receipts,
  reports, and failures now have structured presentation.
- Task, work-item, and scoped PR references use existing detail destinations.
  Navigation keeps the signed read's original Mac, phone, pairing grant, keys,
  account, workspace, and hosting identity. Replacement pairings invalidate
  prior read attempts; lease renewal does not change their origin.
- Loading, successful empty, unavailable, refresh failure, cached/stale, and
  unverified-connection states stay distinct. Failed refreshes retain received
  cards. Last contact does not imply that a Mac is online.
- At accessibility text sizes, a compact message button opens a scrollable
  composer sheet bound to the original Mac; regular sizes keep the inline
  composer. Conversation controls stack to remain readable.
- Opening a card only navigates. Proposal creation and rule saving remain on
  the Mac; existing task and PR controls retain their normal authority checks.

## Shared integration points

- `ReadQuery.assistantToday` adds one parameterless signed read and fixed
  `/agent/companion/assistant/today` route. The helper's generic signed-read
  transport needs no source change.
- `CompanionReadContract.Message` adds bounded references, proposal, result,
  and report display fields. `readTransport.ts` selects and validates them
  through the Assistant-specific parser.
- `AssistantService.displayRows` exposes its existing authoritative row
  resolver for a bounded list, without reading full conversation history.
- `ReadData` decodes Today and structured messages. `ReadViewState.sourceGrant`
  retains provenance and `CompanionReadService` resets mismatched read attempts.
- The shared Mac selector uses an icon at accessibility text sizes, with its
  complete spoken label and a 44-point target, so Assistant navigation remains
  reachable.
- Debug-only fixture hooks in `CompanionAppDelegate` and `ByteQuayApp` exercise
  real signature validation, read decoding, and production screens against an
  in-memory cloud. They show a persistent fixture/no-remote-execution label.

The companion PR work overlaps `CompanionReadData.swift`,
`CompanionReadContract.java`, and `frontend/src/companion/readTransport.ts`
(and its tests). The integration retains both sets of fields and cases. The
isolated Assistant checks below did not verify the other agent's PR work.

## Known limits

- Desktop PR list references containing only repository and number do not
  establish a hosting account. Their mobile links are omitted with truncation
  disclosed. Scoped Today/reply/receipt PR references remain available.
- Draft work-item IDs can be allocated before a work item exists. A link is
  offered only when the Mac can resolve the actual item. No creation command
  was added.
- Rule file content stays on the Mac. The phone shows the proposal's stored
  reason and a Mac-only explanation.
- Successful signed Assistant/provider execution, physical-iPhone behavior,
  and live CloudKit delivery of these new projections remain unverified.
- The broader cross-Mac notification inbox with read/resolved state, current
  task-goal projections, and PR detail/outcome work remain separate.

## Integrated IMPLEMENTATION.md updates

Section 5 marks bounded Assistant Today/cards, proposals, linked references,
and action-result presentation complete, with the above source limitations
noted. Successful end-to-end Assistant/task execution remains unchecked.

Section 9 records Assistant-only light/dark and large-text screen review on an
unsigned simulator using in-memory signed records. Whole-app accessibility,
actual VoiceOver interaction, keyboard, physical-device, and live-delivery
checks remain open. Fixture verification stays separate from the earlier
signed CloudKit evidence.

## Verification

- SwiftFormat 0.64.6: all Apple sources pass lint.
- ByteQuaySync: 74 package tests pass.
- Desktop transport: 41 focused tests pass; scoped ESLint and full TypeScript
  checking pass.
- Native helper: unsigned consumer build and all 43 protocol checks pass.
- iPhone: unsigned Debug test build and Release simulator build pass.
- Native read/model behavior: 88 tests pass, including original-grant retention,
  replacement-grant invalidation, malformed scopes, bounds, and structured
  proposal/result decoding.

All unsigned native commands explicitly set `BYTEQUAY_CLOUDKIT_ENABLED=NO`.
The dedicated simulator is `ByteQuay Assistant UI`
(`SIMULATOR-UDID`); the shared signed simulator was not used.
The backend uses an isolated Maven repository to avoid other worktrees' installs.

- Backend affected-consumer gate: app-work 929 and final app 572 tests pass
  (1,501 total), with no failures, errors, or skips. Checkstyle, license, and
  packaging checks pass. The initial sandbox-only loopback failures were
  resolved by allowing the existing local HTTP fixtures to bind.

- Full native UI regression suite: 12 cases, 11 pass and one expected skip
  for signed-only pairing input; zero failures. All six new Assistant cases
  pass. Both focused conversation cases also pass after the final adaptive
  result-row and composer-sheet changes; these are reruns, not additional
  unique tests.

The UI suite covers light/actual dark appearance, accessibility XXXL text,
proposal and action-result presentation, task/work-item navigation, loading,
empty, stale, offline, failure, and the existing preview/navigation controls.
The composer remains bound to its Mac when opened as a large-text sheet.

## Commit file inventory

Projection/contracts commit: `aa4dba8ab004b5914f5a74699a2fba2c16098133`.


- `apple/ByteQuay/Model/AssistantReference.swift`
- `apple/ByteQuay/Model/CompanionAssistantReadData.swift`
- `apple/ByteQuay/Model/CompanionReadData.swift`
- `apple/ByteQuay/Model/CompanionReadService.swift`
- `apple/ByteQuayTests/AssistantPresentationTests.swift`
- `apple/ByteQuayTests/CompanionReadServiceTests.swift`
- `apple/Packages/ByteQuaySync/Sources/ByteQuaySync/ReadQuery.swift`
- `apple/Packages/ByteQuaySync/Tests/ByteQuaySyncTests/ReadSyncTests.swift`
- `backend/app-work/src/main/java/io/github/shiftinglabs/shifting/app/assistant/AssistantService.java`
- `backend/app/src/main/java/io/github/shiftinglabs/shifting/app/companion/CompanionAssistantContract.java`
- `backend/app/src/main/java/io/github/shiftinglabs/shifting/app/companion/CompanionAssistantController.java`
- `backend/app/src/main/java/io/github/shiftinglabs/shifting/app/companion/CompanionAssistantPresentation.java`
- `backend/app/src/main/java/io/github/shiftinglabs/shifting/app/companion/CompanionAssistantReader.java`
- `backend/app/src/main/java/io/github/shiftinglabs/shifting/app/companion/CompanionAssistantReferences.java`
- `backend/app/src/main/java/io/github/shiftinglabs/shifting/app/companion/CompanionConversationReader.java`
- `backend/app/src/main/java/io/github/shiftinglabs/shifting/app/companion/CompanionReadContract.java`
- `backend/app/src/test/java/io/github/shiftinglabs/shifting/app/companion/TestCompanionAssistantPresentation.java`
- `backend/app/src/test/java/io/github/shiftinglabs/shifting/app/companion/TestCompanionAssistantReader.java`
- `backend/app/src/test/java/io/github/shiftinglabs/shifting/app/companion/TestCompanionAssistantReferences.java`
- `backend/app/src/test/java/io/github/shiftinglabs/shifting/app/companion/TestCompanionConversationReader.java`
- `frontend/src/companion/assistantReadTransport.test.ts`
- `frontend/src/companion/assistantReadTransport.ts`
- `frontend/src/companion/readTransport.test.ts`
- `frontend/src/companion/readTransport.ts`

UI/presentation step (the second commit in this branch):

- `apple/ASSISTANT_UI_HANDOFF.md`
- `apple/ByteQuay/Assistant/AssistantView.swift`
- `apple/ByteQuay/Assistant/AssistantTodayView.swift`
- `apple/ByteQuay/Assistant/AssistantMessageView.swift`
- `apple/ByteQuay/Assistant/AssistantReferenceView.swift`
- `apple/ByteQuay/Assistant/AssistantUIFixture.swift`
- `apple/ByteQuay/ByteQuayApp.swift`
- `apple/ByteQuay/CompanionAppDelegate.swift`
- `apple/ByteQuay/Shared/CompanionStyle.swift`
- `apple/ByteQuayUITests/AssistantUITests.swift`

## Local verification evidence

All screenshots are from the dedicated unsigned simulator and visibly identify
fixture content. No capture establishes live remote execution.

- [Light Today](/private/tmp/bytequay-assistant-ui-evidence/light-today.png)
- [Dark Today, accessibility XXXL](/private/tmp/bytequay-assistant-ui-evidence/dark-today-large.png)
- [Dark proposal, accessibility XXXL](/private/tmp/bytequay-assistant-ui-evidence/dark-proposal-large.png)
- [Dark result, accessibility XXXL](/private/tmp/bytequay-assistant-ui-evidence/dark-result-large.png)
- [Dark composer, accessibility XXXL](/private/tmp/bytequay-assistant-ui-evidence/dark-composer-large.png)
- [Offline cached cards](/private/tmp/bytequay-assistant-ui-evidence/offline.png)

The final regression result bundle is
`/private/tmp/bytequay-assistant-final-tests`; the final focused conversation
layout log is `/private/tmp/bytequay-assistant-layout-final.log`. Backend logs
are `/private/tmp/bytequay-assistant-verify-unrestricted.log` and
`/private/tmp/bytequay-assistant-final-app.log`.
