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

import type { IpcMainInvokeEvent } from 'electron';
import { createHash } from 'node:crypto';
import { expect, it, vi } from 'vitest';
import { GitHubLink, RemoteInvites, registerRemoteIpc, type RemoteMainHost } from './main';
import { NO_CHAT } from './chat';
import { createRemoteBridge } from './preload';

const DEVICE = '0F8FAD5B-D9CB-469F-A165-70867728950E';

const KEY = 'QK_y6dLYki5Hr9RkjmlnSXFYeF-9Hahw5xECZr-USIA';

function connect(signInServer?: string, signInKey: unknown = KEY) {
  const handlers = new Map<string, Parameters<RemoteMainHost['ipc']['handle']>[1]>();
  const helper = vi.fn<Parameters<RemoteMainHost['helper']>, ReturnType<RemoteMainHost['helper']>>(
    async operation => operation === 'serverSignIn' ? { signInKey } : { server: { host: 'shifting.example.com', state: 'connecting' } });
  const invites = new RemoteInvites();
  const gitHub = new GitHubLink();
  const openHost = vi.fn<Parameters<RemoteMainHost['openHost']>, ReturnType<RemoteMainHost['openHost']>>(async () => undefined);
  const openBrowser = vi.fn<Parameters<RemoteMainHost['openBrowser']>, ReturnType<RemoteMainHost['openBrowser']>>(async () => undefined);
  const chat = { snapshot: vi.fn(() => ({ number: 0, state: NO_CHAT })), act: vi.fn(async () => undefined), discard: vi.fn(), hint: vi.fn(async () => undefined) };
  registerRemoteIpc({ ipc: { handle: (channel, handler) => { handlers.set(channel, handler); } }, invites, gitHub, helper, openHost, signInServer, openBrowser, chat });
  const heard = new Map<string, unknown>();
  const bridge = createRemoteBridge({ invoke: async (channel, ...args: unknown[]) => {
    const handler = handlers.get(channel);
    if (!handler) throw new Error(`Unregistered Remote channel: ${channel}`);
    return handler({} as IpcMainInvokeEvent, ...args);
  }, subscribe: (channel, callback) => { heard.set(channel, callback); return () => heard.delete(channel); } });
  return { bridge, helper, invites, gitHub, heard, openHost, openBrowser, chat };
}

it('opens a server’s sign-in page for this Mac’s key, with the invite code a link brought', async () => {
  const { bridge, helper, openBrowser } = connect('shifting.example.com');
  expect(await bridge.remoteSignInServer()).toBe('shifting.example.com');
  await bridge.signInToRemote('shifting.example.com');
  expect(helper).toHaveBeenLastCalledWith('serverSignIn');
  expect(openBrowser).toHaveBeenLastCalledWith(`https://shifting.example.com/sign-in?key=${KEY}`);
  await bridge.signInToRemote('localhost:8080', 'K7PM-4XQ2-VRTN-9HBE');
  expect(openBrowser).toHaveBeenLastCalledWith(`http://localhost:8080/sign-in?key=${KEY}&invite=K7PM-4XQ2-VRTN-9HBE`);
  // A key that isn't one opens nothing.
  const odd = connect('shifting.example.com', 'not a key');
  await expect(odd.bridge.signInToRemote('shifting.example.com')).rejects.toThrow('This Mac’s key couldn’t be read. Try again.');
  expect(odd.openBrowser).not.toHaveBeenCalled();
  for (const none of [connect(), connect('https://shifting.example.com/')]) expect(await none.bridge.remoteSignInServer()).toBeNull();
  const none = connect();
  for (const wrong of [[undefined], ['https://shifting.example.com'], ['shifting.example.com/?'], ['shifting.example.com', 'K7PM'], ['shifting.example.com', '&x=y']]) {
    await expect(none.bridge.signInToRemote(...wrong as [string]), String(wrong)).rejects.toThrow('Invalid Remote server request.');
  }
  expect(none.helper).not.toHaveBeenCalled();
});

