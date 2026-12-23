/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
import { flushSync } from 'react-dom';
import { createFixtureRoot } from '../../fixtures/reactFixture';
import { assert, changeInput, element, settle, until } from '../../fixtures/harness';
import { NO_CHAT, type ChatAction, type ChatMessage, type ChatState } from '@shifting/remote/contracts';
import { ZOOM_REFERENCE } from '../../githubReference';
import { prDetail, timelineActivity, timelineComment } from '../../pulls/fixtures/pullRequest';
import { CardHeader } from '../../pulls/PullOverview';
import type { ComposerItemDto, PullRequestDetailDto } from '../../types';
import ChatsPage from '../ChatsPage';
import '../../index.css';

const REPO = 'https://github.com/harbor/mirror';
const DANA = { id: 1002, login: 'dana-example' };
const KIM = { id: 1003, login: 'kim-example' };
const LEE = { id: 1004, login: 'lee-example' };
const NOON = new Date('2026-12-22T09:41').getTime();
const check = (category: PullRequestDetailDto['checkRuns'][number]['category'], index: number) => ({ remoteId: index, name: `check ${index}`, status: null, conclusion: null, detailsUrl: null,
  source: null, startedAt: null, completedAt: null, category });

const PULLS: Record<number, PullRequestDetailDto> = {
  491: prDetail({ repo: 'harbor/mirror', number: 491, title: 'Document mirror timeouts and retries', author: 'kim-example', draft: true, baseRef: 'main', headRef: 'docs-retries', additions: 86, deletions: 12,
    changedFiles: 3, checkRuns: [check('successful', 1), check('successful', 2), check('pending', 3)] }),
  482: prDetail({ repo: 'harbor/mirror', number: 482, title: 'Cap the retry wait at 30 seconds', author: 'dana-example', state: 'merged', mergedAt: '2026-12-21T17:20:00Z', baseRef: 'main', headRef: 'retry-cap',
    additions: 27, deletions: 3, changedFiles: 2, approvalCount: 1, checkRuns: [check('successful', 1)], recentActivity: [timelineActivity({}, { path: 'src/net/retry.ts', line: 41, originalLine: 41, side: 'RIGHT', resolved: false,
        diffHunk: '@@ -38,3 +38,5 @@ export async function get(url: string) {\n   const response = await fetch(url);\n-  if (!response.ok) throw new Error(url);\n+  if (response.ok) return response;\n+  const wait = Number(response.headers.get(\'Retry-After\'));\n+  await sleep(wait * 1000);',
        comments: [timelineComment({ remoteId: 77, actor: 'kim-example', timestamp: '2026-12-21T16:58:00Z',
          body: 'This waits as long as the server says. A bad mirror can send `Retry-After: 86400` and we hang for a day. Cap it at 30 s?\n\n![Shot](https://evil.example/shot.png)' })] })] }),
};
const LINES = '3f2a91c0'.repeat(5);
const say = (number: number, from: typeof KIM, minutesAgo: number, text: string): ChatMessage => ({ id: `message-${number}`, number, change: number, from, text, sentAt: NOON - minutesAgo * 60_000, deleted: false, reaches: [], reactions: [] });
const MESSAGES = [
  say(1, KIM, 1000, `Read your retry change. Before I approve, one thing on the backoff:\n\n${REPO}/pull/482#discussion_r77`),
  say(2, DANA, 986, `Good catch. Capped at 30 s in ${REPO}/commit/${LINES}, the change is in harbor/mirror#482.`),
  say(3, KIM, 40, 'Next is the mirror list cache. I opened the issue and put you on it: harbor/mirror#455'),
  say(4, DANA, 26, 'On it. This write-up on retry budgets is a good read first: https://example.com/posts/retry-budgets'),
  say(5, KIM, 3, `Can you look at ${REPO}/pull/491 when you get a chance? It’s the docs for private/secret#7.`),
];
const STATE: ChatState = { ...NO_CHAT, link: 'connected', conversations: { talk: { id: 'talk', status: 'open', members: [{ github: DANA, read: 5 }, { github: KIM, read: 5 }], unread: 0, mentions: 0, muted: false, pinned: false, pins: [],
  messages: MESSAGES, whole: true, loading: false, past: null, threads: {}, latest: 5, change: 0, heard: 0, listed: true } },
people: { privacy: { messages: 'shared', requests: 'anyone', findable: true, receipts: true }, notifications: { direct: true, mentions: true, groups: false, showText: false }, friends: [{ github: KIM, shared: 3 }, { github: LEE, shared: 1 }],
  incoming: [], outgoing: [], blocked: [] } };
