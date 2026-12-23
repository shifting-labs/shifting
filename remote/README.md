# Shifting Remote

Shifting Remote takes Shifting past your own Mac, when you choose to. A server
you run passes messages between your iPhone and your computers in well under a
second, and it can run agent tasks itself, so work goes on while your Mac
sleeps. A company can run the same parts on its own infrastructure, with its
own sign-in and its own rules for who may do what.

It's optional. Without it, Shifting works entirely on your Mac, with iCloud
between your Mac and your iPhone.

**Work in progress.** Shifting Remote hasn't run in production yet, and only
the personal setup below exists; the company parts are planned. If something
breaks, [open an issue](https://github.com/shifting-labs/shifting/issues).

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
  People on the same server can also chat with each other in Shifting for Mac,
  once each turns chat on, one to one or in groups; the server keeps those
  messages and can read them.
- **A task host.** The same Shifting backend that runs on your Mac, running on
  a server instead. It shows up as one more place a task can run: "Cloud host"
  beside "Studio Mac".

And one more way in:

- **Shifting on any computer.** At its first start, Shifting asks where your
  work runs: on this Mac, or on your Cloud host. On your Cloud host, the app
  has no backend of its own and uses the host's through the server, so it runs
  on Linux too, and on Macs that shouldn't hold code.

## How it works

```mermaid
flowchart LR
    PHONE[iPhone] <-->|sealed| SERVER["Message server"]
    CLIENT["A computer working on<br/>the Cloud host: Mac or Linux"] <-->|sealed| SERVER
    SERVER <-->|sealed| MAC["Studio Mac<br/>runs tasks itself"]
    SERVER <-->|sealed| HOST["Cloud host<br/>runs tasks on the server"]
    SERVER --> APNS["Apple push"] --> PHONE
```

- **Only people the server's admins invite get in.** Your own Mac sets up with
  a one-time line the server prints, which makes you its admin; everyone else
  joins with an invite. Each person approves their own next computers, which
  show the same six digits as one they have. Knowing the address lets nobody
  in, and phones join through their Mac.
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
it moves before it moves anything, and turning it off deletes what moved. Chat is
the exception: its messages stay with the people you wrote to, until you, or an
admin of the group they're in, delete them, a server's admin deletes one that was
reported, or the server's admin removes your account.

| What you turn on | Where tasks run | What leaves your Mac | Who can read it |
| --- | --- | --- | --- |
| Nothing | your Mac | calls to GitHub and your model providers, and your private iCloud | you, and those services |
| Messages through a server | your Mac | sealed messages, with device IDs, times and sizes, and which ones are status or notifications; when the Mac goes to sleep; your email, your account's number at Google or GitHub if you sign in with them, your GitHub username, and the Mac's name; your iPhone's push token, and a token for each Live Activity it shows, with that activity's phase, step count and start time | the server can't read messages; it sees who talks to whom, keeps a message, sealed, on its disk for up to a day until its device takes it, and keeps the push token a week after your iPhone last connects, and a Live Activity's token until it ends, 12 hours at most |
| Chat with people on the server | your Mac | your chat messages, reactions and read marks; the chats and messages you pin; the words you search messages for, which it doesn't keep; your friends, requests and the people you block; the messages and people you report, and why; your groups and their topics; the names of the public GitHub repositories you follow in Shifting, never of private ones, from which it counts how many you share with someone | whoever runs the server, which keeps them, not sealed; the people you write to, and everyone in a group, also who joins later; the server's admins, for a message someone reports and up to 5 before it; others on the server see your GitHub username and how many repositories you share, unless you turn that off |
| Tasks on a server | the server, for the repositories you pick | those repositories' code; the tasks' prompts, steps and results; agent sign-ins; a GitHub token | whoever runs the server |
| Work on your Cloud host | the server, for everything | everything the app works on; the computer keeps only its keys and settings | whoever runs the server |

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
| How you join | you, with the line the server prints; anyone else, with your invite; phones follow their Mac | the company's sign-in (SSO) |
| Where tasks run | your Mac, or your own Cloud host | each person's own task host, or a shared cluster as the company grows |
| Who may do what | you | roles the company sets: which repositories, agents and models each team may use, who approves and merges, and spending limits |
| Audit log | none | every start, approval, merge and data move, kept as long as the company needs |

## Set it up

### What you need

- **A small server** with a public IP, near where you are, running Linux with
  Docker and its Compose plugin. Messages alone need 1 core and 1 GB; a Cloud
  host needs 4 cores and 8 GB.
- **A domain or subdomain,** such as `shifting.example.com`, with an A record
  pointing at the server, and an AAAA record if it has IPv6.
- **Ports 80 and 443 open.** Port 80 is only for the certificate.

### Start the server

On the server:

```bash
git clone --depth 1 https://github.com/shifting-labs/shifting.git
cd shifting/remote/deploy
printf 'SHIFTING_SERVER_HOST=shifting.example.com\nSHIFTING_SERVER_ADMIN=you@example.com\n' > .env
docker compose up -d
docker compose logs server
```

The log shows a setup line. On your Mac, open **Settings → Remote server**,
paste it under **Invite or setup line** and choose **Continue**. That makes
your account, with you as the server's admin. The certificate comes from
Let's Encrypt and renews by itself.

### Add your devices and people

- **Your iPhone** follows your Mac: a phone paired in **Settings → iPhone
  access** reaches everything in your account, with nothing more to set up.
- **Your other computers** join from **Settings → Remote server**, under
  **Joined already**, with the server's address and your email. The new
  computer and one you have show the same six digits. Say they match on the
  new one, then approve it under **Waiting for you** on your Mac or your
  iPhone.
- **Other people** need an invite: **Invite someone** under **People** on your
  Mac, with their email and GitHub username, or
  `docker compose exec server shifting-server invite them@example.com` on the
  server. An invite works once, within 7 days. Your Mac checks the username
  on GitHub, and each GitHub user is one person on the server.
- **Your own GitHub username**, and that of anyone invited from the server's
  command line, goes in with **Add GitHub username** under **People**.

### Chat with people on the server

In Shifting for Mac, open **Chats** and choose **Turn on chat**. Each person
does that on each of their Macs. **Add a friend** finds someone on the same
server by their GitHub username; they accept, or write back. **New group** makes
a group, and its link lets others on the server join it. Everyone in a chat sees
the messages pinned in it; the chats you pin are only yours. **Settings → Chat**
says who may write to you, what notifies you, and turns chat off.

- **Block** is between two people: direct messages between them stop, and what
  the other writes in groups is hidden from the one who blocked them.
- **Report**, in the menu of a message, a request or a chat, tells the server's
  admins, who find it under **Reports** in their Chats on the Mac: a copy of the
  message and of up to 5 before it, and who reported it. They delete the message,
  suspend whoever wrote it, or dismiss the report. The copy goes once they have
  decided. After 90 days the rest goes too, or only who reported it while the
  account is still suspended. Nobody is told that they were reported, and an
  admin sees no report about themself.
- **Suspend** keeps someone off the server on all their devices, until an admin
  lets them back in from the same page. On the server, that's
  `docker compose exec server shifting-server suspend them@example.com`, and
  `unsuspend`. An admin can't be suspended.
- **Slurs and sexual words are covered** in messages from people who aren't your
  friends, and left out of notifications, until you choose **Show**. The server
  looks for whole words of a short list in English. A switch in **Settings →
  Chat** turns that off for you.
- **An address for your admins** goes in `.env` as `SHIFTING_SERVER_CONTACT`,
  such as `admins@example.com`; then run `docker compose up -d` again. Everyone
  on the server can see it, and **Settings → Chat** offers **Email the admins**.

### Turn on the Cloud host

```bash
docker compose --profile host up -d
```

The Cloud host asks to join your account, and your Mac shows its six digits
under **Waiting for you**. Type them into the host, then approve it on your
Mac:

```bash
docker compose exec host shifting-host confirm 482913
```

Then sign in its agents and GitHub, and name who its commits are by:

```bash
docker compose exec host shifting-host sign-in codex
docker compose exec host shifting-host sign-in claude --token
docker compose exec host shifting-host sign-in github
docker compose exec host shifting-host identity "Your Name" you@example.com
docker compose restart host
docker compose exec host shifting-host status
```

- **Codex** shows a link and a code to open on your computer. If your ChatGPT
  account refuses codes, run `ssh -L 1455:127.0.0.1:1455` to the server on
  your computer, then `shifting-host sign-in codex --browser` on the server.
- **Claude** shows a link, then a token that lasts a year. Paste the token when
  asked; the restart hands it to Claude.
- **GitHub** takes a classic token with the `repo` and `read:user` scopes.
- **`status`** shows each agent ready, GitHub signed in, and who commits are
  by.

### Choose its repositories

On your iPhone, open the Cloud host and choose **Add**, then pick a repository.
A public one takes one tap. A private one first shows what goes to your server
and who can read it, and moves only once you turn on the switch naming it; for
an organization's, check that the organization allows its code on your
server. **Remove** deletes a repository's clone, worktrees and tasks from the
host, once no task runs there.

### Work on it from a computer

- **On a Mac,** Shifting asks at its first start where your work runs. **On
  your Cloud host** keeps only this Mac's keys on it; switch any time in
  **Settings → General**. A Mac that runs its own work opens the Cloud host's
  window from **On your server** in its sidebar.
- **On Linux,** install the `.deb` from the latest release. Shifting there
  always works on your Cloud host, and joins your account like your other
  computers. The release's AppImage needs a distribution that lets Chromium
  sandbox itself without a helper, which Ubuntu doesn't.

### Update

```bash
git pull
docker compose --profile host pull
docker compose --profile host up -d
```

Without a Cloud host, leave out `--profile host`.

### Delete

- **A device:** under **Your devices** on another of your devices.
- **A person:** under **People** on an admin's Mac, or with
  `docker compose exec server shifting-server remove them@example.com`.
- **The Cloud host:** `docker compose rm -sf host`, then
  `docker volume rm shifting-host-data`. The message server and its accounts
  stay.
- **Everything:** `docker compose --profile host down -v` also deletes the
  server's accounts, devices and certificate.

### On a private network

With no domain, `compose.private.yaml` runs the message server alone. It
serves TLS on port 443 with a key it makes on first start. Put the server's IP
address in `.env` as `SHIFTING_SERVER_HOST`, then run each command with
`docker compose -f compose.private.yaml` in place of `docker compose`. The
setup line and the address carry the key's fingerprint, as in
`10.0.4.20 · 7F3A-91C2`, and every device checks it.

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
  said, except in chat.
- **Chat is only in Shifting for Mac.** The iPhone app has none.
- **A server that runs tasks holds your code, prompts, agent sign-ins and a
  GitHub token,** readable by whoever runs it: you, or your company.
- **It's one more thing to keep running:** a domain, a certificate and updates.
  While it's down, your phone and Mac fall back to iCloud's speed, and a
  computer working on the Cloud host waits for it.
- **Working on your Cloud host goes through the network,** so each click takes
  a little longer, and the editor and the terminal aren't there.
