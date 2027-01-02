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

import type { RemoteAccount, RemoteDevice, RemoteGitHubUser, RemoteInvitation, RemoteInviteCodes, RemotePeople, RemoteServerJoin, RemoteServerStatus } from '@shifting/remote/contracts';
import { createRoot, type Root } from 'react-dom/client';
import { assert, button, changeInput, closeMenu, element, runScenarios, settle, until } from '../../fixtures/harness';
import { controlClock } from '../../fixtures/reactFixture';
import type { Bridge } from '../../types';
import TurnOnChat from '../../chat/TurnOnChat';
import Said from '../../said';
import RemoteServerPage from '../RemoteServerPage';
import '../../index.css';
import '../../css/settings-window.css';

/** What the stand-in helper does beside recording each request; each scenario gives the parts it uses. */
type Helper = {
  join: (join: RemoteServerJoin) => RemoteServerStatus | null;
  /** Null turns the code away. */
  check: (code: string) => RemoteInvitation | null;
  decide: (deviceID: string, choice: string) => void;
  /** These two are false when the server doesn't answer. */
  startOver: () => boolean;
  deleteAccount: () => boolean;
  /** False when the helper doesn't, as it sets this Mac up by itself. */
  leave: () => boolean;
  manage: (action: string, email: string, github?: RemoteGitHubUser) => void;
  inviteCodes: (change: RemoteInviteCodes) => void;
};

let root: Root | null = null;
let status: RemoteServerStatus | null;
let calls: string[];
/** How often the page asked where this Mac stands. */
let reads = 0;
/** What a decision about a device waits for. */
let answers: Promise<void> = Promise.resolve();
/** Invite links clicked in other apps, as the main process keeps them, and the page's ear for a new one. */
let invites: string[] = [];
let inviteHeard: (() => void) | null = null;
/** How many sign-in pages this Mac opened: each one's link brings back a word of its own. */
let signIns = 0;
const DAY = 86_400_000;
const INVITE = 'K7QF-2M9D-XW4H-PT6R';
const SETUP = 'ABCD-EFGH-JKLM-NPQR';
/** Codes a sign-in page hands back: for a new person, and for someone whose account has devices. */
const SIGNED_IN = 'MN3P-QR4S-TU5V-WX6Y';
const KNOWN = 'Z7Y8-X9W2-V3U4-T5S6';
const STUDIO = '16fd2706-8baf-433b-82eb-8c7fada847da';
const TRAVEL = '0f8fad5b-d9cb-469f-a165-70867728950e';
const PHONE = '7c9e6679-7425-40de-944b-e07fc1f90ae7';
const SAM_MAC = 'a1b2c3d4-0000-4000-8000-000000000001';
const JANE_PHONE = 'a1b2c3d4-0000-4000-8000-000000000002';
/** Who GitHub knows. */
const GITHUB: RemoteGitHubUser[] = [{ id: 1001, login: 'admin-example' }, { id: 1002, login: 'jane-example' }, { id: 1003, login: 'sam-example' }, { id: 1005, login: 'lee-example' }];
const server = { host: 'shifting.example.com', email: 'jane@example.com', name: 'Studio Mac' } as const;

/** The settings window's page column at the narrowest window: 1000 wide less the 320 px sidebar. */
async function mount(initial: RemoteServerStatus | null, helper: Partial<Helper> = {}, macName: string | null = 'Studio Mac', signInServer: string | null = null) {
  root?.unmount();
  document.body.innerHTML = '<div id="root" style="width:680px;height:100vh;overflow:auto;padding:34px 44px;box-sizing:border-box"></div>';
  status = initial === null ? null : structuredClone(initial);
  calls = [];
  window.localStorage.removeItem('shifting.remote.sign-in-server');
  await show(helper, macName, signInServer);
}

/** The page anew, as after the app starts again, with what this Mac kept. */
async function show(helper: Partial<Helper> = {}, macName: string | null = 'Studio Mac', signInServer: string | null = null) {
  root?.unmount();
  const answer = async () => structuredClone(status);
  const bridge: Partial<Bridge> = {
    signInServer,
    remoteInviteWaiting: async () => invites.at(-1) ?? null,
    takeRemoteInvite: async () => invites.pop() ?? null,
    onRemoteInvite: callback => { inviteHeard = callback; return () => { inviteHeard = null; }; },
    readCompanion: async () => ({ macName }) as Awaited<ReturnType<Bridge['readCompanion']>>,
    computerName: async () => 'Travel Mac',
    openInAppBrowser: async url => { calls.push(`open ${url}`); },
    getRemoteServer: async () => { reads++; return answer(); },
    setRemoteServer: async join => {
      calls.push(join === null ? 'leave' : `join ${JSON.stringify(join)}`);
      if (join === null && helper.leave?.() === false) throw new Error('The companion helper did not respond. Try again.');
      status = join === null ? null : helper.join?.(join) ?? null;
      return answer();
    },
    retryRemoteServer: async () => { calls.push('retry'); return answer(); },
    checkRemoteCode: async code => {
      calls.push(`check ${JSON.stringify(code)}`);
      return helper.check?.(code.code) ?? null;
    },
    compareRemoteDevice: async deviceID => { calls.push(`compare ${deviceID}`); return answer(); },
    confirmRemoteDigits: async digits => {
      calls.push(`confirm ${digits}`);
      status?.comparisons?.filter(one => one.digits === digits).forEach(one => { one.confirmed = true; });
      return answer();
    },
    decideRemoteDevice: async (deviceID, choice, digits, also = []) => {
      calls.push([choice, deviceID, ...digits === undefined ? [] : [digits], ...also].join(' '));
      await answers;
      [deviceID, ...also].forEach(id => helper.decide?.(id, choice));
      return answer();
    },
    manageRemotePerson: async (action, email, github) => { calls.push(`${action} ${email}`); helper.manage?.(action, email, github); return answer(); },
    changeRemoteInviteCodes: async change => { calls.push(JSON.stringify(change)); helper.inviteCodes?.(change); return answer(); },
    getGitHubUserProfile: async login => ({ login, name: null, bio: null, avatarUrl: '', htmlUrl: '', publicRepos: 0, followers: 0, following: 0, location: null, company: null, email: null }),
    findGitHubUser: async login => GITHUB.find(user => user.login === login.toLowerCase()) ?? null,
    signInToRemote: async host => { calls.push(`sign in ${host}`); signIns++; return `page-${signIns}`; },
    turnChat: async on => { calls.push(`chat ${on ? 'on' : 'off'}`); if (status !== null) status.chat = on; return answer(); },
    startRemoteAccountOver: async () => {
      calls.push('start over');
      if (helper.startOver?.() === false) throw new Error('Your account wasn’t started over: the server didn’t answer. Try again.');
      return answer();
    },
    deleteRemoteAccount: async () => {
      calls.push('delete account');
      if (helper.deleteAccount?.() === false) throw new Error('Your account wasn’t deleted: the server didn’t answer. Try again.');
      status = null;
      return answer();
    },
  };
  window.bridge = bridge as Bridge;
  root = createRoot(element('#root'));
  root.render(<><RemoteServerPage /><Said /></>);
  await until(() => document.querySelector('.setw-card') !== null, `The page reads the helper: ${text()}`);
}

/** As drawn, so a row's title and the line under it read apart. */
const text = () => document.body.innerText.replace(/\s+/g, ' ');
const has = (label: string) => [...document.querySelectorAll('button')].some(candidate => candidate.textContent?.trim() === label);

/** The row that says this, for the buttons in it. */
function row(words: string): HTMLElement {
  const found = [...document.querySelectorAll<HTMLElement>('.setw-row')].find(candidate => candidate.textContent?.includes(words));
  assert(found !== undefined, `Missing row: ${words}`);
  return found;
}

function link(label: string): HTMLAnchorElement {
  const found = [...document.querySelectorAll<HTMLAnchorElement>('a')].find(candidate => candidate.textContent?.trim() === label);
  assert(found !== undefined, `Missing link: ${label}`);
  return found;
}

const dialog = () => document.querySelector<HTMLDialogElement>('dialog[open]');
const said = () => document.querySelector('.sh-toast')?.textContent;

/** A link clicked in another app, such as a sign-in page's while the page here is open. */
function clicked(url: string) {
  invites = [url];
  inviteHeard?.();
}

function connected(account: RemoteAccount, more: Partial<RemoteServerStatus> = {}): RemoteServerStatus {
  return { ...server, email: account.email, joining: null, state: 'connected', admin: account.admin, account, ...more };
}

