# Contributing to Shifting

Shifting is a macOS desktop app for daily GitHub pull-request and local agent
work. An Electron + React + TypeScript frontend talks to a local Spring Boot
sidecar on `127.0.0.1`. It first tries port `9527`, falls back to an OS-assigned
port if that port is occupied, and reports the selected port to Electron.

The current product boundary includes Home, watched repositories, GitHub
credentials, pull-request lists/details/actions, and the approved
worktree-scoped Codex and Claude agent-task surface. The previous task-agent
and staged development-flow systems remain deleted. Do not restore their APIs,
schemas, compatibility layers, or design assumptions; expand the current agent
service within the documented architecture and explicitly approved product scope.

## Prerequisites

| Tool | Version | Notes |
| --- | --- | --- |
| JDK | 25.0.5.1+ | Java 25 LTS; the Maven compiler targets Java 25, `./dev.sh` runs the backend on the newest one `/usr/libexec/java_home -v 25` finds, and CI selects the latest patch. |
| Maven | 3.9+ | Used for the local backend. |
| Node | 24.24.0 | Node 24 LTS is pinned in `.nvmrc` and used by CI. |
| npm | 11.21.3 | Bundled with Node 24.24.0. |
| macOS | 14+ | Required for the packaged desktop app. |
| Command Line Tools | 26+ | The macOS 26 SDK builds the dictation helper. `npm start` runs without it, with dictation unavailable; packaging requires it. |
| Xcode | 16+ | Full Xcode builds the native iPhone connection helper for packaging. Ordinary development can run without it, with iPhone access unavailable. |

No Docker or PostgreSQL installation is required. Runtime data is stored in a
local SQLite database.