it('has GitHub say who this person is, in the browser, for this Mac alone', async () => {
  const { bridge, helper, gitHub, openBrowser } = connect();
  const [code, link] = ['K7QF-2M9D-XW4H-PT6R', 'shifting://github?server=shifting.example.com&code=K7QF-2M9D-XW4H-PT6R'];
  // Not before the server is connected, and nothing opens then.
  await expect(bridge.connectGitHub()).rejects.toThrow('Your server isn’t connected. Try again once it is.');
  expect(openBrowser).not.toHaveBeenCalled();
  helper.mockImplementation(async operation => operation === 'serverConnectGitHub' ? { gitHub: { github: { id: 1003, login: 'sam-example' }, taken: false } }
    : { server: { host: 'shifting.example.com', state: 'connected' } });
  // A link nobody waits for does nothing.
  expect(gitHub.open(link)).toBe(false);
  const first = bridge.connectGitHub();
  await vi.waitFor(() => expect(openBrowser).toHaveBeenCalledTimes(1));
  // Opened again, the first call ends, and whichever page its person finishes in counts.
  const again = bridge.connectGitHub();
  expect(await first).toBeNull();
  await vi.waitFor(() => expect(openBrowser).toHaveBeenCalledTimes(2));
  // Only the server that was asked answers, with a whole code.
  for (const other of [link.replace('shifting.example.com', 'other.example.com'), link.replace('github', 'sign-in'), link.replace('K7QF', 'K7Q'), `${link}&x=${'a'.repeat(2048)}`, link.replace('shifting:', 'https:')]) {
    expect(gitHub.open(other), other).toBe(false);
  }
  expect(helper).not.toHaveBeenCalledWith('serverConnectGitHub', expect.anything());
  expect(gitHub.open(link)).toBe(true);
  expect(await again).toEqual({ github: { id: 1003, login: 'sam-example' }, taken: false });
  // It counts once.
  expect(gitHub.open(link)).toBe(false);
  // Only the helper hears the secret; the browser gets its hash.
  const [, given] = helper.mock.calls.at(-1) as [string, { code: string; secret: string }];
  expect(given.code).toBe(code);
  const pages = openBrowser.mock.calls.map(([page]) => page);
  expect(pages[1]).toBe(`https://shifting.example.com/sign-in/name?for=${createHash('sha256').update(given.secret).digest('base64url')}`);
  expect(pages[0]).toBe(pages[1]);
  expect(pages.join()).not.toContain(given.secret);
  // A new try has a secret of its own. Cancelled, a link that comes later is nobody's.
  const last = bridge.connectGitHub();
  await vi.waitFor(() => expect(openBrowser).toHaveBeenCalledTimes(3));
  expect(openBrowser.mock.calls[2]?.[0]).not.toBe(pages[0]);
  await bridge.cancelGitHub();
  expect(await last).toBeNull();
  expect(gitHub.open(link)).toBe(false);
});

it('keeps the newest link clicked in another app until the page takes it', async () => {
  const { bridge, invites, heard } = connect();
  const link = 'shifting://join?server=10.0.4.20&key=7F3A-91C2&invite=K7QF-2M9D-XW4H-PT6R';
  expect(await bridge.remoteInviteWaiting()).toBe(false);
  for (const other of ['https://example.com/', 'shifting://join?server=shifting.example.com', 'shifting://join?server=10.0.4.20&invite=K7QF-2M9D-XW4H-PT6R',
    'shifting://pair?server=shifting.example.com&invite=K7QF-2M9D-XW4H-PT6R', 'shifting://sign-in?server=a%20b', 'https://shifting.example.com/invite/K7QF-2M9D-XW4H-PT6R', `shifting://join?server=shifting.example.com&invite=K7QF-2M9D-XW4H-PT6R&x=${'a'.repeat(2048)}`]) {
    expect(invites.open(other), other).toBe(false);
  }
  expect(invites.open('shifting://join?server=shifting.example.com&invite=ABCD-EFGH-JKLM-NPQR') && invites.open(link)).toBe(true);
  expect(await bridge.remoteInviteWaiting()).toBe(true);
  expect(await bridge.takeRemoteInvite()).toBe(link);
  expect(await bridge.takeRemoteInvite()).toBeNull();
  // An invite code's page opens Shifting to sign in, with the server alone.
  expect(invites.open('shifting://sign-in?server=shifting.example.com')).toBe(true);
  expect(await bridge.takeRemoteInvite()).toBe('shifting://sign-in?server=shifting.example.com');
  const stop = bridge.onRemoteInvite(() => undefined);
  expect(heard.has('remote:invite')).toBe(true);
  stop();
  expect(heard.has('remote:invite')).toBe(false);
});

