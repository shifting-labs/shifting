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

import type { ReactNode } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { expect, it, vi } from 'vitest';
import type { RemoteAccount, RemoteComparison, RemoteInviteCode, RemoteServerStatus } from './contracts';
import { createRemoteBridge } from './preload';
import { RemoteServerContents, RemoteServerSettings, type RemoteActions, type RemoteHost } from './renderer';
import { DeleteAccountDialog, SignInReview, SignOutDialog, StartOverDialog } from './renderer/Hosted';
import { RemoteHostProvider } from './renderer/host';
import { JoinReview, lookUpGitHubUser } from './renderer/RemoteServerSettings';

const invoke = vi.fn();
const host: RemoteHost = {
  bridge: createRemoteBridge({ invoke, subscribe: () => () => undefined }), macName: vi.fn(), openExternal: vi.fn(), openChats: vi.fn(),
  findGitHubUser: vi.fn(), RowMenu: () => null, Dialog: ({ title, children, confirmLabel }) => <>{title}{children}<button>{confirmLabel}</button></>,
};
const act: RemoteActions = { join: vi.fn(), leave: vi.fn(), retry: vi.fn(), check: vi.fn(), compare: vi.fn(), confirm: vi.fn(), decide: vi.fn(), manage: vi.fn(),
  inviteCodes: vi.fn(), openHost: vi.fn(), signIn: vi.fn(), startOver: vi.fn(), deleteAccount: vi.fn() };
const now = Date.UTC(2026, 11, 10, 12);
const at = (day: number) => Date.UTC(2026, 11, day, 12);
const base: RemoteServerStatus = { host: 'shifting.example.com', email: 'jane@example.com', name: 'Studio Mac', state: 'connecting' };
const TRAVEL = '0F8FAD5B-D9CB-469F-A165-70867728950E';

function markup(content: ReactNode): string {
  return renderToStaticMarkup(<RemoteHostProvider host={host}>{content}</RemoteHostProvider>);
}

const words = (html: string) => html.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ');

function page(status: RemoteServerStatus | null, retrying = false): string {
  return words(markup(<RemoteServerContents status={status} now={now} macName="Studio Mac" busy={false} retrying={retrying} act={act} />));
}

/** The buttons drawn, each as its label, marked when it can't be pressed. */
function buttons(status: RemoteServerStatus): string[] {
  const html = markup(<RemoteServerContents status={status} now={now} macName="Studio Mac" busy={false} retrying={false} act={act} />);
  return [...html.matchAll(/<button([^>]*)>(.*?)<\/button>/g)].map(([, attributes, label]) => `${words(label).trim()}${/ disabled=""/.test(attributes) ? ' (off)' : ''}`);
}

it('reads nothing until the page opens on the desktop', () => {
  expect(renderToStaticMarkup(<RemoteServerSettings host={host} />)).toContain('Remote server');
  expect(invoke).not.toHaveBeenCalled();
});

it('joins with an invite or a setup line, or adds this Mac to an account it has', () => {
  expect(page(null)).toContain('Invite or setup line From whoever runs the server. If that’s you, paste the setup line it printed. '
    + 'Joined already, on another Mac or your iPhone? Add this Mac to your account; a device you have approves it. Add this Mac '
    + 'With a server, your iPhone and this Mac reach each other in under a second instead of several. iCloud keeps working underneath. Run your own server Continue');
  expect(markup(<RemoteServerContents status={null} now={now} macName="Studio Mac" busy={false} retrying={false} act={act} />))
    .toContain('placeholder="shifting://join?server=…"');
  // A code that stopped being good between checking and joining says so where it was pasted.
  expect(page({ ...base, email: '', joining: 'code', state: 'refused', closeCode: 4403 }))
    .toContain('Invite or setup line That invite or setup line isn’t good any more. Ask an admin for a new one.');
  expect(page({ ...base, host: '10.0.4.20', fingerprint: '7F3A-91C2', joining: 'code', state: 'wrongKey' }))
    .toContain('Invite or setup line The server at 10.0.4.20 isn’t 7F3A-91C2. Check the address with your admin.');
  // Asking as a next device goes back to its own form, the address and email filled to correct.
  expect(page({ ...base, host: '10.0.4.20', fingerprint: '7F3A-91C2', joining: 'ask', state: 'wrongKey' }))
    .toContain('Server address The server at 10.0.4.20 isn’t 7F3A-91C2. Check the address with your admin. Your email The email you joined with. '
      + 'A device already in your account approves this Mac. Nobody else can. Join with an invite instead Continue');
});

