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

import { createHash, randomBytes } from 'node:crypto';
import type { IpcMain } from 'electron';
import { CODE, EMAIL, FINGERPRINT, GITHUB_LOGIN, HOST, MAC_NAME, MOST_CODES, parseAddress, parseSignIn, webAddress, type RemoteGitHubAnswer, type RemoteGitHubUser, type RemoteInvitation,
  type RemoteServerCode, type RemoteServerJoin, type RemoteServerStatus } from './contracts';
import type { ChatFeed } from './chatFeed';

export { ChatFeed, type ChatFeedHost } from './chatFeed';
export { Forwarder, type ForwarderHelper } from './forwarder';

export type RemoteOperation = 'configureServer' | 'checkServerCode' | 'serverStatus' | 'serverRetry' | 'serverCompare' | 'serverConfirm' | 'serverDecide'
  | 'serverManage' | 'serverInviteCodes' | 'serverConnectGitHub' | 'serverSignIn' | 'serverStartOver' | 'serverDeleteAccount' | 'serverChat' | 'chatInbox' | 'chatSend';

/** A link clicked in another app that says which server to join or sign in to, kept until the Remote server page takes it: the newest one. */
export class RemoteInvites {
  private pending: string | null = null;

  /** Keeps a `shifting://join?…` link that names a server and an invite, or a `shifting://sign-in?…` one that names a server; false for anything else. */
  open(url: string): boolean {
    if (url.length > 2048 || !/^shifting:/i.test(url) || parseAddress(url)?.code === undefined && parseSignIn(url) === null) return false;
    this.pending = url;
    return true;
  }

  get waiting(): boolean {
    return this.pending !== null;
  }

  take(): string | null {
    const url = this.pending;
    this.pending = null;
    return url;
  }
}

/** The link a server's page hands Shifting once GitHub said who its person is. It counts only while this Mac waits for it, from the server it asked. */
export class GitHubLink {
  private waiting: { server: string; secret: string; answer: (code: string | null) => void } | null = null;

  /**
   * The secret to ask this server with, and the code in its next such link: null once it's cancelled or asked again. Asked again while
   * it waits, the secret stays, so whichever page its person finishes in counts.
   */
  next(server: string): { secret: string; code: Promise<string | null> } {
    const secret = this.waiting?.server === server ? this.waiting.secret : randomBytes(32).toString('base64url');
    this.cancel();
    return { secret, code: new Promise(answer => { this.waiting = { server, secret, answer }; }) };
  }

  /** Takes a `shifting://github?server=…&code=…` link; false for one nobody waits for, and for anything else. */
  open(url: string): boolean {
    const query = url.length > 2048 ? null : /^shifting:\/\/github\?(.+)$/i.exec(url)?.[1];
    if (query == null || this.waiting === null) return false;
    const link = new URLSearchParams(query);
    const code = link.get('code') ?? '';
    if (link.get('server') !== this.waiting.server || !CODE.test(code)) return false;
    this.waiting.answer(code);
    this.waiting = null;
    return true;
  }

  cancel(): void {
    this.waiting?.answer(null);
    this.waiting = null;
  }
}

export type RemoteMainHost = {
  ipc: Pick<IpcMain, 'handle'>;
  invites: RemoteInvites;
  gitHub: GitHubLink;
  /** One operation on this Mac's iPhone connection helper, which keeps the server connection. */
  helper: (operation: RemoteOperation, payload?: object) => Promise<{ server?: unknown; serverInvitation?: unknown; signInKey?: unknown; gitHub?: unknown }>;
  /** Opens the window onto a task host of this Mac's account, or brings it forward. */
  openHost: (host: RemoteHostWindow) => Promise<void>;
  /** The server Sign in uses, as `shifting.example.com`; without one, the one a link named or this Mac signed in to last. */
  signInServer?: string;
  /** Opens a web page in the person's own browser, where Google and GitHub know them. */
  openBrowser: (url: string) => Promise<void>;
  chat: Pick<ChatFeed, 'snapshot' | 'act' | 'discard' | 'hint'>;
};

