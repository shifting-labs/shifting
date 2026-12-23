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
import { assert, element, settle, textButton, until } from '../../fixtures/harness';
import { NO_CHAT, type ChatAction, type ChatEvent, type ChatMessage, type ChatPeople, type ChatUpdate, type RemoteAccount, type RemoteGitHubAnswer, type RemoteServerStatus } from '@shifting/remote/contracts';
import ChatsPage from '../ChatsPage';
import '../../index.css';
import '../../css/settings-window.css';

const [JANE, SAM] = [{ id: 1002, login: 'jane-example' }, { id: 1003, login: 'sam-example' }];
const NOON = new Date('2026-12-24T14:02').getTime();
const TALK = '0b1c2d3e-1111-4222-8333-000000000001';
const PEOPLE: ChatPeople = { privacy: { messages: 'shared', requests: 'anyone', findable: true, receipts: true, cover: true }, notifications: { direct: true, mentions: true, groups: false, showText: false },
  friends: [], incoming: [], outgoing: [], blocked: [], admins: [], reported: [] };
const NAMES: Record<string, string> = { [JANE.login]: 'Jane Smith', [SAM.login]: 'Sam Taylor' };

let hear: (update: ChatUpdate) => void = () => undefined;
let updates = 1;
/** What this window asked of the Mac and the server, in order. */
const did: string[] = [];
/** The browser's answers still out, oldest first. */
const asked: ((answer: RemoteGitHubAnswer | null) => void)[] = [];
let fails: string | null = null;
let status: RemoteServerStatus | null = null;
const account = (more: Partial<RemoteAccount>): RemoteServerStatus => ({ host: 'cloud.example.com', email: 'sam@example.com', name: 'Studio Mac', state: 'connected', hasChat: true, joining: null, admin: false,
  account: { email: 'sam@example.com', admin: false, mostDevices: 10, waiting: [], devices: [], ...more } });

const tell = async (...events: ChatEvent[]) => { hear({ number: ++updates, events }); await settle(); };
const text = () => document.body.innerText.replace(/\s+/g, ' ');
const has = (label: string) => [...document.querySelectorAll('button')].some(each => each.textContent?.trim() === label);
const click = async (label: string) => { flushSync(() => textButton(label).click()); await settle(); };
const same = (found: unknown, expected: unknown, what: string) => assert(JSON.stringify(found) === JSON.stringify(expected), `${what}: ${JSON.stringify(found)}`);
/** What the server sends as the two meet: they're friends, with whoever joined as their first line. */
const meets = (you: typeof JANE, other: typeof JANE): ChatEvent[] => {
  const line: ChatMessage = { id: '0b1c2d3e-1111-4222-8333-000000000101', number: 1, change: 1, from: SAM, text: JANE.login, event: 'joined', sentAt: NOON, deleted: false, reaches: [], reactions: [] };
  return [{ kind: 'link', link: 'connected' }, { kind: 'run' }, { kind: 'state', ...PEOPLE, friends: [{ github: other, shared: 1 }] },
    { kind: 'conversation', id: TALK, status: 'open', members: [{ github: you, read: 0 }, { github: other, read: 0 }], unread: you === SAM ? 0 : 1, mentions: 0, muted: false, pinned: false },
    { kind: 'messages', conversation: TALK, gap: false, messages: [line] }, { kind: 'caughtUp' }];
};

export async function run(): Promise<{ passed: true }> {
  Date.now = () => NOON;
  document.hasFocus = () => true;
  const bridge: Record<string, unknown> = {
    getChat: async () => ({ number: 1, state: { ...NO_CHAT, link: 'off' } }), onChat: (callback: typeof hear) => { hear = callback; return () => undefined; },
    chat: async (action: ChatAction) => { did.push(action.kind === 'settings' ? `messages ${action.privacy.messages}` : action.kind); }, turnChat: async (on: boolean) => { did.push(`chat ${on ? 'on' : 'off'}`); return status; },
    getRemoteServer: async () => structuredClone(status), setRemoteServer: async (join: unknown) => { did.push(join === null ? 'sign out' : 'join'); status = null; return null; }, remoteSignInServer: async () => 'cloud.example.com',
    readCompanion: async () => ({ macName: 'Studio Mac' }), getGitHubUserProfile: async (login: string) => ({ login, name: NAMES[login], bio: 'Works on owner/repo. Tests, tools and tidy diffs.', avatarUrl: null }),
    getUserProfile: async () => ({ login: SAM.login }), connectGitHub: () => { did.push('github'); asked.splice(0).forEach(answer => answer(null)); return fails === null ? new Promise(answer => { asked.push(answer); }) : Promise.reject(new Error(fails)); },
    cancelGitHub: async () => { did.push('cancel'); asked.splice(0).forEach(answer => answer(null)); },
    listWorkspaces: async () => [], searchComposerItems: async () => [], openInAppBrowser: async () => undefined,
  };
  Object.assign(window, { bridge: new Proxy(bridge, { get: (known, name) => name in known ? known[name as string]
    : String(name).startsWith('on') ? () => () => undefined : async () => { throw new Error(`No ${String(name)}`); } }) });
  status = account({ github: SAM, invitedBy: JANE });
  window.location.hash = '#/chats';
  const { host, root } = createFixtureRoot('main');
  host.style.cssText = 'position:fixed;inset:0;display:block';
  flushSync(() => root.render(<ChatsPage />));
  await until(() => has('Turn on chat'), `The page: ${text()}`);
  assert(text().includes('jane-example invited you to chat Turn it on and you two are friends.') && text().includes('Who else can message you'), `Whose invite it was: ${text()}`);
  assert(!has('Connect GitHub and turn on chat') && element('.chat-on__from .avatar') !== null, 'The server knows who they are on GitHub');
  return { passed: true };
}