const ITEMS: Record<string, ComposerItemDto[]> = {
  PR: [{ ref: 'pr:harbor/mirror#491', title: 'Document mirror timeouts and retries', number: '#491', where: 'harbor/mirror', at: '2026-12-22T08:00:00Z' },
    { ref: 'pr:tools/inner#4', title: 'On another host', number: '#4', where: 'tools/inner', at: '2026-12-22T09:00:00Z' }],
  ISSUE: [{ ref: 'issue:w:harbor/mirror#455', title: 'Downloads never retry after a 503', number: '#455', where: 'harbor/mirror', at: '2026-12-22T09:00:00Z' }],
};

const did: ChatAction[] = [];
const refreshed: [number, boolean | undefined][] = [];
const zoomed: unknown[] = [];

export async function run(): Promise<{ passed: true }> {
  window.addEventListener(ZOOM_REFERENCE, event => { zoomed.push((event as CustomEvent).detail); });
  Date.now = () => NOON;
  const bridge: Record<string, unknown> = {
    getChat: async () => ({ number: 1, state: STATE }), chat: async (action: ChatAction) => { did.push(action); },
    fetchPullRequestDetailByRef: async (repo: string, number: number) => { if (repo !== 'harbor/mirror' || !(number in PULLS)) throw new Error('Not Found'); return PULLS[number]; },
    refreshPullRequestDetailByRef: async (_repo: string, number: number, _checks: boolean, comments?: boolean) => { refreshed.push([number, comments]); return { full: true, detail: PULLS[number], status: null }; },
    fetchGitHubIssuePreview: async (_owner: string, repo: string, number: number) => {
      if (repo !== 'mirror') throw new Error('Not Found');
      return { title: number === 455 ? 'Downloads never retry after a 503' : PULLS[number].title, body: '', author: 'kim-example', labels: [], updatedAt: '2026-12-22T09:20:00', state: 'open', pullRequest: number !== 455, htmlUrl: '', authorAvatarUrl: '' };
    },
    listWorkspaces: async () => [{ id: 'inner', monitoredOwner: 'tools', monitoredRepo: 'inner', hostingServer: { provider: 'GITLAB', webBaseUrl: 'https://gitlab.example.com', apiBaseUrl: '' } }],
    searchComposerItems: async (kind: string, search: string) => ITEMS[kind].filter(item => `${item.title} ${item.number}`.toLowerCase().includes(search)),
    openInAppBrowser: async () => undefined, getGitHubUserProfile: async () => null,
  };
  // What else the page asks for has no answer here; what it listens to never comes.
  Object.assign(window, { bridge: new Proxy(bridge, { get: (known, name) => name in known ? known[name as string]
    : String(name).startsWith('on') ? () => () => undefined : async () => { throw new Error(`No ${String(name)}`); } }) });
  window.location.hash = `#/chats/${KIM.id}`;
  const { host, root } = createFixtureRoot('main');
  host.style.cssText = 'position:fixed;inset:0;display:block';
  flushSync(() => root.render(<ChatsPage />));

  // One card for each pull request, issue and review comment you can see; the one you can't stays a link.
  await until(() => host.querySelectorAll('.chat-embed:not(:empty)').length === 4, 'Four cards');
  const cards = [...host.querySelectorAll('.chat-embed')].map(card => card.textContent ?? '');
  assert(cards.length === 5 && cards.filter(card => card === '').length === 1, `The unreadable one draws nothing: ${JSON.stringify(cards)}`);
  assert(/retry\.ts:41.*#482.*await sleep.*kim-example.*Cap it at 30 s/s.test(cards[0]), `The review comment has its lines and words: ${cards[0]}`);
  assert(host.querySelector('.chat-embed a[href="https://evil.example/shot.png"]')?.textContent === 'Shot' && host.querySelector('img[src*="evil.example"]') === null, 'A picture in it is a link, as loading it would tell its writer who reads this');
  assert(/Cap the retry wait.*#482.*Checks passed.*1 approval/s.test(cards[1]) && cards[1].startsWith('Merged'), `A number that is a pull request draws as one: ${cards[1]}`);
  assert(/Downloads never retry.*#455.*Open/s.test(cards[2]), `The issue: ${cards[2]}`);
  assert(/^Draft.*3 files.*1 running/s.test(cards[3]), `The draft with a check running: ${cards[3]}`);
  assert(host.querySelector('.slate-msg-body a[href$="/pull/491"]')?.textContent === 'harbor/mirror #491', 'The words keep the short name; the card has the title');
  assert(refreshed.some(([number, comments]) => number === 482 && comments === true), 'A review comment’s card brings the comments up to date');
  element<HTMLButtonElement>('.chat-embed .slate-prs-title', host).click();
  assert(JSON.stringify(zoomed.at(-1)) === JSON.stringify({ kind: 'pull', repo: 'harbor/mirror', number: 482 }), 'A card opens its pull request');

  // The panel has each once, under what it turned out to be, the last mentioned first.
  const groups = [...host.querySelectorAll('.chat-links__group')].map(group => [...group.querySelectorAll('h2, .chat-pick .chat-cut:first-child')].map(line => line.textContent));
  assert(JSON.stringify(groups) === JSON.stringify([['Pull requests', 'Document mirror timeouts and retries', 'Cap the retry wait at 30 seconds'], ['Issues', 'private/secret#7', 'Downloads never retry after a 503'],
    ['Review comments', 'retry.ts:41'], ['Links', 'posts/retry-budgets', 'Commit 3f2a91c']]), `The panel: ${JSON.stringify(groups)}`);
  // The Assistant's bar at the window's edge stands over the panel, so the name beside it keeps its room.
  host.style.setProperty('--ask-bar-room', '324px');
  assert(parseFloat(getComputedStyle(element('.chat-head', host)).paddingRight) < 30, 'The chat’s head leaves no room beside the panel');
  return { passed: true };
}

/** In a narrow window the panel goes, and no card is wider than the chat. */
export async function narrow(): Promise<void> {
  const log = element('.chat-log');
  await until(() => getComputedStyle(element('.chat-links')).display === 'none', 'No room for the panel');
  assert(getComputedStyle(element('.chat-head')).paddingRight === '324px', 'The chat’s head is at the window’s edge');
  assert(log.scrollWidth <= log.clientWidth, `Nothing scrolls sideways: ${log.scrollWidth} in ${log.clientWidth}`);
  log.scrollTop = -log.scrollHeight;
  await settle();
}

/** Picks an issue after `#`, leaving the list open for a picture first. */
export async function pick(): Promise<void> {
  const field = element<HTMLTextAreaElement>('.agt-compose__input');
  changeInput(field, 'Same as #');
  await until(() => document.querySelectorAll('.agt-mentions [role=option]').length === 2, 'Both items stored for github.com, and none from another host');
}

export async function picked(): Promise<void> {
  const field = element<HTMLTextAreaElement>('.agt-compose__input');
  changeInput(field, 'Same as #45');
  await until(() => document.querySelectorAll('.agt-mentions [role=option]').length === 1, 'The one matching item');
  const enter = () => field.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true }));
  flushSync(enter);
  assert(field.value === 'Same as harbor/mirror#455 ' && did.length === 0, `Enter picks instead of sending: ${field.value}`);
  flushSync(enter);
  const sent = did.at(-1);
  assert(sent?.kind === 'send' && sent.text === 'Same as harbor/mirror#455', 'The next Enter sends');
}

