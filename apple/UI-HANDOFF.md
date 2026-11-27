# iPhone UI implementation handoff

The approved rendered design
is the presentation source of truth. Inspect it before changing the UI; the older
Desktop HTML predates watched-repository settings, Circles, and Recent. Do not
use the earlier native-layout adaptation as the visual reference.

## Presentation implementation

The current refactor measures the rendered phone at 402 × 874 points. Shared
colors, typography, outlines, corner radii, spacing, headers, and the floating
tab bar follow that reference. The design's outline icons are bundled as local
template assets with their upstream license in `Shifting/DesignIcons-LICENSE.txt`.
Text scales with Dynamic Type; accessibility layouts keep controls reachable
with the keyboard visible.

- PR browsing uses the measured search field, category/filter chips, Recent
  groups, compact rows, and source labels. Details use the custom Back header,
  section tabs, fact rows, and two-button Review/Approve capsule. Other supported
  actions remain in More; confirmations and returned outcomes remain intact.
- Assistant opens on Needs you, Running, Results, and Chats. Conversations have
  the reference message layout and composer. Home's Mac scope filters the feed;
  the separate To selector chooses a new message's destination. An opened
  conversation and its draft retain their original Mac.
- Work uses Tasks/Work items, state groups, compact rows, detail cards, and
  bottom composers. Inbox, request status, and existing filters remain reachable
  from the options menu. Editor identity and unsent task guidance are preserved.
- Settings uses the measured groups and rows for Macs, watched repositories,
  Circles, Recent, storage, voice, and account access. Repository and Circle
  buttons open existing scoped PR views. Explicitly browsing a hidden repository
  does not change its saved visibility or reveal another hidden repository.

The app continues to display real availability, freshness, request state, and
source scope. Preview and connected test fixtures use generic sample data.
`--ui-design-capture` hides only their fixture banner in DEBUG builds for
geometry comparisons; normal preview keeps its label and Exit control.

## Boundaries and remaining design differences

The refactor changes presentation, assets, and one local PR visibility query.
It does not change backend services, CloudKit transport, signing, entitlements,
or shared sync contracts. The existing linked-PR section polling, source
checkpoints, pairing refresh ownership, and six-digit pairing remain intact.

Some prototype controls have no existing functional contract: remote repository
watch/unwatch and fork consent, Circle editing, task dictation, extra provider
or delivery-mode controls, automatic reading of replies, and per-device/per-kind
cloud storage breakdown and removal. These are not represented as working
controls. Existing manual voice controls and available storage information stay
usable. Adding those capabilities requires a separately scoped functional
change; a visual refactor must not invent their data or success states.

Sample content and counts differ from the prototype. iOS draws its own status
bar and keyboard. Accessibility sizes use scrolling and, for Assistant, the
existing dedicated composer sheet. These differences should not be described
as a pixel-identical implementation of every prototype state.

## Verification evidence

Use the dedicated unsigned `Shifting iPhone Design UI` simulator
(`SIMULATOR-UDID`) and the independent derived-data directory
`/tmp/shifting-iphone-ui-exact-build`. Builds use `CODE_SIGNING_ALLOWED=NO` and
`SHIFTING_CLOUDKIT_ENABLED=NO`, with the full Xcode `DEVELOPER_DIR` override.
Never operate the existing signed iPhone 17 simulator or live hosts for this
presentation work.

The original refactor checks cover 174 model tests, 12 connected rendering checks, and
20 UI tests, with the signed-pairing test skipped in the unsigned build. The
full run and focused follow-ups are retained separately; the initial Assistant
capture startup assertion was corrected and its light/dark keyboard test passed
on rerun. SwiftFormat passes all 32 changed Swift files.

Rendered reference captures and DOM measurements are in
`/tmp/shifting-design-reference`. App screenshots and test bundles are exported
under `/tmp/shifting-iphone-ui-exact-*`. The screenshot comparison is
`/tmp/shifting-iphone-ui-design-evidence/index.html`, with test provenance in its
capture manifest and verification report. Verify light/dark appearance, default and
accessibility text, keyboard layouts, scrolling, Back navigation, source scope,
and local preference persistence. A successful build alone is not visual
verification. The obsolete long-invitation test skipped in that run is now
replaced by six-digit input coverage: 24 model tests, one hosted light/dark
large-text render, and one unsigned pairing UI test pass without skips in the
selected run. Results are in `/tmp/shifting-finish-pairing-ui-tests.xcresult`.
The [implementation checklist](IMPLEMENTATION.md) records the subsequent signed
physical-phone installation and Assistant reply; physical playback and unsent dictation also pass with user confirmation.
Background delivery remains a separate check. The subsequent dense-home fix previews two
completed Results with Show all / Show fewer so Chats stays reachable. Two UI
tests cover 17 results, chat navigation, and expansion/collapse in light/default
and dark accessibility text. Reference loading/error screens now use the same
detail header and background as loaded content, with no duplicate native Back
button. These scoped render and UI checks are recorded in the implementation
checklist.

## Contribution workflow

Read `Shifting.md`, `CONTRIBUTING.md`, `apple/AGENTS.md`, and the Apple README.
Work in `/tmp/shifting-iphone-ui` on a separate `codex/` branch, preserving all
existing functionality and bindings. Format changed Swift with the pinned
SwiftFormat configuration, run affected checks, inspect actual screenshots,
and commit each coherent verified change. Return commit IDs and evidence.
Integration into main requires an explicit user instruction; this design
revision has that instruction. Preserve unrelated working-tree changes.
