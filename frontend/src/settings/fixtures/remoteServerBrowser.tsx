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

import type { RemoteAccount, RemoteGitHubUser, RemoteInvitation, RemoteInviteCodes, RemotePeople, RemoteServerJoin, RemoteServerStatus } from '@shifting/remote/contracts';
import { createRoot, type Root } from 'react-dom/client';
import { assert, button, changeInput, element, runScenarios, settle, until } from '../../fixtures/harness';
import type { Bridge } from '../../types';
import TurnOnChat from '../../chat/TurnOnChat';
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
  manage: (action: string, email: string, github?: RemoteGitHubUser) => void;
  inviteCodes: (change: RemoteInviteCodes) => void;
};

let root: Root | null = null;
let status: RemoteServerStatus | null;
let calls: string[];
/** Invite links clicked in other apps, as the main process keeps them, and the page's ear for a new one. */
let invites: string[] = [];
let inviteHeard: (() => void) | null = null;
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
    remoteInviteWaiting: async () => invites.length > 0,
    takeRemoteInvite: async () => invites.pop() ?? null,
    onRemoteInvite: callback => { inviteHeard = callback; return () => { inviteHeard = null; }; },
    readCompanion: async () => ({ macName }) as Awaited<ReturnType<Bridge['readCompanion']>>,
    computerName: async () => 'Travel Mac',
    openInAppBrowser: async url => { calls.push(`open ${url}`); },
    getRemoteServer: answer,
    setRemoteServer: async join => { calls.push(join === null ? 'leave' : `join ${JSON.stringify(join)}`); status = join === null ? null : helper.join?.(join) ?? null; return answer(); },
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
    decideRemoteDevice: async (deviceID, choice) => { calls.push(`${choice} ${deviceID}`); helper.decide?.(deviceID, choice); return answer(); },
    manageRemotePerson: async (action, email, github) => { calls.push(`${action} ${email}`); helper.manage?.(action, email, github); return answer(); },
    changeRemoteInviteCodes: async change => { calls.push(JSON.stringify(change)); helper.inviteCodes?.(change); return answer(); },
    findGitHubUser: async login => GITHUB.find(user => user.login === login.toLowerCase()) ?? null,
    remoteSignInServer: async () => signInServer,
    signInToRemote: async (host, code) => { calls.push(`sign in ${host}${code === undefined ? '' : ` ${code}`}`); },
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
  root.render(<RemoteServerPage />);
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
      changeInput(field(), `10.0.4.20 · 7F3A-91C2/${SETUP}`);
      button('Continue').click();
      await until(() => text().includes('From the setup line. You become its first admin, admin@example.com, with Studio Mac as your first device.') && text().includes('Who gets in'),
        'The setup line makes this Mac its first admin');
      button('Set up').click();
      await until(() => text().includes('Connecting…'), 'Set up connects');
      assert(calls.at(-1) === `join ${JSON.stringify({ host: '10.0.4.20', fingerprint: '7F3A-91C2', code: SETUP, name: 'Studio Mac' })}`, 'The fingerprint goes with the code');
    },
    async 'signs in through the browser, then joins, or asks the devices of an account that has some'() {
      const check = (code: string) => code === KNOWN ? { email: 'jane@example.com', admin: false, expiresAt: Date.now() + 300_000, nextDevice: true }
        : code === SIGNED_IN ? { email: 'sam@example.com', admin: false, expiresAt: Date.now() + 300_000 } : null;
      const signedIn = (code: string) => `shifting://join?server=shifting.example.com&invite=${code}`;
      // It never had iPhone access on, so it joins by the name macOS has for it.
      await mount(null, { check, join: join => join.email === undefined ? { ...server, ...join, email: '', joining: 'code', state: 'connecting' }
        : { ...server, ...join, email: join.email, joining: 'ask', state: 'waiting', devices: ['Studio Mac', 'Jane’s iPhone'] } }, null, server.host);
      assert(text().includes('Your iPhone and this Mac reach each other in under a second') && text().includes('Your own server Work in progress'),
        'It starts with the server to sign in to, a server of your own under it');
      button('Sign in').click();
      await until(() => text().includes('Your browser opened to sign you in. This page moves on by itself.'), 'The page waits for the browser');
      button('Open it again').click(); await settle();
      assert(calls.join() === `sign in ${server.host},sign in ${server.host}`, 'It opens the browser each time, and sends nothing');
      button('Cancel').click(); await settle();
      assert(has('Sign in') && !has('Open it again'), 'Cancel goes back to the start');
      button('Sign in').click(); await settle();
      // The page hands back a link with a code for this Mac's key.
      clicked(signedIn(SIGNED_IN));
      await until(() => text().includes('Signed in as sam@example.com What goes through it') && has('Connect'), 'A new person sees what it means first');
      assert(!calls.some(call => call.startsWith('join')), 'Nothing is joined yet');
      button('Connect').click();
      await until(() => calls.at(-1) === `join ${JSON.stringify({ host: 'shifting.example.com', code: SIGNED_IN, name: 'Travel Mac' })}`, 'Connect uses the code');
      status = null;
      await until(() => has('Sign in'), 'A server forgotten elsewhere shows the start again');

      // One whose code ran out asks for another sign-in, and an account with devices is asked at once.
      clicked(signedIn('AAAA-BBBB-CCCC-DDDD'));
      await until(() => text().includes('This Mac needs a new sign-in to join.') && has('Sign in again'), 'A code that ran out says so');
      button('Sign in again').click();
      await until(() => has('Open it again'), 'It opens the browser again');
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
      await until(() => text().includes('Now choose Approve on Studio Mac') && !has('They match') && calls.includes('confirm 482913'), 'Saying they match leaves only the approval');
      // With the iPhone open too, each has its own digits, and either lets it in.
      status = { ...asking, comparisons: [studio, { name: 'Jane’s iPhone', digits: '560926', confirmed: false }] };
      await until(() => text().includes('Which of these shows the same digits?') && text().includes('Studio Mac 482 913') && text().includes('Jane’s iPhone 560 926'),
        'Each open device shows beside its digits');
      button('They match', row('Jane’s iPhone')).click();
      await until(() => text().includes('Now choose Approve on Jane’s iPhone') && calls.includes('confirm 560926'), 'The one that matches is where to approve');
      assert(document.querySelectorAll('.remote-code').length === 2 && button('They match', row('Studio Mac')).disabled === false, 'The other can still be chosen');
      status = { ...server, name: 'Travel Mac', state: 'declined', declinedBy: 'Studio Mac' };
      await until(() => text().includes('Studio Mac declined this Mac.') && has('Sign in again'), 'A declined Mac can sign in again');
      button('Sign in again').click();
      await until(() => calls.slice(-2).join() === `leave,sign in ${server.host}` && has('Open it again'), 'Signing in again forgets the last try and opens the browser');
      button('Cancel').click(); await settle();
      assert(text().includes('Your iPhone and this Mac reach each other') && has('Sign in'), 'What happened before is gone');
    },
    async 'shows what a link nobody asked for would do, and does none of it by itself'() {
      const check = (code: string) => code === KNOWN ? { email: 'jane@example.com', admin: false, expiresAt: Date.now() + 300_000, nextDevice: true } : null;
      const join = (made: RemoteServerJoin): RemoteServerStatus => ({ ...server, ...made, email: 'jane@example.com', joining: 'ask', state: 'waiting' });
      const stranger = `shifting://join?server=stranger.example.net&invite=${KNOWN}`;
      const quiet = () => !calls.some(call => call.startsWith('join') || call.startsWith('leave'));
      // On a Mac without a server, on one that knows where it signs in, and even while that one waits for its browser.
      for (const service of [null, server.host]) {
        await mount(null, { check, join }, 'Studio Mac', service);
        if (service !== null) { button('Sign in').click(); await until(() => has('Open it again'), 'It waits for its own server’s page'); }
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
      await until(() => has('Sign in') && row(server.host).textContent?.includes('in under a second') === true && document.querySelector('#remote-invite') === null,
        'The link’s server shows first');
      assert(calls.length === 0, 'Nothing opens or is sent until Sign in');
      button('Sign in').click();
      await until(() => has('Open it again') && calls.join() === `sign in ${server.host}`, 'Sign in goes there');
      await show();
      assert(has('Sign in') && text().includes(server.host), 'The app knows it when it starts again');

      // The invite's page itself, pasted instead of opened.
      await mount(null);
      changeInput(element<HTMLInputElement>('#remote-invite'), `https://${server.host}/invite/${INVITE}`);
      button('Continue').click();
      await until(() => has('Open it again') && calls.join() === `sign in ${server.host} ${INVITE}`, 'Its code goes along to the browser');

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
      await until(() => has('Sign in') && row('other.example.com').textContent?.includes('in under a second') === true, 'Signed out, it goes there');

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
      assert(text().includes('One that you or your company runs. Invite or setup line') && !has('Sign in'), 'Join opens its own form');
      button('Cancel').click(); await settle();
      assert(has('Sign in') && document.querySelector('#remote-invite') === null, 'Cancel goes back');
      // An invite clicked elsewhere goes to its own form, whichever server one signs in to.
      clicked(`shifting://join?server=shifting.example.com&invite=${INVITE}`);
      await until(() => text().includes('Studio Mac joins as jane@example.com, invited by admin@example.com.'), 'An invite is checked at once');
      button('Cancel').click(); await settle();
      assert(element<HTMLInputElement>('#remote-invite').value.includes(INVITE), 'Cancel leaves the invite in the field');
      changeInput(element<HTMLInputElement>('#remote-invite'), `10.0.4.20 · 7F3A-91C2/${INVITE}`);
      button('Continue').click();
      await until(() => has('Join') && text().includes('invited by admin@example.com.'), 'A pasted one is checked too');
      button('Join').click();
      await until(() => text().includes('The server at 10.0.4.20 isn’t 7F3A-91C2.'), 'A server that isn’t the one named says so in the form');
      button('Cancel').click();
      await until(() => calls.at(-1) === 'leave' && has('Sign in'), 'Cancel forgets it and goes back to the start');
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
      assert(dialog()?.innerText.includes('shifting.example.com didn’t answer. Check your connection, then try again.') === true
        && document.querySelectorAll('.setw-error').length === 1, 'It says so once');
      answers = true;
      button('Try again').click();
      await until(() => dialog() === null && text().includes('Connected as jane@example.com') && text().includes('Travel Mac This Mac · first device'), 'It goes on with this Mac alone');

      // Let in while it was asked, there's nothing left to start over, even once the connection drops.
      await mount(lost, {}, 'Travel Mac', server.host);
      button('Start over').click();
      await until(() => dialog() !== null, 'It asks');
      status = alone;
      await until(() => dialog() === null && text().includes('Connected as jane@example.com'), 'A device let it in meanwhile');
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
      await until(() => calls.join() === 'leave' && dialog() === null && has('Sign in'), 'Signed out, it starts again');

      await signedIn();
      button('Delete').click();
      await until(() => dialog()?.innerText.includes('Studio Mac and Jane’s iPhone leave at once.') === true && calls.length === 0, 'Delete asks first');
      button('Delete account').click();
      await until(() => dialog()?.innerText.includes('Your account wasn’t deleted') === true, 'An unanswered delete says so where it was asked');
      assert(calls.join() === 'delete account' && document.querySelectorAll('.setw-error').length === 1, 'It says so once, and the account stays');
      answers = true;
      button('Try again').click();
      await until(() => dialog() === null && has('Sign in'), 'Gone, it starts again');

      // A device past the most it may have compares nothing until one is removed.
      const waiting: RemoteAccount['waiting'] = [{ deviceID: TRAVEL, name: 'Travel Mac', kind: 'mac', askedAt: Date.now(), expiresAt: Date.now() + DAY, confirmed: false }];
      await mount(connected({ ...account, waiting }), { decide: (deviceID, choice) => {
        if (status?.account !== undefined && choice === 'remove') status.account.devices = devices.filter(device => device.deviceID !== deviceID);
      } }, 'Studio Mac', server.host);
      assert(text().includes('Your account has 2 devices, the most it can have. Remove one below to let it in.') && button('Approve').disabled && calls.length === 0,
        'A full account says why Approve is off');
      button('Remove', row('Jane’s iPhone')).click(); await settle();
      button('Remove device').click();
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
      assert(text().includes('Does Studio Mac show the same digits? Tap They match, then approve it there.'), 'It asks whether the digits match');
      button('They match').click();
      await until(() => text().includes('Now approve it on Studio Mac.') && !text().includes('They match'), 'Saying they match leaves only the approval');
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
      await mount(connected(account), {
        decide: (deviceID, choice) => {
          const mine = status?.account;
          if (mine === undefined) return;
          const asking = mine.waiting.find(device => device.deviceID === deviceID);
          mine.waiting = mine.waiting.filter(device => device.deviceID !== deviceID);
          if (choice === 'approve' && asking !== undefined) mine.devices.push({ deviceID, name: asking.name, kind: 'mac', joinedAt: Date.now(), approvedBy: 'Studio Mac', thisDevice: false, online: true });
          if (choice === 'remove') mine.devices = mine.devices.filter(device => device.deviceID !== deviceID);
        },
      });
      const compares = () => calls.filter(call => call === `compare ${TRAVEL}`).length;
      await until(() => compares() > 1, 'A device asking to join is compared with, again at each read until the digits are in');
      assert(text().includes('Travel Mac wants to join your account') && button('Approve').disabled, 'Approve waits for the digits');
      const waiting = status?.account?.waiting[0];
      assert(waiting !== undefined, 'Travel Mac is waiting');
      waiting.digits = '731204';
      await until(() => text().includes('731 204') && text().includes('Approve once Travel Mac says these digits match'), 'The digits show once compared');
      assert(button('Approve').disabled, 'Approve waits until Travel Mac says the digits match');
      const compared = compares();
      waiting.confirmed = true;
      await until(() => text().includes('Travel Mac says these digits match') && !button('Approve').disabled, 'Approve opens once Travel Mac says they match');
      assert(compares() === compared, 'With the digits in, it asks no more');
      button('Approve').click();
      await until(() => calls.includes(`approve ${TRAVEL}`) && !text().includes('Waiting for you') && text().includes('Travel Mac Approved by Studio Mac'),
        'Approving lets it in');
      button('Remove', row('Jane’s iPhone')).click(); await settle();
      assert(text().includes('Remove Jane’s iPhone?') && text().includes('It’s cut off at once, and can’t use your Macs any more. If it’s lost, end its sign-ins')
        && !calls.includes(`remove ${PHONE}`), 'Removing a device asks first');
      button('Remove device').click();
      await until(() => calls.includes(`remove ${PHONE}`) && dialog() === null && !text().includes('Jane’s iPhone'), 'Confirming removes it');
      button('Remove', row('Connected as jane@example.com')).click(); await settle();
      assert(text().includes('Remove shifting.example.com?') && text().includes('To join again, add this Mac to your account, or use a new invite.'), 'Removing the server asks first');
      button('Remove server').click();
      await until(() => calls.includes('leave') && document.querySelector('#remote-invite') !== null, 'Confirming leaves and forgets it');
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
      { host: '10.0.4.20', fingerprint: '7F3A-91C2', people }), {
        manage: (action, email, github) => {
          const current = ofPeople();
          if (action === 'invite') {
            const code = `NEW${++made}-AAAA-BBBB-CCCC`;
            current.invites = [...current.invites.filter(invite => invite.email !== email), { email, github, madeAt: Date.now(), expiresAt: Date.now() + 7 * DAY }];
            if (status !== null) status.invited = { email, code, expiresAt: Date.now() + 7 * DAY, link: `shifting://join?server=10.0.4.20&key=7F3A-91C2&invite=${code}` };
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
      assert(element<HTMLInputElement>('#remote-invite-link').value === 'shifting://join?server=10.0.4.20&key=7F3A-91C2&invite=NEW1-AAAA-BBBB-CCCC'
        && text().includes('Works once, for 7 days, for lee@example.com. Send it however you like; Shifting sends no email.') && calls.includes('invite lee@example.com'),
        'The link is the new invite’s');
      button('Done').click();
      await until(() => dialog() === null && text().includes('lee@example.com @lee-example · Invited'), 'Done closes it, and the invite waits in People');

      button('New link', row('kim@example.com')).click();
      await until(() => document.querySelector<HTMLInputElement>('#remote-invite-link')?.value.endsWith('invite=NEW2-AAAA-BBBB-CCCC') === true,
        'New link makes a fresh invite and shows its link');
      assert(element<HTMLInputElement>('#remote-invite-email').value === 'kim@example.com' && calls.includes('invite kim@example.com'), 'It’s for the same email');
      button('Done').click(); await settle();
      button('Cancel invite', row('kim@example.com')).click();
      await until(() => calls.includes('uninvite kim@example.com') && !text().includes('kim@example.com'), 'Cancel invite takes it back');

      button('Make admin', row('jane@example.com')).click(); await settle();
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

      button('Remove', row('jane@example.com')).click(); await settle();
      assert(text().includes('Remove jane@example.com?') && text().includes('Their 2 devices are cut off at once, and their iPhones go back to iCloud.'),
        'Removing a person asks first, saying what goes');
      button('Remove person').click();
      await until(() => calls.includes('remove jane@example.com') && !text().includes('jane@example.com'), 'Confirming removes them');

      button('Make member', row('sam@example.com')).click();
      await until(() => calls.includes('member sam@example.com') && text().includes('sam@example.com @sam-example · Member') && !text().includes('Step down'),
        'Making the other admin a member leaves you the last admin, who can’t step down');
    },
    async 'makes invite codes, gives them out as links, and shows who came in'() {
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

      button('Copy link', row(CODES[0])).click();
      await until(() => has('Copied') && text().includes(`${CODES[0]} Copied just now · not used yet`), 'Copying says so, there and for later');
      assert(copied.join() === `https://shifting.example.com/invite/${CODES[0]}` && calls.at(-1) === `{"action":"copied","code":"${CODES[0]}"}`, 'It’s the code’s link');
      await until(() => !has('Copied'), 'For a moment');
      // One nobody has goes at once; one someone has asks first.
      const menu = () => [...document.querySelectorAll<HTMLElement>('[role="menu"]')].find(one => one.matches(':popover-open'));
      button(`More for ${CODES[1]}`).click();
      await until(() => menu() !== undefined, 'More opens its menu');
      button('Copy code', menu()).click();
      await until(() => copied.at(-1) === CODES[1] && menu() === undefined, 'Copy code copies only the code');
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
      button('Hide used').click();
      await until(() => !text().includes('sam@example.com') && has('Show used'), 'Used ones can be hidden');
      await mount(connected(account, { people: { people: [me], invites: [], total: 312, codes: { left: 0, used: 311, newest: [{ code: CODES[0], usedBy: 'sam@example.com', usedAt: Date.now() }] } } }));
      assert(text().includes('No codes left') && text().includes('None left, 311 used.') && !text().includes('sam@example.com') && has('Show used'), 'Very many used ones start hidden');
      assert(text().includes('The newest 1 of 312 people. On the server, shifting-server people lists everyone.'), 'Very many people say where the rest are');
      // Whoever came with a code of yours is a friend in chat, once their chat is on too.
      const mine = { code: CODES[0], madeBy: me.email, usedBy: 'sam@example.com', usedAt: Date.now() };
      await mount(connected({ ...account, github: GITHUB[0] }, { chat: true, people: { people: [me], invites: [], total: 3, codes: { left: 0, used: 2, newest: [{ ...mine, friend: GITHUB[2] }, { ...mine, code: CODES[1], usedBy: 'lee@example.com' }] } } }));
      assert(text().includes('Each code makes one account, once. Whoever uses it is your friend in Chat.') && row('lee@example.com').textContent?.endsWith(' · chat isn’t on yet') === true, 'It says who still has to turn chat on');
      button('Open chat with sam-example', row('sam@example.com')).click();
      assert(window.location.hash === '#/chats/1003', 'The other opens in chat');
    },
    async 'goes on to chat with whoever invited this person, once they joined'() {
      const account: RemoteAccount = { email: 'sam@example.com', admin: false, mostDevices: 10, github: GITHUB[2], waiting: [], devices: [] };
      const check = () => ({ email: account.email, admin: false, expiresAt: Date.now() + 300_000 });
      const connect = async (account: RemoteAccount, more: Partial<RemoteServerStatus> = {}) => {
        window.location.hash = '#/settings/app/remote';
        await mount(null, { check, join: join => ({ ...server, ...join, email: '', joining: 'code', state: 'connecting' }) }, 'Studio Mac', server.host);
        clicked(`shifting://join?server=${server.host}&invite=${SIGNED_IN}`);
        await until(() => has('Connect'), 'What signing in means shows first');
        button('Connect').click();
        await until(() => text().includes('Connecting…'), 'It connects');
        assert(window.location.hash === '#/settings/app/remote', 'Not before the server lets this Mac in');
        status = connected(account, { hasChat: true, ...more });
        await until(() => !text().includes('Connecting…'), 'Connected');
        await settle(); await settle();
        return window.location.hash;
      };
      assert(await connect({ ...account, invitedBy: GITHUB[1] }) === '#/chats', 'Chat turns on there, with the person’s name on top');
      assert(await connect(account) === '#/settings/app/remote', 'Nobody invited them: they stay');
      assert(await connect({ ...account, invitedBy: GITHUB[1] }, { chat: true }) === '#/settings/app/remote', 'Chat is on already: they stay');
      // A Mac that was in before stays where its person is, each time the page opens.
      await mount(connected({ ...account, invitedBy: GITHUB[1] }, { hasChat: true }));
      await settle(); await settle();
      assert(window.location.hash === '#/settings/app/remote', 'It only follows a join');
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
