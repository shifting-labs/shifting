# iPhone UI implementation handoff

The native screens exist and the main Assistant/task and PR flows have live
verification. The visual implementation is unfinished. This work should bring
those functioning screens into line with the approved prototype while keeping
their behavior intact.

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

## Work boundaries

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

## Implementation order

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

Start with one finished vertical slice rather than a global styling replacement.
The earlier prototype uses compact grouped rows, restrained spacing and metadata,
a pill-shaped Mac selector, and deliberate action/composer placement. Current
generic stacked cards and default forms should not be treated as the final design.
Confirm exact choices against the latest artifact before implementing them.

Completion means the approved design is visibly implemented across the supported
screens, ordinary interactions still work, affected checks pass, and screenshots
show the result. Physical-device voice, physical-Mac/offline/background routing, and production
CloudKit verification remain separate functional checks.

## Integration update — 2026-11-10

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
