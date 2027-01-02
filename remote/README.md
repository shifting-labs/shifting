# Shifting Remote

Shifting Remote takes Shifting past your own Mac, when you choose to. A server
you run passes messages between your iPhone and your computers in well under a
second, and it can run agent tasks itself, so work goes on while your Mac
sleeps. A company can run the same parts on its own infrastructure.

It's optional. Without it, Shifting works entirely on your Mac, with iCloud
between your Mac and your iPhone.

**Work in progress.** Shifting Remote hasn't run in production yet. If something
breaks, [open an issue](https://github.com/shifting-labs/shifting/issues).

## Why

Keeping everything on your Mac has limits:

- **The phone is slow to reach the Mac.** iCloud takes several seconds each
  way and promises no delivery time. That's fine for a status check, but slow
  when an agent is waiting for your approval.
- **Nothing runs while the Mac sleeps** or is off the network.
- **Shifting runs only on a Mac.** Linux and Windows computers are left out,
  and so are Macs that shouldn't hold code, such as a company laptop.

## What it is

Two parts, used together or apart:

- **A message server.** Your phone, your Macs and your other devices keep a
  line open to it, the way a chat app does. Each message is sealed so only the
  device it's for can open it. The server passes it on without reading it.
  People on the same server can also chat with each other in Shifting for Mac,
  once each turns chat on, one to one or in groups; the server keeps those
  messages and can read them. The memo each person keeps there for themself is
  sealed too.
- **A task host.** The same Shifting backend that runs on your Mac, running on
  a server instead. It shows up as one more place a task can run: "My server"
  beside "Studio Mac".

And one more way in:

- **Shifting on any computer.** Where your work runs is a choice in Shifting's
  settings: on this Mac, or on your own server. On your own server, the app
  has no backend of its own and uses the task host's, so it runs on Linux too,
  and on Macs that shouldn't hold code.

## How it works

```mermaid
flowchart LR
    PHONE[iPhone] <-->|sealed| SERVER["Message server"]
    CLIENT["A computer working on<br/>the task host: Mac or Linux"] <-->|sealed| SERVER
    SERVER <-->|sealed| MAC["Studio Mac<br/>runs tasks itself"]
    SERVER <-->|sealed| HOST["Task host<br/>runs tasks on the server"]
    SERVER --> APNS["Apple push"] --> PHONE
```

- **Only people the server's admins invite get in.** Your own Mac sets up with
  a one-time line from the setup command, which makes you its admin. Everyone else
  joins with an invite. Each person approves their own next computers, which
  show the same six digits as one they have. Knowing the address lets nobody
  in, and phones join through their Mac.
- **A private network needs no domain.** On an IP address, the server uses a
  key of its own, and its address carries that key's fingerprint, as in
  `10.0.4.20 · 7F3A-91C2-0D5E-B846-21AC`. Each Mac checks it before sending anything.
- **Your Mac and the task host stay connected.** The phone connects while the
  app is open.
- **A closed phone still hears about what matters:** a notification through
  Apple, and running tasks on the lock screen as a Live Activity.
- **On the same Wi-Fi, the phone talks to the Mac directly.** If the server is
  down, the phone and the Mac fall back to iCloud, only slower.
- **You pick where each task runs:** on your Mac, or on the task host.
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
reported, the server's admin removes your account, or they're older than the server
keeps chat.

| What you turn on | Where tasks run | What leaves your Mac | Who can read it |
| --- | --- | --- | --- |
| Nothing | your Mac | calls to GitHub and your model providers, and your private iCloud | you, and those services |
| Messages through a server | your Mac | sealed messages, with device IDs, times and sizes, and which ones are status or notifications; when the Mac goes to sleep; your email, your account's number at Google or GitHub if you sign in with them, your GitHub username, and the Mac's name; your iPhone's push token, and a token for each Live Activity it shows, with that activity's phase, step count and start time | the server can't read messages; it sees who talks to whom, keeps a message, sealed, on its disk for up to a day until its device takes it, and keeps the push token a week after your iPhone last connects, and a Live Activity's token until it ends, 12 hours at most |
| Chat with people on the server | your Mac | your chat messages, with the pictures and files in them, your reactions and read marks; the chats and messages you pin; the words you search messages for, which it doesn't keep; your friends, requests and the people you block; the messages and people you report, and why; your groups and their topics; where you show it, how far your agent or your review is on a pull request: which one, the steps with their times and counts, and the commit it pushed; the names of the public GitHub repositories you follow in Shifting, never of private ones, from which it counts how many you share with someone; your memo, sealed, with when you added each note or file and how large it is | whoever runs the server, which keeps them, not sealed, for good or for the days it's set to; the people you write to, and everyone in a group, also who joins later; the server's admins, for a message someone reports and up to 5 before it, with their pictures made small; others on the server see your GitHub username and how many repositories you share, unless you turn that off; only your own devices open your memo |
| Tasks on a server | the server, for the repositories you pick | those repositories' code; the tasks' prompts, steps and results; agent sign-ins; a GitHub token | whoever runs the server |
| Work on your own server | the server, for everything | everything the app works on; the computer keeps only its keys and settings | whoever runs the server |

- **Tasks on a server are turned on one repository at a time.** A public
  repository needs one tap. A private or internal one shows what goes to the
  server and who runs it, and asks you to confirm for that repository.
- **The task host copies code from GitHub or GitLab.** The classic GitHub
  token the host asks for can reach repositories beyond those you pick.
  Only give it an account whose repositories you trust the host with.
  It never copies your Mac's folders, so changes you haven't pushed stay on your Mac.

## How it's run

- **On one small server,** yours or your company's, with a domain or on a
  private network.
- **You join** with the line the setup command prints, which makes you its admin.
  Anyone else joins with an invite from an admin. Phones follow their Mac.
- **Tasks run** on each person's Mac, or on a task host.
- **There are admins and members.** Admins invite and remove people. Company
  sign-in, roles beyond these two and an audit log aren't part of it.

## Set it up

### What you need

- **A small server** with a public IP, near where you are, running Linux with
  Docker and its Compose plugin. Messages alone need 1 core and 1 GB; a Cloud
  host needs 4 cores and 8 GB.
- **A domain or subdomain,** such as `shifting.example.com`, with an A record
  pointing at the server and no AAAA record: Docker would show everyone who
  comes over IPv6 to the server as one visitor, and they'd share its limits.
- **Ports 80 and 443 open.** Port 80 is only for the certificate.

### Start a self-hosted server

On the server:

```bash
git clone --depth 1 https://github.com/shifting-labs/shifting.git
cd shifting/remote/deploy
umask 077
printf 'SHIFTING_SERVER_HOST=shifting.example.com\nSHIFTING_SERVER_ADMIN=you@example.com\n' > .env
docker compose up -d
docker compose exec server shifting-server setup
```

Run the setup command in a private terminal. Its line gives admin access,
works once for 15 minutes and replaces the previous line. Using a new line for
an existing admin removes all their other devices. On your Mac, open **Settings → Remote server**,
paste it under **Invite or setup line** and choose **Continue**. That makes
your account, with you as the server's admin. The certificate comes from
Let's Encrypt and renews by itself.

### Add your devices and people

- **Your iPhone** follows your Mac: a phone paired in **Settings → iPhone
  access** reaches everything in your account, with nothing more to set up.
- **Your other computers** join from **Settings → Remote server**, under
  **Joined already**, with the server's address and your email. The new
  computer and one you have show the same six digits. Say they match on the
  new one, then choose **Approve** under **Waiting for you** on your Mac, or on
  your iPhone, and type the digits the new one shows.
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

- **Pictures and files** go into a message with the **+** beside it, and on the
  Mac also by dropping them on the chat or by pasting: up to 20 MB each, 10 in a
  message. The server keeps them, not sealed, as long as their message, and each
  person has 300 MB for all of theirs, in 5,000 files at most. **Settings →
  Chat** shows what you sent and deletes any of it for everyone. Where a picture
  or video was taken is left out of it before it leaves your Mac or iPhone; one
  it can't be left out of, such as a camera's raw photo, doesn't go. For more or
  less room, put it in megabytes in `.env` as
  `SHIFTING_SERVER_MEGABYTES_PER_PERSON`, or 0 for no files at all; then run
  `docker compose up -d` again. The server takes no more once its disk has less
  than 1 GB left. They're in the folder `files` beside its database. As it
  starts, those that database doesn't know move to `files-unknown`, and after 7
  days there they're deleted; started with the right database before that, it
  takes them back.
- **How far work on a pull request is** can stand in a chat it was mentioned in.
  The dialog that starts an agent or a review has a switch for it, off the first
  time; after that it's as you last left it in that chat. The card there and
  **Share progress** on the task's or the pull request's page turn it on and off
  while it goes on. The others see its steps with their times, how many files it
  read and changed, when it waits for you, and what it pushed or posted; never
  what you or the agent write, commands, file names, code that isn't pushed, or
  what a review found before you post it. Only its end notifies, and only those
  it was for. Your Mac says how it goes, so while that is asleep the card says
  since when it's paused.
- **How long chat is kept** is up to the server: for good, or for a number of
  days in `.env` as `SHIFTING_SERVER_CHAT_DAYS`, at least 30; then run
  `docker compose up -d` again. Messages older than that are deleted for good,
  with their pictures and files. A pinned message stays, a thread stays whole
  while people still write in it, and memos, friends and groups stay. Each chat
  says so where it starts, and so does **Settings → Chat**.
- **Memo**, the first row in **Chats**, is for you alone: notes, pictures and
  files, on every device of yours. Each is sealed on your device before it
  leaves, with keys the server never gets. A new device gets the keys from one
  of your others, the next time both are online and up to date. A task host
  never gets them, and a device you remove gets none made after that, but keeps
  what it could open. The first time a device meets another, it goes by what
  your server says about which one is a task host. If you lose all your
  devices, nobody can open the memo again. Its files are up to 20 MB each and
  count toward your 300 MB.
- **Block** is between two people: direct messages between them stop, and what
  the other writes in groups is hidden from the one who blocked them.
- **Report**, in the menu of a message, a request or a chat, tells the server's
  admins, who find it under **Reports** in their Chats on the Mac: a copy of the
  message and of up to 5 before it, their pictures made small, and who reported
  it. They delete the message, suspend whoever wrote it, or dismiss the report.
  The small pictures are made by the sender's app, so a program of someone's own
  can send a harmless one beside a rude picture: ask whoever reported it if the
  two don't fit. The copy goes once they have decided. After 90 days the rest
  goes too, or only who reported it while the account is still suspended. Nobody
  is told that they were reported, and an admin sees no report about themself.
- **Suspend** keeps someone off the server on all their devices, until an admin
  lets them back in from the same page. On the server, that's
  `docker compose exec server shifting-server suspend them@example.com`, and
  `unsuspend`. An admin can't be suspended.
- **Pictures, slurs and sexual words are covered** in messages from people who
  aren't your friends, and such words are left out of notifications, until you
  choose **Show**. The server looks for whole words of a short list in English,
  and never at what a picture shows. A switch in **Settings → Chat** turns that
  off for you.
- **An address for your admins** goes in `.env` as `SHIFTING_SERVER_CONTACT`,
  such as `admins@example.com`; then run `docker compose up -d` again. Everyone
  on the server can see it, and **Settings → Chat** offers **Email the admins**.

### Turn on the task host

```bash
docker compose --profile host up -d
```

The task host asks to join your account, and your Mac shows six digits under
**Waiting for you**. Type them into the host, then choose **Approve** on your
Mac and type the ones the host prints:

```bash
docker compose exec host shifting-host confirm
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

On your iPhone, open the task host and choose **Add**, then pick a repository.
A public one takes one tap. A private one first shows what goes to your server
and who can read it, and moves only once you turn on the switch naming it; for
an organization's, check that the organization allows its code on your
server. **Remove** deletes a repository's clone, worktrees and tasks from the
host, once no task runs there.

### Work on it from a computer

- **On a Mac,** choose where your work runs in **Settings → General**. **On
  your own server** keeps only this Mac's keys on it; switch back any time. A
  Mac that runs its own work opens the task host's window from **On your
  server** in its sidebar.
- **On Linux,** install the `.deb` from the latest release. Shifting there
  always works on your own server, and joins your account like your other
  computers. The release's AppImage needs a distribution that lets Chromium
  sandbox itself without a helper, which Ubuntu doesn't.

### Update

Before the first update from the stock Caddy image, back up the volumes and
stop the old proxy. Change ownership of its `caddy-data` volume and contents
to UID and GID 65532 so the new proxy can renew certificates. Keep keys
private and leave the separate `server-data` volume owned by UID 999.

```bash
git pull
docker compose --profile host pull
docker compose --profile host up -d
docker compose restart caddy
```

Without a task host, leave out `--profile host`. Caddy, which answers for the
domain, reads its settings only when it starts.

### Delete

- **A device:** under **Your devices** on another of your devices.
- **A person:** under **People** on an admin's Mac, or with
  `docker compose exec server shifting-server remove them@example.com`.
- **The task host:** `docker compose rm -sf host`, then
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
`10.0.4.20 · 7F3A-91C2-0D5E-B846-21AC`, and every device checks it.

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

## What it can't do

- **A closed iPhone app gets only notifications and lock-screen updates.** iOS
  doesn't let a closed app keep a connection open, so everything else arrives
  when you open the app.
- **Notifications go through Apple,** which promises no delivery time.
- **Live Activities show only a state and counts, never your words.** Apple
  draws them from plain data in the push, so nothing private goes there.
- **The server sees who talks to whom,** when, and how much, but never what's
  said, except in chat with other people.
- **Chat is only in Shifting for Mac.** The iPhone app has none.
- **A server that runs tasks holds your code, prompts, agent sign-ins and a
  GitHub token,** readable by whoever runs it: you, or your company.
- **It's one more thing to keep running:** a domain, a certificate and updates.
  While it's down, your phone and Mac fall back to iCloud's speed, and a
  computer working on your server waits for it.
- **Working on your own server goes through the network,** so each click takes
  a little longer, and the editor and the terminal aren't there.