it('starts the account over and deletes it through the helper, whose failure the page hears', async () => {
  const { bridge, helper } = connect();
  expect(await bridge.startRemoteAccountOver()).toEqual({ host: 'shifting.example.com', state: 'connecting' });
  expect(helper).toHaveBeenLastCalledWith('serverStartOver', undefined);
  helper.mockRejectedValueOnce(new Error('Your account wasn’t started over: the server didn’t answer. Try again.'));
  await expect(bridge.startRemoteAccountOver()).rejects.toThrow('Your account wasn’t started over');
  helper.mockResolvedValueOnce({});
  expect(await bridge.deleteRemoteAccount()).toBeNull();
  expect(helper).toHaveBeenLastCalledWith('serverDeleteAccount', undefined);
  helper.mockRejectedValueOnce(new Error('Your account wasn’t deleted: the server didn’t answer. Try again.'));
  await expect(bridge.deleteRemoteAccount()).rejects.toThrow('Your account wasn’t deleted');
});

it('passes each server operation to the helper as it expects', async () => {
  const { bridge, helper } = connect();
  expect(await bridge.getRemoteServer()).toEqual({ host: 'shifting.example.com', state: 'connecting' });
  expect(helper).toHaveBeenLastCalledWith('serverStatus', undefined);
  // The first admin's Mac joins with the setup line's code, the fields it doesn't have left out.
  await bridge.setRemoteServer({ host: '10.0.4.20', fingerprint: '7F3A-91C2', code: 'ABCD-EFGH-JKLM-NPQR', name: 'Studio Mac' });
  expect(helper).toHaveBeenLastCalledWith('configureServer', { host: '10.0.4.20', fingerprint: '7F3A-91C2', code: 'ABCD-EFGH-JKLM-NPQR', name: 'Studio Mac' });
  await bridge.setRemoteServer({ host: 'shifting.example.com', fingerprint: undefined, code: 'K7QF-2M9D-XW4H-PT6R', name: 'Studio Mac' });
  expect(helper).toHaveBeenLastCalledWith('configureServer', { host: 'shifting.example.com', code: 'K7QF-2M9D-XW4H-PT6R', name: 'Studio Mac' });
  // A next device asks its account by email.
  await bridge.setRemoteServer({ host: 'shifting.example.com', email: 'jane@example.com', name: 'Travel Mac' });
  expect(helper).toHaveBeenLastCalledWith('configureServer', { host: 'shifting.example.com', email: 'jane@example.com', name: 'Travel Mac' });
  await bridge.setRemoteServer(null);
  expect(helper).toHaveBeenLastCalledWith('configureServer', {});
  await bridge.retryRemoteServer();
  expect(helper).toHaveBeenLastCalledWith('serverRetry', undefined);

  const invitation = { email: 'jane@example.com', admin: false, invitedBy: 'admin@example.com', expiresAt: 1_800_000_000_000 };
  helper.mockResolvedValueOnce({ serverInvitation: invitation });
  expect(await bridge.checkRemoteCode({ host: '10.0.4.20', fingerprint: '7F3A-91C2', code: 'K7QF-2M9D-XW4H-PT6R' })).toEqual(invitation);
  expect(helper).toHaveBeenLastCalledWith('checkServerCode', { host: '10.0.4.20', fingerprint: '7F3A-91C2', code: 'K7QF-2M9D-XW4H-PT6R' });
  expect(await bridge.checkRemoteCode({ host: 'shifting.example.com', code: 'K7QF-2M9D-XW4H-PT6R' })).toBeNull();
  expect(helper).toHaveBeenLastCalledWith('checkServerCode', { host: 'shifting.example.com', code: 'K7QF-2M9D-XW4H-PT6R' });

  await bridge.compareRemoteDevice(DEVICE);
  expect(helper).toHaveBeenLastCalledWith('serverCompare', { deviceID: DEVICE });
  await bridge.confirmRemoteDigits('482913');
  expect(helper).toHaveBeenLastCalledWith('serverConfirm', { digits: '482913' });
  await bridge.decideRemoteDevice(DEVICE, 'approve');
  expect(helper).toHaveBeenLastCalledWith('serverDecide', { deviceID: DEVICE, choice: 'approve' });
  await bridge.decideRemoteDevice(DEVICE.toLowerCase(), 'remove');
  expect(helper).toHaveBeenLastCalledWith('serverDecide', { deviceID: DEVICE.toLowerCase(), choice: 'remove' });
  for (const action of ['invite', 'uninvite', 'admin', 'member', 'remove'] as const) {
    await bridge.manageRemotePerson(action, 'jane@example.com');
    expect(helper).toHaveBeenLastCalledWith('serverManage', { action, email: 'jane@example.com' });
  }
  // An invite names who the person is on GitHub, and an admin says it for someone with an account.
  const jane = { id: 1002, login: 'jane-example' };
  for (const action of ['invite', 'github'] as const) {
    await bridge.manageRemotePerson(action, 'jane@example.com', jane);
    expect(helper).toHaveBeenLastCalledWith('serverManage', { action, email: 'jane@example.com', github: jane });
  }
  await bridge.changeRemoteInviteCodes({ action: 'make', count: 50 });
  expect(helper).toHaveBeenLastCalledWith('serverInviteCodes', { action: 'make', count: 50 });
  for (const action of ['copied', 'delete'] as const) {
    await bridge.changeRemoteInviteCodes({ action, code: 'K7PM-4XQ2-VRTN-9HBE' });
    expect(helper).toHaveBeenLastCalledWith('serverInviteCodes', { action, code: 'K7PM-4XQ2-VRTN-9HBE' });
  }
  helper.mockResolvedValueOnce({});
  expect(await bridge.getRemoteServer()).toBeNull();
});