it('shows what joining means before anything is sent', () => {
  const review = (admin: boolean) => words(markup(<JoinReview macName="Studio Mac" busy={false} onCancel={vi.fn()} onJoin={vi.fn()} review={{
    host: 'shifting.example.com', code: 'K7QF-2M9D-XW4H-PT6R',
    invitation: admin ? { email: 'admin@example.com', admin }
      : { email: 'jane@example.com', admin, invitedBy: 'admin@example.com', expiresAt: at(17), github: { id: 1002, login: 'jane-example' } },
  }} />));
  const invited = review(false);
  expect(invited).toContain('shifting.example.com Studio Mac joins as jane@example.com, jane-example on GitHub, invited by admin@example.com. What goes through it');
  expect(invited).toContain('What the server can see Your email, your GitHub username, your devices’ names, which devices talk, when, and how big each message is. '
    + 'It can’t read them, except your chats with people, if you turn chat on.');
  expect(invited).toContain('Your iPhones join through this Mac. Nothing to type on them. Cancel Join');
  expect(invited).not.toContain('Who gets in');
  const setup = review(true);
  expect(setup).toContain('From the setup line. You become its first admin, admin@example.com, with Studio Mac as your first device. '
    + 'Who gets in Only people you or another admin invite. Knowing the address lets nobody in.');
  expect(setup).toContain('Cancel Set up');
});

/** The page where anyone may sign up on `base.host`. */
const signUp = (status: RemoteServerStatus | null) =>
  markup(<RemoteServerContents status={status} now={now} macName="Studio Mac" busy={false} retrying={false} act={act} signInServer={base.host} />);
const OWN_SERVER = 'Your own server Work in progress One that you or your company runs. Join with an invite or its setup line. Join '
  + 'Your work stays on this Mac either way, and iCloud keeps working underneath. Run your own server';

it('starts with the server to sign in to, a server of your own under it', () => {
  expect(words(signUp(null))).toContain('shifting.example.com Your iPhone and this Mac reach each other in under a second, instead of several through iCloud. Sign in '
    + OWN_SERVER);
  expect(page(null)).not.toMatch(/Sign in|Your own server/);
});

it('shows what a first sign-in means before anything is sent', () => {
  expect(words(markup(<SignInReview service={base.host} invitation={{ email: 'jane@example.com', admin: false, github: { id: 1002, login: 'jane-example' } }}
    busy={false} onCancel={vi.fn()} onConnect={vi.fn()} />))).toContain(
    'shifting.example.com Signed in as jane@example.com, jane-example on GitHub What goes through it Messages between your devices, each sealed so only the device it’s for can open it. '
    + 'What it can see Your email, your GitHub username, your devices’ names, which devices talk, when, and how big each message is. '
    + 'It can’t read them, except your chats with people, if you turn chat on. '
    + 'Where your work runs On this Mac. What the iPhone shows passes through sealed, as it passes through iCloud today. '
    + 'Stopping Any time: sign out, or delete your account. iCloud keeps working. Your iPhones join through this Mac. Nothing to type on them. Cancel Connect');
});

it('waits for a device of the account, or offers to start over without them', () => {
  const waiting: RemoteServerStatus = { ...base, name: 'Travel Mac', joining: 'ask', state: 'waiting', devices: ['Studio Mac', 'Jane’s iPhone'] };
  const over = 'Lost all your devices? Start over with only this Mac. Start over';
  expect(words(signUp(waiting))).toContain('shifting.example.com Signed in as jane@example.com Cancel Approve this Mac on Studio Mac or Jane’s iPhone '
    + `On a Mac, open Settings → Remote server. On an iPhone, open Shifting. This page moves on by itself. ${over}`);
  const studio = { name: 'Studio Mac', digits: '482913', confirmed: false };
  const phone = { name: 'Jane’s iPhone', digits: '560926', confirmed: false };
  const compared = (...comparisons: RemoteComparison[]) => words(signUp({ ...waiting, comparisons }));
  expect(compared()).toContain('Approve this Mac on Studio Mac or Jane’s iPhone');
  expect(compared(studio)).toContain(`Does Studio Mac show the same digits? If it does, choose They match here, then Approve there. 482 913 They match ${over}`);
  expect(compared({ ...studio, confirmed: true })).toContain(`Now choose Approve on Studio Mac This page moves on by itself. 482 913 ${over}`);
  // With several open, each shows its own digits, and any one of them can let it in.
  expect(compared(studio, phone)).toContain('Which of these shows the same digits? Any one is enough. Choose They match beside it, then Approve there. '
    + `Studio Mac 482 913 They match Jane’s iPhone 560 926 They match ${over}`);
  expect(compared(studio, { ...phone, confirmed: true })).toContain('Now choose Approve on Jane’s iPhone This page moves on by itself. '
    + `Studio Mac 482 913 They match Jane’s iPhone 560 926 ${over}`);
  // A server that names no devices doesn't let this Mac start over.
  const unnamed = words(signUp({ ...waiting, devices: undefined }));
  expect(unnamed).toContain('Approve this Mac on one of your devices');
  expect(unnamed).not.toContain('Start over');
});