export async function run() {
  const scenarios: Record<string, () => Promise<void>> = {
    async 'says why this Mac’s account could not be read, in Settings and in Chats, and reads it again'() {
      await mount(null, {}, 'Studio Mac', server.host);
      const { getRemoteServer } = window.bridge;
      const alert = () => document.querySelector('[role=alert]')?.textContent ?? '';
      const pages: [string, React.ReactNode, string][] = [['Settings', <RemoteServerPage key="settings" />, 'Turn on'], ['Chats', <TurnOnChat key="chats" />, 'Turn it on']];
      for (const [name, page, offer] of pages) {
        let failing = true;
        window.bridge.getRemoteServer = async () => { if (failing) throw new Error('The iPhone connection is unavailable.'); return getRemoteServer(); };
        root?.render(page);
        await until(() => alert() === 'Couldn’t load your accountThe iPhone connection is unavailable.Try again', `${name} says what it could not read, and why: ${text()}`);
        assert(!has(offer), `${name} offers nothing before it knows where this Mac stands`);
        failing = false;
        button('Try again').click();
        await until(() => has(offer) && alert() === '', `${name} goes on once it is read: ${text()}`);
      }
    },
    async 'joins with an invite link or the setup line after showing what moves'() {
      await mount(null, {
        check: code => code === INVITE ? { email: 'jane@example.com', admin: false, invitedBy: 'admin@example.com', expiresAt: Date.now() + 6 * DAY }
          : code === SETUP ? { email: 'admin@example.com', admin: true } : null,
        join: join => ({ ...server, ...join, email: '', joining: 'code', state: 'connecting' }),
      });
      const field = () => element<HTMLInputElement>('#remote-invite');
      changeInput(field(), 'shifting.example.com');
      button('Continue').click(); await settle();
      assert(text().includes('Paste the whole invite link or setup line.') && field().getAttribute('aria-invalid') === 'true' && calls.length === 0,
        'Something without a code says so beside the field, and nothing is sent');
      changeInput(field(), 'shifting://join?server=shifting.example.com&invite=WXYZ-2345-6789-ABCD');
      button('Continue').click();
      await until(() => text().includes('That invite or setup line isn’t good any more. Ask an admin for a new one.'), 'A code the server turns away says so beside the field');
      changeInput(field(), `  shifting://join?server=shifting.example.com&invite=${INVITE.toLowerCase()}  `);
      button('Continue').click();
      await until(() => text().includes('Studio Mac joins as jane@example.com, invited by admin@example.com.'), 'An invite says whose account it joins');
      assert(text().includes('What the server can see') && !text().includes('Who gets in') && calls.at(-1) === `check ${JSON.stringify({ host: 'shifting.example.com', code: INVITE })}`,
        'Continue checks the code and shows what moves before joining');
      button('Cancel').click(); await settle();
      assert(field().value.includes(INVITE.toLowerCase()), 'Cancel goes back with the invite still pasted');
      button('Continue').click();
      await until(() => has('Join'), 'Continue shows it again');
      button('Join').click();
      await until(() => text().includes('Connecting…'), 'Join connects');
      assert(calls.at(-1) === `join ${JSON.stringify({ host: 'shifting.example.com', code: INVITE, name: 'Studio Mac' })}`, 'It joins once, with the code, as this Mac');
      status = null;
      await until(() => document.querySelector('#remote-invite') !== null, 'A server forgotten elsewhere shows the form again');
      assert(field().value === '', 'The used invite is gone from the field');
      changeInput(field(), `10.0.4.20 · 7F3A-91C2-0D5E-B846-21AC/${SETUP}`);
      button('Continue').click();
      await until(() => text().includes('Studio Mac becomes the admin device for admin@example.com. If this account already exists, setup removes its other devices and linked sign-ins.') && text().includes('Who gets in'),
        'The setup line warns about resetting an existing admin account');
      button('Set up').click();
      await until(() => text().includes('Connecting…'), 'Set up connects');
      assert(calls.at(-1) === `join ${JSON.stringify({ host: '10.0.4.20', fingerprint: '7F3A-91C2-0D5E-B846-21AC', code: SETUP, name: 'Studio Mac' })}`, 'The fingerprint goes with the code');
    },
    async 'turns the service on through the browser, and asks the devices of an account that has some'() {
      const check = (code: string) => code === KNOWN ? { email: 'jane@example.com', admin: false, expiresAt: Date.now() + 300_000, nextDevice: true }
        : code === SIGNED_IN ? { email: 'sam@example.com', admin: false, expiresAt: Date.now() + 300_000 } : null;
      const signedIn = (code: string, page = signIns) => `shifting://join?server=shifting.example.com&invite=${code}&state=page-${page}`;
      // It never had iPhone access on, so it joins by the name macOS has for it.
      await mount(null, { check, join: join => join.email === undefined ? { ...server, ...join, email: '', joining: 'code', state: 'connecting' }
        : { ...server, ...join, email: join.email, joining: 'ask', state: 'waiting', devices: ['Studio Mac', 'Jane’s iPhone'] } }, null, server.host);
      assert(text().startsWith('Shifting Anywhere Shifting Anywhere Off. Your iPhone reaches this Mac over Wi-Fi and through your iCloud. Turn on '
        + 'Faster notifications Your iPhone hears from this Mac in about a second. Chats Message people and groups, and keep a memo for yourself. '
        + 'Agents on our computers Work in progress So work goes on while your Mac sleeps. You need an account, and for now an invite code. '
        + 'Your own server Work in progress One that you or your company runs. Join with its setup line. Join'), `It says what it adds, a server of your own under it: ${text()}`);
      button('Turn on').click();
      await until(() => text().includes('Waiting for your browser…'), 'The page waits for the browser');
      button('Open again').click(); await settle();
      assert(calls.join() === `sign in ${server.host},sign in ${server.host}`, 'It opens the browser each time, and sends nothing');
      button('Cancel').click(); await settle();
      assert(has('Turn on') && !has('Open again'), 'Cancel goes back to the start');
      button('Turn on').click(); await settle();
      // The page hands back a link with a code for this Mac's key, which this Mac asked for.
      clicked(signedIn(SIGNED_IN));
      await until(() => calls.at(-1) === `join ${JSON.stringify({ host: 'shifting.example.com', code: SIGNED_IN, name: 'Travel Mac' })}`, 'It joins with the code');
      status = null;
      await until(() => has('Turn on'), 'A server forgotten elsewhere shows the start again');

      // One whose code ran out asks for another sign-in, and an account with devices is asked at once.
      clicked(signedIn('AAAA-BBBB-CCCC-DDDD'));
      await until(() => text().includes('This Mac needs a new sign-in to join.') && has('Sign in again'), 'A code that ran out says so');
      button('Sign in again').click();
      await until(() => has('Open again'), 'It opens the browser again');
      clicked(signedIn(KNOWN));
      await until(() => text().includes('Signed in as jane@example.com') && text().includes('Approve this Mac on Studio Mac or Jane’s iPhone'), 'An account with devices is asked');
      assert(calls.at(-1) === `join ${JSON.stringify({ host: 'shifting.example.com', code: KNOWN, email: 'jane@example.com', name: 'Travel Mac' })}`,
        'It asks with the code that proves whose email it is');
      const asked = calls.length;
      clicked(signedIn(KNOWN));
      await settle(); await settle();
      assert(calls.length === asked && invites.length === 0 && document.querySelector('.setw-error') === null, 'The same link again does nothing');

      // The digits, and whose they are.
      const studio = { name: 'Studio Mac', digits: '482913', confirmed: false };
      const asking: RemoteServerStatus = { ...server, name: 'Travel Mac', joining: 'ask', state: 'waiting', devices: ['Studio Mac', 'Jane’s iPhone'], comparisons: [studio] };
      status = structuredClone(asking);
      await until(() => text().includes('Does Studio Mac show the same digits?') && text().includes('482 913'), 'The digits show once Studio Mac compares');
      button('They match').click();
      await until(() => text().includes('Now type these digits on Studio Mac') && !has('They match') && calls.includes('confirm 482913'), 'Saying they match leaves only the approval');
      // With the iPhone open too, each has its own digits, and either lets it in.
      status = { ...asking, comparisons: [studio, { name: 'Jane’s iPhone', digits: '560926', confirmed: false }] };
      await until(() => text().includes('Which of these shows the same digits?') && text().includes('Studio Mac 482 913') && text().includes('Jane’s iPhone 560 926'),
        'Each open device shows beside its digits');
      button('They match', row('Jane’s iPhone')).click();
      await until(() => text().includes('Now type its digits on Jane’s iPhone') && calls.includes('confirm 560926'), 'The one that matches is where to approve');
      assert(document.querySelectorAll('.remote-code').length === 2 && button('They match', row('Studio Mac')).disabled === false, 'The other can still be chosen');
      status = { ...server, name: 'Travel Mac', state: 'declined', declinedBy: 'Studio Mac' };
      await until(() => text().includes('Studio Mac declined this Mac.') && has('Sign in again'), 'A declined Mac can sign in again');
      button('Sign in again').click();
      await until(() => calls.slice(-2).join() === `leave,sign in ${server.host}` && has('Open again'), 'Signing in again forgets the last try and opens the browser');
      button('Cancel').click(); await settle();
      assert(text().includes('Off. Your iPhone reaches this Mac') && has('Turn on'), 'What happened before is gone');
      // Turn on and Cancel stand in one place, one after the other.
      const pressAgain = async (label: string) => { button(label).dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, detail: 2 })); await settle(); };
      await pressAgain('Turn on');
      assert(has('Turn on') && calls.at(-1) === `sign in ${server.host}`, 'The second press of a double click on Cancel turns nothing on');
      const before = signIns;
      button('Turn on').click(); await settle();
      await pressAgain('Cancel');
      assert(signIns === before + 1 && has('Open again'), 'Nor does one on Turn on cancel it');
    },
    async 'has chat from the first connection, as an account there comes with it'() {
      const account: RemoteAccount = { email: 'sam@example.com', admin: false, mostDevices: 10, github: GITHUB[2], waiting: [], devices: [] };
      const check = () => ({ email: account.email, admin: false, expiresAt: Date.now() + 300_000 });
      const join = (made: RemoteServerJoin): RemoteServerStatus => ({ ...server, ...made, email: '', joining: 'code', state: 'connecting' });
      const clock = controlClock(Date.now());
      const connect = async (mine: RemoteAccount, more: Partial<RemoteServerStatus> = {}, service: string | null = server.host, early = false) => {
        await mount(null, { check, join }, 'Studio Mac', service);
        clicked(`shifting://join?server=${server.host}&invite=${SIGNED_IN}`);
        const yes = service === null ? 'Join' : 'Connect';
        await until(() => has(yes), 'What it means shows first, as nobody here signed in');
        button(yes).click();
        await until(() => text().includes('Connecting…'), 'It connects');
        assert(!calls.some(call => call.startsWith('chat')), 'Not before the server lets this Mac in');
        const letIn = connected(mine, { hasChat: true, ...more });
        if (early) {
          status = { ...letIn, account: undefined };
          clock.tick(1000);
          await until(() => text().includes(`On · ${mine.email}`), 'The connection appears before the account details arrive');
          assert(!calls.some(call => call.startsWith('chat')), 'Chat waits for the account details');
        }
        status = letIn;
        clock.tick(1000);
        await until(() => text().includes('Your devices'), 'The account details arrive');
        await settle(); await settle();
        return calls.filter(call => call.startsWith('chat')).join();
      };
      try {
        assert(await connect(account, {}, server.host, true) === 'chat on', 'Chat is on however late the server says whose account it is');
        assert(await connect(account) === 'chat on', 'Chat is on by itself');
        assert(text().includes('Shifting Anywhere On · sam-example · sam@example.com Sign out'), `And it says whose account it is: ${text()}`);
        assert(await connect(account, { chat: true }) === '', 'It was on already');
        assert(await connect(account, { hasChat: false }) === '', 'A server without chat has none to turn on');
        assert(await connect({ ...account, github: undefined, connectsGitHub: true }) === '', 'Without their name from GitHub, Chats asks for it first');
        assert(await connect({ ...account, mostDevices: undefined }, {}, null) === '', 'On a server of your own you turn it on yourself');
        assert(await connect(account, {}, null) === '', 'Even where that one takes sign-ins');
      }
      finally { root?.unmount(); clock.restore(); }
      // A Mac that was in before keeps chat as its person left it, each time the page opens.
      await mount(connected(account, { hasChat: true, chat: false }), {}, 'Studio Mac', server.host);
      await settle(); await settle();
      assert(calls.length === 0, 'It only follows a join');
    },
    async 'shows what a link nobody asked for would do, and does none of it by itself'() {
      const check = (code: string) => code === KNOWN ? { email: 'jane@example.com', admin: false, expiresAt: Date.now() + 300_000, nextDevice: true } : null;
      const join = (made: RemoteServerJoin): RemoteServerStatus => ({ ...server, ...made, email: 'jane@example.com', joining: 'ask', state: 'waiting' });
      const stranger = `shifting://join?server=stranger.example.net&invite=${KNOWN}`;
      const quiet = () => !calls.some(call => call.startsWith('join') || call.startsWith('leave'));
      // On a Mac without a server, on one that knows where it signs in, and even while that one waits for its browser.
      for (const service of [null, server.host]) {
        await mount(null, { check, join }, 'Studio Mac', service);
        if (service !== null) {
          button('Turn on').click();
          await until(() => has('Open again'), 'It waits for its own server’s page');
          // Another's sign-in there isn't the one it waits for.
          for (const other of ['', '&state=page-0']) {
            clicked(`shifting://join?server=${server.host}&invite=${KNOWN}${other}`);
            await until(() => has('Connect') && text().includes('Signed in as jane@example.com'), 'It shows whose it is');
            assert(quiet(), 'And joins nothing by itself');
            button('Cancel').click();
            await until(() => has('Turn on'), 'Cancelled');
            button('Turn on').click();
            await until(() => has('Open again'), 'It waits again');
          }
        }
        clicked(stranger);
        await until(() => has('Join') && text().includes('stranger.example.net Studio Mac joins as jane@example.com, once one of your devices there approves it.'), 'It names the server first');
        await settle(); await settle();
        assert(quiet(), 'Nothing is joined until Join');
      }
      button('Join').click();
      await until(() => calls.at(-1) === `join ${JSON.stringify({ host: 'stranger.example.net', code: KNOWN, email: 'jane@example.com', name: 'Studio Mac' })}`, 'Join asks the devices there');
      // Its own server's link comes without a sign-in too, such as after Settings closed: one more click.
      await mount(null, { check, join }, 'Studio Mac', server.host);
      clicked(`shifting://join?server=${server.host}&invite=${KNOWN}`);
      await until(() => has('Connect') && text().includes('Signed in as jane@example.com'), 'Its own server’s shows what it means too');
      assert(quiet(), 'Nor is that joined by itself');
    },
    async 'signs in where a link says, which this Mac knows from then on'() {
      const to = (host: string) => `shifting://sign-in?server=${host}`;
      await mount(null);
      assert(document.querySelector('#remote-invite') !== null && !has('Sign in'), 'Without a server to sign in to there’s only the form');
      clicked(to(server.host));
      await until(() => has('Sign in') && row(server.host).textContent?.includes('Off.') === true && document.querySelector('#remote-invite') === null,
        'The link’s server shows first');
      assert(text().startsWith('Remote server') && !text().includes('Shifting Anywhere') && !text().includes('Faster notifications'), 'By its address: it isn’t the service');
      assert(calls.length === 0, 'Nothing opens or is sent until Sign in');
      button('Sign in').click();
      await until(() => has('Open again') && calls.join() === `sign in ${server.host}`, 'Sign in goes there');
      await show();
      assert(has('Sign in') && text().includes(server.host), 'The app knows it when it starts again');

      // On a server already, this Mac leaves it first; a link to the same one does nothing.
      const account: RemoteAccount = { email: 'jane@example.com', admin: false, mostDevices: 10, waiting: [], devices: [] };
      await mount(connected(account));
      assert(has('Sign out'), 'A server where people sign in is one to sign out of, however this Mac joined it');
      clicked(to(server.host));
      await settle(); await settle();
      assert(invites.length === 0 && document.querySelector('.setw-error') === null && calls.length === 0, 'A link to it changes nothing');
      clicked(to('other.example.com'));
      await until(() => text().includes('This Mac is on shifting.example.com already. To sign in to other.example.com, sign out first.'), 'One to another says what to do');
      button('Sign out').click(); await settle();
      button('Sign out', element('dialog[open]')).click();
      await until(() => has('Sign in') && row('other.example.com').textContent?.includes('Off.') === true, 'Signed out, it goes there');

      // Out of its account on one server, a link to another forgets it.
      await mount(null);
      window.localStorage.setItem('shifting.remote.sign-in-server', server.host);
      status = { ...server, state: 'removed' };
      await show();
      assert(text().includes('This Mac isn’t in your account any more.') && has('Sign in again'), 'Out of its account, it can sign in again');
      clicked(to('other.example.com'));
      await until(() => calls.join() === 'leave' && has('Sign in') && text().includes('other.example.com'), 'The link’s server takes its place');
    },
    async 'joins a server of your own beside the one to sign in to'() {
      const check = (code: string) => code === INVITE ? { email: 'jane@example.com', admin: false, invitedBy: 'admin@example.com' } : null;
      const join = (made: RemoteServerJoin): RemoteServerStatus => ({ ...server, ...made, email: '', joining: 'code', state: made.host === '10.0.4.20' ? 'wrongKey' : 'connecting' });
      await mount(null, { check, join }, 'Studio Mac', 'chat.example.com');
      button('Join').click(); await settle();
      assert(text().includes('One that you or your company runs. Invite or setup line') && text().includes('Run your own server') && !has('Turn on'), 'Join opens its own form');
      button('Cancel').click(); await settle();
      assert(has('Turn on') && document.querySelector('#remote-invite') === null, 'Cancel goes back');
      // An invite clicked elsewhere goes to its own form, whichever server one signs in to.
      clicked(`shifting://join?server=shifting.example.com&invite=${INVITE}`);
      await until(() => text().includes('Studio Mac joins as jane@example.com, invited by admin@example.com.'), 'An invite is checked at once');
      button('Cancel').click(); await settle();
      assert(element<HTMLInputElement>('#remote-invite').value.includes(INVITE), 'Cancel leaves the invite in the field');
      changeInput(element<HTMLInputElement>('#remote-invite'), `10.0.4.20 · 7F3A-91C2-0D5E-B846-21AC/${INVITE}`);
      button('Continue').click();
      await until(() => has('Join') && text().includes('invited by admin@example.com.'), 'A pasted one is checked too');
      button('Join').click();
      await until(() => text().includes('The server at 10.0.4.20 isn’t 7F3A-91C2-0D5E-B846-21AC.'), 'A server that isn’t the one named says so in the form');
      button('Cancel').click();
      await until(() => calls.at(-1) === 'leave' && has('Turn on'), 'Cancel forgets it and goes back to the start');
    },
    async 'starts the account over once the server says so'() {
      let answers = false;
      const lost: RemoteServerStatus = { ...server, name: 'Travel Mac', joining: 'ask', state: 'waiting', devices: ['Studio Mac', 'Jane’s iPhone'] };
      const alone = connected({ email: 'jane@example.com', admin: false, waiting: [], devices: [
        { deviceID: TRAVEL, name: 'Travel Mac', kind: 'mac', joinedAt: Date.now(), thisDevice: true, online: true }] }, { name: 'Travel Mac' });
      await mount(lost, { startOver: () => { if (answers) status = alone; return answers; } }, 'Travel Mac', server.host);
      button('Start over').click();
      await until(() => dialog()?.innerText.includes('Start over with Travel Mac?') === true, 'Start over asks first');
      assert(dialog()?.innerText.includes('Studio Mac and Jane’s iPhone leave your account') === true && calls.length === 0, 'It names who leaves, and nothing is sent yet');
      button('Start over', element('dialog[open]')).click();
      await until(() => dialog()?.innerText.includes('Your account wasn’t started over') === true, 'Without an answer it says so where it was asked');
      assert(dialog()?.innerText.includes('If one of your devices is on, approve Travel Mac there. If none is, check your connection, then try again.') === true
        && document.querySelectorAll('[role="alert"]').length === 1, 'It says so once');
      answers = true;
      button('Start over', element('dialog[open]')).click();
      await until(() => dialog() === null && text().includes('On · jane@example.com') && text().includes('Travel Mac This Mac · first device'), 'It goes on with this Mac alone');

      // Let in while it was asked, there's nothing left to start over, even once the connection drops.
      await mount(lost, {}, 'Travel Mac', server.host);
      button('Start over').click();
      await until(() => dialog() !== null, 'It asks');
      status = alone;
      await until(() => dialog() === null && text().includes('On · jane@example.com'), 'A device let it in meanwhile');
      status = { ...server, name: 'Travel Mac', state: 'connecting', nextTryAt: Date.now() + 9_000 };
      await until(() => text().includes('Can’t reach it'), 'The connection drops');
      assert(dialog() === null, 'The question stays away');
    },
    async 'signs out or deletes the account once asked, and lets no device past the most it may have'() {
      let answers = false;
      const devices: RemoteAccount['devices'] = [{ deviceID: STUDIO, name: 'Studio Mac', kind: 'mac', joinedAt: Date.now() - DAY, thisDevice: true, online: true },
        { deviceID: PHONE, name: 'Jane’s iPhone', kind: 'phone', joinedAt: Date.now(), approvedBy: 'Old Mac', thisDevice: false, online: false }];
      const account: RemoteAccount = { email: 'jane@example.com', admin: false, mostDevices: 2, waiting: [], devices };
      const signedIn = () => mount(connected(account), { deleteAccount: () => answers }, 'Studio Mac', server.host);
      await signedIn();
      button('Sign out').click();
      await until(() => dialog()?.innerText.includes('To come back, sign in and approve this Mac on Jane’s iPhone.') === true, 'Sign out asks first');
      button('Cancel').click();
      await until(() => dialog() === null && calls.length === 0, 'Cancel changes nothing');
      button('Sign out').click(); await settle();
      button('Sign out', element('dialog[open]')).click();
      await until(() => calls.join() === 'leave' && dialog() === null && has('Turn on'), 'Signed out, it starts again');

      await signedIn();
      button('Delete').click();
      await until(() => dialog()?.innerText.includes('Studio Mac and Jane’s iPhone leave at once.') === true && calls.length === 0, 'Delete asks first');
      button('Delete account').click();
      await until(() => dialog()?.innerText.includes('Your account wasn’t deleted') === true, 'An unanswered delete says so where it was asked');
      assert(calls.join() === 'delete account' && document.querySelectorAll('[role="alert"]').length === 1, 'It says so once, and the account stays');
      answers = true;
      button('Delete account').click();
      await until(() => dialog() === null && has('Turn on'), 'Gone, it starts again');

      // A device past the most it may have compares nothing until one is removed.
      const waiting: RemoteAccount['waiting'] = [{ deviceID: TRAVEL, name: 'Travel Mac', kind: 'mac', askedAt: Date.now(), expiresAt: Date.now() + DAY, confirmed: false }];
      await mount(connected({ ...account, waiting }), { decide: (deviceID, choice) => {
        if (status?.account !== undefined && choice === 'remove') status.account.devices = devices.filter(device => device.deviceID !== deviceID);
      } }, 'Studio Mac', server.host);
      assert(text().includes('Your account has 2 devices, the most it can have. Remove one below to let it in.') && button('Approve').disabled && calls.length === 0,
        'A full account says why Approve is off');
      button('Remove', row('Jane’s iPhone')).click(); await settle();
      button('Remove iPhone').click();
      await until(() => calls.includes(`compare ${TRAVEL}`) && !text().includes('the most it can have'), 'Removing one lets it compare');

      // Blocked, only trying again helps, once it's unblocked.
      await mount({ ...server, state: 'refused', closeCode: 4423 }, {}, 'Studio Mac', server.host);
      assert(text().includes('Your account is blocked. If that’s a mistake, contact us.'), 'A blocked account says so');
      link('contact us').click();
      button('Try again').click();
      await until(() => calls.length === 2 && calls[0].startsWith('open https://github.com/') && calls[1] === 'retry', 'It says whom to ask, and Try again connects');
    },
    async 'fills and checks an invite link clicked in another app'() {
      const check = (code: string) => code === INVITE ? { email: 'jane@example.com', admin: false, invitedBy: 'admin@example.com' } : null;
      invites = [`shifting://join?server=shifting.example.com&invite=${INVITE}`];
      await mount(null, { check });
      await until(() => text().includes('Studio Mac joins as jane@example.com, invited by admin@example.com.'), 'A link that opened the page is checked at once');
      assert(calls.join() === `check ${JSON.stringify({ host: 'shifting.example.com', code: INVITE })}` && invites.length === 0, 'It checks the link once');
      button('Cancel').click(); await settle();
      assert(element<HTMLInputElement>('#remote-invite').value.includes(INVITE), 'Cancel leaves the link in the field');
      // One clicked while the page is open is taken too; a Mac on a server already says it must leave first.
      await mount(connected({ email: 'jane@example.com', admin: false, waiting: [], devices: [] }));
      invites = [`shifting://join?server=other.example.com&invite=${INVITE}`];
      inviteHeard?.();
      await until(() => text().includes('This Mac is on shifting.example.com already. To join with the invite, remove it first.'), 'A Mac on a server says so');
      assert(!calls.some(call => call.startsWith('check')), 'Nothing is checked or joined');
    },
    async 'adds this Mac to its account and waits for the digits'() {
      await mount(null, { join: join => ({ ...server, ...join, email: join.email ?? '', joining: 'ask', state: 'waiting', expiresAt: Date.now() + DAY }) }, 'Travel Mac');
      button('Add this Mac').click(); await settle();
      link('Join with an invite instead').click(); await settle();
      assert(document.querySelector('#remote-invite') !== null, 'It can go back to the invite');
      button('Add this Mac').click(); await settle();
      const address = element<HTMLInputElement>('#remote-address');
      const email = element<HTMLInputElement>('#remote-email');
      changeInput(address, 'shifting example');
      changeInput(email, 'jane@example.com');
      button('Continue').click(); await settle();
      assert(text().includes('Enter the server’s address') && address.getAttribute('aria-invalid') === 'true' && calls.length === 0, 'An address it can’t read says so');
      changeInput(address, ' shifting.example.com ');
      changeInput(email, 'jane');
      button('Continue').click(); await settle();
      assert(text().includes('Enter your email, like you@example.com.') && calls.length === 0, 'A wrong email says so too, and nothing is sent');
      changeInput(email, 'jane@example.com');
      button('Continue').click();
      await until(() => text().includes('Waiting for you to approve it on one of your devices'), 'It asks, then waits for one of your devices');
      assert(text().includes('Open Settings → Remote server on one of your devices.') && document.querySelector('output') === null, 'No digits show until a device compares');
      assert(calls.join() === `join ${JSON.stringify({ host: 'shifting.example.com', email: 'jane@example.com', name: 'Travel Mac' })}`, 'It asks once, by email, as this Mac');
      status = { ...server, name: 'Travel Mac', joining: 'ask', state: 'waiting', comparisons: [{ name: 'Studio Mac', digits: '482913', confirmed: false }] };
      await until(() => text().includes('482 913') && text().includes('Waiting for you to approve it on Studio Mac'), 'The digits show once Studio Mac compares');
      assert(text().includes('Does Studio Mac show the same digits? Tap They match, then type them there.'), 'It asks whether the digits match');
      button('They match').click();
      await until(() => text().includes('Now type them on Studio Mac.') && !text().includes('They match'), 'Saying they match leaves only the approval');
      assert(calls.includes('confirm 482913'), 'It confirms the digits it shows');
      status = connected({ email: 'jane@example.com', admin: false, waiting: [], devices: [
        { deviceID: TRAVEL, name: 'Travel Mac', kind: 'mac', joinedAt: Date.now(), approvedBy: 'Studio Mac', thisDevice: true, online: true },
        { deviceID: STUDIO, name: 'Studio Mac', kind: 'mac', joinedAt: Date.now() - DAY, thisDevice: false, online: true }] }, { name: 'Travel Mac' });
      await until(() => text().includes('Connected as jane@example.com') && !text().includes('482 913'), 'The page moves on by itself once approved');
      assert(text().includes('Travel Mac This Mac · joined') && text().includes('Studio Mac First device · joined'), 'It lists your devices, this Mac first');
    },
    async 'approves its own next device once it says the digits match, and asks before removing'() {
      const account: RemoteAccount = { email: 'jane@example.com', admin: false,
        waiting: [{ deviceID: TRAVEL, name: 'Travel Mac', kind: 'mac', askedAt: Date.now() - 60_000, expiresAt: Date.now() + DAY, confirmed: false }],
        devices: [{ deviceID: STUDIO, name: 'Studio Mac', kind: 'mac', joinedAt: Date.now() - 2 * DAY, thisDevice: true, online: true },
          { deviceID: PHONE, name: 'Jane’s iPhone', kind: 'phone', joinedAt: Date.now() - DAY, approvedBy: 'Studio Mac', thisDevice: false, online: false }] };
      // The helper answers before the server has let the device in.
      const letIn = () => {
        const mine = status?.account, [asking] = mine?.waiting.splice(0) ?? [];
        mine?.devices.push({ deviceID: asking.deviceID, name: asking.name, kind: 'mac', joinedAt: Date.now(), approvedBy: 'Studio Mac', thisDevice: false, online: true });
      };
      await mount(connected(account), {
        decide: (deviceID, choice) => {
          const mine = status?.account;
          if (mine !== undefined && choice === 'remove') mine.devices = mine.devices.filter(device => device.deviceID !== deviceID);
        },
      });
      const compares = () => calls.filter(call => call === `compare ${TRAVEL}`).length;
      await until(() => compares() > 1, 'A device asking to join is compared with, again at each read until the digits are in');
      assert(text().includes('Travel Mac wants to join your account') && button('Approve').disabled, 'Approve waits for the digits');
      const waiting = status?.account?.waiting[0];
      assert(waiting !== undefined, 'Travel Mac is waiting');
      waiting.digits = '731204';
      await until(() => text().includes('731 204') && text().includes('Choose They match on Travel Mac if it shows the same digits'), 'The digits show once compared');
      assert(button('Approve').disabled && document.querySelector('.remote-digits') === null, 'Approve waits until Travel Mac says the digits match');
      const compared = compares();
      waiting.confirmed = true;
      // That they match may be only the server's word, so they stay until this Mac's person has compared them.
      await until(() => text().includes('Approve it if Travel Mac shows the same digits') && text().includes('731 204') && !button('Approve').disabled, 'The digits stay until its person goes on');
      button('Approve').click();
      await until(() => text().includes('Type the six digits Travel Mac shows') && !text().includes('731 204'), 'Then only Travel Mac shows them, to type here');
      assert(document.activeElement === document.querySelector('.remote-digits') && !calls.some(call => call.startsWith('approve')), 'The caret is where they go, and nothing is approved yet');
      let field = element<HTMLInputElement>('.remote-digits');
      const typed = async (digits: string) => { changeInput(field, digits); await settle(); return field.value; };
      assert(await typed('73120') === '731 20' && button('Approve').disabled, 'It takes all six');
      assert(await typed('731 209x') === '731 209' && !button('Approve').disabled, 'As they’re shown or not');
      button('Approve').click(); await settle();
      assert(text().includes('These aren’t the right digits. Look at Travel Mac again, and decline it if it really shows these.') && field.getAttribute('aria-invalid') === 'true'
        && !calls.some(call => call.startsWith('approve')), 'Others let nothing in');
      // One wrong digit is mended where it stands, also over the space that comes and goes.
      const mend = async (at: number, key: string) => {
        field.focus(); field.setSelectionRange(at, at);
        document.execCommand(key === '⌫' ? 'delete' : key === '⌦' ? 'forwardDelete' : 'insertText', false, key); await settle();
        return `${field.value.slice(0, field.selectionStart ?? 0)}|${field.value.slice(field.selectionStart ?? 0)}`;
      };
      assert(await typed('741204') === '741 204' && await mend(2, '⌫') === '7|12 04' && await mend(1, '3') === '73|1 204', 'The caret stays where a digit is mended');
      assert(await mend(4, '⌫') === '731| 204' && await mend(3, '⌫') === '73|2 04' && await mend(2, '1') === '731| 204', `Also beside the space: ${field.value}`);
      assert(await mend(3, '⌦') === '731 |204' && await mend(4, '⌦') === '731 |04', `And from in front of it: ${field.value}`);
      // After a break the server compares anew, with other digits.
      await typed('999999'); button('Approve').click(); await settle();
      waiting.digits = '482913';
      await until(() => text().includes('482 913') && document.querySelector('.remote-digits') === null, 'Its person compares again');
      button('Approve').click(); await until(() => document.querySelector('.remote-digits') !== null, 'and types again');
      field = element<HTMLInputElement>('.remote-digits');
      assert(field.value === '' && !text().includes('These aren’t the right digits'), `What was typed for the others is gone: ${field.value}`);
      assert(await typed('482913') === '482 913' && text().includes('Type the six digits Travel Mac shows') && compares() === compared, 'With the digits in, it asks no more');
      const helper = Promise.withResolvers<void>();
      answers = helper.promise;
      field.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true })); await settle();
      assert(button('Approve').ariaBusy === 'true' && !button('Approve').disabled && button('Decline').disabled, 'Approve waits in its place, and the others are off');
      button('Approve').click(); await settle();
      assert(calls.filter(call => call.startsWith('approve')).length === 1, 'A second press asks nothing more');
      helper.resolve();
      await until(() => calls.includes(`approve ${TRAVEL} 482913`) && button('Approve').disabled, 'Once answered, the digits are used up, and it waits for the server');
      letIn();
      await until(() => !text().includes('Waiting for you') && text().includes('Travel Mac Approved by Studio Mac'), 'Approving lets it in');
      button('Remove', row('Jane’s iPhone')).click(); await settle();
      assert(text().includes('can’t use this Mac any more. Remove it on your other Macs too: this server doesn’t tell them.'), 'A server that tells the others nothing says so');
      if (status?.account !== undefined) status.account.hasBook = true;
      await until(() => text().includes('Remove Jane’s iPhone?') && text().includes('It’s cut off at once, and can’t use this Mac any more. If it’s lost, end its sign-ins'), 'One that passes it on does too');
      assert(!calls.includes(`remove ${PHONE}`), 'Removing a device asks first');
      button('Remove iPhone').click();
      await until(() => calls.includes(`remove ${PHONE}`) && dialog() === null && !text().includes('Jane’s iPhone'), 'Confirming removes it');
      button('Remove', row('Connected as jane@example.com')).click(); await settle();
      assert(text().includes('Remove shifting.example.com?') && text().includes('To join again, add this Mac to your account, or use a new invite.'), 'Removing the server asks first');
      button('Remove server').click();
      await until(() => calls.includes('leave') && document.querySelector('#remote-invite') !== null, 'Confirming leaves and forgets it');
    },
    async 'asks which devices go with the one that let them in'() {
      const device = (deviceID: string, name: string, kind: 'mac' | 'phone', letInBy: string[], hidden?: boolean) =>
        ({ deviceID, name, kind, joinedAt: Date.now() - DAY, thisDevice: deviceID === STUDIO, online: true, letInBy, counts: true, ...hidden === undefined ? {} : { hidden } });
      const [stray, unknown] = ['a1b2c3d4-0000-4000-8000-000000000005', 'a1b2c3d4-0000-4000-8000-000000000006'];
      const [old, made] = ['a1b2c3d4-0000-4000-8000-000000000003', 'a1b2c3d4-0000-4000-8000-000000000004'];
      const devices = [device(STUDIO, 'Studio Mac', 'mac', [TRAVEL]), device(TRAVEL, 'Travel Mac', 'mac', []), device(PHONE, 'Jane’s iPhone', 'phone', [TRAVEL, STUDIO]),
        device(JANE_PHONE, 'Another iPhone', 'phone', [TRAVEL]), device(old, 'Old Mac', 'mac', [JANE_PHONE]), device(made, 'Mac mini', 'mac', [old], true), device(SAM_MAC, 'iMac', 'mac', [STUDIO])];
      let refuses = false;
      await mount(connected({ email: 'jane@example.com', admin: false, waiting: [], devices, hasBook: true }), { decide: deviceID => {
        if (refuses) throw new Error('The companion request is invalid.');
        if (status?.account !== undefined) status.account.devices = status.account.devices.filter(one => one.deviceID !== deviceID);
      } });
      button('Remove', row('iMac')).click(); await settle();
      assert(dialog() !== null && dialog()?.querySelector('input') === null && !text().includes('using it too'), 'One that let nobody in asks nothing more');
      button('Cancel').click(); await settle();
      // All down the line, but neither this Mac nor whom it let in, nor phones, which go or stay by themselves.
      button('Remove', row('Travel Mac')).click(); await settle();
      const asked = () => [...dialog()?.querySelectorAll('.remote-also label') ?? []].map(label => (label as HTMLElement).innerText.replace(/\s+/g, ' '));
      assert(asked().length === 2 && asked()[0].startsWith('Old Mac joined ') && asked()[1] === 'Mac mini not on the server’s list'
        && text().includes('It’s cut off at once. Your iPhones stop using it too. It let these devices in. Tick what you don’t know, to remove it too.'), `It names those that came in by it: ${asked().join()}`);
      const ticks = [...document.querySelectorAll<HTMLInputElement>('dialog[open] .remote-also input')];
      assert(ticks.every(tick => !tick.checked), 'None goes unasked');
      ticks[1].click(); await settle();
      status?.account?.devices.push(device(stray, 'Mac Pro', 'mac', [TRAVEL]));
      await until(() => asked().at(-1)?.startsWith('Mac Pro joined ') === true, 'One that comes in by it meanwhile is asked about too');
      // The helper refuses while its connection is away, and says nothing of the account until it is back.
      const there = status, keeps = async () => {
        const before = reads;
        await until(() => reads > before + 1, 'The page reads on'); await settle();
        return dialog()?.querySelector('[role="alert"]')?.textContent === 'The companion request is invalid.' && [...document.querySelectorAll<HTMLInputElement>('dialog[open] .remote-also input')].map(tick => tick.checked).join() === 'false,true,false';
      };
      refuses = true;
      button('Remove device').click(); await settle();
      status = { ...server, state: 'connecting' };
      assert(await keeps(), 'Without a connection the question keeps its reason and its ticks');
      status = there; refuses = false; calls = [];
      assert(await keeps(), 'and once it is back');
      button('Remove device').click();
      await until(() => dialog() === null && calls.includes(`remove ${TRAVEL} ${made}`) && !text().includes('Mac mini') && text().includes('Old Mac'), 'What’s ticked goes along, and the rest stays');
      // A thief can let their own in by one that they take off again, or on the server alone: then nobody here can say who did.
      if (status?.account !== undefined) status.account.devices = [device(STUDIO, 'Studio Mac', 'mac', []), device(TRAVEL, 'Travel Mac', 'mac', [STUDIO]), device(stray, 'iMac', 'mac', [old]),
        { ...device(unknown, 'Mac Pro', 'mac', []), letInBy: undefined, counts: false }];
      await until(() => text().includes('iMac Approved by a device that’s gone') && text().includes('Mac Pro This Mac doesn’t know it. Remove it, and let it in again if it’s yours.'), 'Their rows say so');
      button('Remove', row('Travel Mac')).click(); await settle();
      assert(asked().length === 2 && asked()[0].startsWith('iMac joined ') && asked()[1] === 'Mac Pro this Mac doesn’t know it' && text().includes('It may have let these devices in. Tick what you don’t know, to remove it too.'),
        `It names those too: ${asked().join()}`);
      status = { ...server, state: 'removed' };
      await until(() => dialog() === null && text().includes('This Mac was removed from your account.'), 'Taken off the account itself, this Mac asks no more');
    },
    async 'says which of them hear of a removal only later, and what a removed computer may still hold'() {
      const device = (deviceID: string, name: string, kind: 'mac' | 'host', more: Partial<RemoteDevice> = {}): RemoteDevice =>
        ({ deviceID, name, kind, joinedAt: Date.now() - DAY, thisDevice: deviceID === STUDIO, online: true, letInBy: deviceID === STUDIO ? [] : [STUDIO], counts: true, ...more });
      const host = 'a1b2c3d4-0000-4000-8000-000000000003', old = 'a1b2c3d4-0000-4000-8000-000000000004';
      const devices = [device(STUDIO, 'Studio Mac', 'mac'), device(TRAVEL, 'Travel Mac', 'mac'), device(host, 'Cloud host', 'host'), device(old, 'Old Mac', 'mac')];
      await mount(connected({ email: 'jane@example.com', admin: false, waiting: [], devices, hasBook: true }), {});
      button('Remove', row('Old Mac')).click(); await settle();
      assert(text().includes('It’s cut off at once. If it’s lost or isn’t yours, end your sign-ins on GitHub, GitLab and Jira, and your agents’, too. It could run any program on your server, so it may still hold your server’s as well as its own.'),
        'With all of them there it goes at once, and what it may have read is said');
      const now = status?.account?.devices ?? [];
      now[1].online = false; now[2].late = true;
      await until(() => text().includes('The server and this Mac cut it off at once. Travel Mac and Cloud host shut it out only once they hear of this.'), 'One that is away or was not told is named');
      button('Cancel').click(); await settle();
      assert(text().includes('Cloud host Hasn’t heard yet that a device was removed, and may still work with that one. If this stays, the server isn’t telling it.'), `Its row says so: ${text()}`);
      button('Remove', row('Cloud host')).click(); await settle();
      assert(text().includes('Travel Mac shuts it out only once it hears of this.') && text().includes('too. It may still hold its own.'), 'A host holds what was its own');
    },
    async 'lets an admin invite, promote and remove people'() {
      const device = (deviceID: string, name: string, kind: 'mac' | 'phone', days: number) => ({ deviceID, name, kind, joinedAt: Date.now() - days * DAY });
      const people: RemotePeople = {
        people: [
          { email: 'admin@example.com', admin: true, joinedAt: Date.now() - 9 * DAY, devices: [device(STUDIO, 'Studio Mac', 'mac', 9), device(PHONE, 'iPhone 15', 'phone', 8)] },
          { email: 'sam@example.com', github: GITHUB[2], admin: true, joinedAt: Date.now() - 6 * DAY, devices: [device(SAM_MAC, 'Sam’s Mac mini', 'mac', 6)] },
          { email: 'jane@example.com', github: GITHUB[1], admin: false, joinedAt: Date.now() - 2 * DAY, devices: [device(TRAVEL, 'Travel Mac', 'mac', 2), device(JANE_PHONE, 'Jane’s iPhone', 'phone', 1)] },
        ],
        invites: [{ email: 'kim@example.com', madeAt: Date.now() - 3_600_000, expiresAt: Date.now() + 6 * DAY }],
      };
      let made = 0;
      const ofPeople = () => {
        const current = status?.people;
        assert(current !== undefined, 'The admin sees People');
        return current;
      };
      await mount(connected({ email: 'admin@example.com', admin: true, waiting: [], devices: [
        { ...device(STUDIO, 'Studio Mac', 'mac', 9), thisDevice: true, online: true },
        { ...device(PHONE, 'iPhone 15', 'phone', 8), approvedBy: 'Studio Mac', thisDevice: false, online: false }] },
      { host: '10.0.4.20', fingerprint: '7F3A-91C2-0D5E-B846-21AC', people }), {
        manage: (action, email, github) => {
          const current = ofPeople();
          if (action === 'invite') {
            const code = `NEW${++made}-AAAA-BBBB-CCCC`;
            current.invites = [...current.invites.filter(invite => invite.email !== email), { email, github, madeAt: Date.now(), expiresAt: Date.now() + 7 * DAY }];
            if (status !== null) status.invited = { email, code, expiresAt: Date.now() + 7 * DAY, link: `shifting://join?server=10.0.4.20&key=7F3A-91C2-0D5E-B846-21AC&invite=${code}` };
          }
          if (action === 'uninvite') current.invites = current.invites.filter(invite => invite.email !== email);
          if (action === 'admin' || action === 'member') current.people = current.people.map(person => person.email === email ? { ...person, admin: action === 'admin' } : person);
          if (action === 'github') current.people = current.people.map(person => person.email === email ? { ...person, github } : person);
          if (action === 'remove') current.people = current.people.filter(person => person.email !== email);
        },
        decide: (deviceID, choice) => {
          if (choice === 'remove') ofPeople().people = ofPeople().people.map(person => ({ ...person, devices: person.devices.filter(one => one.deviceID !== deviceID) }));
        },
      });
      assert(text().includes('Connected as admin@example.com · admin') && text().includes('admin@example.com You · no GitHub username · admin · 2 devices Add GitHub username Step down'),
        'An admin sees People, themselves first');

      // The setup line named nobody on GitHub, so the first admin says who they are.
      button('Add GitHub username').click(); await settle();
      const mine = element<HTMLInputElement>('#remote-github');
      changeInput(mine, 'jane-example');
      button('Add').click();
      await until(() => mine.getAttribute('aria-invalid') === 'true' && !calls.some(call => call.startsWith('github')), 'Someone else’s GitHub user is refused');
      changeInput(mine, 'admin-example');
      button('Add').click();
      await until(() => dialog() === null && text().includes('You · @admin-example · admin · 2 devices Step down') && calls.includes('github admin@example.com'), 'Adding it shows it in People');

      button('Invite someone').click(); await settle();
      const email = element<HTMLInputElement>('#remote-invite-email');
      const login = element<HTMLInputElement>('#remote-invite-github');
      changeInput(email, 'jane@example.com');
      changeInput(login, 'lee-example');
      button('Make invite').click(); await settle();
      assert(text().includes('jane@example.com has an account here already.') && !calls.some(call => call.startsWith('invite')), 'Someone with devices here gets no invite');
      changeInput(email, 'lee@example.com');
      button('Make invite').click();
      await until(() => document.querySelector('#remote-invite-link') !== null, 'Make invite shows the link');
      assert(element<HTMLInputElement>('#remote-invite-link').value === 'shifting://join?server=10.0.4.20&key=7F3A-91C2-0D5E-B846-21AC&invite=NEW1-AAAA-BBBB-CCCC'
        && text().includes('Works once, for 7 days, for lee@example.com. Send it however you like; Shifting sends no email.') && calls.includes('invite lee@example.com'),
        'The link is the new invite’s');
      button('Done').click();
      await until(() => dialog() === null && text().includes('lee@example.com @lee-example · Invited'), 'Done closes it, and the invite waits in People');

      button('New link', row('kim@example.com')).click();
      await until(() => document.querySelector<HTMLInputElement>('#remote-invite-link')?.value.endsWith('invite=NEW2-AAAA-BBBB-CCCC') === true,
        'New link makes a fresh invite and shows its link');
      assert(element<HTMLInputElement>('#remote-invite-email').value === 'kim@example.com' && calls.includes('invite kim@example.com'), 'It’s for the same email');
      button('Done').click(); await settle();
      const pick = async (email: string, item: string) => { button(`More for ${email}`).click(); await settle(); button(item, row(email)).click(); await settle(); };
      await pick('kim@example.com', 'Cancel invite');
      await until(() => calls.includes('uninvite kim@example.com') && !text().includes('kim@example.com'), 'Cancel invite takes it back');

      await pick('jane@example.com', 'Make admin…');
      assert(text().includes('Make jane@example.com an admin?') && text().includes('They never see anyone’s tasks, prompts or code through Shifting.')
        && !calls.includes('admin jane@example.com'), 'Making an admin asks first');
      button('Make admin', element('dialog[open]')).click();
      await until(() => calls.includes('admin jane@example.com') && dialog() === null && text().includes('jane@example.com @jane-example · Admin · 2 devices'), 'Confirming makes them an admin');

      assert(!text().includes('Sam’s Mac mini'), 'A person’s devices stay folded');
      button('sam@example.com').click();
      await until(() => text().includes('Sam’s Mac mini'), 'Pressing their email shows their devices');
      button('Remove', row('Sam’s Mac mini')).click(); await settle();
      assert(text().includes('Remove Sam’s Mac mini?'), 'Removing one of their devices asks first');
      button('Remove device').click();
      await until(() => calls.includes(`remove ${SAM_MAC}`) && !text().includes('Sam’s Mac mini'), 'Confirming removes it');

      await pick('jane@example.com', 'Remove…');
      assert(text().includes('Remove jane@example.com?') && text().includes('Their 2 devices are cut off at once, and their iPhones go back to iCloud.'),
        'Removing a person asks first, saying what goes');
      button('Remove person').click();
      await until(() => calls.includes('remove jane@example.com') && !text().includes('jane@example.com'), 'Confirming removes them');

      await pick('sam@example.com', 'Make member');
      await until(() => calls.includes('member sam@example.com') && text().includes('sam@example.com @sam-example · Member') && !text().includes('Step down'),
        'Making the other admin a member leaves you the last admin, who can’t step down');
    },
    async 'makes invite codes, gives them out with where to go, and shows who used them'() {
      const copied: string[] = [];
      Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText: async (words: string) => { copied.push(words); } } });
      const CODES = ['K7PM-4XQ2-VRTN-9HBE', 'Q3WD-8JYK-FH6C-ZN5T', 'M9TV-X2RA-7GEP-C4LW'];
      const account: RemoteAccount = { email: 'admin@example.com', admin: true, mostDevices: 10, waiting: [], devices: [] };
      const me = { email: 'admin@example.com', github: GITHUB[0], admin: true, joinedAt: Date.now(), devices: [] };
      const now = () => {
        const codes = status?.people?.codes;
        assert(codes !== undefined, 'The server takes invite codes');
        return codes;
      };
      const count = () => { now().left = now().newest.filter(code => code.usedBy === undefined).length; now().used = now().newest.length - now().left; };
      await mount(connected(account, { people: { people: [me], invites: [], total: 1, codes: { left: 0, used: 0, newest: [] } } }), { inviteCodes: change => {
        if (change.action === 'make') now().newest = CODES.slice(0, change.count).map(code => ({ code }));
        else if (change.action === 'delete') now().newest = now().newest.filter(one => one.code !== change.code);
        else now().newest.forEach(one => { if (one.code === change.code) one.copiedAt = Date.now(); });
        count();
      } });
      assert(text().includes('No codes yet Make some now and give them to friends whenever you like.') && !has('Invite someone')
        && text().includes('New people come in with a code.'), 'People come in with a code, not an email’s invite');
      button('Make codes').click(); await settle();
      const many = element<HTMLInputElement>('#remote-many');
      assert(many.value === '3' && button('Make 3 codes').disabled === false, 'It starts with three');
      for (const wrong of ['0', '51', '1.5', '']) {
        changeInput(many, wrong); await settle();
        assert(button('Make codes', element('dialog[open]')).disabled, `Not ${wrong} codes`);
      }
      changeInput(many, '1'); await settle();
      assert(has('Make 1 code'), 'One is one code');
      changeInput(many, '3'); await settle();
      button('Make 3 codes').click();
      await until(() => dialog() === null && document.querySelectorAll('.remote-invite-code').length === 3 && text().includes('3 left.'), 'Made, they show');
      assert(calls.join() === '{"action":"make","count":3}' && text().includes('Nobody has it yet'), 'It asks for three once');

      button('Copy invite', row(CODES[0])).click();
      await until(() => has('Copied') && text().includes(`${CODES[0]} Copied just now · not used yet`), 'Copying says so, there and for later');
      const invite = (code: string) => `Let’s chat on shifting.example.com. Go to shifting.example.com/register and type this code: ${code}`;
      assert(copied.join() === invite(CODES[0]) && calls.at(-1) === `{"action":"copied","code":"${CODES[0]}"}`, `What a friend gets: ${copied.join()}`);
      const pasted = () => document.querySelector<HTMLElement>('.remote-copied__what:popover-open');
      assert(pasted()?.innerText.replace(/\s+/g, ' ') === `${invite(CODES[0])} This is what you paste to your friend. The address is the same for everyone, and the code isn’t in it.`,
        `It shows what was copied: ${pasted()?.innerText}`);
      button('Copy invite', row(CODES[1])).click();
      await until(() => pasted()?.innerText.includes(CODES[1]) === true && copied.at(-1) === invite(CODES[1]), 'Another one shows in its place');
      closeMenu();
      await until(() => !has('Copied') && pasted() === null, 'A press beside it closes it, and its button copies again');
      button('Copy invite', row(CODES[1])).click();
      await until(() => pasted() !== null, 'Copied again, it shows again');
      document.body.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }));
      await until(() => !has('Copied') && pasted() === null, 'So does Escape');
      // One nobody has goes at once; one someone has asks first.
      const menu = () => [...document.querySelectorAll<HTMLElement>('[role="menu"]')].find(one => one.matches(':popover-open'));
      button(`More for ${CODES[1]}`).click();
      await until(() => menu() !== undefined, 'More opens its menu');
      button('Copy code', menu()).click();
      await until(() => copied.at(-1) === CODES[1] && said() === 'Code copied' && menu() === undefined, 'Copy code copies only the code');
      const before = calls.length;
      const { clipboard } = navigator;
      Object.defineProperty(navigator, 'clipboard', { configurable: true, value: { writeText: async () => { throw new Error('Document is not focused.'); } } });
      button('Copy invite', row(CODES[2])).click();
      await until(() => said() === 'Couldn’t copy. Document is not focused.', 'One that wasn’t copied says why');
      assert(calls.length === before && pasted() === null, 'and nobody has it yet');
      Object.defineProperty(navigator, 'clipboard', { configurable: true, value: clipboard });
      // The last one is still nobody's.
      button(`More for ${CODES[2]}`).click();
      await until(() => menu() !== undefined, 'Another row’s menu opens');
      button('Delete code', menu()).click();
      await until(() => calls.at(-1) === `{"action":"delete","code":"${CODES[2]}"}` && !text().includes(CODES[2]), 'One nobody has goes at once');
      button(`More for ${CODES[0]}`).click();
      await until(() => menu() !== undefined, 'The first row’s menu opens');
      button('Delete code', menu()).click();
      await until(() => dialog()?.innerText.includes(`Whoever you gave ${CODES[0]} can’t make an account with it any more.`) === true, 'One someone has asks first');
      button('Cancel').click(); await settle();

      // Used, it says whose account it made; very many fold away.
      now().newest = [now().newest[1], { ...now().newest[0], usedBy: 'sam@example.com', usedAt: Date.now() }];
      count();
      await until(() => text().includes(`${CODES[0]} Used by sam@example.com`) && text().includes('1 left, 1 used.'), 'A used one says who came in');
      assert(row(CODES[0]).querySelector('s')?.textContent === CODES[0] && row(CODES[0]).textContent?.endsWith('Used') === true, 'And it’s crossed out');
      button('Hide used').click();
      await until(() => !text().includes('sam@example.com') && has('Show used'), 'Used ones can be hidden');
      await mount(connected(account, { people: { people: [me], invites: [], total: 312, codes: { left: 0, used: 311, newest: [{ code: CODES[0], usedBy: 'sam@example.com', usedAt: Date.now() }] } } }));
      assert(text().includes('No codes left') && text().includes('None left, 311 used.') && !text().includes('sam@example.com') && has('Show used'), 'Very many used ones start hidden');
      assert(text().includes('The newest 1 of 312 people. On the server, shifting-server people lists everyone.'), 'Very many people say where the rest are');
      // On the service, whoever came with a code of yours is your friend, by their GitHub name; one with no Mac yet can't answer.
      const mine = { madeBy: me.email, usedAt: new Date('2026-12-28T14:09').getTime() };
      const came = (github: RemoteGitHubUser, email: string, devices: RemotePeople['people'][number]['devices']) => ({ email, github, admin: false, joinedAt: Date.now(), devices });
      await mount(connected({ ...account, github: GITHUB[0] }, { chat: true, people: { people: [me, came(GITHUB[2], 'sam@example.com', [{ deviceID: SAM_MAC, name: 'Sam’s Mac mini', kind: 'mac', joinedAt: Date.now() }]),
        came(GITHUB[3], 'lee@example.com', [])], invites: [], total: 3, codes: { left: 1, used: 2, newest: [{ code: CODES[2] }, { ...mine, code: CODES[0], usedBy: 'sam@example.com', friend: GITHUB[2] },
        { ...mine, code: CODES[1], usedBy: 'lee@example.com', friend: GITHUB[3] }] } } }), {}, 'Studio Mac', server.host);
      assert(text().includes('Whoever uses a code is your friend in Chats. 1 left, 2 used.'), `What a code does: ${text()}`);
      const shown = (code: string) => row(code).innerText.replace(/\s+/g, ' ');
      assert(shown(CODES[1]).endsWith(`${CODES[1]} Used by lee-example · Dec 28 · hasn’t opened Shifting yet Used`), `One without a Mac: ${shown(CODES[1])}`);
      assert(shown(CODES[0]).endsWith(`${CODES[0]} Used by sam-example · Dec 28 Message Used`) && row(CODES[0]).querySelector('.avatar') !== null, `And one with: ${shown(CODES[0])}`);
      button('Copy invite', row(CODES[2])).click();
      await until(() => copied.at(-1) === `Let’s chat on Shifting Anywhere. Go to shifting.example.com, choose Create account, and type this code: ${CODES[2]}`, `The service by its name: ${copied.at(-1)}`);
      button('Message sam-example', row(CODES[0])).click();
      assert(window.location.hash === '#/chats/1003', 'Message opens their chat');
      // Someone else's code led nobody to you, so there's no chat to open from it.
      await mount(connected({ ...account, github: GITHUB[0] }, { chat: true, people: { people: [me], invites: [], total: 2, codes: { left: 0, used: 1, newest: [{ ...mine, madeBy: 'lee@example.com', code: CODES[0],
        usedBy: 'sam@example.com', friend: GITHUB[2] }] } } }), {}, 'Studio Mac', server.host);
      assert(text().includes('Used by sam-example') && !text().includes('Message'), 'Another admin’s code only says who came');
    },
    async 'offers chat where the server has it'() {
      const account: RemoteAccount = { email: 'jane@example.com', admin: false, waiting: [], devices: [] };
      await mount(connected(account, { hasChat: true }));
      root?.render(<TurnOnChat />);
      await until(() => has('Turn on chat') && text().includes('Your own server · Connected'), 'Their own server has chat');
      await mount(connected({ ...account, mostDevices: 10 }, { hasChat: true }));
      root?.render(<TurnOnChat />);
      await until(() => has('Turn on chat') && !text().includes('Your own server'), 'So may one where people sign in, which isn’t theirs');
      await mount(connected({ ...account, mostDevices: 10 }, { hasChat: false }));
      root?.render(<TurnOnChat />);
      await until(() => !has('Turn on chat') && text().includes('Has no chat · Connected'), 'One without it says so');
      assert(text().includes('Chat runs on your team’s or company’s own server.'), 'It says where chat runs');
      button('Remote server').click();
      assert(window.location.hash === '#/settings/app/remote', 'Its button opens where they can join one');
    },
    async 'has Chats offer the service it comes with, and turn it on there'() {
      const check = () => ({ email: 'sam@example.com', admin: false, expiresAt: Date.now() + 300_000 });
      await mount(null, { check, join: join => ({ ...server, ...join, email: '', joining: 'code', state: 'connecting' }), leave: () => false }, 'Studio Mac', server.host);
      root?.render(<TurnOnChat />);
      await until(() => has('Turn it on'), `The page: ${text()}`);
      assert(text() === 'Chats comes with Shifting Anywhere Everything else in Shifting works without it. Faster notifications Your iPhone hears from this Mac in about a second. '
        + 'Chats Message people and groups, and keep a memo for yourself. Agents on our computers Work in progress So work goes on while your Mac sleeps. '
        + 'You need an account, and for now an invite code. Turn it on', `What it adds: ${text()}`);
      // A link nobody here asked for is for the settings page.
      clicked(`shifting://join?server=${server.host}&invite=${SIGNED_IN}`);
      await settle(); await settle();
      assert(invites.length === 1 && calls.length === 0, 'It takes no link it didn’t ask for');
      invites = [];
      button('Turn it on').click();
      await until(() => text().includes('Waiting for your browser…') && !has('Turn it on'), 'It waits in the button’s place');
      clicked(`shifting://join?server=${server.host}&invite=${SIGNED_IN}&state=page-${signIns}`);
      await until(() => text().includes('Connecting…'), 'Back from the browser, it joins');
      status = connected({ email: 'sam@example.com', admin: false, mostDevices: 10, github: GITHUB[2], waiting: [], devices: [] }, { hasChat: true });
      await until(() => calls.at(-1) === 'chat on', 'And chat is on');
      // Another device has to let this Mac in: the same card as in Settings.
      status = { ...server, state: 'waiting', joining: 'ask', devices: ['Travel Mac'] };
      await until(() => text().includes('Approve this Mac on Travel Mac On a Mac, open Settings → Shifting Anywhere.'), `Who lets it in: ${text()}`);
      status = { ...server, state: 'removed' };
      await until(() => has('Sign in again') && text().includes('This Mac isn’t in your account any more.'), 'Out of the account, it says why');
      status = { ...server, state: 'connecting', nextTryAt: Date.now() + 60_000 };
      await until(() => has('Sign out'), 'While the server is away it can sign out');
      button('Sign out').click(); await settle();
      button('Sign out', element('dialog[open]')).click();
      await until(() => dialog()?.innerText.includes('The companion helper did not respond.') === true, 'and the question says why it did not');
    },
    async 'counts down to the next try, and fits real-length names'() {
      await mount({ ...server, state: 'connecting', nextTryAt: Date.now() + 5_500 });
      assert(/trying again in [56] s/.test(text()) && text().includes('Your iPhones still reach this Mac through iCloud meanwhile.'), 'It shows when it tries next');
      button('Try now').click();
      await until(() => calls.includes('retry'), 'Try now asks the helper to connect now');
      status = { ...server, state: 'connecting' };
      await until(() => text().includes('Can’t reach it · trying now'), 'A try in progress after a failure says so');

      const long = 'jane.alexandra.montgomery-smithson@engineering.example-company.com';
      const name = 'Jane Alexandra Montgomery-Smithson’s MacBook Pro (16-inch, 2026)';
      await mount(connected({ email: long, admin: true,
        waiting: [{ deviceID: TRAVEL, name, kind: 'mac', askedAt: Date.now(), expiresAt: Date.now() + DAY, digits: '482913', confirmed: true }],
        devices: [{ deviceID: STUDIO, name, kind: 'mac', joinedAt: Date.now(), thisDevice: true, online: true }] },
      { host: 'shifting.engineering-infrastructure.example-company.com', people: {
        people: [{ email: long, admin: true, joinedAt: Date.now(), devices: [{ deviceID: STUDIO, name, kind: 'mac', joinedAt: Date.now() }] },
          { email: `sam.${long}`, admin: false, joinedAt: Date.now(), devices: [{ deviceID: SAM_MAC, name: `Sam’s ${name}`, kind: 'mac', joinedAt: Date.now() }] }],
        invites: [{ email: `kim.${long}`, madeAt: Date.now(), expiresAt: Date.now() + 7 * DAY }],
      } }));
      button(`sam.${long}`).click();
      await until(() => text().includes(`Sam’s ${name}`), 'The person opens');
      const page = element('#root');
      const fits = () => page.scrollWidth <= page.clientWidth && [...document.querySelectorAll('.setw-card')].every(card => card.scrollWidth <= card.clientWidth);
      assert(fits(), 'Nothing is wider than the page at the narrowest window');
      const service = 'shifting.engineering-infrastructure.example-company.com';
      const asking: RemoteServerStatus = { ...server, host: service, email: long, name, state: 'waiting', devices: [name, `Sam’s ${name}`] };
      const comparisons = [name, `Sam’s ${name}`].map((device, index) => ({ name: device, digits: `48291${index}`, confirmed: index === 1 }));
      for (const hosted of [null, asking, { ...asking, comparisons: comparisons.slice(0, 1) }, { ...asking, comparisons }, { ...asking, state: 'declined', declinedBy: name } as const]) {
        await mount(hosted, {}, name, service);
        assert(fits(), `Nothing is wider than the page on the server to sign in to: ${text()}`);
      }
    },
  };
  const results = await runScenarios(Object.entries(scenarios));
  root?.unmount();
  return results;
}
