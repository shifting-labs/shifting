# Pairing wire contract

Pairing requires a direct Mac action, proof of an invitation secret and phone
key, and explicit approval on that Mac. The backend atomically consumes the
invitation and stores the grant. Verifying a claim does not grant authority.
Cloud grant records are signed receipts, never the Mac's authority store.

## Keys and signatures

Each installation keeps one random device UUID and P-256 signing key in a
non-synchronizing, device-only Keychain item. The Mac uses the data-protection
Keychain and permits access after first unlock for its background helper. The
phone uses access while unlocked. Keychain failures never fall back to a file
or silently rotate a paired identity.

Public keys use DER SubjectPublicKeyInfo, compatible with Java
`X509EncodedKeySpec`. Signatures use ASN.1 DER ECDSA, compatible with Java
`SHA256withECDSA`. Signatures cover a domain prefix followed immediately by the
**original payload bytes**. Do not decode and re-encode incoming data before
verifying it. Prefixes are UTF-8 and end with one LF byte:

| Purpose | Prefix |
| --- | --- |
| Pairing offer | `Shifting.pairingOffer.v1\n` |
| Pairing exchange | `Shifting.pairingExchange.v1\n` |
| Pairing response | `Shifting.pairingResponse.v1\n` |
| Pairing claim | `Shifting.pairingClaim.v1\n` |
| Pairing grant receipt | `Shifting.pairingGrant.v1\n` |
| Mac snapshot | `Shifting.macSnapshot.v1\n` |
| Remote request | `Shifting.remoteRequest.v1\n` |
| Remote receipt | `Shifting.remoteReceipt.v1\n` |
| Read interest | `Shifting.readInterest.v1\n` |
| Read projection | `Shifting.readProjection.v1\n` |

The invitation has a cryptographically random 32-byte secret. Its HMAC-SHA256
authenticates the same domain-prefixed claim bytes as the phone signature,
binding the offered public key to the invitation. The native helper retains
that secret only in memory. The phone receives it inside an authenticated
encrypted response after proving the six-digit code. Never upload the plaintext
invitation or log it. Restarting the helper invalidates it; issue a new one.
Expiry is at most five minutes.

## Six-digit code exchange

The Mac displays a uniformly generated six-digit code and a signed discovery
offer. The code is never a record key, uploaded value, or stored verifier.
`PairingCodeHost` uses BoringSSL SPAKE2 through exact-pinned Apple Swift Crypto
4.5.2. `CryptoExtras` brings its C implementation into both Apple builds. The
`CCryptoBoringSSL` module is an internal dependency API: changing the pin requires
reviewing its symbols and rebuilding both consumers. It does not require newer
than iOS 17 or macOS 14, but its package manifest requires Swift 6.1.

One host context and offer accept one peer message. The helper permits at most
five such attempts per original five-minute invitation, keeps the same code,
and replaces the offer after a failed attempt. Successful proof locks the
invitation to that phone UUID and signing key before the existing claim and
explicit Mac approval. An accepted code response is not an approved grant.

The SPAKE names bind the protocol role, account scope, Mac UUID/key/name,
invitation/offer UUIDs and expiry. The key derivation additionally binds the
complete canonical offer and phone UUID/key/name, exchange UUID, both SPAKE
messages and times. HKDF-SHA256 derives separate phone-confirmation and
invitation-encryption keys. The phone sends its signed exchange with an HMAC
confirmation. The Mac verifies it before AES-GCM encrypting the existing full
invitation with that same transcript as associated data. The encrypted response
confirms the Mac's key to the phone; a discovery self-signature alone does not.

The three document kinds are `pairingOffer` (keyed by Mac UUID),
`pairingExchange` and `pairingResponse` (both keyed by offer UUID). All are at
most 8 KiB and five minutes, and the ordinary cleanup sweep removes them.
Exchange and response payloads are immutable; retries reuse exact signed bytes.
Neither private-CloudKit access nor possession of a discovery offer grants
command authority. The existing signed claim, single-use local invitation and
explicit approval remain required.

## Values and wire boundaries

Version is `1`. IDs use standard 36-character hyphenated UUIDs; Swift encodes
uppercase, and Java accepts either case and compares UUID values. Names are
nonempty, at most 120 UTF-8 bytes, contain no control characters, and have no
leading or trailing whitespace. Public keys must parse as P-256 keys.

Times are Int64 Unix milliseconds. Pairing accepts at most 30 seconds of clock
skew for issue times. A claim cannot extend its invitation's expiry. The Mac
checks its own pending invitation and rechecks the claim before approval.

Account scope is lowercase SHA-256 hex of UTF-8:
`Shifting.account.v1\n<container>\n<environment>\n<userRecordName>`.
Environment is exactly `Development` or `Production`. Container and opaque
CloudKit user-record name are bounded and cannot contain control characters.
Account changes cancel pending work; an old scope cannot authorize another
account or CloudKit environment.