it('says what happened to a Mac that’s out of its account, with Sign in again', () => {
  const ended = (more: Partial<RemoteServerStatus>, text: string) =>
    expect(words(signUp({ ...base, ...more }))).toContain(`shifting.example.com ${text} Sign in again ${OWN_SERVER}`);
  ended({ state: 'declined', declinedBy: 'Travel Mac' }, 'Travel Mac declined this Mac.');
  ended({ state: 'expired' }, 'No device approved this Mac within 24 hours.');
  ended({ state: 'removed' }, 'This Mac isn’t in your account any more.');
  ended({ state: 'refused', closeCode: 4403 }, 'This Mac isn’t in your account any more.');
  ended({ state: 'refused', closeCode: 4403, joining: 'ask' }, 'This Mac needs a new sign-in to join.');
  // On a server of one's own they stay as they were.
  expect(page({ ...base, state: 'refused', closeCode: 4403 })).toContain('This Mac isn’t in an account here any more. Remove');
});

it('stays signed in while it can’t connect', () => {
  const signedIn = (more: Partial<RemoteServerStatus>) => words(signUp({ ...base, ...more }));
  expect(signedIn({ state: 'connecting' })).toContain('shifting.example.com Connecting… Sign out');
  const trying = signedIn({ state: 'connecting', nextTryAt: now + 12_000 });
  expect(trying).toContain('Can’t reach it · trying again in 12 s Try now Sign out');
  expect(trying).not.toContain('iCloud');
  expect(signedIn({ state: 'refused', closeCode: 4426 })).toContain('Update Shifting to connect again. Sign out');
  expect(signedIn({ state: 'refused', closeCode: 4423 })).toContain('Your account is blocked. If that’s a mistake, contact us . Try again Sign out');
});

it('has the rules of a server anyone may sign up to only on that server', () => {
  const devices = (count: number): RemoteAccount['devices'] => Array.from({ length: count }, (_, index) => ({ deviceID: `${index}`, name: `Mac ${index}`, kind: 'mac',
    joinedAt: at(1), thisDevice: index === 0, online: true }));
  const waiting: RemoteAccount['waiting'] = [{ deviceID: TRAVEL, name: 'Travel Mac', kind: 'mac', askedAt: now, expiresAt: now + 86_400_000, digits: '482913', confirmed: true }];
  const connected = (count: number, admin = false): RemoteServerStatus => ({ ...base, state: 'connected', admin,
    account: { email: 'jane@example.com', admin, mostDevices: 10, waiting, devices: devices(count) } });
  const nine = signUp(connected(9));
  expect(words(nine)).toContain('shifting.example.com Connected as jane@example.com Sign out Waiting for you');
  expect(words(nine)).toContain('482 913 Decline Approve');
  expect(words(nine)).toContain('Delete your account shifting.example.com forgets you and all your devices. Delete');
  expect(nine).not.toMatch(/disabled=""[^>]*>Approve/);
  // With every device it may have, nothing more is approved, and the page says why.
  const full = signUp(connected(10));
  expect(words(full)).toContain('Travel Mac wants to join your account Your account has 10 devices, the most it can have. Remove one below to let it in. Decline Approve');
  expect(full).toMatch(/disabled=""[^>]*>Approve/);
  // An admin's account runs the server, and a server of your own has neither rule.
  expect(words(signUp(connected(1, true)))).not.toContain('Delete your account');
  const own = connected(10);
  expect(page({ ...own, account: { ...own.account, mostDevices: undefined } as RemoteAccount })).not.toMatch(/Delete your account|the most it can have|Sign out/);
});