it('refuses anything else before it reaches the helper', async () => {
  const { bridge, helper } = connect();
  const refused = (request: Promise<unknown>, what: unknown) => expect(request, JSON.stringify(what)).rejects.toThrow('Invalid Remote server request.');
  const join = { host: 'shifting.example.com', email: 'jane@example.com', name: 'Studio Mac' };
  for (const bad of [{ ...join, host: 'Shifting.Example.com' }, { ...join, host: 'a b' }, { ...join, email: 'jane' }, { ...join, name: ' ' },
    { ...join, name: 'Studio\nMac' }, { ...join, fingerprint: '7f3a-91c2' }, { ...join, code: 'ABCD' }, { ...join, code: null }, { ...join, more: 1 },
    { host: 'shifting.example.com', name: 'Studio Mac' }, { host: 'shifting.example.com', setupCode: 'ABCD-EFGH-JKLM-NPQR', name: 'Studio Mac' },
    'shifting.example.com', []]) {
    await refused(bridge.setRemoteServer(bad as never), bad);
  }
  const code = { host: 'shifting.example.com', code: 'K7QF-2M9D-XW4H-PT6R' };
  for (const bad of [{ host: 'shifting.example.com' }, { ...code, code: 'k7qf-2m9d-xw4h-pt6r' }, { ...code, host: 'https://shifting.example.com' },
    { ...code, fingerprint: '7F3A' }, { ...code, email: 'jane@example.com' }, null, 'K7QF-2M9D-XW4H-PT6R']) {
    await refused(bridge.checkRemoteCode(bad as never), bad);
  }
  await refused(bridge.compareRemoteDevice('not-a-device'), 'compare');
  for (const digits of ['48291', '482 913', 'abcdef', 482913, undefined]) await refused(bridge.confirmRemoteDigits(digits as never), digits);
  await refused(bridge.decideRemoteDevice('not-a-device', 'approve'), 'decide id');
  for (const choice of ['ban', ['approve'], undefined]) await refused(bridge.decideRemoteDevice(DEVICE, choice as never), choice);
  for (const action of ['ban', ['invite'], undefined]) await refused(bridge.manageRemotePerson(action as never, 'jane@example.com'), action);
  for (const email of ['jane', '', ['jane@example.com']]) await refused(bridge.manageRemotePerson('invite', email as never), email);
  await refused(bridge.manageRemotePerson('github', 'jane@example.com'), 'github without a user');
  await refused(bridge.manageRemotePerson('admin', 'jane@example.com', { id: 1002, login: 'jane-example' }), 'admin with a user');
  for (const github of [{ id: 0, login: 'jane' }, { id: 1.5, login: 'jane' }, { id: 1002, login: '-jane' }, { id: 1002, login: 'a'.repeat(40) },
    { id: 1002, login: 'jane', name: 'Jane' }, { id: '1002', login: 'jane' }, 'jane']) {
    await refused(bridge.manageRemotePerson('invite', 'jane@example.com', github as never), github);
  }
  for (const change of [{ action: 'make', count: 0 }, { action: 'make', count: 51 }, { action: 'make', count: 1.5 }, { action: 'make' }, { action: 'make', count: 1, code: 'K7PM-4XQ2-VRTN-9HBE' },
    { action: 'delete', code: 'K7PM' }, { action: 'copied', count: 1 }, { action: 'use', code: 'K7PM-4XQ2-VRTN-9HBE' }, null]) {
    await refused(bridge.changeRemoteInviteCodes(change as never), change);
  }
  expect(helper).not.toHaveBeenCalled();
});