A task host has no iCloud account. Its scope is lowercase SHA-256 hex of UTF-8
`Shifting.account.v1\nhost\n<host device ID, lowercase>`, and its grants carry
it. A phone tells a host's grant by that scope and checks the host's messages
against it, never against its own iCloud account's.

A phone pairs with a task host through the host's Remote server instead of
iCloud: the same offer, exchange, response, claim and grant records, each
carried whole in a pairing frame (`ShiftingRemote`'s `ServerPairing`) and
checked exactly as iCloud's. The server sees them as iCloud would; the code and
every check stay the pairing's own.

`PairingClaim` is `{payload, signature, authenticationCode}`, with each value
base64-encoded bytes. `SignedPayload` is `{payload, signature}`. Payloads use
sorted-key JSON without escaped slashes. The Swift wire `decode` methods
require canonical encoding, rejecting duplicate and unknown fields. Backend
logical grant responses may be decoded with `JSONDecoder` into `PairingGrant`
and then encoded canonically before the helper signs them. This does not change
the requirement to verify exact bytes for incoming signed records.

`PairingGrant` carries both identities and keys, account scope, claim ID,
grant ID equal to invitation ID, revision, status, and a receipt lease of at
most 30 days. Active receipts can refresh their lease without changing their
authority revision. Renaming the Mac re-issues its active receipts under the
new name at a higher revision, so paired phones show it without pairing again;
Mac snapshots carry the current name. Local authority lasts until revocation;
expiry of a cloud receipt does not silently revoke the Mac's local grant. A
revoked receipt is still verifiable so the phone can clear the associated
views.

`RemoteRequestAuthorization` binds `{version, grantID, request}`; request is
base64 of the canonical `RemoteRequest` bytes. Its signature uses the remote
request prefix. Verification requires the current local active grant, matching
account/Mac/phone identities, the existing operation-specific expiry checks,
and durable idempotent admission. A cloud save is not execution acceptance.

Claim, grant, request, and snapshot cloud records use the common document
writer. These pure cryptographic APIs perform no CloudKit writes, approve no
grants, and execute no commands.

## Cross-language fixture

`Tests/ShiftingSyncTests/Fixtures/pairing-claim.json` is an exact synthetic wire
envelope for both Swift and Java tests. The phone test private key is 32 bytes
of `0x11`; the invitation HMAC test secret is 32 bytes of `0x22`. These are
fixture-only values. The payload contains the public DER key and fixed test
identifiers/timestamps. The fixture verifies the DER encodings, exact domain
prefix, original signed bytes, and HMAC independently of Keychain or iCloud.

Keychain accessibility, signed-app permissions, and live cross-device delivery
still require signed-device checks; pure fixture tests do not establish them.

## Remote request fields

`RemoteRequest` contains `version`, `requestID`, `phoneID`, `destinationMacID`,
`accountScope`, `createdAt`, `expiresAt`, and `operation`. Times on this wire are
integer Unix milliseconds, independent of the decoder's date strategy. The
Swift Date API floors supplied creation/expiry timestamps to milliseconds before signing.
Decision source deadlines remain Int64 from the verified card through encoding;
converting through a floating-point Date could change the exact deadline.
Its signed decode boundary rejects unknown/duplicate keys, explicit nulls,
fractional timestamps, and alternate encodings. Timestamps are nonnegative
and bounded through year 9999.

Each operation has an explicit `kind` string:

| Kind | Other fields |
| --- | --- |
| `assistantMessage` | `conversationID`, `text`, `context` |
| `startTask` | `workspaceID`, `prompt` |
| `startWorkItem` | `workspaceID`, `workItemID`, `expectedRevision`, `source` |
| `continueTask` | `workspaceID`, `taskID`, `expectedTaskVersion`, `text` |
| `startReview` | `target` (complete PR identity and displayed head) |
| `stop` | `target` (execution identity) |
| `steer` | `target` (execution identity), `text` |
| `replyToDecision` | `decisionID`, `taskID`, `turnID`, `sourceDeadline`, `answer` |

An execution target is `{kind:"task",taskID,turnID}` or
`{kind:"assistantReply",conversationID,replyID}`. A PR target carries
`workspaceID`, `hostingAccountID`, `number`, and `expectedHead`.
Assistant context contains `visible` and `observedPullRequests` arrays, plus
optional `onScreen`; omit `onScreen` when absent. IDs remain scoped to the
request's destination Mac.

A decision answer is `{kind:"approval",decision:"allowOnce"|"deny"}` or
`{kind:"question",answers:{questionID:answer}}`. Question maps contain 1–16
entries with a combined 32 KiB UTF-8 answer-text limit. Empty answers are
permitted by the wire because only the Mac's current card knows which
questions are optional. The Mac must validate current question IDs, required
answers, choices, and the original decision deadline before admission.

Request admission and displayed-head context permit at most 30 seconds of
future clock skew; expiry and source deadlines have no grace period.
Assistant/free-text task-start delivery expires within 24 hours. Work-item starts, task follow-ups, reviews, PR writes,
stop, steer, and decision replies expire within five minutes; decisions cannot
extend their source deadline. A longer Assistant delivery window does not
extend permission to write a PR based on its phone-visible head.

A task follow-up retains the nonnegative Int64 task version shown on the phone.
It starts a new user turn only on an open interactive task; it does not reopen a
finalized task or resume an internal automation. The Mac checks the original
version, current turn and working-copy ownership before accepting the turn.

A work-item start retains the displayed item revision and a complete source guard:
`{kind:"local"}`, `{kind:"issue",issueID,number,updatedAt}`, or
`{kind:"jira",connectionID,cloudID,issueID,updatedAt}`. Source timestamps are
integer Unix milliseconds and may change independently of the item revision.
The phone sends no generated prompt or replacement-task instruction. The Mac
resolves the exact source and builds the prompt from its full context. An open
linked task prevents another start. A local item can begin a new attempt after
prior tasks are finalized; replacing a finalized issue/Jira task remains a Mac action.

`Tests/ShiftingSyncTests/Fixtures/remote-request.json` uses the same synthetic
phone key and pairing IDs as the claim fixture. It signs the authorization
wrapper with request ID ending `0005`, a canonical Assistant message, and
fixed integer timestamps. Java verifies its exact domain-prefixed wrapper
bytes before decoding the nested request.

## Request receipts

The Mac signs one `RequestReceipt` per request using the remote-receipt prefix.
Fields are `version`, `requestID`, `grantID`, `phoneID`, `macID`, `accountScope`,
`wireHash`, `requestExpiresAt`, `revision`, `status`, `protectedOutcome`,
`message`, `acceptedAt`, `updatedAt`, `expiresAt`, and optional `result`.
`wireHash` is lowercase SHA-256 of the original request's authorization
`SignedPayload.payload` bytes, excluding its ECDSA signature. The phone checks
all identities, the original request deadline, and that hash against its
immutable local outbox entry.

Status is `accepted`, `completed`, `rejected`, or `uncertain`. Completion means
the request was dispatched; a task or Assistant turn can continue afterward.
Results contain `kind`, `id`, and optional `workspaceID`. Kinds are
`assistantMessage`, `task`, `review`, `turn`, `assistantReply`, and `decision`.
Every reference stays on the receipt's originating Mac. Approve, merge, and
close are not requests: the phone sends them to GitHub or GitLab itself. A
terminal result is immutable. Uncertain actions have no confirmed outcome and
are never retried as new actions automatically.

`protectedOutcome` is true while admission, execution, or an Assistant action
needs reconciliation, including after message dispatch completed. Protected
receipts renew a bounded 30-day cloud lease without changing their revision.
Protection/content changes require a higher revision. Phones reject older
revisions, same-revision content changes, terminal-status/result reversals,
and uncertain-to-accepted rollback. They retain protected outcomes during
cleanup and do not treat missing receipts or expired delivery as proof that a
submitted command never executed.

Logical backend receipt JSON may contain null optional values. The native
helper decodes the typed value and re-encodes canonical JSON before signing;
canonical signed receipts omit absent `result`, `workspaceID`, and `outcome` keys.

## Requested views

`ReadInterest` binds a unique attempt `requestID`, active `grantID`, phone and
Mac IDs, account scope, a typed `query`, and a maximum five-minute lifetime.
Its deterministic `cacheID` hashes the account, Mac, phone, and canonical query;
cloud keys use this cache ID, while replies echo the unique attempt ID. Keep
an outstanding interest unchanged until a response or its expiry so polling
cannot continually invalidate the Mac's reply.

The Mac signs a `ReadProjection` with those same identities and query, a
15-minute lease, and either a bounded typed JSON `data` object or `unavailable`.
An unavailable response removes prior content. Phone caches reverify the Mac
key, scope, grant, query, and attempt before showing a cached response, retain
it for at most 24 hours, and mark it stale. A cache never authorizes a write.
Current task controls use `currentTurn.turnID`, never a completed result's turn.
Pull request lists, details, discussion, files, and patches are never read
interests: the phone reads them from GitHub or GitLab, and both devices reject an
interest that names one. A private review's findings include the exact viewed
head. Full task logs, audio, and repository files are excluded.

Work-item details use `{kind:"workItem",workspaceID,workItemID}` and retain
bounded task/PR/context links. Linked PR identity is navigation only; opening
its detail must verify the hosting account and repository before offering actions.
Shortened display text does not truncate source authority. Missing, stale, or
changed source guards and item revisions cannot authorize a start.