it('names who leaves the account and what stays before it asks', () => {
  const each = { service: base.host, busy: false, work: vi.fn(), onClose: vi.fn() };
  const deleting = (...devices: string[]) => words(markup(<DeleteAccountDialog {...each} devices={devices} />));
  expect(deleting('Studio Mac', 'Jane’s iPhone', 'Travel Mac')).toBe('Delete your shifting.example.com account? Studio Mac, Jane’s iPhone and Travel Mac leave at once. '
    + 'shifting.example.com deletes your email, their names and any message still waiting. This can’t be undone. '
    + 'Your work stays on your Macs, and your iPhones keep reaching them through iCloud. Delete account ');
  expect(deleting('Studio Mac')).toContain('Studio Mac leaves at once. shifting.example.com deletes your email, its name and any message still waiting.');
  expect(deleting('A', 'B', 'C', 'D', 'E')).toContain('A, B and 3 others leave at once.');
  const over = (...devices: string[]) => words(markup(<StartOverDialog {...each} name="Travel Mac" devices={devices} />));
  expect(over('Studio Mac', 'Jane’s iPhone')).toBe('Start over with Travel Mac? Studio Mac and Jane’s iPhone leave your account, and Travel Mac becomes its only device. '
    + 'Do this only if you can’t open either of them. Nothing on them is deleted, and iCloud keeps working. To add one back, sign in on it. Start over ');
  expect(over('Studio Mac')).toContain('Studio Mac leaves your account, and Travel Mac becomes its only device. Do this only if you can’t open it. '
    + 'Nothing on it is deleted, and iCloud keeps working. To add it back, sign in on it.');
  // A Mac set up anew has the old one's name.
  expect(over('Travel Mac', 'A', 'B')).toContain('Start over with this Mac? Travel Mac, A and B leave your account, and this Mac becomes its only device. '
    + 'Do this only if you can’t open any of them.');
  expect(over()).toContain('Every other device leaves your account');

  const device = (name: string, kind: 'mac' | 'phone' | 'host', approvedBy?: string) => ({ deviceID: name, name, kind, joinedAt: at(1), approvedBy, online: true, thisDevice: name === 'Studio Mac' });
  const leaving = (...devices: ReturnType<typeof device>[]) => words(markup(<SignOutDialog service={base.host} name="Studio Mac" busy={false} onSignOut={vi.fn()} onClose={vi.fn()}
    account={{ email: 'jane@example.com', admin: false, waiting: [], devices: [device('Studio Mac', 'mac'), ...devices] }} />));
  // Its own iPhone leaves with it and a task host can't approve, so neither is named.
  expect(leaving(device('Jane’s iPhone', 'phone', 'Travel Mac'), device('iPhone 15', 'phone', 'Studio Mac'), device('Cloud host', 'host'), device('Travel Mac', 'mac'))).toBe(
    'Sign out of shifting.example.com? Studio Mac leaves your account. Your iPhones keep reaching it through iCloud. '
    + 'Your account stays. To come back, sign in and approve this Mac on Jane’s iPhone or Travel Mac. Sign out ');
  expect(leaving(device('iPhone 15', 'phone', 'Studio Mac'))).toContain('Your account stays. To come back, sign in.');
});

it('waits for one of your devices, showing the digits once it compares, until you say they match', () => {
  const waiting: RemoteServerStatus = { ...base, email: 'jane@example.com', name: 'Travel Mac', joining: 'ask', state: 'waiting', expiresAt: now + 86_400_000 };
  const before = page(waiting);
  expect(before).toContain('shifting.example.com Waiting for you to approve it on one of your devices Cancel request '
    + 'Your code Open Settings → Remote server on one of your devices. Requests last 24 hours. This page moves on by itself once you approve.');
  expect(before).not.toMatch(/\d{3} \d{3}/);
  const studio = { name: 'Studio Mac', digits: '482913', confirmed: false };
  const compared: RemoteServerStatus = { ...waiting, comparisons: [studio] };
  expect(page(compared)).toContain('Waiting for you to approve it on Studio Mac Cancel request '
    + 'Your code Does Studio Mac show the same digits? Tap They match, then approve it there. 482 913 They match');
  expect(buttons(compared)).toEqual(['Cancel request', 'They match']);
  const matching: RemoteServerStatus = { ...waiting, comparisons: [{ ...studio, confirmed: true }] };
  expect(page(matching)).toContain('Your code Now approve it on Studio Mac. 482 913');
  expect(buttons(matching)).toEqual(['Cancel request']);
  expect(page({ ...waiting, comparisons: [studio, { name: 'Jane’s iPhone', digits: '560926', confirmed: false }] })).toContain(
    'Waiting for you to approve it on Studio Mac or Jane’s iPhone Cancel request Which of these shows the same digits? '
    + 'Any one is enough. Choose They match beside it, then Approve there. Studio Mac 482 913 They match Jane’s iPhone 560 926 They match');
});