/** A task host whose own window opens on this Mac: its device, its name and the server it's on. */
export type RemoteHostWindow = { deviceID: string; name: string; server: string };

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const invalid = () => new Error('Invalid Remote server request.');
const text = (value: unknown, pattern: RegExp, most: number) => typeof value === 'string' && value.length <= most && pattern.test(value);
const oneOf = (value: unknown, values: string[]) => typeof value === 'string' && values.includes(value);
const gitHubUser = (value: unknown): value is RemoteGitHubUser => typeof value === 'object' && value !== null && Object.keys(value).sort().join() === 'id,login'
  && Number.isSafeInteger((value as RemoteGitHubUser).id) && (value as RemoteGitHubUser).id > 0 && text((value as RemoteGitHubUser).login, GITHUB_LOGIN, 39);

/** Only these fields, each checked below; the helper reads a field left out as absent and checks them all again. */
function fields(value: unknown, names: string[]): Record<string, unknown> {
  if (value === null || typeof value !== 'object' || Array.isArray(value) || Object.keys(value).some(key => !names.includes(key))) throw invalid();
  return Object.fromEntries(Object.entries(value).filter(([, field]) => field !== undefined));
}

function checkedCode(value: unknown): RemoteServerCode {
  const code = fields(value, ['host', 'fingerprint', 'code']);
  if (!text(code.host, HOST, 253) || 'fingerprint' in code && !text(code.fingerprint, FINGERPRINT, 9) || !text(code.code, CODE, 19)) throw invalid();
  return code as RemoteServerCode;
}

/** A code to join with as an account's first device, or the email of the account to ask, with a sign-in's code; null leaves the server. */
function checkedJoin(value: unknown): RemoteServerJoin | null {
  if (value === null) return null;
  const join = fields(value, ['host', 'fingerprint', 'code', 'email', 'name']);
  if (!text(join.host, HOST, 253) || !text(join.name, MAC_NAME, 256) || (join.name as string).trim() === ''
    || 'fingerprint' in join && !text(join.fingerprint, FINGERPRINT, 9) || 'code' in join && !text(join.code, CODE, 19)
    || 'email' in join && !text(join.email, EMAIL, 254) || !('code' in join || 'email' in join)) throw invalid();
  return join as RemoteServerJoin;
}

function checkedDevice(deviceID: unknown): string {
  if (!text(deviceID, UUID, 36)) throw invalid();
  return deviceID as string;
}