/** Shares a review comment from its ⋯ menu. */
export async function share(): Promise<void> {
  const { host, root } = createFixtureRoot();
  host.style.cssText = 'position:fixed;top:80px;left:400px;width:600px;background:var(--background)';
  const menu = (link: string) => flushSync(() => root.render(<CardHeader actor="kim-example" timestamp={null} actions={{ link, markdown: 'This waits as long as the server says. A bad mirror can send Retry-After: 86400 and we hang for a day.' }} />));
  const button = () => [...host.querySelectorAll<HTMLButtonElement>('[role=menuitem]')].find(item => item.textContent === 'Share to chat');
  menu(`${REPO}/pull/482#issuecomment-5`);
  assert(button() === undefined, 'Only a review comment has a card of its own');
  menu(`${REPO}/pull/482#discussion_r77`);
  flushSync(() => button()?.click());
  const people = [...document.querySelectorAll<HTMLButtonElement>('.chat-share .chat-pick')];
  assert(people.map(each => each.textContent).join() === 'kim-example,lee-example', 'The people you chat with, then the other friends');
  flushSync(() => people[1].click());
  changeInput(element<HTMLTextAreaElement>('.chat-share textarea'), 'Worth a look');
  await settle();
}

export async function shared(): Promise<void> {
  element<HTMLButtonElement>('.chat-share .sh-confirm-dialog__actions button:last-child').click();
  await until(() => document.querySelector('.chat-share') === null && document.querySelector('.sh-toast')?.textContent?.includes('Sent to lee-example') === true, 'Sent, and said so');
  const sent = did.at(-1);
  assert(sent?.kind === 'send' && sent.githubID === LEE.id && sent.text === `Worth a look\n\n${REPO}/pull/482#discussion_r77`, `The note, then the link: ${JSON.stringify(sent)}`);
}