it('draws the states that stay as they were', () => {
  expect(page({ ...base, state: 'connecting' })).toContain('shifting.example.com Connecting… Remove');
  expect(page({ ...base, state: 'connecting', nextTryAt: now + 7_400 })).toContain('Can’t reach it · trying again in 8 s Try now Remove');
  expect(page({ ...base, state: 'connecting' }, true)).toContain('Can’t reach it · trying now');
  expect(page({ ...base, state: 'declined', declinedBy: 'Studio Mac' })).toContain('Studio Mac declined this request. Ask again Remove');
  expect(page({ ...base, state: 'expired' })).toContain('No answer within 24 hours. Ask again Remove');
  expect(page({ ...base, state: 'removed' })).toContain('This Mac was removed from your account. Ask again Remove Your iPhones still reach this Mac through iCloud.');
  expect(page({ ...base, email: '', state: 'removed' })).not.toContain('Ask again');
  expect(page({ ...base, state: 'refused', closeCode: 4426 })).toContain('Update Shifting or the server so they match. Remove');
  expect(page({ ...base, state: 'refused', closeCode: 4409 })).toContain('Another copy of Shifting on this Mac is using this server. Remove');
  expect(page({ ...base, state: 'refused', closeCode: 4401 })).toContain('That server didn’t accept this Mac. Remove');
  expect(page({ ...base, state: 'refused', closeCode: 4429 })).toContain('Too many requests from here. Ask again in an hour. Ask again Remove');
});

it('lets you approve your own next devices, once the digits show and the device says they match', () => {
  const account: RemoteAccount = {
    email: 'jane@example.com', admin: false,
    waiting: [{ deviceID: TRAVEL, name: 'Travel Mac', kind: 'mac', askedAt: now - 60_000, expiresAt: now + 86_000_000, digits: '482913', confirmed: true }],
    devices: [
      { deviceID: '7C9E6679-7425-40DE-944B-E07FC1F90AE7', name: 'Jane’s iPhone', kind: 'phone', joinedAt: at(9), approvedBy: 'Studio Mac', thisDevice: false, online: false },
      { deviceID: '16FD2706-8BAF-433B-82EB-8C7FADA847DA', name: 'Studio Mac', kind: 'mac', joinedAt: at(8), thisDevice: true, online: true },
    ],
  };
  const member: RemoteServerStatus = { ...base, joining: null, state: 'connected', admin: false, account };
  const connected = page(member);
  expect(connected).toContain('shifting.example.com Connected as jane@example.com Remove Waiting for you Travel Mac wants to join your account '
    + 'Travel Mac says these digits match · asked 1 min ago 482 913 Decline Approve');
  expect(connected).toContain('Your devices Studio Mac This Mac · first device Jane’s iPhone Approved by Studio Mac · joined Dec 9 Remove '
    + 'Every device here reaches every computer in your account. Removing one cuts it off at once.');
  expect(connected).not.toContain('People');
  expect(buttons(member)).toEqual(['Remove', 'Decline', 'Approve', 'Remove']);
  // Until this Mac and Travel Mac have compared, there's nothing to check, so nothing to approve.
  expect(buttons({ ...member, account: { ...account, waiting: [{ ...account.waiting[0], digits: undefined, confirmed: false }] } }))
    .toEqual(['Remove', 'Decline', 'Approve (off)', 'Remove']);
  // Until Travel Mac's person says the digits match, it can't be let in.
  const unconfirmed = { ...member, account: { ...account, waiting: [{ ...account.waiting[0], confirmed: false }] } };
  expect(page(unconfirmed)).toContain('Approve once Travel Mac says these digits match · asked 1 min ago 482 913 Decline Approve');
  expect(buttons(unconfirmed)).toEqual(['Remove', 'Decline', 'Approve (off)', 'Remove']);
  // A host has nothing to tap, so its person types the digits into it.
  const host = { ...member, account: { ...account, waiting: [{ ...account.waiting[0], name: 'Cloud host', kind: 'host' as const, digits: '731204', confirmed: false }] } };
  expect(page(host)).toContain('Cloud host wants to join your account On the host, run docker compose exec host shifting-host confirm 731204 731 204 Decline Approve');
  expect(buttons(host)).toEqual(['Remove', 'Decline', 'Approve (off)', 'Remove']);
  expect(page({ ...host, account: { ...host.account, waiting: [{ ...host.account.waiting[0], confirmed: true }] } }))
    .toContain('Cloud host says these digits match · asked 1 min ago 731 204 Decline Approve');
  const settled = page({ ...member, account: { ...account, waiting: [], devices: [{ ...account.devices[1], approvedBy: 'Jane’s iPhone' }, account.devices[0]] } });
  expect(settled).not.toContain('Waiting for you');
  expect(settled).toContain('Your devices Studio Mac This Mac · joined Dec 8');
});

