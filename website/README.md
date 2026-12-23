# Shifting website

The product landing page, user documentation, and design overview are
static HTML and CSS in `dist/`. They need no dependency installation or build
step. The logo comes from the repository's `assets/logo.svg`; typography uses
Geist and Geist Mono from Google Fonts with system fallbacks. Icons are inline
[Phosphor](https://phosphoricons.com) paths (MIT), except the GitLab card's
tanuki from [Simple Icons](https://simpleicons.org) (CC0), which the app also
uses, and the Cloud page's from [Lucide](https://lucide.dev) (ISC). No
analytics, account system, or application data is embedded.

The landing page's download buttons resolve the latest stable GitHub release's
Apple silicon DMG through the public GitHub API. They fall back to the latest
release page if the request fails or no matching installer is available. The
release-notes link also offers the ZIP. Verify the resolver with
`node --test scripts/website-download.test.mjs` from the repository root.

The landing page stays short: a headline with one line, the tools it works
with, the Assistant's band with its loop, four steps, and links to its guide
and the design paper, three values, the iPhone row, and the download, each with
a sentence or less. Framed bands separate the sections, and screenshots sit on
flat gray panels. Put feature details in the guides, not on the landing page.
Every page's header links the paper.

Keep the visual system closed. The dark values at the top of `style.css` are
tinted toward one blue accent, filled for the call to action and lighter for
links, labels and focus. The primary button
and the landing hero carry the accent's soft glow, and hero headings a gradient
on their text. The logo keeps its own violet. Font sizes use the Tailwind
type scale with its paired line heights, and spacing uses 0, 2, 4, 8, 12, 16,
24, 32, 40, 48, 64, 80, or 96 pixels. Motion uses the shared `--ease` curve,
300 ms for color and 700 ms for the one-time section rise in `reveal.js`,
which keeps the fade and drops the movement under reduced motion. Labels use
sentence case.

The Cloud's pages, in `cloud/`, are a site of their own: the overview, the
docs that say what's different from Shifting and what the service promises,
and what it keeps about people. Shifting's pages describe Shifting alone and
only link there; whatever is true only of the service belongs in `cloud/`. The
folder brings its own styles, fonts and pictures and loads nothing from
outside, so it can be served anywhere by itself, and its links to Shifting's
pages are whole addresses. The site also answers at `cloud.html`, which only
leads into the folder. A part people can't use yet says "Work in progress",
and a promise names what it covers: what runs on our computers, we can read.
Its layout is `cloud.css`, with `style.css`'s colors, type and accent, labels
in capitals, and the iPhone screenshot in a phone frame. Until the service
opens, its sign-up button is off and it shows no price.

## Publish with GitHub Pages

The public address is [shifting-labs.github.io/shifting](https://shifting-labs.github.io/shifting/).
Enable it once in the repository's **Settings → Pages → Build and deployment**
by selecting **GitHub Actions** as the source.

The [Deploy website workflow](../.github/workflows/website.yml) publishes
`website/dist/` when that directory or the workflow changes on `main`. It can
also run manually from **Actions → Deploy website → Run workflow**. Wait for
the deployment to succeed before opening the site. No app build is needed.

## Preview and edit

From the repository root, preview with:

```sh
python3 -m http.server 4173 --bind 127.0.0.1 --directory website/dist
```

Open `http://127.0.0.1:4173/`. Check the landing page, Docs index, eight topic
guides, design page, the design paper and its Save as PDF print layout, the Cloud's three pages, and `404.html`; also check navigation,
topic links, section reveals, the still cursor under reduced motion, and
narrow layouts after edits. GitHub Pages serves `404.html` for missing pages;
its relative links resolve for missing top-level pages only. The user guide lives in [`documentation.md`](documentation.md) and
is presented in the Docs index (`dist/documentation.html`) and eight focused
`dist/guide-*.html` pages. Keep their instructions consistent with the Markdown
guide and current app controls. Keep the repository README headline and summary
aligned with the landing page. Prefer a short introduction and three or four
steps per task; leave implementation contracts in source. The Docs index keeps
old topic links working through `doc-links.js`; use direct guide links elsewhere
on the website. The two public design documents are
[`docs/design.md`](../docs/design.md) and
[`docs/architecture.md`](../docs/architecture.md). Keep their durable product
intent and architecture separate from user-facing feature descriptions. Do not
publish internal specifications, implementation notes, or unverified release
claims.

The `dist/assets/app-*` images show the app's actual React components in its
dark palette, captured at 2× scale. The landing page shows the Assistant on
Home and the iPhone app; the Assistant guide shows the open bar and
dictation; the Agents guide shows the two ways to add a rule; the iPhone guide
shows the iPhone app.
`app-development.jpg` and `app-ask-agent.jpg` are the app's own onboarding
previews (`frontend/src/onboarding/FeaturePreview.tsx` imports them); the
website does not show them. They show the whole app at 1440 × 900 with the
Tasks list in `example/harbor`: a finished task beside its Changes, and the
same task's draft pull request with a reviewer's comment and its open private
thread. Their light copies are `development-light.jpg` and `review-light.jpg`
in `frontend/src/onboarding/assets`, and `assistant-light.jpg` there is cut
from `assistant-light.png` like `app-assistant.jpg`.

`app-assistant.jpg` comes from the Assistant browser test's screenshot mode,
cropped from the dark capture: from `frontend/`, run
`src/assistant/assistantBrowser.test.ts` with
`SHIFTING_ASSISTANT_SCREENSHOTS=<folder>` through `npx vitest run`. It is the
open bar in `assistant-dark.png`, with 40 pixels of the page around it.
Leave out views whose sample text names a real repository.

`app-dictation.gif` and its reduced-motion still `app-dictation.jpg` come from
the `start` story of `src/assistant/dictationMovieBrowser.test.ts`: from
`frontend/`, run it with `SHIFTING_DICTATION_FRAMES=<folder>` through
`npx vitest run`. It writes each dark 2× frame as a PNG, plus `holds.json` with
each frame's hold in milliseconds. Encode the frames in order at 1100 × 700,
halving each frame, with one 256-color palette per frame, no dithering, and
unused colors dropped, for example with Pillow's `reduce(2)`, fast octree
quantizer, and `optimize`; one shared palette turns the window buttons and
running spinner gray. The story talks hands-free with no pointer, as the
default Voice setting does: once the words stop, the strip counts down in real
seconds and the words send themselves. The still is `frame-08.png`, where the
strip shows the words as heard and the countdown starting.

`app-home.webp` and its reduced-motion still `app-home.jpg` show the
Assistant's band loop on Home. They come from
`src/home/homeMovieBrowser.test.ts`: from `frontend/`, run it with
`SHIFTING_HOME_MOVIE_FRAMES=<folder>` through `npx vitest run`. Decide shows a
pull request's description, goes down to the drafted reply and sends it,
answers an agent's question, and merges the user's approved pull request, one
card at a time and each after its five seconds with Undo; Today then offers the
next pick, and Start marks it as started. Encode the frames in order as an
animated WebP at their full 2200 × 1400 size, with each frame's hold and
quality 70, for example Pillow's `save_all` with `duration` and `method=6`. The
still is the first frame as a JPEG.

`app-rules.webp` and its reduced-motion still `app-rules.jpg` show Settings →
Rules and Add a rule over it. They come from `src/rules/rulesMovieBrowser.test.ts`:
from `frontend/`, run it with `SHIFTING_RULES_MOVIE_FRAMES=<folder>` through
`npx vitest run`. The page lists Shifting's built-in pull request rules and one
is switched off; then two suggestions and a rule typed with Enter each become
their own item, one is taken out, and one save lists the new rules after the
built-in ones. Encode the frames like the Home loop, at their full 2200 × 1920
size. The still is `frame-07.png`, with three items listed.

`app-rules-assistant.jpg` comes from the Assistant browser test's screenshot
mode, like `app-assistant.jpg`: the open bar in `assistant-rules-dark.png`,
with 40 pixels of the page around it. The conversation asks what makes a pull
request good, and the card offers three rules as items.

`app-iphone.webp` and its still `app-iphone.jpg` show the iPhone app on its
sample data, as the App Store screenshots in `apple/AppStore/` do. Build the
Debug app for an iPhone 17 Pro simulator with `CODE_SIGNING_ALLOWED=NO
SHIFTING_CLOUDKIT_ENABLED=NO`, set the status bar to 9:41 and the appearance to
dark, and launch it with `--ui-sample`. Take `xcrun simctl io <id> screenshot`
on Decide, after Allow once with its Undo, on the next card, and on Today; the
last four frames are launches with `--ui-screen work`, `pr-142`, `pr-checks`
and `chat`. Encode the eight frames at half size, 603 × 1311, as an animated
WebP like the Home loop, holding them 2.2, 1.3, 1.8, 2.2, 1.5, 1.8, 1.8 and
2.6 seconds. The still is the first frame.

Capture through an isolated browser fixture with sample bridge data, blocked
external images and connections, and no live provider or backend. The Assistant
uses `AssistantPanel` with anonymous conversation, receipt, and waiting-card
fixtures; Home uses `HomePage` beside `AppSidebar` with queue, question, and
pick fixtures. Both use the fictional `example/harbor` repository with generic
contributor labels. These are illustrative sample outcomes, not live provider
results. Never capture
credentials or private active work. Use generic contributor labels, not real
personal names or usernames. Keep screenshot provenance here; omit capture
metadata and technical captions from the landing page.

`.openai/hosting.json` identifies the existing Sites project and declares the
static directory. Reuse that project for updates. Source synchronization and
deployment should use an isolated Site checkout, not initialize a nested Git
repository here or push the desktop app's source to the hosting repository. The
Site starts private; changing the audience is a separate explicit decision.

Any static host can serve `dist/` as-is. Internal links are relative so the site
can also be served beneath a project path.