export function registerRemoteIpc({ ipc, invites, gitHub, helper, openHost, signInServer, openBrowser, chat }: RemoteMainHost): void {
  const status = async (operation: RemoteOperation, payload?: object) => ((await helper(operation, payload)).server ?? null) as RemoteServerStatus | null;
  const service = signInServer !== undefined && text(signInServer, HOST, 253) ? signInServer : null;
  ipc.handle('remote:sign-in-server', () => service);
  // The page makes its code for this Mac's key only, so an app that catches the link that brings it back can't use it.
  ipc.handle('remote:sign-in', async (_event, host: unknown, inviteCode: unknown) => {
    if (!text(host, HOST, 253) || inviteCode !== undefined && !text(inviteCode, CODE, 19)) throw invalid();
    const key = (await helper('serverSignIn')).signInKey;
    if (!text(key, /^[A-Za-z0-9_-]{43}$/, 43)) throw new Error('This Mac’s key couldn’t be read. Try again.');
    await openBrowser(`${webAddress(host as string)}/sign-in?key=${key as string}${inviteCode === undefined ? '' : `&invite=${inviteCode as string}`}`);
  });
  // The page's address has only this secret's hash, so what GitHub says there counts for nobody but whom this Mac asked for.
  ipc.handle('remote:connect-github', async () => {
    const server = await status('serverStatus');
    if (server?.state !== 'connected') throw new Error('Your server isn’t connected. Try again once it is.');
    const { secret, code: next } = gitHub.next(server.host);
    await openBrowser(`${webAddress(server.host)}/sign-in/name?for=${createHash('sha256').update(secret).digest('base64url')}`);
    const code = await next;
    return code === null ? null : ((await helper('serverConnectGitHub', { code, secret })).gitHub ?? null) as RemoteGitHubAnswer | null;
  });
  ipc.handle('remote:cancel-github', () => gitHub.cancel());
  ipc.handle('remote:status', () => status('serverStatus'));
  // Another server starts without chat, which the window hears of at once.
  const then = async (next: Promise<RemoteServerStatus | null>) => {
    const server = await next;
    void chat.hint();
    return server;
  };
  ipc.handle('remote:set', (_event, join: unknown) => then(status('configureServer', checkedJoin(join) ?? {})));
  ipc.handle('remote:start-over', () => status('serverStartOver'));
  ipc.handle('remote:delete-account', () => then(status('serverDeleteAccount')));
  ipc.handle('chat:get', () => chat.snapshot());
  ipc.handle('chat:turn', (_event, on: unknown) => {
    if (typeof on !== 'boolean') throw invalid();
    return then(status('serverChat', { on }));
  });
  ipc.handle('chat:act', (_event, action: unknown) => chat.act(action));
  ipc.handle('chat:discard', (_event, id: unknown) => chat.discard(id));
  ipc.handle('remote:retry', () => status('serverRetry'));
  ipc.handle('remote:invite-waiting', () => invites.waiting);
  ipc.handle('remote:invite-take', () => invites.take());
  ipc.handle('remote:check', async (_event, code: unknown) => ((await helper('checkServerCode', checkedCode(code))).serverInvitation ?? null) as RemoteInvitation | null);
  ipc.handle('remote:compare', (_event, deviceID: unknown) => status('serverCompare', { deviceID: checkedDevice(deviceID) }));
  ipc.handle('remote:confirm', (_event, digits: unknown) => {
    if (!text(digits, /^[0-9]{6}$/, 6)) throw invalid();
    return status('serverConfirm', { digits });
  });
  ipc.handle('remote:decide', (_event, deviceID: unknown, choice: unknown) => {
    if (!oneOf(choice, ['approve', 'decline', 'remove'])) throw invalid();
    return status('serverDecide', { deviceID: checkedDevice(deviceID), choice });
  });
  ipc.handle('remote:manage', (_event, action: unknown, email: unknown, github: unknown) => {
    if (!oneOf(action, ['invite', 'uninvite', 'github', 'admin', 'member', 'remove']) || !text(email, EMAIL, 254)) throw invalid();
    if (github === undefined && action !== 'github') return status('serverManage', { action, email });
    if (!oneOf(action, ['invite', 'github']) || !gitHubUser(github)) throw invalid();
    return status('serverManage', { action, email, github: { id: github.id, login: github.login } });
  });
  ipc.handle('remote:invite-codes', (_event, change: unknown) => {
    const { action, count, code } = fields(change, ['action', 'count', 'code']);
    const making = action === 'make' && code === undefined && Number.isInteger(count) && (count as number) >= 1 && (count as number) <= MOST_CODES;
    if (!making && !(oneOf(action, ['copied', 'delete']) && count === undefined && text(code, CODE, 19))) throw invalid();
    return status('serverInviteCodes', making ? { action, count } : { action, code });
  });
  // Only onto a task host of this Mac's own account, as the server lists it, and only while it's there.
  ipc.handle('remote:open-host', async (_event, deviceID: unknown) => {
    const id = checkedDevice(deviceID).toLowerCase();
    const current = await status('serverStatus');
    const host = current?.account?.devices.find(device => device.kind === 'host' && device.deviceID.toLowerCase() === id);
    if (current === null || host === undefined) throw invalid();
    if (!host.online) throw new Error(`${host.name} isn’t on ${current.host} now. Its window opens once it’s back.`);
    await openHost({ deviceID: host.deviceID, name: host.name, server: current.host });
  });
}