it('shows an admin the invite codes where a new account takes one', () => {
  const account: RemoteAccount = { email: 'admin@example.com', admin: true, mostDevices: 10, waiting: [], devices: [] };
  const me = { email: 'admin@example.com', github: { id: 1001, login: 'admin-example' }, admin: true, joinedAt: at(1), devices: [] };
  const shown = (left: number, used: number, ...newest: RemoteInviteCode[]) => page({ ...base, email: 'admin@example.com', state: 'connected', admin: true, account,
    people: { people: [me], invites: [], total: 1, codes: { left, used, newest } } });
  expect(shown(0, 0)).toContain('People admin@example.com You · @admin-example · admin · no devices New people come in with a code. Admins never see anyone’s tasks, prompts or code. '
    + 'Invite codes No codes yet Make some now and give them to friends whenever you like. Each code makes one account, once. Make codes');
  const [one, two, three] = ['K7PM-4XQ2-VRTN-9HBE', 'Q3WD-8JYK-FH6C-ZN5T', 'M9TV-X2RA-7GEP-C4LW'];
  const used = { code: three, copiedAt: at(5), usedBy: 'sam@example.com', usedAt: at(8) };
  expect(shown(2, 1, { code: one }, { code: two, copiedAt: at(9) }, used)).toContain(`Invite codes ${one} Nobody has it yet Copy link ${two} Copied Dec 9 · not used yet Copy link `
    + `${three} Used by sam@example.com · Dec 8 Each code makes one account, once. 2 left, 1 used. Hide used Make codes`);
  // An admin who chats reads who came with a code of theirs: a friend in chat, once that person's chat is on.
  const [mine, theirs] = [{ ...used, madeBy: 'admin@example.com' }, { ...used, madeBy: 'other@example.com' }];
  const chats = (chat: boolean, ...newest: RemoteInviteCode[]) => page({ ...base, email: 'admin@example.com', state: 'connected', admin: true, account: { ...account, github: me.github }, chat,
    people: { people: [me], invites: [], total: 1, codes: { left: 2, used: 1, newest } } });
  expect(chats(true, { ...mine, friend: { id: 1003, login: 'sam-example' } })).toContain(`${three} Used by sam@example.com · Dec 8 Open chat Each code makes one account, once. Whoever uses it is your friend in Chat. 2 left, 1 used.`);
  expect(chats(true, mine)).toContain(`${three} Used by sam@example.com · Dec 8 · chat isn’t on yet Each code makes one account, once. Whoever uses it is your friend in Chat.`);
  for (const other of [chats(true, theirs), chats(false, mine)]) expect(other).toContain(`${three} Used by sam@example.com · Dec 8 Each code makes one account, once. 2 left, 1 used.`);
  // Very many used ones start folded away.
  expect(shown(0, 311, used)).toContain('Invite codes No codes left Make some and give them to friends whenever you like. Each code makes one account, once. None left, 311 used. Show used Make codes');
});