it('opens a window only onto a task host of this Mac’s account, and only while it’s on the server', async () => {
  const { bridge, helper, openHost } = connect();
  const devices = [
    { deviceID: DEVICE, name: 'Cloud host', kind: 'host', joinedAt: 1, thisDevice: false, online: true },
    { deviceID: 'A1B2C3D4-0000-4000-8000-000000000002', name: 'Studio Mac', kind: 'mac', joinedAt: 1, thisDevice: true, online: true },
    { deviceID: 'A1B2C3D4-0000-4000-8000-000000000003', name: 'Other host', kind: 'host', joinedAt: 1, thisDevice: false, online: false },
  ];
  helper.mockResolvedValue({ server: { host: 'shifting.example.com', state: 'connected', account: { email: 'jane@example.com', admin: false, waiting: [], devices } } });
  await bridge.openRemoteHost(DEVICE.toLowerCase());
  expect(openHost).toHaveBeenCalledWith({ deviceID: DEVICE, name: 'Cloud host', server: 'shifting.example.com' });
  await expect(bridge.openRemoteHost('A1B2C3D4-0000-4000-8000-000000000003')).rejects.toThrow('Other host isn’t on shifting.example.com now.');
  for (const other of ['A1B2C3D4-0000-4000-8000-000000000002', 'A1B2C3D4-0000-4000-8000-000000000009', 'not-a-device']) {
    await expect(bridge.openRemoteHost(other), other).rejects.toThrow('Invalid Remote server request.');
  }
  expect(openHost).toHaveBeenCalledOnce();
});

it('turns chat on with this server, and hands the window’s part to the feed', async () => {
  const { bridge, helper, chat } = connect();
  await bridge.turnChat(true);
  expect(helper).toHaveBeenLastCalledWith('serverChat', { on: true });
  expect(chat.hint).toHaveBeenCalledOnce();
  // Another server starts without chat.
  await bridge.setRemoteServer(null);
  expect(chat.hint).toHaveBeenCalledTimes(2);
  await expect(bridge.turnChat('yes' as never)).rejects.toThrow('Invalid Remote server request.');
  expect(await bridge.getChat()).toEqual({ number: 0, state: NO_CHAT });
  await bridge.chat({ kind: 'find', query: 'jane' });
  expect(chat.act).toHaveBeenCalledWith({ kind: 'find', query: 'jane' });
  await bridge.discardChatMessage(DEVICE);
  expect(chat.discard).toHaveBeenCalledWith(DEVICE);
});
