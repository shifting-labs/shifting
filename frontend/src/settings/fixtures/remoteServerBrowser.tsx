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

import type { RemoteAccount, RemoteGitHubUser, RemoteInvitation, RemotePeople, RemoteServerJoin, RemoteServerStatus } from '@shifting/remote/contracts';
import { createRoot, type Root } from 'react-dom/client';
import { assert, button, changeInput, element, runScenarios, settle, until } from '../../fixtures/harness';
import type { Bridge } from '../../types';
import RemoteServerPage from '../RemoteServerPage';
import '../../index.css';
import '../../css/settings-window.css';

/** What the stand-in helper does beside recording each request; each scenario gives the parts it uses. */
type Helper = {
  join: (join: RemoteServerJoin) => RemoteServerStatus | null;
  /** Null turns the code away. */
  check: (code: string) => RemoteInvitation | null;
  decide: (deviceID: string, choice: string) => void;
  manage: (action: string, email: string, github?: RemoteGitHubUser) => void;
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
async function mount(initial: RemoteServerStatus | null, helper: Partial<Helper> = {}, macName = 'Studio Mac', signInServer: string | null = null) {
  root?.unmount();
  document.body.innerHTML = '<div id="root" style="width:680px;height:100vh;overflow:auto;padding:34px 44px;box-sizing:border-box"></div>';
  status = initial === null ? null : structuredClone(initial);
  calls = [];
  const answer = async () => structuredClone(status);
  const bridge: Partial<Bridge> = {
    remoteInviteWaiting: async () => invites.length > 0,
    takeRemoteInvite: async () => invites.pop() ?? null,
    onRemoteInvite: callback => { inviteHeard = callback; return () => { inviteHeard = null; }; },
    readCompanion: async () => ({ macName }) as Awaited<ReturnType<Bridge['readCompanion']>>,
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
      if (status?.digits === digits) status = { ...status, confirmed: true };
      return answer();
    },
    decideRemoteDevice: async (deviceID, choice) => { calls.push(`${choice} ${deviceID}`); helper.decide?.(deviceID, choice); return answer(); },
    manageRemotePerson: async (action, email, github) => { calls.push(`${action} ${email}`); helper.manage?.(action, email, github); return answer(); },
    findGitHubUser: async login => GITHUB.find(user => user.login === login.toLowerCase()) ?? null,
    remoteSignInServer: async () => signInServer,
    signInToRemote: async () => { calls.push('sign in'); },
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
    async 'signs in, then joins, or asks the devices of an account that has some'() {
      const check = (code: string) => code === KNOWN ? { email: 'jane@example.com', admin: false, expiresAt: Date.now() + 300_000, nextDevice: true }
        : code === SIGNED_IN ? { email: 'sam@example.com', admin: false, expiresAt: Date.now() + 300_000 } : null;
      await mount(null, { check, join: join => ({ ...server, ...join, email: join.email ?? '', joining: join.email === undefined ? 'code' : 'ask', state: 'connecting' }) },
        'Travel Mac', 'shifting.example.com');
      assert(text().includes('Sign in with Google Your browser opens to sign in, then this Mac joins your account on shifting.example.com.'), 'Sign in shows with its server');
      button('Sign in').click(); await settle();
      assert(calls.join() === 'sign in', 'Sign in opens the browser and nothing else');
      // The page hands back a link with a code for this Mac's key, which comes in as an invite does.
      invites = [`shifting://join?server=shifting.example.com&invite=${SIGNED_IN}`];
      inviteHeard?.();
      await until(() => text().includes('Travel Mac joins as sam@example.com.'), 'A new person joins with the code');
      button('Join').click();
      await until(() => calls.at(-1) === `join ${JSON.stringify({ host: 'shifting.example.com', code: SIGNED_IN, name: 'Travel Mac' })}`, 'Join uses the code');
      status = null;
      await until(() => document.querySelector('#remote-invite') !== null, 'The form shows again');
      invites = [`shifting://join?server=shifting.example.com&invite=${KNOWN}`];
      inviteHeard?.();
      await until(() => text().includes('jane@example.com has an account here already. A device you have lets Travel Mac in.'), 'An account with devices says so');
      button('Continue').click();
      await until(() => calls.at(-1) === `join ${JSON.stringify({ host: 'shifting.example.com', email: 'jane@example.com', name: 'Travel Mac' })}`,
        'Continue asks the account’s devices, with no code');
      await mount(null, {}, 'Travel Mac');
      assert(!text().includes('Sign in with Google'), 'No server to sign in to, no Sign in');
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
      status = { ...server, name: 'Travel Mac', joining: 'ask', state: 'waiting', digits: '482913', approver: 'Studio Mac', confirmed: false };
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
      await until(() => calls.includes(`compare ${TRAVEL}`), 'A device asking to join starts comparing at once');
      assert(text().includes('Travel Mac wants to join your account') && button('Approve').disabled, 'Approve waits for the digits');
      const waiting = status?.account?.waiting[0];
      assert(waiting !== undefined, 'Travel Mac is waiting');
      waiting.digits = '731204';
      await until(() => text().includes('731 204') && text().includes('Approve once Travel Mac says these digits match'), 'The digits show once compared');
      assert(button('Approve').disabled, 'Approve waits until Travel Mac says the digits match');
      waiting.confirmed = true;
      await until(() => text().includes('Travel Mac says these digits match') && !button('Approve').disabled, 'Approve opens once Travel Mac says they match');
      assert(calls.filter(call => call === `compare ${TRAVEL}`).length === 1, 'It compares once, not at every read');
      button('Approve').click();
      await until(() => calls.includes(`approve ${TRAVEL}`) && !text().includes('Waiting for you') && text().includes('Travel Mac Approved by Studio Mac'),
        'Approving lets it in');
      button('Remove', row('Jane’s iPhone')).click(); await settle();
      assert(text().includes('Remove Jane’s iPhone?') && text().includes('It’s cut off at once.') && !calls.includes(`remove ${PHONE}`), 'Removing a device asks first');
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
      assert(text().includes('Connected as admin@example.com · you’re an admin') && text().includes('admin@example.com You · no GitHub username · admin · 2 devices Add GitHub username Step down'),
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
    async 'counts down to the next try, opens iPhone access while paused, and fits real-length names'() {
      await mount({ ...server, state: 'connecting', nextTryAt: Date.now() + 5_500 });
      assert(/trying again in [56] s/.test(text()) && text().includes('Your iPhones still reach this Mac through iCloud meanwhile.'), 'It shows when it tries next');
      button('Try now').click();
      await until(() => calls.includes('retry'), 'Try now asks the helper to connect now');
      status = { ...server, state: 'connecting' };
      await until(() => text().includes('Can’t reach it · trying now'), 'A try in progress after a failure says so');
      await mount({ ...server, host: 'shifting.engineering-infrastructure.example-company.com', state: 'paused' });
      button('Open iPhone access').click(); await settle();
      assert(window.location.hash === '#/settings/app/iphone', 'Open iPhone access goes to its settings');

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
      assert(page.scrollWidth <= page.clientWidth && [...document.querySelectorAll('.setw-card')].every(card => card.scrollWidth <= card.clientWidth),
        'Nothing is wider than the page at the narrowest window');
    },
  };
  const results = await runScenarios(Object.entries(scenarios));
  root?.unmount();
  return results;
}
