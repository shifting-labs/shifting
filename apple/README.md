# Apple development

Read [AGENTS.md](AGENTS.md) for the Swift conventions and the pinned Ice Cubes
reference. The Apple code follows the repository's existing
[companion architecture](../docs/architecture.md#ios-companion).
Track completed work and remaining features in the
[implementation checklist](IMPLEMENTATION.md).

## Tools

- Swift 6.1 or newer for `ShiftingSync`, which pins Apple Swift Crypto 4.5.2
  for its six-digit pairing exchange.
- SwiftFormat **0.64.6** for formatting; `swiftformat` and Apple's
  `swift-format` are different tools.
- Xcode 16.3 or newer with an iOS SDK and simulator runtime for iPhone builds and UI
  verification. Command Line Tools alone cannot perform those checks.
- Apple signing and a configured CloudKit container for device sync tests.
  Keep personal signing settings outside tracked files.

## iPhone app

Open `apple/Shifting.xcodeproj`, select the **Shifting** scheme and an iPhone
simulator, and run. The target supports iOS 17 and later. Xcode automatically
includes source files under `apple/Shifting` and tests under
`apple/ShiftingTests` and `apple/ShiftingUITests`; no project generator is needed.
The app icon is [a black-and-gray Shifting logo](../assets/logo-iphone.svg),
exported as an opaque 1024-pixel image with a full background so iOS applies
its own icon mask.

Pages that use the Slate design system take their colors and type from
`Shifting/Design/Slate.swift` and their components from `SlateViews.swift`.
`Shifting/Fonts` holds unchanged Geist and Geist Mono files from the official
[Geist 1.9.2 release](https://github.com/vercel/geist-font/releases/tag/v1.9.2),
with their SIL Open Font License. A new face also needs an entry under
`UIAppFonts` in `Config/iPhoneInfo.plist`.

The app begins unpaired. Its explicit sample preview is for inspecting the
native screens. Signed builds support Mac-approved pairing, bounded current
task status, remote commands, and requested Assistant/work/PR views. The checklist
distinguishes implemented features from completed end-to-end and physical-device
checks. The separate connection check uses a synthetic
record; that diagnostic alone does not establish pairing or remote execution.

In an Assistant conversation, **Play** reads a reply aloud using the iPhone's
local speech synthesis; tapping it again stops playback. VoiceOver labels these
controls **Play reply** and **Stop playback**. With **Settings → Voice → Read
replies aloud** on, a reply to a message sent from that screen plays when it
finishes. Leaving the conversation or backgrounding the app stops playback. No
audio file is created, uploaded, or added to task history.

Every composer and card field has a round hold-to-talk button. Holding it for a
moment asks for dictation permissions the first time, and records from the next
hold on; on-device recognition turns the speech into text. Releasing sends that text after 3
seconds unless **✕**, **Edit**, or **Send now** is tapped first; sliding away
before releasing discards it, and so does leaving the page, or putting the app
in the background, before it is sent. **Settings → Voice** sets 3 or 5 seconds or
**Review before sending**, which waits for **Send** instead. If the field
already has words, the new ones go after them instead, with no countdown, and
nothing is sent until **Send**, **Answer** or **Start** is tapped. A task's page
and a pull request's agent sheet still send spoken words on their own and keep
the typed ones. With VoiceOver, a
double-tap starts a clip and another double-tap ends it, followed by the same
countdown. Recordings and partial transcripts are never stored or uploaded.
Playback and dictation stop each other. Simulator checks cover cancellation and
controls in light mode and large-text dark mode; real microphone/speaker output,
audio routes, interruptions, and available language assets still require a
physical iPhone check.

From the repository root, compile the app and its tests without signing:

```sh
export DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer
xcodebuild build-for-testing \
  -project apple/Shifting.xcodeproj -scheme Shifting \
  -configuration Debug -destination 'generic/platform=iOS Simulator' \
  -derivedDataPath /tmp/shifting-iphone-build \
  CODE_SIGNING_ALLOWED=NO SHIFTING_CLOUDKIT_ENABLED=NO
```

To execute tests, select an installed iPhone from `xcrun simctl list devices
available` and substitute its ID below:

```sh
xcodebuild test \
  -project apple/Shifting.xcodeproj -scheme Shifting \
  -destination 'platform=iOS Simulator,id=<simulator-id>' \
  -derivedDataPath /tmp/shifting-iphone-build \
  CODE_SIGNING_ALLOWED=NO SHIFTING_CLOUDKIT_ENABLED=NO
```

The UI tests take hours one after another. After `build-for-testing`, run them
on four clones of that iPhone at once; Xcode makes the clones and deletes them
afterwards, and gives each one whole test classes:

```sh
xcodebuild test-without-building \
  -project apple/Shifting.xcodeproj -scheme Shifting \
  -destination 'platform=iOS Simulator,id=<simulator-id>' \
  -derivedDataPath /tmp/shifting-iphone-build \
  -only-testing:ShiftingUITests \
  -parallel-testing-enabled YES -parallel-testing-worker-count 4 \
  CODE_SIGNING_ALLOWED=NO SHIFTING_CLOUDKIT_ENABLED=NO
```

On GitHub, the Apple workflow splits the iPhone tests into the jobs listed in
`.github/iphone-test-jobs.json`, and each job builds the app and tests. A pull
request runs the jobs whose `paths` or test classes match a file it changes,
with the unit tests added to them. A file no job names, such as one in `Design` or
`Model`, the shared test waits, or the workflow itself, runs every job; files
under `skip`, such as the Mac helper and Markdown, run none. Every job runs
nightly on `main`, and **Run workflow** with an empty **only** runs them all
before a release. A new test class runs in the job that lists no classes.
A test that fails runs once more, and passes if that run does; the job then
names it as a **Flaky iPhone test** warning on the pull request's checks, to be
fixed. A test still running after 40 minutes fails as hung.

The `DEVELOPER_DIR` override selects full Xcode without changing the machine's
global Command Line Tools setting. Install an iOS simulator runtime through
Xcode's component settings; Xcode also uses it to resolve the simulator build
destination before compiling.

For a physical-device build, put `DEVELOPMENT_TEAM = <your-team-id>` in the
ignored `apple/Local.xcconfig`. Device provisioning and CloudKit configuration
remain separate from simulator verification.

## Install on a personal iPhone

1. Connect the iPhone by USB, unlock it, and accept **Trust This Computer**.
   In iPhone **Settings → Privacy & Security → Developer Mode**, enable the
   setting, restart, and confirm **Turn On** after unlocking.
2. Open `apple/Shifting.xcodeproj` in Xcode, select the **Shifting** scheme and
   the connected iPhone, then run. Use the configured development team and
   automatic signing. Xcode must register this phone and obtain a profile that
   includes it; a generic device build may reuse a profile for other devices.
3. Use the same iCloud account on the iPhone and the Mac. This development build
   uses the Development CloudKit environment, so use the matching signed Debug
   Mac helper below.
4. Start the desktop with `./dev.sh`. With `DEVELOPMENT_TEAM` in
   `apple/Local.xcconfig`, it builds this signed Debug helper itself; otherwise
   set `SHIFTING_COMPANION_HELPER_APP` to a complete signed helper app. Restart an
   older desktop session after its tasks finish so it loads the current backend
   and helper.
5. On the Mac, open **Settings → Personal → iPhone access**, enable access, and
   create a six-digit code. On the phone, open **Settings → Pair a Mac** and
   type the code on the keypad; if several Macs show codes, pick this one.
   Approve the Shifting popup on the Mac. Repeat once for each Mac; later
   connections need no code.
6. Allow notifications when the phone asks, so a Mac's decisions, results, and
   stopped tasks reach it. Then open **Settings → GitHub** or **GitLab** and
   sign in with a token that can write pull requests, as the account the Mac
   uses.

Keep the installed app when updating: build and run the same bundle identifier
on the same phone to preserve its local pairing and drafts. The development
profile expires; rebuild with current signing when Xcode reports that it needs
renewal. TestFlight and Production CloudKit require separate distribution setup.

## Publish to the App Store

Store users get the iPhone app from the App Store and the Mac helper inside
each signed Shifting release (see `scripts/macos-release.md`). Both use the
Production iCloud environment; Debug builds stay on Development.

1. In App Store Connect, create the app with bundle ID `io.github.shifting-labs.shifting.iphone`
   and fill it from [`AppStore/listing.md`](AppStore/listing.md): store text,
   review notes, App Privacy (**Data Not Collected**), and the screenshots.
2. Sign manually, like the Mac releases. In the Apple Developer account,
   create an **Apple Distribution** certificate and an **App Store Connect**
   profile for `io.github.shifting-labs.shifting.iphone`. Store the
   certificate as a password-protected `.p12` in the secrets
   `APPLE_DISTRIBUTION_P12_BASE64` and `APPLE_DISTRIBUTION_P12_PASSWORD`, and
   the profile in `IPHONE_APP_STORE_PROFILE_BASE64`. The upload reuses the Mac
   release workflow's **Developer**-role team key (`APPLE_API_KEY_P8`,
   `APPLE_API_KEY_ID`, `APPLE_API_ISSUER`), which can upload builds and
   nothing more, and its `APPLE_TEAM_ID`. Renew the certificate and profile
   yearly.
3. Deploy the Development CloudKit schema to Production before the first
   upload. Production can only gain fields, never lose them. Production needs
   these indexes, which Development already answers:
   - `kind` queryable on `ShiftingDocument`, for the pair screen and the
     cleanup of views from an older source;
   - `expiresAt` queryable and sortable on `ShiftingDocument`,
     `ShiftingAlert`, `ShiftingPresence` and `ShiftingConnectionProbe`, for the
     expired-copy cleanup.
4. Run **iPhone release → Run workflow** with a version such as `1.0.0`. It
   archives the Release build with that certificate and profile and uploads
   it; the build number is the run number. Test it in TestFlight, then submit it for review.

## Mac connection helper

The **ShiftingMacHelper** scheme builds a sandboxed macOS 14+ app-like helper
with no window. It has a stable random installation ID and a P-256 signing key
in the device Keychain. Electron owns its lifetime and talks to it over bounded
stdin/stdout frames; the backend session secret never enters the helper.

In the desktop app, **Settings → Personal → iPhone access** enables publication
for this Mac. Create a six-digit code, choose the Mac on the phone, and enter
the code. A native Shifting popup names the requesting iPhone and this Mac;
approve it once to connect. The popup appears even outside Settings. **Not now**
leaves the pending request in Settings until it expires. Pair each additional
Mac separately; completed pairings reconnect without another code. Fingerprints are
available under **Connection details** for troubleshooting; users do not need
to compare them during setup. The backend stores authority locally; a cloud
record cannot approve a phone. Disable or revoke withdraws local authority immediately and
retries cloud cleanup if offline. Task views carry their Mac and freshness.

On iPhone, the Assistant page gathers decisions and results from every paired
Mac; with two or more Macs each card names its source Mac, and **Tasks** in
**Work** lists them by state. A saved card does not establish that its Mac is
online. Notifications name only the Mac and the kind, such as "Travel Mac ·
Approval"; **Settings → Notifications** chooses decisions, results, and stopped
tasks. The push never carries result bodies or approval/question contents: on
an unlocked phone the notification service extension reads the verdict from
the Mac's signed snapshot in the private zone, checked against the Mac's key,
and a locked phone, which can't open the keys file, keeps "‹Mac› · ‹kind›". Live multi-Mac and physical
notification checks are tracked in the checklist.

To develop with CloudKit enabled, set `DEVELOPMENT_TEAM` in
`apple/Local.xcconfig`; the desktop's build then signs the helper for that team
with CloudKit on. Alternatively, build the signed helper as described below and
launch the desktop with `SHIFTING_COMPANION_HELPER_APP` set to the absolute path
of that `.app`; Forge copies the complete bundle and embedded profile without
re-signing it. Without a team, a local build uses an unsigned, CloudKit-disabled
helper. Development profiles are not accepted as release distribution signing.

To compile and test its local protocol without signing or contacting CloudKit:

```sh
xcodebuild build \
  -project apple/Shifting.xcodeproj -scheme ShiftingMacHelper \
  -configuration Debug -destination 'platform=macOS' \
  -derivedDataPath /tmp/shifting-mac-helper-build \
  CODE_SIGNING_ALLOWED=NO SHIFTING_CLOUDKIT_ENABLED=NO
python3 apple/Config/verify-helper-protocol.py \
  /tmp/shifting-mac-helper-build/Build/Products/Debug/ShiftingMacHelper.app
```

Its six-digit pairing session is in `ShiftingSync`, whose tests cover it.

The helper accepts one JSON object per stdin line, at most 512 KiB before the
newline. Control requests additionally have a 64 KiB limit:

```json
{"id":"00000000-0000-4000-8000-000000000001","operation":"checkConnection"}
```

Each complete request receives one JSON response line. A successful check
has `status: "ok"`, the request `id`, and `check` containing
`verifiedAt` (Unix milliseconds) and `roundTripMilliseconds`.
That status verifies this client's synthetic CloudKit round trip only.
Failures use `error` or `unavailable` with a fixed safe message, or
`invalidRequest` / `requestTooLarge` for rejected input. Oversized lines are
discarded through the next newline without buffering their contents. EOF exits;
an incomplete final line is rejected. No request supplies a URL, shell command,
local path, or credential. Other allowlisted operations are `identity`
(`payload.macName`), `createInvitation` (`payload.state`), and `synchronize`
(`payload.state`, optionally `payload.snapshot`). The typed local authority
comes from the authenticated backend. The helper validates its account and
device key before signing grants or status snapshots, and verifies a claim's
invitation proof before forwarding it for explicit approval. Full task logs,
history, and provider data are absent from the bounded task projection.

`synchronize` can also return two signed commands, oldest first, and up to four
signed read interests, newest first, so a view just opened goes before older
refreshes. Electron submits commands to the backend's durable admission ledger,
then sends pending signed-receipt inputs through `publishReceipts` before
acknowledging their exact revisions. Lost acknowledgements repeat publication,
not execution. `publishReadResult` returns a typed requested view for one
original signed read interest; one sync's results publish side by side, and the
helper finishes them before any other operation. Both publication operations use
the 512 KiB frame bound. Their public
fields are explicitly selected before serialization; neither receives the
desktop session secret or an arbitrary route supplied by the phone.

Successful synchronization can return `moreChanges: true`, also when requests
waited past the turn's two. The host yields between bounded catch-up rounds and
processes received requests between them; it stops continuation on failure, a
request the backend could not accept, throttling, shutdown, or a full inbox. A
`retryAfterSeconds` value preserves the service's cooldown across helper calls.

iCloud can hold back the pushes that announce a phone's saves. For two minutes
after a turn brings phone work, Electron calls `cloudCheck` every 5 seconds: it
reads only iCloud's change feed and returns `changed: true` when new phone work
waits, and a full turn follows at once. A check iCloud throttles stops them until
that window is over, and nothing checks with iPhone access off.

While iPhone access is on and a phone is paired, the helper also serves a
same-Wi-Fi link: TLS 1.3 accepted from the local network only, advertised as
`_shifting._tcp` under a random name whose TXT record holds only a short hash of
the Mac's ID. Its TLS key and self-signed certificate live in the helper's
Keychain and are removed when iPhone access is turned off. A new connection gets
a challenge. The phone's hello, signed with its pairing key over that nonce,
both IDs, and the certificate's hash, must name an active grant; the helper
answers with a welcome signed by this Mac's pairing key over the phone's nonce
and the same hash. Three failed hellos pause new links for a minute. A frame is
at most 16 KiB before the hello and 4 MiB after it.

Requests and reads that arrive by the link raise a
`{"version":1,"event":"linkChanged"}` hint. Electron then calls `linkInbox`,
which returns them checked against the account the last iCloud turn confirmed,
without calling iCloud. Receipts go through `linkReceipts` before
`publishReceipts`, and a read is answered through `linkReadResult` when iCloud
already holds its source. The link operations run beside an iCloud turn and
ignore its cooldown; iCloud stays the record, so receipts still publish there.
A changed task snapshot goes to linked phones before its iCloud copy. Replies to
`synchronize` and `linkInbox` say whether a phone is `linked`; while one is,
Electron compares the local task snapshot every 3 seconds and syncs as soon as
it changes, so a new decision reaches the phone without waiting for iCloud.
On a signed build, `ShiftingMacHelper --check-link` makes the link identity and
completes one TLS 1.3 round trip with it over loopback; an identity it made is
removed again.

## Push and background refresh

Each native app registers a silent subscription for document changes in the
private CloudKit zone. The two apps' subscriptions differ only in name, and
iCloud may keep just one of them, so both apps take a push that names either.
The container, private database, zone, and notification type must still match;
an alert's, an unknown, or a missing subscription is refused. Subscription state
is scoped to the account, environment, and client, and is rebuilt when the zone
or change cursor is reset. Notifications are refresh hints; fetched records
still pass the existing account, pairing, signature, version, and expiry checks.
The helper's `Timing` log names the subscription a push came from, or each check
a refused one failed, in fixed words.

The signed, supervised Mac helper runs an AppKit event loop without a window.
It can emit `{"version":1,"event":"cloudChanged"}` alongside correlated
responses, one for each push. One serialized writer protects stdout framing.
Electron answers hints with one `cloudCheck`, at least five seconds after iCloud
was last checked and after any delay iCloud asked for or pause in the fast
checks; whichever check or turn starts next covers every hint before it. A turn
follows only when the check finds phone work, and the check itself saves
nothing, so Macs can't keep waking each other. While a pairing code is open, a
hint starts a turn instead, under the same limits. Activation and wake events
start a turn. None of these launches the backend or executes commands directly.
Unsigned and one-shot helper modes remain headless and exit on stdin EOF.

The iPhone owns sync for the app's lifetime. A background notification reads
status and receipts with a 20-second completion deadline. A change starts its
refresh at least five seconds after the last push refresh ended; that wait counts
toward the deadline, and changes that come during it share the refresh. One that
comes while a refresh runs gets another five seconds after it ends if the app
stays open, and otherwise keeps a refresh hint. An alert, an unlock, or an
account change ends the wait. A background notification never enqueues a
command or resends an outbox request, and it loads the private signing key only
for an alert's wake while the phone is unlocked, to sign the one task read that
alert's card needs, so a tap shows the whole card. A separate
device-only public identity is available after the first unlock; the private
phone key remains available only while unlocked. Missing protected data,
incomplete reads, and cancellation retain a refresh hint for unlock or the next
foreground refresh. Confirmed revocations clear displayed Mac data promptly.

Apple can delay, coalesce, or omit background notifications, so foreground
polling and the Mac's periodic sync remain necessary. See Apple's
[subscription documentation](https://developer.apple.com/documentation/cloudkit/ckrecordzonesubscription)
and [background-delivery limits](https://developer.apple.com/documentation/usernotifications/pushing-background-updates-to-your-app).
These silent updates show nothing. Decisions, results, and stopped tasks instead
raise a visible alert through a separate subscription on its own record type,
set up even when the document one fails, and filtered by the kinds chosen in
**Settings → Notifications**. The alert reads
"‹Mac› · ‹kind›" and opens the Assistant's Home at its card when tapped.

The app embeds two notification extensions: a service extension that adds the
verdict, and a content extension for the long-press view and its answer. The
app and the service extension share the App Group
`group.io.github.shifting-labs.shifting`, where the app keeps the paired Macs'
public keys with complete file protection; the service extension also needs
the CloudKit container. With automatic signing, Xcode registers the group and
the `.notification-service` and `.notification-content` identifiers on the
first signed build.

The targets include the platform APNs entitlement and the iPhone remote
notification background mode. Existing development profiles may need Xcode's
normal automatic-provisioning refresh. APNs uses the environment selected by
the signing profile independently of the CloudKit environment; inspect the
emitted entitlements before deployment. Signed APNs delivery, locked physical
iPhone behavior, and production export still require live verification.

## Signed CloudKit connection checks

Both targets use `iCloud.io.github.shifting-labs.shifting`, with the Development
environment in Debug and Production in Release. Select the same development
team for both explicit app IDs: `io.github.shifting-labs.shifting.iphone` and
`io.github.shifting-labs.shifting.companion-helper`. An Account Holder or Admin must associate
both IDs with that container and enable the CloudKit capability; Xcode automatic
signing can then obtain matching development profiles. Container registration
is persistent, so confirm its identifier before creating it.

Provision the iPhone target as well as the Mac helper before testing CloudKit.
A simulator-only build does not establish the iPhone App ID's association with
the container. With automatic signing configured, a device build performs that
registration and obtains a matching profile:

```sh
xcodebuild build \
  -project apple/Shifting.xcodeproj -scheme Shifting \
  -configuration Debug -destination 'generic/platform=iOS' \
  -derivedDataPath /tmp/shifting-iphone-device \
  -allowProvisioningUpdates
```

Development provisioning requires a registered compatible test device. If
provisioning cannot complete, verify the App ID's iCloud container assignment in
the developer portal; do not change the bundle or container identifier to work
around it. A successful device build is not a test run on a physical iPhone.

Build the helper in Debug with signing enabled and a valid profile, then run:

```sh
xcodebuild build \
  -project apple/Shifting.xcodeproj -scheme ShiftingMacHelper \
  -configuration Debug -destination 'platform=macOS' \
  -derivedDataPath /tmp/shifting-mac-helper-signed \
  -allowProvisioningUpdates -allowProvisioningDeviceRegistration
/tmp/shifting-mac-helper-signed/Build/Products/Debug/ShiftingMacHelper.app/Contents/MacOS/ShiftingMacHelper --check-cloudkit
```

The check requires an iCloud account on the running device. It writes, reads,
and removes a small synthetic record. It sends
no task, repository, prompt, credential, recording, or Mac name. Run the iPhone
check separately on a signed build using the same iCloud account and CloudKit
environment; two successful local round trips do not establish pairing or
cross-device command delivery.

A simulator has its own iCloud sign-in in the simulated Settings app. Signing
into Xcode or CloudKit Console does not sign that device in. For a manual
simulator connection check, build with signing enabled and the default
`SHIFTING_CLOUDKIT_ENABLED=YES`; keep automated tests on the disabled flag.

The synthetic record expires after 24 hours, but CloudKit does not remove it
automatically; an interrupted check leaves it for the cleanup sweep. Each Mac
helper and the phone sweep the zone when they start and once a day, finding
records with a query on each record type's `expiresAt` rather than a walk of
the zone's change history, reading only each record's kind, expiry, protection
flag, and size, and deleting every expired record. Pairing offers, exchanges, encrypted responses, and claims
expire after five minutes; grant receipts have a renewable 30-day lease; status
copies expire after 30 days unless their Mac publishes them again. Local pairing
authority lasts until revoked, independently of the cloud receipt lease.
Requested views use five-minute interests and 15-minute cloud results, with at
most 24 hours of explicitly stale phone caching. The sweep also adds up record
sizes; above 100 MB, which ordinary use never reaches, it removes rebuildable
views and status copies without active work, never pending commands or
uncertain receipts. When iCloud storage is full, a write runs the sweep once
and tries again before it fails. Disabling a Mac removes its cloud copies while
retaining local execution records and revocation receipts.

The phone action outbox keeps the exact signed input before attempting upload.
Its 64-entry/8 MiB local bound reserves space for later receipts. Under pressure
it can discard old, settled, unprotected local entries; pending or uncertain
input remains. The Mac retains deduplication and settled receipts for 30 days
and beyond the request's replay window. Assistant replies and outstanding actions
are protected independently of successful message dispatch.

If a validly signed helper reports a container configuration failure, inspect
its `io.github.shifting-labs.shifting.companion` / `CloudKitConnection` unified log category. It logs
only CloudKit's numeric error code, never server payloads or record identities.
For `badContainer` (code 5), verify the container and team in CloudKit Console;
an embedded provisioning profile alone does not establish service availability.
For permission failure (code 10), also verify the iPhone App ID's selected
container in Certificates, Identifiers & Profiles. Apple documents an
[unsynchronized app/container association](https://developer.apple.com/documentation/technotes/tn3164-debugging-the-synchronization-of-nspersistentcloudkitcontainer)
as a possible cause even when the portal assignment is correct. Restart the
test app after registration; a continuing failure needs service-side diagnosis,
not broader entitlements or another iCloud sign-in.

Unsigned builds must use `SHIFTING_CLOUDKIT_ENABLED=NO`, as the commands and CI
do above. The flag prevents constructing CloudKit without the required signed
entitlements. Adding entitlement text alone does not grant access. Release
distribution additionally needs production schema deployment, matching
distribution profiles, and signed-device verification.

## Shared package checks

From the repository root:

```sh
swiftformat apple --config apple/.swiftformat --lint
swift test --package-path apple/Packages/ShiftingSync
```

Format changed files before the lint check:

```sh
swiftformat apple --config apple/.swiftformat
```

CI builds the pinned formatter source and runs these checks on macOS. To build
the same formatter without installing a global tool:

```sh
git clone --depth 1 --branch 0.64.6 https://github.com/nicklockwood/SwiftFormat.git /tmp/shifting-swiftformat-0.64.6
swift build --package-path /tmp/shifting-swiftformat-0.64.6 -c release --product swiftformat
/tmp/shifting-swiftformat-0.64.6/.build/release/swiftformat apple --config apple/.swiftformat --lint
```

## What these checks establish

Package tests validate data and policy without an iCloud account. Request
validation does not authenticate a phone, grant execution authority, or execute
an operation. The sweep's size total is a measurement, not a quota: the user's
iCloud storage is the only hard limit.

`checkPullRequestWriteContext(target:now:)` defines the preview and time limits
for PR actions derived from Assistant text. A message may
arrive within 24 hours, but its PR-write intent expires after five minutes and
must match the phone's original preview. The Java backend must enforce the
same predicate at durable first admission, alongside pairing, intent, and fresh
hosting-state checks; a Swift transport precheck is insufficient. This does not
cancel already accepted work or authorize replay of uncertain operations.

An iOS simulator build and signed-device CloudKit tests are separate checks.
Report them separately from package results; do not infer that remote control
works from a passing package test suite.