export async function turned(): Promise<void> {
  flushSync(() => element<HTMLInputElement>('input[value="friends"]').click());
  await click('Turn on chat');
  same([did.splice(0), window.location.hash], [['chat on'], `#/chats/${JANE.id}`], 'It turns on and goes to the chat with whoever invited them');
  // As it comes in: the connection, who may write to them, then their chats. Nobody’s missing meanwhile.
  const [link, asks, people, ...rest] = meets(SAM, JANE);
  for (const each of [link, asks, { ...people, friends: [] } as ChatEvent]) { await tell(each); assert(!text().includes('isn’t on your server'), `Nobody’s missing after ${each.kind}`); }
  await tell(people, ...rest);
  assert(text().includes('You joined with jane-example’s invite') && element('.chat-list .slate-convo-preview').textContent === 'You joined with jane-example’s invite', `Their first line: ${text()}`);
  same(did.splice(0).filter(each => each !== 'read'), ['messages friends'], 'Who else may write is said once the server answers');
}

/** The same meeting, as the one who gave out the invite sees it. */
export async function told(): Promise<void> {
  await tell({ kind: 'link', link: 'off' });
  await tell(...meets(JANE, SAM));
  window.location.hash = '#/chats';
  await until(() => document.querySelector('.chat-list .slate-convo-preview')?.textContent === 'Joined with your invite', 'It’s on top of their list, under their name');
  assert(element('.chat-list .slate-convo-unread') !== null, 'As unread');
  window.location.hash = `#/chats/${SAM.id}`;
  await until(() => document.querySelector('.chat-log')?.textContent?.includes('sam-example joined with your invite') === true, 'And the chat’s first line');
}

export async function google(): Promise<void> {
  status = account({ invitedBy: JANE, connectsGitHub: true });
  window.location.hash = '#/chats';
  await tell({ kind: 'link', link: 'off' });
  did.length = 0;
  await until(() => has('Connect GitHub and turn on chat'), `The button: ${text()}`);
  assert(getComputedStyle(element('.chat-on__mark > svg')).fill === getComputedStyle(textButton('Connect GitHub and turn on chat')).color, 'GitHub’s mark shows on the button');
  assert(text().includes('jane-example invited you to chat You signed in with Google. People here go by their GitHub username, so GitHub has to confirm yours first.'), `Why: ${text()}`);
}

export async function waiting(): Promise<void> {
  await click('Connect GitHub and turn on chat');
  assert(text().includes('Waiting for GitHub in your browser…') && !has('Not now') && !has('Connect GitHub and turn on chat'), 'It waits in the button’s place');
  await click('Open again');
  assert(text().includes('Waiting for GitHub in your browser…') && asked.length === 1, 'Opened again, it still waits');
  await click('Cancel');
  assert(has('Connect GitHub and turn on chat') && has('Not now') && document.querySelector('.chat-error') === null, 'Cancelled, it’s as before');
  same(did.splice(0), ['github', 'github', 'cancel'], 'What the Mac was asked');
  // What went wrong stands beside the button.
  fails = 'GitHub isn’t connected: the server didn’t answer. Try again.';
  await click('Connect GitHub and turn on chat');
  assert(element('.chat-error').textContent === fails && has('Connect GitHub and turn on chat'), `Why it didn’t work: ${text()}`);
  fails = null;
  await click('Connect GitHub and turn on chat');
  assert(document.querySelector('.chat-error') === null, 'Another try starts clean');
  flushSync(() => asked.shift()?.({ taken: false }));
  await settle();
  assert(element('.chat-error').textContent === 'GitHub’s answer took too long. Try again.' && !did.includes('chat on'), 'Nobody named is nobody connected');
  await click('Connect GitHub and turn on chat');
}

export async function taken(): Promise<void> {
  asked.shift()?.({ github: SAM, taken: true });
  await until(() => has('Try another GitHub account'), 'Someone has that account');
  assert(text().includes('sam-example already has an account on this server. Is it yours? Sign out here, then sign in with GitHub to use it.') && !did.includes('chat on'), `What to do then: ${text()}`);
}

export async function named(): Promise<void> {
  // Signed out from there and in again, the page starts over.
  did.length = 0;
  await click('Sign out');
  await until(() => has('Sign in') && !has('Try another GitHub account'), 'Signed out');
  same(did.splice(0), ['sign out'], 'Only that');
  status = account({ invitedBy: JANE, connectsGitHub: true });
  await until(() => has('Connect GitHub and turn on chat'), 'Signed in again');
  await click('Connect GitHub and turn on chat');
  asked.shift()?.({ github: SAM, taken: true });
  await until(() => has('Try another GitHub account'), 'The same account again');
  await click('Try another GitHub account');
  status = account({ github: SAM, invitedBy: JANE });
  asked.shift()?.({ github: SAM, taken: false });
  await until(() => window.location.hash === `#/chats/${JANE.id}`, 'Named, it goes on to the chat');
  same(did.splice(0), ['github', 'github', 'chat on'], 'And chat turns on by itself');
}

/** Chat was on before anyone knew who they are: the same page, not "ask an admin". */
export async function unnamed(): Promise<void> {
  status = account({ connectsGitHub: true });
  await tell({ kind: 'link', link: 'connected' });
  await until(() => has('Connect GitHub and turn on chat'), `The page: ${text()}`);
  assert(text().includes('Turn on chat You signed in with Google.') && text().includes('Who can message you') && document.querySelector('.chat-on__from') === null, `Nobody invited them: ${text()}`);
}
