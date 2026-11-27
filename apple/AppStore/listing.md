# App Store listing

Text and answers for Shifting for iPhone in App Store Connect. Keep them in
step with the app.

The screenshots in `screenshots/` are 1206 × 2622 (6.3-inch iPhone 17 Pro), the
size App Store Connect's iPhone slot asks for, taken from the sample data with
the status bar set to 9:41 and saved without an alpha channel. Upload them in
file order.

## App information

| Field | Value |
| --- | --- |
| Name | Shifting Labs (the home screen shows Shifting; another app has the store name) |
| Subtitle | Your Mac's PRs and agents |
| Bundle ID | `io.github.shifting-labs.shifting.iphone` |
| Primary category | Developer Tools |
| Secondary category | Productivity |
| Price | Free |
| Privacy policy URL | https://shifting-labs.github.io/shifting/privacy.html |
| Support URL | https://github.com/shifting-labs/shifting/issues |
| Marketing URL | https://shifting-labs.github.io/shifting/ |
| Copyright | 2026 Shifting Labs |

Availability: every country and region except China mainland, iPhone only. Leave
Apple silicon Macs and Apple Vision Pro off; the app isn't tested there, and the
Mac app ships separately. China mainland needs an ICP filing number, an AIGC
declaration, and a security assessment in App Compliance before it can be added.

## Promotional text

Answer your agents' questions, talk to the Assistant, and review pull requests
from your iPhone while Shifting works on your Macs.

## Description

Shifting for iPhone keeps your Mac's coding work moving when you're away from
your desk.

Shifting is a free, open-source Mac app for pull requests and coding agents.
Pair this iPhone with Shifting on your Macs, then:

• Talk to the Assistant on any of your Macs, typing or holding to talk
• See what needs you, what's running, what got done and what to start next
• Answer an agent's question or approve a command from a notification
• Start, guide, follow up on, or stop tasks
• Read pull requests with their checks, discussion, and diffs
• Approve, merge, or close pull requests on GitHub or GitLab
• Ask your Mac for a private review of all commits or a chosen range
• Reach a Mac on the same Wi-Fi directly, so taps show results right away

Private by design: requests go directly to your Mac on the same Wi-Fi, or
through your own private iCloud database. Pull requests load straight from
GitHub or GitLab with your own token. Shifting collects nothing.

Requires Shifting for Mac, free at shifting-labs.github.io/shifting, and the
same iCloud account on your iPhone and Macs. To look around first, open
Settings and tap Explore with sample data.

## Keywords

pull request,code review,coding agent,developer,git,merge,remote,tasks,companion,review

## What's new (1.0.0)

The first release: pair your Macs, talk to the Assistant, run tasks, answer
questions, and review pull requests from your iPhone.

## App Review information

Sign-in required: No.

Notes:

Shifting for iPhone is a companion to Shifting for Mac, a free, open-source
desktop app (https://github.com/shifting-labs/shifting). It has no accounts of
its own. To see every screen without a Mac, open Settings and tap "Explore with
sample data". Actions in the sample show "Sample data · nothing was sent".

• Assistant: Home's Up front card has Decide, Today, and Finished. Swipe a
  card sideways to set it aside, or swipe beside the cards to change tabs.
• Work › Pull requests › #142: checks, the discussion with review comments and
  findings as cards, and the Review button, which asks the Mac for a private
  review.
• Settings: Studio Mac is on the Wi-Fi link and Travel Mac on iCloud. Tap a Mac
  to see how the phone reaches it.

With a real Mac, the phone pairs using a six-digit code shown on the Mac, then
both use the user's own private iCloud database (CloudKit). Pull requests load
from GitHub or GitLab with a personal access token the user adds in Settings;
it stays in the Keychain. Notifications carry only the Mac and the kind, such as
"Travel Mac · Approval"; on an unlocked phone a notification service extension
adds what happened, read from the Mac's signed status in the user's iCloud.
The microphone and speech recognition are used only
for on-device dictation while the user holds the message to talk; dictated text
sends after a 3-second countdown the user can cancel or edit.

Local Network: right after pairing, the app explains the same-Wi-Fi link
("Faster on the same Wi-Fi"), and iOS asks for Local Network access only if the
user taps Continue. The app looks for Shifting Macs with the Bonjour service
`_shifting._tcp` and connects only to the user's paired Macs, over TLS 1.3.
With Not now, or with access off, everything still works through iCloud. Sample
data never asks.

## App Privacy

Data collection: **Data Not Collected**. Nothing reaches the developer: work
stays on the user's devices and in their own iCloud, and goes directly to the
GitHub or GitLab account they sign in to.

## Age rating

Answer **None** or **No** to every question; the expected rating is 4+.
The app has no unrestricted web browsing; links open in Safari.

## Export compliance

The app's Info.plist sets `ITSAppUsesNonExemptEncryption` to `NO`. Answer App
Store Connect's encryption questions from what the app uses, all of it to
protect the user's own data and sign-ins:

• From iOS: HTTPS to GitHub, GitLab, and iCloud; TLS 1.3 for the same-Wi-Fi
  link to a paired Mac; P-256 signatures that prove which device sent a
  request; AES-GCM to seal the pairing details; and P-256 key agreement with
  AES-GCM to seal a sign-in passed from the Mac.
• From the bundled open-source swift-crypto library (BoringSSL), not iOS:
  SPAKE2, a standard exchange that turns the six-digit pairing code into a
  shared key.
