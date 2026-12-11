# AtKit reviewer

`atkit-reviewer.mjs` lets AtKit's review experiments run Shifting's pull-request
review as a command reviewer. AtKit runs it in a copy of each task, with
`ATKIT_REPOSITORY`, `ATKIT_PULL`, `ATKIT_BASE`, `ATKIT_START`, `ATKIT_CUTOFF`
and `ATKIT_OUT` set. The command asks the running backend for one replay review
of the change from the base to the start, waits for it to end, and writes the
review to `ATKIT_OUT` in the shape GitHub takes to create a review: findings on
lines as `comments`, findings about the whole change in `body`, and the tokens
the review used in `usage`. Its tokens count the review's own turns and its
second reader and checker sessions. Nothing is posted, and the backend reads
nothing from GitHub for it.

## Before a run

1. Quit the installed Shifting: one backend runs at a time.
2. Start `./dev.sh` from the checkout you want measured, in your own terminal.
   The command reads the session token `./dev.sh` writes. Set
   `SHIFTING_BACKEND_PORT` when `./dev.sh` printed a port other than `9527`.
3. In Shifting, set the Review model of the workspace that watches the
   experiment's repository. Every review runs with it, and the command prints
   it in the run's log.
4. Keep the Mac awake: AtKit runs a review again when the machine slept through
   it.

## The reviewer entry

Add the command to `reviewers` in the experiment's `experiment.json`:

```json
"reviewers": [{"name": "shifting", "command": ["node", "/path/to/shifting/scripts/atkit-reviewer.mjs", "--minutes", "85"]}]
```

- `--minutes N` is required. AtKit stops a command at the experiment's `limit`
  by killing it, and a killed command cannot stop its review, which would go on
  using tokens. Give a time under the limit; the command stops the review then
  and fails.
- `--memory` gives the review the repository's memory, leaving out what came
  from that pull request, what any source wrote from `ATKIT_CUTOFF` on, and
  what the user edited since. Without it the review has no memory, like the
  agents AtKit compares it with.
- `--workspace ID` names the workspace when more than one watches the
  repository.

## Limits

- A review that waits for an approval is stopped, and the run fails: no one
  helps a reviewer during an experiment.
- A review that ends without finishing writes no review, so AtKit counts the run
  as unread, and the run's log says why.
- The review works in a worktree of Shifting's own clone, which holds commits
  after the start, and its sessions can reach the network. It is told not to
  read later commits or fetch, and nothing enforces that, which is why AtKit
  treats a command reviewer as trusted.