it('shows an admin the people, their devices and the open invites', () => {
  const studio = { deviceID: '16FD2706-8BAF-433B-82EB-8C7FADA847DA', name: 'Studio Mac', kind: 'mac', joinedAt: at(1) } as const;
  const iphone = { deviceID: '7C9E6679-7425-40DE-944B-E07FC1F90AE7', name: 'iPhone 15', kind: 'phone', joinedAt: at(2) } as const;
  const you = { email: 'admin@example.com', admin: true, joinedAt: at(1), devices: [studio, iphone] };
  const jane = { email: 'jane@example.com', github: { id: 1002, login: 'jane-example' }, admin: false, joinedAt: at(8), devices: [
    { deviceID: TRAVEL, name: 'Travel Mac', kind: 'mac', joinedAt: at(8) } as const,
    { deviceID: 'A1B2C3D4-0000-4000-8000-000000000002', name: 'Jane’s iPhone', kind: 'phone', joinedAt: at(9) } as const] };
  const sam = { email: 'sam@example.com', github: { id: 1003, login: 'sam-example' }, admin: true, joinedAt: at(4),
    devices: [{ deviceID: 'A1B2C3D4-0000-4000-8000-000000000001', name: 'Sam’s Mac mini', kind: 'mac', joinedAt: at(4) } as const] };
  const invites = [
    { email: 'kim@example.com', github: { id: 1004, login: 'kim-example' }, madeAt: at(10) - 3_600_000, expiresAt: at(17) },
    { email: 'jane@example.com', madeAt: at(6), expiresAt: at(13), usedAt: at(8) },
    { email: 'lee@example.com', madeAt: at(1), expiresAt: at(8) },
  ];
  const account: RemoteAccount = { email: 'admin@example.com', admin: true, waiting: [],
    devices: [{ ...studio, thisDevice: true, online: true }, { ...iphone, approvedBy: 'Studio Mac', thisDevice: false, online: false }] };
  const admin: RemoteServerStatus = { ...base, email: 'admin@example.com', state: 'connected', admin: true, account, people: { people: [you, sam, jane], invites } };
  const people = page(admin);
  expect(people).toContain('shifting.example.com Connected as admin@example.com · admin Remove');
  expect(people).toContain('Your devices Studio Mac This Mac · first device iPhone 15 Approved by Studio Mac · joined Dec 2 Remove');
  // The setup line names nobody on GitHub, so the first admin adds their own username.
  expect(people).toContain('People admin@example.com You · no GitHub username · admin · 2 devices Add GitHub username Step down '
    + 'sam@example.com @sam-example · Admin · 1 device · joined Dec 4 Make member Remove '
    + 'jane@example.com @jane-example · Member · 2 devices · joined Dec 8 Make admin Remove kim@example.com @kim-example · Invited Dec 10 · ends Dec 17 New link Cancel invite '
    + 'Invites work once, for 7 days, for the email and GitHub username you name. Admins never see anyone’s tasks, prompts or code. Invite someone');
  // Used and ended invites go; a person's devices stay folded until their email is pressed.
  expect(people).not.toContain('lee@example.com');
  expect(people).not.toContain('Invited Dec 6');
  expect(people).not.toContain('Travel Mac');
  expect(markup(<RemoteServerContents status={admin} now={now} macName="Studio Mac" busy={false} retrying={false} act={act} />))
    .toContain('<button type="button" class="remote-person" aria-expanded="false">jane@example.com');
  // The last admin can't step down.
  const alone = page({ ...admin, people: { people: [you, jane], invites } });
  expect(alone).toContain('You · no GitHub username · admin · 2 devices Add GitHub username jane@example.com');
  expect(alone).not.toContain('Step down');
  // A member sees no People, even if the helper still has them.
  expect(page({ ...admin, admin: false, account: { ...account, admin: false } })).not.toContain('People');
});

it('looks a GitHub username up for its account’s ID, and gives each GitHub user to one person', async () => {
  const people = { people: [{ email: 'jane@example.com', github: { id: 1002, login: 'jane-example' }, admin: false, joinedAt: at(8), devices: [] }],
    invites: [{ email: 'kim@example.com', github: { id: 1004, login: 'kim-example' }, madeAt: at(9), expiresAt: at(16) },
      { email: 'lee@example.com', github: { id: 1005, login: 'lee-example' }, madeAt: at(1), expiresAt: at(8) }] };
  const github: Record<string, { id: number; login: string }> = { 'sam-example': { id: 1003, login: 'Sam-Example' }, 'jane-renamed': { id: 1002, login: 'jane-renamed' },
    'kim-example': { id: 1004, login: 'kim-example' }, 'lee-example': { id: 1005, login: 'lee-example' } };
  const find = vi.fn(async (login: string) => github[login] ?? null);
  const look = (typed: string, email = 'sam@example.com') => lookUpGitHubUser(typed, email, people, now, find);
  // GitHub spells the username, and a leading @ is fine.
  expect(await look(' @sam-example ')).toEqual({ id: 1003, login: 'Sam-Example' });
  expect(await look('octo cat')).toBe('Enter their GitHub username, like octocat.');
  expect(find).toHaveBeenCalledTimes(1);
  expect(await look('nobody-here')).toBe('GitHub has no person named nobody-here.');
  find.mockRejectedValueOnce(new Error('offline'));
  expect(await look('sam-example')).toBe('GitHub couldn’t be asked about sam-example. Try again.');
  // Someone here, or an open invite, has that GitHub user, even renamed; an ended invite doesn't, and it's the same person's own.
  expect(await look('jane-renamed')).toBe('jane-renamed is jane@example.com here already.');
  expect(await look('kim-example')).toBe('kim-example is kim@example.com here already.');
  expect(await look('lee-example')).toEqual({ id: 1005, login: 'lee-example' });
  expect(await look('jane-renamed', 'Jane@Example.com')).toEqual({ id: 1002, login: 'jane-renamed' });
});

