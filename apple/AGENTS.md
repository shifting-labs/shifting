# Shifting Apple development contract

Read the repository's `Shifting.md`, `CONTRIBUTING.md`, and `AGENTS.md` first.
The product and trust boundaries in `docs/design.md` and `docs/architecture.md`
also apply here.

## Reference

Use [Ice Cubes](https://github.com/Dimillian/IceCubesApp/tree/98098b9c4b5928f89f338203193c2bf40ab7f38c)
as the Swift style and development reference. Its
[contributor guidance](https://github.com/Dimillian/IceCubesApp/blob/98098b9c4b5928f89f338203193c2bf40ab7f38c/CLAUDE.md)
describes the conventions for new SwiftUI code; its older README also describes
legacy MVVM code. Follow the new-code guidance. Its
[formatter configuration](https://github.com/Dimillian/IceCubesApp/blob/98098b9c4b5928f89f338203193c2bf40ab7f38c/.swiftformat)
uses SwiftFormat with two-space indentation.

This is a reference for conventions, not an upstream code dependency. Write
Shifting's implementation independently. Do not copy its application code,
assets, dependencies, or project configuration.

## Swift and SwiftUI

- Use SwiftFormat with `apple/.swiftformat`. Use `UpperCamelCase` for types and
  `lowerCamelCase` for members. Prefer immutable structs and explicit enums for
  domain values, including loading, delivery, and error states.
- Keep view-local state in `@State`; pass editable state with `@Binding`.
  Share state only when several views need it, through `@Observable` services
  supplied with `@Environment`. Do not introduce a ViewModel for each screen.
- Compose small SwiftUI views organized by feature. Extract a component when
  it has an actual second consumer or makes a complex view easier to read.
- Use `async`/`await` and view-lifetime `.task` work. Handle failure and
  cancellation explicitly. Keep UI mutations on `@MainActor`; isolate mutable
  transport state with actors. Use Swift 6 checking and `Sendable` values at
  concurrency boundaries rather than silencing diagnostics.
- Keep network, persistence, and command execution out of view bodies. Model
  and policy tests must run without launching the UI or connecting to iCloud.
- Use native controls, semantic fonts, localized user-facing strings, and
  accessibility labels. Preview meaningful empty, loaded, error, offline,
  dark-mode, and large-text states using deterministic sample data.

## Shifting boundaries

- Keep the iPhone app and native Mac transport as separate targets. Share only
  their real common contracts and sync behavior in local Swift packages.
- The Mac backend owns task execution, credentials, repositories, admission,
  and durable receipts. It hands hosting and Jira tokens to a phone only when
  the user asks, sealed to that request's one-time key. The phone cannot call arbitrary backend URLs or run
  shell commands. Swift transport does not duplicate the agent engine.
- Carry the originating Mac identity on references and commands. Changing a
  filter or selected Mac cannot redirect existing work. A last-contact time
  is not proof of current reachability.
- Treat CloudKit records as untrusted input. Validate versions, identity,
  bounds, revisions, and expiry before use. Validation is not pairing authority.
- Keep local-unsent, cloud-submitted, Mac-accepted, and terminal/uncertain
  outcomes distinct. Never infer execution from a successful cloud save.
- PR writes retain the head/revision the phone showed, plus the original
  request ID and policy-bounded expiry. Test stale revisions and unknown
  outcomes; retrying delivery must not blindly repeat an external operation.
- Keep iCloud use small through per-record size caps, expiry, and count caps;
  there is no account-wide byte counter. Preserve pending decisions and
  uncertain receipts during cleanup until their hard lifetime ends.
- A task's turns sync bounded, as its conversation draws them: each turn's
  request, final message, changed files and step count, and a running or failed
  turn's newest step titles, with earlier turns paged in on request. This app
  reads no step's output, diff or lines; the Mac still answers those reads for
  builds whose steps open. A turn's file diffs are read only when the user opens
  them, cut as drawn, never synced ahead. Do not sync recordings or whole
  provider output.
  Keep the phone's Recent browsing history local unless the product explicitly
  changes that policy. Fixture content uses generic repositories and people.

## Verification and handoff

- Format changed Swift files and run SwiftFormat in lint mode before handoff.
  Keep the formatter version explicit in the local build instructions.
- Run the affected package tests and build their consumers. Add focused tests
  for routing, malformed records, expiry, concurrency, and storage behavior;
  test user-visible outcomes rather than private implementation details.
- Build iOS changes with `xcodebuild` for an available iPhone simulator. Inspect
  the changed screens against the approved prototype, including large text and
  dark mode. Use previews for quick iteration, not as a substitute for the app.
- Test signing, account changes, CloudKit delivery, and background/reconnect
  behavior on signed devices before describing remote control as working.
- Missing Xcode, signing, or devices must be reported as a verification limit;
  package tests do not establish that the iOS app builds or CloudKit works.
- Keep production success states separate from preview fixtures. Unimplemented
  actions must not report successful pairing, sync, or remote execution.
- Keep changes focused and preserve Shifting's existing desktop checks. Do not
  introduce additional architecture or libraries merely because Ice Cubes uses
  them. Keep implementation plans out of `docs/`.
