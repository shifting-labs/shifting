# Shifting Remote

Shifting Remote takes Shifting past your own Mac, when you choose to. A server
you run passes messages between your iPhone and your Macs in well under a
second, and it can run agent tasks itself, so work goes on while your Mac
sleeps. A company can run the same parts on its own infrastructure, with its
own sign-in and its own rules for who may do what.

It's optional. Without it, Shifting works entirely on your Mac, with iCloud
between your Mac and your iPhone.

## Why

Keeping everything on your Mac has limits:

- **The phone is slow to reach the Mac.** iCloud takes several seconds each
  way and promises no delivery time. That's fine for a status check, but slow
  when an agent is waiting for your approval.
- **Nothing runs while the Mac sleeps** or is off the network.
- **Shifting runs only on a Mac.** Linux and Windows computers are left out,
  and so are Macs that shouldn't hold code, such as a company laptop.
- **Teams have no shared place to run agents** under the company's own
  sign-in and rules.

## What it is

Two parts, used together or apart:

- **A message server.** Your phone, your Macs and your other devices keep a
  line open to it, the way a chat app does. Each message is sealed so only the
  device it's for can open it. The server passes it on without reading it.
- **A task host.** The same Shifting backend that runs on your Mac, running on
  a server instead. It shows up as one more place a task can run: "Cloud host"
  beside "Studio Mac".

And one more way in:

- **Shifting Client.** A lighter download with the same screens and no backend
  of its own. It uses a task host through the server, so it runs on macOS,
  Linux and Windows.

## How it works

```mermaid
flowchart LR
    PHONE[iPhone] <-->|sealed| SERVER["Message server"]
    CLIENT["Shifting Client<br/>macOS, Linux, Windows"] <-->|sealed| SERVER
    SERVER <-->|sealed| MAC["Studio Mac<br/>runs tasks itself"]
    SERVER <-->|sealed| HOST["Cloud host<br/>runs tasks on the server"]
    SERVER --> APNS["Apple push"] --> PHONE
```

- **Only Macs the server's admin approves get in.** The admin's own Mac sets
  up with a one-time line the server prints. Every other Mac asks with its
  owner's email, then waits with a 6-digit code that the admin sees beside the
  request. Knowing the address lets nobody in, and phones join through their
  Mac.
- **A private network needs no domain.** On an IP address, the server uses a
  key of its own, and its address carries that key's fingerprint, as in
  `10.0.4.20 · 7F3A-91C2`. Each Mac checks it before sending anything.
- **Your Mac and the task host stay connected.** The phone connects while the
  app is open.
- **A closed phone still hears about what matters:** a notification through
  Apple, and running tasks on the lock screen as a Live Activity.
- **On the same Wi-Fi, the phone talks to the Mac directly.** If the server is
  down, the phone and the Mac fall back to iCloud, only slower.
- **You pick where each task runs:** on your Mac, or on the Cloud host.
- **Agents sign in on the task host once.** Messages never carry sign-ins.

For example, you approve a step on owner/repo#41 from a train. The phone seals
the approval for your Mac and sends it to the server, which passes it on. The
Mac posts the approval and sends "Approved" back the same way, well within a
second. If you closed the app meanwhile, you get a notification.

## What moves, and who can read it

Nothing leaves your Mac until you turn a remote feature on. Each one shows what
it moves before it moves anything, and turning it off deletes what moved.

| What you turn on | Where tasks run | What leaves your Mac | Who can read it |
| --- | --- | --- | --- |
| Nothing | your Mac | calls to GitHub and your model providers, and your private iCloud | you, and those services |
| Messages through a server | your Mac | sealed messages, with device IDs, times and sizes, and which ones are status or notifications; when the Mac goes to sleep; your email and the Mac's name; your iPhone's push token, and a token for each Live Activity it shows, with that activity's phase, step count and start time | the server can't read messages; it sees who talks to whom, keeps a message, sealed, on its disk for up to a day until its device takes it, and keeps the push token a week after your iPhone last connects, and a Live Activity's token until it ends, 12 hours at most |
| Tasks on a server | the server, for the repositories you pick | those repositories' code; the tasks' prompts, steps and results; agent sign-ins; a GitHub token | whoever runs the server |
| Shifting Client | the server, for everything | everything the app works on; the computer keeps only the client's keys and settings | whoever runs the server |

- **Tasks on a server are turned on one repository at a time.** A public
  repository needs one tap. A private or internal one shows what goes to the
  server and who runs it, and asks you to confirm for that repository. On a
  company deployment, the company's policy decides.
- **The server copies code from GitHub or GitLab,** with a token limited to the
  repositories you picked. It never copies your Mac's folders, so changes you
  haven't pushed stay on your Mac.

## Ways to run it

| | Personal | Company |
| --- | --- | --- |
| Who runs it | you, on one small server with your own domain | the company, in its own cloud or data center |
| How you join | your Mac asks, and the server's admin approves it; your phone follows | the company's sign-in (SSO) |
| Where tasks run | your Mac, or your own Cloud host | each person's own task host, or a shared cluster as the company grows |
| Who may do what | you | roles the company sets: which repositories, agents and models each team may use, who approves and merges, and spending limits |
| Audit log | none | every start, approval, merge and data move, kept as long as the company needs |

## How it's built

- **Sealed end to end.** Each device has its own keys. Messages between your
  devices are encrypted for the device they're for, and the server holds no
  key that opens them.
- **The task host runs the code your Mac runs.** The same Shifting backend,
  and the same code that handles your phone's requests on a Mac, run on Linux,
  so a task behaves the same wherever it runs. There is one host per person,
  each in its own container with its own storage, so tasks of different people
  can't see each other.
- **Its own module.** Remote lives in `remote/` and adds to Shifting without
  changing it. If you don't use Remote, Shifting is exactly the same.
- **It grows with the company.** One container serves one person. A company
  deployment spreads over several servers and keeps accounts, roles and the
  audit log in Postgres.

## What it can't do

- **A closed iPhone app gets only notifications and lock-screen updates.** iOS
  doesn't let a closed app keep a connection open, so everything else arrives
  when you open the app.
- **Notifications go through Apple,** which promises no delivery time.
- **Live Activities show only a state and counts, never your words.** Apple
  draws them from plain data in the push, so nothing private goes there.
- **The server sees who talks to whom,** when, and how much, but never what's
  said.
- **A server that runs tasks holds your code, prompts, agent sign-ins and a
  GitHub token,** readable by whoever runs it: you, or your company.
- **It's one more thing to keep running:** a domain, a certificate and updates.
  While it's down, you get iCloud's speed.
- **Shifting Client works through the network,** so each click takes a little
  longer, and features tied to your own computer, such as opening a file in
  your editor, work differently or aren't there.
