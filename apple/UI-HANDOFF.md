# iPhone UI implementation handoff

The presentation changes are integrated across PR browsing/details, Assistant,
Work/Inbox, and Settings. They preserve the existing remote actions and scope.
The main Assistant/task, PR, and foreground two-Mac flows have earlier controlled
live verification. The integrated build has passed eight signed Assistant/task
actions; its final stop request exposed the ended-reply outcome described in
[IMPLEMENTATION.md](IMPLEMENTATION.md). Current PR/two-Mac smoke, VoiceOver, and
physical-device checks remain open.

## Completed presentation slices

The design session inspected the rendered current artifact and supplied four
commits, applied in order:

| Source commit | Presentation |
| --- | --- |
| `b1ac751a1f` | PR search/category/filter chips, Recent groups, compact rows, detail tabs, and bottom actions |
| `e56a5a0782` | Assistant Today/Chats, scoped references, response layout, and composer |
| `075242ca41` | Work status groups, task/work-item detail, Inbox, and bottom composers |
| `151990493f` | Paired Macs, watched repository visibility sheets, Circles, Recent, storage, and voice settings |

Integration review found one functional regression: linked PR navigation owns
overview polling, but embedded Discussion and Files need their own queries.
Commit `0c553fabaf` separates those lifetimes and adds a hosted test that loads
both sections for the originating Mac without preloaded section data. The
earlier pairing-during-refresh fix remains intact.

The signed integration check also exposed toolbar overflow with long Mac names.
Commit `0aa268f2a7` bounds the visible name while preserving its full accessible
label, keeps Work actions visible, and replaces persistent “Waiting for Mac”
local-save labels with directions to check Request status. Four additional
hosted renders cover Work at 375/430 points, large-text dark mode, and compact
Assistant. This updated UI is installed in the signed test simulator.

Native navigation, menus, semantic text, and scrollable accessibility layouts
adapt the prototype to iOS. Review/Approve stack at accessibility sizes;
Assistant uses its existing accessibility composer sheet. Remote repository
watch/unwatch, Circle editing, task dictation, and additional provider/model
controls remain outside this presentation change; it adds no placeholder success.

## Integration verification

The combined app run passes 149 model tests, 10 connected rendering/regression
tests, and 17 UI tests. One signed-pairing test is intentionally skipped on the
dedicated unsigned simulator; no tests fail. SwiftFormat 0.64.6 passes all 22
changed Swift files. Source review found no further actionable regressions.

The original presentation evidence is in `/tmp/bytequay-iphone-ui-results`.
The combined result bundle is `/tmp/bytequay-iphone-ui-integration-tests.xcresult`,
with current captures and their test-to-file manifest in
`/tmp/bytequay-iphone-ui-integration-screens`. Light/dark, large text, keyboards,
PR sections/actions, task composers, Inbox, repository visibility, and Circles
were inspected. The run uses `CODE_SIGNING_ALLOWED=NO` and
`BYTEQUAY_CLOUDKIT_ENABLED=NO`; it does not verify live remote delivery.

Xcode returned success and exported the results despite its existing post-test
diagnostic warning about locating `simctl` through the global Command Line Tools
selection. Test execution used the explicit full-Xcode `DEVELOPER_DIR` override.

## Design reference

The latest user-supplied reference is
the Claude artifact.
Inspect its rendered screens and interactions before changing SwiftUI. No exact
export or revision of that artifact is currently pinned in this repository.
If it cannot be opened, ask for its current HTML export; do not claim a visual
match without seeing it.

The earlier Desktop file, `ByteQuay iPhone Prototype (standalone).html`, is a
useful style reference but predates the requested watched-repository settings,
Circles, and Recent PRs. Do not remove those implemented features to match the
older file. The current behavior contract is in `docs/design.md` and
`docs/architecture.md`.

## Design-session work boundaries

- Read `ByteQuay.md`, `CONTRIBUTING.md`, `apple/AGENTS.md`, and the Apple README
  before implementation. Follow the existing Swift development contract and
  Ice Cubes style reference already recorded there.
- Work on a separate `codex/iphone-ui-design` branch and worktree, such as
  `/tmp/bytequay-iphone-ui`. Do not change or commit files in the main checkout.
- Own SwiftUI presentation, local UI assets, and focused rendering/UI checks.
  Preserve live data bindings, Mac/account/repository scope, drafts, confirmations,
  request outcomes, accessibility, and all supported navigation.
- Leave backend services, CloudKit transport, shared sync contracts, signing,
  entitlements, and the main implementation checklist to the functional-work
  session. Report a needed cross-layer change instead of silently making it.
- Use an independent derived-data directory and a dedicated unsigned simulator.
  Do not operate the signed `iPhone 17 — iOS 26.5` simulator, existing live test
  hosts/helpers, normal desktop database, or iCloud account. Xcode UI tests are
  authorized on the dedicated UI simulator. Existing preview and connected-data
  rendering fixtures can exercise presentation without live cloud writes.
- Commit each coherent verified screen change. Do not merge or cherry-pick into
  main; return commit IDs, affected files, screenshots, and verification results
  for integration by the functional-work session.

## Completed implementation order

1. Inspect the latest prototype and compare it with the existing app. Record a
   short screen-by-screen gap list; distinguish observed design requirements
   from assumptions.
2. Match PR browsing first: header and Mac selector, search and filters,
   Recent/Circles, compact rows, status/check metadata, and navigation.
3. Match PR details, sections, and action placement. Make pre-send refusals and
   returned outcomes visible without changing command authorization or deadlines.
4. Apply the same visual language to Assistant/composer, Work/task details and
   Inbox, then Macs/watched repositories/Circles and the other Settings screens.
5. Check connected fixture screens in light and dark appearance, large text,
   keyboard-open layouts, and scrolling/navigation. Inspect actual renders;
   a build alone is not visual verification.

The implementation uses compact grouped rows, restrained spacing and metadata,
a pill-shaped Mac selector, and deliberate action/composer placement. Future
presentation changes should confirm exact choices against the current artifact.

Completion means the approved design is visibly implemented across the supported
screens, ordinary interactions still work, affected checks pass, and screenshots
show the result. Physical-device voice, physical-Mac/offline/background routing, and production
CloudKit verification remain separate functional checks.

## Preserved functional integration

Main commit `87135108e4` fixes adding another Mac during a slow status refresh.
Preserve its `CompanionSyncService` refresh ownership and the two functional
`PairingView` changes: Request pairing and Retry same request no longer disable
while `sync.isRefreshing`; the refresh button still does. Rebase or retain those
predicates when integrating presentation changes. Fourteen service tests and the
consumer build passed; this commit does not change layout.

Foreground multi-Mac Inbox verification now passed with two isolated Mac
identities. Both results, Mac/All/Unread filters, original-task navigation, and
one completed decision per Mac were observed. Physical two-Mac and background
checks remain separate.