Work on a Mac runs Shifting's own Codex: release `0.179.0`, the one the agent SDK
runs, which the app downloads as a part the first time Codex or DeepSeek is picked. The SDK, [shifting-codej](https://github.com/shifting-labs/shifting-codej),
comes from Maven Central at the `shifting-codej.version` in `backend/pom.xml`,
and its version starts with that Codex release (`0.179.0-1`). Packaging runs
`scripts/codex-bundle.mjs`, which takes OpenAI's files from its npm package and
keeps only files whose SHA-256 the SDK's jar records. They ship unchanged, with
OpenAI's signature. To package without downloading, point
`SHIFTING_CODEX_FROM` at a local install's vendor folder, such as
`$(npm root -g)/@openai/codex/node_modules/@openai/codex-darwin-arm64/vendor/aarch64-apple-darwin`.

When running from source, the SDK downloads and verifies its pinned Codex on
first use and caches it for later runs. Rebuilding with a new SDK release picks
up its corresponding CLI automatically. After a failed download, restart the
backend to retry. To use a separate install, set `SHIFTING_CODEX_EXECUTABLE` to
an executable that reports the pinned release or newer. The current SDK
records download checksums for Apple Silicon, so source runs on Intel Macs
require this override.

To move to a newer Codex, release shifting-codej on it, as its repository
describes, then set `shifting-codej.version` to that release. The next package
then carries the new Codex.

To try an SDK change in Shifting before it is released, install the SDK from its
checkout with `mvn install`, then build Shifting with
`-Dshifting-codej.version=` set to the SDK's `-SNAPSHOT` version.

Antigravity's terms do not allow shipping `agy`, so **Install** beside
**Antigravity** in **Settings → Agents → Models** runs Google's installer,
`curl -fsSL https://antigravity.google/cli/install.sh | bash`, in a terminal on
the user's click. Shifting never updates it; `agy` updates itself and must be
1.5.10 or newer. Then choose **Sign in** and **Check all**.
Select it for Development or Review there. If Shifting cannot find `agy` on
`PATH` or in `~/.local/bin`, set
`SHIFTING_ANTIGRAVITY_EXECUTABLE` to its absolute path before starting.
Attended Antigravity turns request approval for sandboxed commands. Review
turns in a shared checkout use read-only file tools. The connector currently
supports text input and runs without native web search, subagents, or steering.
Named accounts from **Add an account → Antigravity account…** each sign in to
their own profile under `agent-sdk/antigravity-accounts` in Shifting's runtime
directory, beside the default profile rather than inside it, because a session's
sandbox may write anywhere in its own profile. The CLI reports no signed-in
email, so Shifting cannot check which Google account a profile uses.

Shifting never installs or updates Claude Code; an older Claude CLI asks for
`claude update`. Choose **Check all** after upgrading.

The `0.179.0` minimum includes the GPT-6.1 Sol catalog added in Codex `0.159.1`.
Shifting discovers available models through the CLI's `model/list` response;
model names are not hard-coded in the picker. Model discovery refreshes at
startup and when a provider is checked again. Account availability still determines which
models the CLI exposes.

## Quick start

```bash
git clone https://github.com/shifting-labs/shifting.git
cd shifting
nvm install
./dev.sh
```

The dev launcher shows Maven's build progress and waits for the build to finish
before starting the backend's 60-second readiness timeout.
The dev backend runs a temporary copy of its built JAR so later Maven builds
cannot overwrite classes used by the running JVM. Restart `./dev.sh` to load
backend changes; the temporary copy is removed when that dev session exits.
`./dev.sh --light` builds the window once, as a packaged app does, and runs it
without Vite's server. It uses about 1 GB less memory, for when you use Shifting
rather than change its frontend: frontend changes show only after a restart.
The backend writes its ready port into that session's temporary directory;
`dev.sh` verifies `/hello`, prints the URL, and passes `SHIFTING_BACKEND_PORT`
to the frontend. When starting the backend and frontend separately, set that
variable for `npm start` if the backend selected a port other than `9527`.
Also set the same non-empty `SHIFTING_DESKTOP_SESSION_TOKEN` in both processes.
Every endpoint except `/hello` requires this secret in the
`X-Shifting-Session` header, which Electron supplies automatically, and
requests must address `127.0.0.1` or `localhost`.
`./dev.sh` and the packaged app configure the shared secret for you.

Agent turns have no wall-clock limit by default. Use **Stop this turn** to cancel
ongoing work. Set `shifting.agent.maximum-turn-runtime` to a positive duration
such as `2h` to impose a limit; `0` disables it. Restart Shifting to apply the
setting to newly accepted turns. Login checks and other short helper operations
keep their separate timeouts.

To diagnose agent-send latency, start the backend with
`--logging.level.io.github.shiftinglabs.shifting.agent.SendTiming=DEBUG` and, for the Codex
driver's phases, `--logging.level.io.github.shiftinglabs.codej.SendTiming=DEBUG`.
The opt-in `send-timing` lines contain phase names, epoch milliseconds, and correlation IDs, without
message text or credentials. They cover task naming and worktree preparation,
turn admission and persistence, Codex process/session startup, turn submission,
and first provider output before dispatch. Match task, turn, and client IDs
when comparing phases; `task.naming.background` uses a separate text-only provider
session after the first turn is accepted and is outside the Send critical path.
Time between the Codex turn acknowledgement and first output includes Codex
processing and network time, which these local timestamps cannot separate.
Eligible Codex conversations retain their task's idle process for up to five
minutes, with at most four idle processes. Set
`--shifting.agent.codex-process-reuse=false` to compare cold starts or disable
retention. The `codex.session.retained` and `turn.session.reused` timing phases
distinguish actual reuse from a conservative restart.

Local agent-task benchmarks use synthetic data and do not start providers or
read the app's database. Run them while other builds are idle:

- From `frontend/`, `npx vitest bench --run src/agents/transcript.bench.ts`
  measures transcript projection for 300, 1,500, and 3,000 tool events.
- From `backend/`, after the test-free install described below, run
  `mvn -pl :agent-core -Dtest=TestFileTaskLogStoreBenchmark -Dshifting.agent.log-benchmark=true -Dtest.java.options=-XX:TieredStopAtLevel=4 test`
  to measure validation, history paging, and replay of a 10,000-event log.

The benchmarks check their results but impose no timing thresholds on CI.
They measure local processing only, excluding model and network latency.

## Codex accounts

For separate work and personal ChatGPT logins, open **Settings → Agents →
Models**, choose **Add an account → Codex account…**, then **Codex login**, and
enter a name and email. **Add and sign in** opens Codex's browser flow for that
account's isolated profile. Choose the intended email and ChatGPT workspace in
the browser; Codex does not offer an email-prefill CLI flag. Shifting checks the
returned email after sign-in and again before task startup, refusing a different
account. Codex owns the OAuth credentials; Shifting does not copy the terminal's
login.

To keep a work account to an internal repository, add it in that repository's
**Model overrides**, sign in, then select it for **Development** and **Review**.
Adding a browser login alone does not replace model selections. Other
repositories cannot use a repository-owned account. Global accounts can be
restricted with **Use only here…** in their **…** menu. Existing tasks retain
their original account.

For Codex through a Responses-compatible gateway such as LiteLLM, choose
**Gateway token** in the same dialog. Enter a name, the API base URL (for
example, `https://llm.example.com/v1`), and a gateway token. Choose a standard
Codex model your gateway serves, such as `gpt-6-astra`, in Development or
Review. The model picker uses the installed Codex catalog; it does not discover
which routes your gateway permits.

Accounts can be global or added in a repository's **Model overrides**.
Repository accounts are selected for Development and Review after successful
model discovery. **Use only here…** restricts an existing global account.
Existing tasks retain their account; removing it deletes its encrypted token and
prevents later turns.

Each account has an isolated Codex home. Shifting configures a custom provider
with `wire_api = "responses"`, `requires_openai_auth = false`, and an `env_key`
pointing at its process-only `CODEJ_CODEX_GATEWAY_TOKEN`. Tokens are encrypted
with the saved API keys, omitted from launch arguments and configuration files,
and excluded from agent-run shells. No ChatGPT login is needed. The gateway
must support Responses streaming and tool calls. Native web search and WebSockets
are disabled for these accounts. Gateway readiness checks the CLI and local
configuration; authentication and model access are checked when a task runs.
Usage limits remain in your gateway's dashboard.

## Claude accounts

Settings → Agents → Models lists every account with its status, the default
Claude account among them, with Sign in when needed. Select a default Claude
model there for repositories that use global settings.

For a different account, in a repository's **Model overrides**, use **Add an
account → Claude account…**, enter a display name such as Work or Personal and
the account's email, then choose **Add and sign in**. Claude pre-fills that
email in its browser login. Shifting checks that the authenticated email matches
before marking the account ready; the account row shows the email reported by
Claude. Accounts added in repository settings belong only to that repository and
are selected for both Development and Review immediately. Other repositories
cannot see or run them. Accounts added under global **Models** are available to
every repository and can be selected as global defaults.

To reach Claude through an Anthropic-compatible gateway, such as a company
LiteLLM proxy, choose **Gateway token** in the same dialog and enter the
gateway's URL and token instead of an email. That account's Claude processes
get them as `ANTHROPIC_BASE_URL` and `ANTHROPIC_AUTH_TOKEN`; the token is stored
encrypted with the saved API keys and deleted with the account. Readiness skips
`claude auth status`, which reports a token-only login as signed out, and usage
limits are not shown. A gateway account can be global or belong to one
repository like any other, so a global default and a repository override can
mix a Claude login with a gateway.

For an account previously saved globally, open the intended repository's **Model
overrides** and choose **Use only here…** in the account's **…** menu. This
preserves its sign-in and selects it for both task types while preventing later
turns in other repositories from using it.

Each account uses its own Shifting profile and macOS Keychain entry, selected
automatically during both sign-in and execution. No password or OAuth token is
stored by Shifting. No manual profile path or shell configuration is needed.
Profiles stay in Shifting's application data directory, outside repositories
and their worktrees, so Git cannot accidentally commit or clean them.

Tears of time terminals for Claude tasks start with that task's account profile,
including terminals opened from the editor. Reopen an existing shell to pick up
this setting; changing repository defaults does not switch an existing task's account.

Readiness checks run with network access disabled: Claude's short status command
can otherwise start token rotation and exit before saving its replacement.
Usage probes keep their input open while the CLI's refresh lock or stored token
expiry indicates a pending refresh, including when usage is returned from cache.
Shifting inspects the CLI-owned credential entry for this shutdown check but
does not persist tokens, refresh them itself, or write the credential store.

Choose Development and Review directly from their account/model selectors. Account names are shown with the selection. New tasks use that choice; existing tasks keep the
account they started with, including later turns and resumed sessions, unless the user
changes a reviewer’s provider in its conversation composer. That choice applies to the
next accepted turn, with a fresh provider session when the provider changes. Accounts
can run concurrently across repositories. The default Claude profile remains
available for existing tasks and settings. DeepSeek API-key aliases can also be
selected as model defaults; saved key providers without an execution driver
remain disabled in the selector.

The login profile does not change the task's working directory or the user's
`HOME`. Tasks still run in their own worktrees and use the usual build caches,
including `~/.m2`; Shifting supplies `JAVA_HOME` for Java and Maven in Claude's
macOS sandbox.

Claude development and CI repair sessions run Maven outside the sandbox, because
Maven cannot log in to the sandbox's network proxy and so cannot download inside
it. Only a command that is the Maven call alone, `mvn`, `./mvnw`, or `mvnd`,
optionally after `cd <dir> &&`, runs outside; a pipe, redirect, chain, or
subshell keeps it sandboxed, and the session is told to run Maven bare. Auto
mode still reviews each such command, but the build, its plugins, and its tests
then have your file and network access. Reviews keep Maven, Gradle and npm
sandboxed with their own caches under the temporary folder, and can't write the
shared ones. Of `~/.m2`, `~/.gradle` and `~/.npm`, development and CI repair
sessions write only the folders that builds fill, so a build that changes
`settings.xml`, `init.d` or `gradle.properties` there fails in the sandbox.

Claude development, review, and CI repair sessions can use a running Docker
Desktop or OrbStack daemon for container-backed tests. The sandbox allows the
standard Docker sockets at `/var/run/docker.sock`, `~/.docker/run/docker.sock`,
and `~/.orbstack/run/docker.sock`. Read-only, text-only, and cherry-pick sessions
do not receive this allowance. Restart Shifting after changing its sandbox
configuration so newly opened or resumed provider sessions load the change.
Docker access includes control of the daemon's containers and host bind mounts;
it is not confined to the task worktree.

## Google Workspace

Google Workspace and Slack are experimental: both work with known limits, and
either may change or be replaced by a different approach.

Gmail, Google Calendar and agent access use the Google Workspace extension for
Gemini CLI as a local connector. With Node.js installed, choose **Settings →
Integrations → Google Workspace → Install** and **Add account**. Shifting needs
neither Gemini CLI nor a Gemini model subscription, and registers no OAuth
client of its own; the extension's hosted sign-in and the Google account's
policies decide whether sign-in succeeds. **Repair**, in its **…** menu,
reinstalls the connector's packages in place.

New installations fetch the upstream revision pinned in `WorkspaceConnector`
with Git; an existing `google-workspace` installation is reused. The default
directory is `~/.gemini/extensions/google-workspace`.
`shifting.google.extension-directory`, `shifting.google.node`, and
`shifting.google.npm` select non-default development installations.

Each account signs in under its own credential namespace and fallback folder in
`google-accounts` in Shifting's application data directory. A small Node bootstrap
loads the installed bundle with that namespace without editing the installation, and
fails closed when the bundle's layout is unsupported. **Remove** deletes the account's
Keychain items and fallback folder; Google keeps the grant. SQLite stores the
accounts' ids and addresses, of an email that a task came from the subject and where
it opens, and one that a step or a task sends whole, with its pull request.

The backend keeps one connector process per account while it is used, checks which
account it is signed in as, and reads mail and calendars on request. Nothing else it
reads is stored, except what an agent read of such an email, which stays in its task's
conversation. Sending, archiving, starring, answering invites and changing events run
after the user confirms them in the app. Only an email that their own sentence planned
for a pull request goes out by itself. HTML mail is parsed from the raw message with
Angus Mail and shown in a sandbox with remote images off; attachments wait in a
private temporary folder.

Each signed-in account is also listed in **Settings → MCP servers** as
**Google Workspace · email**, running the same connector as that account, so a
task can use Gmail, Calendar, Docs, Drive, Sheets, Slides and Chat when the user
picks it. **Ask about this** on an email opens the task composer with that server
picked. Without it, a development task can read the email it came from, through
`look_up`, and send one, through `send_email`, after the user allows the exact
message.

The connector at the pinned revision returns no profile photos or calendar
colours, sends no notice to guests when an event is changed or deleted, and
leaves an administrator's block on Google's own sign-in page.

Gmail shows a sender's site logo in place of a photo. The backend asks Google's
favicon service for the logo of the sender's registrable domain, keeps it with
the avatars and reads it again once it is a day old. Senders on the large
personal mail services, and sites without a logo, keep the plain person mark.

## Project layout

```text
.
├── backend/          # Maven reactor for the Spring Boot sidecar
│   ├── support/      # Strict JSON, the SQLite dialect, device signature checks
│   ├── core/         # Shared domain values and storage ports
│   ├── agent-spi/    # Provider contracts and normalized events
│   ├── agent-core/   # Agent task, turn, approval, queue, and retention logic
│   ├── persistence-sqlite/ # JPA, SQLite, and credential storage
│   ├── plugins/      # Google, Jira, GitHub and GitLab integration modules
│   ├── app-base/     # Agent helpers, model settings, text helpers, Git runner
│   ├── app-github/   # Existing GitHub clients, hosting connections and credentials
│   ├── app-git/      # Git history, workspaces, worktrees, and pull-request refresh
│   ├── app-review/   # Reviews, discussions, context, memory, and artifacts
│   ├── app-delivery/ # CI Autofix, cherry-picks, and rebases; beside app-review
│   ├── app-work/     # Agent task flows, work items, agenda, and assistant
│   └── app/          # Spring composition, HTTP, and executable packaging
├── frontend/         # Electron + React + TypeScript npm workspaces
│   ├── plugins/      # Google and Jira desktop integration packages
│   ├── packages/ui/  # Shared host-independent UI primitives
│   └── src/          # Main process, IPC bridge, Home, PR, and Settings UI
├── docs/             # Product design and system architecture
├── paper/            # Research paper: LaTeX source and reference check
├── website/          # Static product website, documentation, and design overview
└── dev.sh
```

## Building and verifying

Keep the [user documentation](website/documentation.md) focused on the
product's purpose, goals, and short guides that match current UI controls.
Keep `docs/` limited to [design.md](docs/design.md) and
[architecture.md](docs/architecture.md): durable product intent, ownership,
data flow, trust boundaries, and tradeoffs. Describe individual capabilities
as features in the website guide rather than maintaining public per-feature
specifications. Implementation contracts and verification belong with source
and tests. Keep user guides with the website and developer runbooks beside
their scripts. Use GitHub Releases for published release notes.

Developer runbooks: [agent shell](scripts/agent-e2e.md),
[CI Autofix shell](scripts/ci-autofix.md), and
[AtKit reviewer](scripts/atkit-reviewer.md).

Verify the touched modules or packages and their affected consumers during
iteration and before committing or handing off. Scoped checks are sufficient
to finish a contribution; a full backend or frontend run is not a default
completion requirement. Documentation-only changes need no application build
or test run.

For backend changes, install the reactor without tests once, then verify the
changed modules and their downstream dependents. List several changed modules
with commas, and add `-T 2` so independent modules, such as `app-review` and
`app-delivery`, build and test side by side:

```bash
cd backend
mvn -q -T 2 install -DskipTests -Dcheckstyle.skip -Dlicense.skip
mvn -T 2 -pl :app-review,:agent-core -amd verify
```

While working inside one module, `mvn -pl :app-git verify` runs only its own
tests. The install step puts this checkout's modules in the local Maven
repository; without it, `-pl` tests against whatever another checkout installed
last. Refresh the install after switching checkouts or changing dependencies
outside the selected modules. The install prepares dependencies; the scoped
`verify` runs the required checks without the skip flags.

Application modules share JUnit timeouts and test logging through the
`app-base` test JAR. Keep those settings in `app-base/src/test/resources`
so a test run finds only one copy of each configuration file.

To work on one backend integration and its shared dependencies without building
the executable application, use `-am` instead of `-amd`:

```bash
mvn -T 2 -pl :integration-google -am verify
mvn -T 2 -pl :integration-jira -am verify
```

These commands check upstream dependencies, not downstream consumers. Include
the downstream checks above before finishing a change to an integration. Run
the full `mvn -T 2 verify` only when shared build or dependency changes affect
the whole reactor, or the affected modules cannot be bounded.

The full backend verification checks license headers, Checkstyle, the retained
unit tests, and a full Spring context boot. Hibernate creates or updates the current SQLite
schema from the retained JPA entities. Since the app has no released user-data
migration contract yet, there is no migration history to maintain.

Frontend host checks:

```bash
cd frontend
npm run lint
npx tsc --noEmit
npm test
npm run package
```

For a change with bounded impact, run lint, type checking, and the relevant
tests with `npm test -- <test-path>`. Run `npm run package` when the change
affects application assembly, packaging, or bundled runtime behavior. Use the
full host test suite when the affected behavior cannot be bounded.

Desktop integration packages have their own build, type-check, lint, and test
targets. For a change confined to an integration, these workspace checks are
sufficient. From `frontend/`, for example:

```bash
npm run build --workspace @shifting/google
npm run typecheck --workspace @shifting/google
npm run lint --workspace @shifting/google
npm test --workspace @shifting/google
```

Use `@shifting/jira` for the other integration. Application builds assemble
the workspace packages before bundling. Keep application wiring
and cross-feature browser tests in the host, and provider behavior tests in the
owning package. Include checks for affected consuming packages and relevant
host behavior when shared UI, exported contracts, or application wiring change.

On pull requests, [CI](.github/workflows/ci.yml) selects checks from the
[changed paths](scripts/ci_jobs.py). A frontend source change runs the
static checks and all three frontend test jobs, since browser fixtures
use code across features. Backend source changes run the affected module
groups and their consumers. For example, a change under `app-work/src` runs
the services and app groups. Changes to lower layers or backend build files
run all three groups.
GitHub has few Macs, and a job can wait longer for one than every other check
takes, so these jobs run on Linux. A pull request gets a Mac in two cases.
One that changes packaging, dependencies or the bundled runtime builds and
smoke-tests the package. One that changes what Linux cannot show, such as
Electron, the editor, artifacts or how the backend runs processes, runs the
Mac tests.
Pushes to `main`, merge groups and manual runs run every job.
When adding an input shared across projects, update the selection rules
and run `python3 scripts/test_ci_jobs.py` from the repository root.

A frontend test that needs a Mac, for a window that holds the focus or for one
of Apple's tools, is named `.mac.test.ts`; Vitest leaves those out elsewhere. A
unit test of the Mac app's main process imports `src/fixtures/asMac.ts` first
and then runs anywhere.

The host Vitest run compiles the Tailwind utilities once and shares the CSS
with its workers. Each browser suite still builds its own bundle, and each
fixture run gets a fresh Electron profile. Vitest runs one worker for every
two cores, at most four, to leave room for Electron startup and shutdown. On CI,
Vitest deals the test files out to three Linux jobs, so a new file needs no CI
change. Each job runs three workers, each with an Xvfb display of its own,
since windows that share a display take the focus from each other. Those
runners take two to four times as long as a developer Mac, so a browser suite
sets its test and hook limits for a Mac and wraps them in `deadline()` from
`src/fixtures/browserFixture.ts`, which triples them on CI.
CI retains each group's backend Surefire reports and frontend JUnit report for
seven days, including failed runs, so failures and per-test timings can be
inspected from the run's artifacts.

Packaging uses JDK 25's `jlink` to create `frontend/vendor/jre` and puts it in
`Engine.bundle` with its license notices. The JAR ships in `Backend.bundle`
so a backend update can reuse the installed Java runtime. Build on a Mac of the target
architecture (arm64 or x64), with `JAVA_HOME` pointing to a matching JDK 25;
when unset, the build uses `/usr/libexec/java_home -v 25`. The runtime retains
JDK modules for reflective loading and provider helpers. It leaves out developer
tools that neither the backend nor the editor's Java server loads, such as the
compiler, javadoc, and jshell, and the build-only `jdk.jlink` and `jdk.jpackage`
modules so Temurin's runtime linking works without a `jmods` directory. ZIP
level 6 compresses runtime resources while preserving this module set and its license notices. It is rebuilt when the
source JDK changes.
Release CI uses the latest Temurin 25 patch; Java security updates reach users
through new Shifting releases.

The app itself is small: it holds the screens, the iPhone and dictation helpers
and the link helper a client of your account runs. What work on a Mac needs
beyond it comes in four independently signed bundles. Settings shows Java
and the backend together as the engine, alongside the editor and Codex.
Packaging builds them into `frontend/vendor/parts` with
`scripts/part-bundles.mjs` and zips them into `frontend/out/parts`.
Every package carries `parts.json` with each ZIP's size and SHA-256. Only
`SHIFTING_CARRY_PARTS=1` includes the bundles themselves. An unsigned package
fetches its parts from a folder laid out like a release when
`SHIFTING_RELEASES_URL` names it, such as `http://127.0.0.1:8791` serving
`download/v<version>/` with `update-darwin-<arch>.json` and the part zips. Run
`node --test scripts/part-bundles.test.mjs` for the build script's checks.

Linux's app is a client of your account alone. From `frontend/`,
`SHIFTING_CLIENT_ONLY=1 npm run package -- --platform=linux --arch=x64`
packages it with the link helper, which the hook builds in Docker's
`swift:6.3.3` image with Swift's static Linux SDK, so it runs on any
distribution; the SDK installs into a Docker volume once. Then, on Linux,
`node scripts/linux-packages.mjs linux-x64` makes the .deb and AppImage
into `frontend/out/make`.

GitHub releases use Developer ID signing and Apple notarization. See the
[macOS release runbook](scripts/macos-release.md) for certificate secrets,
notarization access, and verification before publishing.

Two minutes after a start on a new engine, the installed app makes a class cache
that takes about half the time off later starts: `src/startCache.ts` unpacks the
JAR and lets Java keep the classes of one start on an empty folder. It lies in
`Start cache` in the app's data folder, takes about 230 MB, fits only that
engine and its Java options, and adds about 130 MB to the backend's memory. A
folder that holds `failed` means that engine starts without one. Source runs
through `./dev.sh` have none.

The IDE's Java language server uses an installed JDK 25 or newer when
available, otherwise the backend's Java runtime. The IDE bundle omits the
Java extension's duplicate runtime. `node scripts/test-packaged-ide.mjs`
checks the pinned Node version and starts the language server with the
shared Java runtime and an empty `PATH`.

The editor manifest pins a separate Node patch within the extension
host's ABI. Until the editor can use a newer Rust extension, the build
recompiles its JavaScript client from matching upstream sources with
patched dependencies and npm lifecycle scripts disabled. Update the
VSIX, source revision and checksums together. Remove the rebuild when
the compatible upstream client includes the fixes.

Work on a Mac launches the engine's Java directly, so users do not need a
separate JDK. Development still uses the tools listed above. Verify runtime
packaging and start the packaged backend with an empty `PATH` and no
`JAVA_HOME` from the repository root:

```bash
node --test scripts/java-runtime.test.mjs
node --test scripts/codex-bundle.test.mjs
node scripts/test-packaged-backend.mjs
```

Forge compiles the on-device dictation helper into `frontend/vendor/dictation`
with `scripts/dictation-helper.mjs`, rebuilding it when its Swift source or the
SDK changes. The helper uses only macOS 26 frameworks, so installed users need
no developer tools. Run `node --test scripts/dictation-helper.test.mjs` to check
the build script and, after packaging, `node scripts/test-packaged-dictation.mjs`
to check the bundled helper.

For **Settings → General → Lid closed**, Forge builds a small app named Shifting
into `frontend/vendor/sleep-permission` with `scripts/mac-apps.mjs`.
It only asks for the administrator's password to add or remove the sudoers rule
that lets Shifting run `pmset -a disablesleep 0|1`. macOS titles that password
sheet with the app that asks, and never lets a sandboxed app ask, so it is its
own app without a sandbox rather than part of the iPhone helper. It needs Swift
but not the macOS 26 SDK; a release signs it with the app's Developer ID. The
same script builds `frontend/vendor/passwords`, a second such app that reads a
Chrome-family browser's Keychain key for **Import from…** and asks for Touch ID
or the Mac password before a saved password is shown or filled: a sandboxed app
can't read another app's Keychain item. It answers only a caller signed by its
own team. Run `node --test scripts/mac-apps.test.mjs` to check the build script,
the exact script root runs, and the password app's refusals.

Forge also bundles the native iPhone connection helper from
`apple/Shifting.xcodeproj`. When `apple/Local.xcconfig` sets `DEVELOPMENT_TEAM`,
development and local packaging build it signed for that team with CloudKit on,
letting Xcode update its development profile; if that signed build fails, the
start stops and names the fix rather than quietly turning iPhone access off.
Without a team, it builds unsigned with CloudKit disabled. To use a helper built
elsewhere, set `SHIFTING_COMPANION_HELPER_APP` to the complete, already
provisioned `ShiftingMacHelper.app`; it is copied without changing its signature
or embedded profile. A development helper cannot be included in a signed
release; production CloudKit provisioning remains separate. See the
[Apple development guide](apple/README.md) for signing and pairing setup.
Run `node --test scripts/companion-helper.test.mjs` for the build-script checks.

Electron 44 requires a code-signed macOS app to display native PR and task
notifications. Unsigned development and packaged builds still show PR updates
and task alerts inside Shifting.

## Code style

Backend Java follows the checked-in Trino-derived Checkstyle rules. Prefer
records for DTOs and immutable values at boundaries.

Keep public collection signatures on JDK interfaces, but use Guava immutable
implementations for values and defensive copies. Do not use JDK
`List.of/copyOf`, `Set.of/copyOf`, or `Map.of/copyOf` in new production code,
tests, or HTTP request bodies; use the corresponding `ImmutableList`,
`ImmutableSet`, or `ImmutableMap` factory. Pass collection arguments directly
to `ImmutableList.copyOf`, `ImmutableSet.copyOf`, and `ImmutableMap.copyOf`;
do not wrap them in `requireNonNull`, because the immutable-copy operation
already rejects null collections and elements.

Keep independently useful records as top-level types. Nest a record in a
service, client, or controller only when it is private implementation data or
belongs exclusively to that enclosing API contract. Reuse the module's shared
validation helper for repeated non-blank and bounded-text checks instead of
duplicating local methods.

Some work has one shared home; use it instead of writing your own:

- `DevelopmentModel` asks the user's development model for text, and
  `TextOnlyHelper.readJson` reads an answer that is JSON.
- `BackgroundWorker` runs a class's jobs one after another, logs the ones that
  fail, and stops with its owner.
- `StableIds.stableId` turns text into an id that is the same every time.
- A record that is copied with changes gets a Lombok `toBuilder()`, so each copy
  names only what changes.
- A tool for a task's agent belongs to its feature, which offers it through
  `TaskTools`. `ToolGroup` alone says which sessions get it, and in which order,
  and `UserWrite` asks before a tool writes as the user.

State guards use Guava `Preconditions.checkState` rather than a hand-written
`if (...) { throw new IllegalStateException(...); }`, the same way argument
checks already use `checkArgument`. Keep the plain `throw` where `checkState`
would hurt readability: wrapping a caught exception, throwing after a side
effect such as destroying a process, or a fall-through throw at the end of a
multi-branch block.

Refer to types by their simple name and an import, not by a fully qualified
name inline (`Optional.empty()`, not `java.util.Optional.empty()`). Qualify
inline only when two types in scope share a simple name.

Lines may run to 180 characters. Do not wrap a statement that fits: a
precondition check, an assertion, a mock stub, or a log call belongs on one
line. Wrap only where the line break carries meaning — a multi-line boolean
expression broken at `||`/`&&`, a text block, or a lambda with a statement
body.

Frontend code uses React 19 function components and hooks, strict TypeScript,
and the Slate design system:

- `frontend/src/css/tokens.css` holds its tokens. Use them for every color,
  font, corner, and shadow instead of writing values. Accent green is only for
  links, the AI mark, keyboard focus, and the open task's chip in the work list.
- `@shifting/ui/slate` holds its components: shadcn/ui's, styled with Tailwind,
  and Slate's own. Use one before styling an element of your own, and write
  page layout in plain CSS.
- What happens between two states has shared parts too, so every screen waits,
  fails and moves alike. A button whose own action runs takes `pending` and
  keeps its words, its size and the focus; `WaitButton` follows the promise its
  click returns, and `SaveButton` also says on its settings row why a change was
  not kept. A read that failed is a `Failure` with a way on, and nothing is
  called empty before it was read. A failed read in the background stays silent
  while there is something to show.
- What opens and closes says so with `data-soft` and then moves by itself, a
  menu hears the keyboard through `useMenu`, and a list whose rows change places
  uses `useListMotion` and `useStillRows`. `say` tells in one line what the user
  just did and can't see.
- The second press of a double click counts only on the button that the first
  one pressed, and the key that led to a field does nothing in there for 0.4
  seconds. Buttons that are pressed quickly one after another, such as the × of
  web pages, share a `data-again`. A press that puts another button under the
  keyboard calls `pressedAway()`.
- Times are tokens: `--motion-fast` for hover and whatever leaves,
  `--motion-base` for what arrives, `--motion-move` for what crosses the window.
  What a key opens or moves is there at once. With Reduce Motion nothing
  travels; what only fades uses `--fade-in` and `--fade-out`, which stay.
- The editor window loads the tokens but not Tailwind, whose class names could
  match VS Code's. A part it shares with other windows uses plain CSS.

Do not add another component library, state manager, or CSS framework without
discussing it first.

Comments should explain a non-obvious reason or constraint, not narrate the
code.

## Database

- Runtime database: `~/Library/Application Support/Shifting/shifting.db`
- Managed clones and task worktrees: `~/.shifting/workspaces`, outside
  Application Support because a space in a checkout's path breaks project
  tests that turn file paths into URLs. On its first start, a backend moves
  workspaces it finds beside its database to that root. Folders an older
  database left there are listed on the Resources page under Free up disk
  space; nothing removes them on its own.
- Test databases: unique SQLite files under the system temporary directory
- Single backend: startup locks `backend.lock` in the runtime directory and
  exits when another backend holds it, so quit a running Shifting or `./dev.sh`
  before starting a second one
- Schema management: `spring.jpa.hibernate.ddl-auto=update` in production and
  `create-drop` in tests

Schema changes currently move forward by changing the JPA model. Reset local
development data with `./dev.sh --reset-data` when an incompatible redesign
lands.

## Architectural constraints

- Use Electron `WebContentsView`, never `<webview>` or `BrowserView`.
- Keep `@vitejs/plugin-react` on 4.x with the current Vite 7 build.
- Use the `react-jsx` TypeScript transform and React function components.
- Never write to GitHub without the user's click, the user's words, or a decision the user handed to the Assistant.
- The backend is a localhost sidecar, not a remotely exposed service, also when
  it runs on a server as a [Shifting Remote](remote/README.md) task host.
- Keep dependencies and abstractions proportionate to the current product.

## Testing

- Backend: JUnit 6, Mockito, and focused Spring tests.
- Frontend: Vitest for current pure behavior; component tests may be added when
  they protect meaningful interaction logic.
- Add tests for new behavior in the same surface. Do not preserve tests for
  deleted compatibility or speculative architecture.

## Commit messages

Use a capitalized imperative subject with no trailing period. Keep one logical
change per commit and omit a body when the subject is self-explanatory. Do not
add AI co-author trailers.