it('marks a task host with the cloud and opens its own window while it’s on the server', () => {
  const host = { deviceID: 'A3A3A3A3-0000-4000-8000-000000000001', name: 'Cloud host', kind: 'host' as const, joinedAt: at(9), approvedBy: 'Studio Mac', thisDevice: false };
  const status = (online: boolean): RemoteServerStatus => ({ ...base, joining: null, state: 'connected', admin: false, account: { email: 'jane@example.com', admin: false,
    waiting: [], devices: [{ deviceID: '16FD2706-8BAF-433B-82EB-8C7FADA847DA', name: 'Studio Mac', kind: 'mac', joinedAt: at(8), thisDevice: true, online: true },
      { ...host, online }] } });
  expect(page(status(true))).toContain('Cloud host On your server · online · runs tasks while your Macs sleep Open window Remove');
  expect(markup(<RemoteServerContents status={status(true)} now={now} macName="Studio Mac" busy={false} retrying={false} act={act} />)).toContain('cloud-mark is-32');
  expect(buttons(status(true))).toEqual(['Remove', 'Open window', 'Remove']);
  expect(page(status(false))).toContain('Cloud host On your server · offline');
  expect(buttons(status(false))).toEqual(['Remove', 'Open window (off)', 'Remove']);
});

it('says what a client can do when it asks, and names it a client among your devices', () => {
  const status: RemoteServerStatus = { ...base, joining: null, state: 'connected', admin: false, account: { email: 'jane@example.com', admin: false,
    waiting: [{ deviceID: 'C1C1C1C1-0000-4000-8000-000000000001', name: 'Work laptop', kind: 'client', askedAt: now - 60_000, expiresAt: now + 86_000_000,
      digits: '482913', confirmed: true }],
    devices: [{ deviceID: '16FD2706-8BAF-433B-82EB-8C7FADA847DA', name: 'Studio Mac', kind: 'mac', joinedAt: at(8), thisDevice: true, online: true },
      { deviceID: 'C2C2C2C2-0000-4000-8000-000000000002', name: 'Linux desktop', kind: 'client', joinedAt: at(10), approvedBy: 'Studio Mac', thisDevice: false,
        online: true }] } };
  expect(page(status)).toContain('Work laptop wants to join your account A client: it can do everything on your Cloud host that your Macs can. '
    + 'Work laptop says these digits match · asked 1 min ago 482 913 Decline Approve');
  expect(page(status)).toContain('Linux desktop Client · approved by Studio Mac · joined Dec 10 Remove');
  expect(buttons(status)).toEqual(['Remove', 'Decline', 'Approve', 'Remove']);
});

it('says this computer on a client, never this Mac or iCloud, and leaves its Cloud host to open by itself', () => {
  const asClient = (status: RemoteServerStatus | null) => words(renderToStaticMarkup(<RemoteHostProvider host={{ ...host, client: true }}>
    <RemoteServerContents status={status} now={now} macName="Work laptop" busy={false} retrying={false} act={act} />
  </RemoteHostProvider>));
  const first = asClient(null);
  expect(first).toContain('Joined already, on a Mac or your iPhone? Add this computer to your account; a device you have approves it. Add this computer');
  const removed = asClient({ ...base, email: 'jane@example.com', joining: null, state: 'removed' });
  expect(removed).toContain('This computer was removed from your account.');
  const connected = asClient({ ...base, joining: null, state: 'connected', admin: false, account: { email: 'jane@example.com', admin: false, waiting: [],
    devices: [{ deviceID: 'C1C1C1C1-0000-4000-8000-000000000001', name: 'Work laptop', kind: 'client', joinedAt: at(10), approvedBy: 'Studio Mac', thisDevice: true,
      online: true },
    { deviceID: 'A3A3A3A3-0000-4000-8000-000000000001', name: 'Cloud host', kind: 'host', joinedAt: at(9), approvedBy: 'Studio Mac', thisDevice: false,
      online: true }] } });
  expect(connected).toContain('Work laptop This computer · joined Dec 10');
  expect(connected).toContain('Cloud host On your server · online · runs tasks while your Macs sleep Remove');
  for (const html of [first, removed, connected]) expect(html).not.toMatch(/this Mac|This Mac|iCloud|Open window/);
});
