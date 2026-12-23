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
import type { ChatAction, ChatSnapshot, ChatUpdate } from './chat';

export * from './chat';

export type RemoteDeviceKind = 'mac' | 'host' | 'client' | 'phone';

/**
 * This Mac's account: the devices asking to join it, with the six digits once this Mac compares with one, and its devices. Times are
 * milliseconds since the epoch.
 */
export type RemoteAccount = {
  email: string;
  /** Who this person is on GitHub, which chat needs; left out until an admin or GitHub says it. */
  github?: RemoteGitHubUser;
  /** Whose invite code made the account, until the two meet in chat; left out for someone who has no chat. */
  invitedBy?: RemoteGitHubUser;
  /** This person came with Google, and nobody has said who they are on GitHub: `connectGitHub` has GitHub say it. */
  connectsGitHub?: boolean;
  admin: boolean;
  /** How many devices it can have at most, where people sign in. */
  mostDevices?: number;
  /** `confirmed` once the asking device's person says the digits match; only then may this Mac approve it. */
  waiting: { deviceID: string; name: string; kind: RemoteDeviceKind; askedAt: number; expiresAt: number; address?: string; digits?: string; confirmed: boolean }[];
  devices: { deviceID: string; name: string; kind: RemoteDeviceKind; joinedAt: number; approvedBy?: string; thisDevice: boolean; online: boolean }[];
};

/** Who a person is on GitHub, as an admin or GitHub named them: the ID GitHub gave their account, which a rename keeps, and their username. */
export type RemoteGitHubUser = { id: number; login: string };

/** Who the server took this Mac's person to be on GitHub; `taken` when someone here has that account, and nobody when it took too long. */
export type RemoteGitHubAnswer = { github?: RemoteGitHubUser; taken: boolean };

/** What an admin's Mac sees: people with an account and their devices, and the invites, each with who they are on GitHub. */
export type RemotePeople = {
  people: { email: string; github?: RemoteGitHubUser; admin: boolean; joinedAt: number;
    devices: { deviceID: string; name: string; kind: RemoteDeviceKind; joinedAt: number }[] }[];
  invites: { email: string; github?: RemoteGitHubUser; madeAt: number; expiresAt: number; usedAt?: number }[];
  /** How many people there are in all: `people` has only the newest of very many. */
  total?: number;
  /** Where a new account takes an invite code: how many nobody has used, how many made an account, and the newest, those left first. */
  codes?: { left: number; used: number; newest: RemoteInviteCode[] };
};

/**
 * A code that makes one account: the admin who made it, when one last copied it to give it to someone, and, once used, whose account it
 * made and when. `friend` is that person, once they and whoever made it have met in chat.
 */
export type RemoteInviteCode = { code: string; madeBy?: string; copiedAt?: number; usedBy?: string; usedAt?: number; friend?: RemoteGitHubUser };

/** What an admin does with invite codes: makes some, says they copied one, or deletes one nobody has used. */
export type RemoteInviteCodes = { action: 'make'; count: number } | { action: 'copied' | 'delete'; code: string };
/** Codes made at once. */
export const MOST_CODES = 50;

/** A device of the account comparing with this Mac: the six digits both show, and whether this Mac's person said they match. */
export type RemoteComparison = { name: string; digits: string; confirmed: boolean };

/**
 * Where this Mac stands with its Remote server, as the helper reports it. `connecting`, with the next try's time after a failure;
 * `waiting` for a device of the account to approve this Mac, with the six digits once some compare; `connected`, with the account
 * and, on an admin's Mac, the people; `declined`, `expired` or `removed`; `wrongKey` when the server's key isn't the fingerprint's;
 * `refused` with a close code.
 */
export type RemoteServerStatus = {
  host: string;
  fingerprint?: string;
  /** Empty until the server says whose account a code joins. */
  email: string;
  name: string;
  /** How this Mac joins until the server welcomes it: with a setup line's or an invite's code, or by asking its account. */
  joining?: 'code' | 'ask' | null;
  state: 'connecting' | 'waiting' | 'connected' | 'declined' | 'expired' | 'removed' | 'wrongKey' | 'refused';
  admin?: boolean;
  expiresAt?: number;
  /** While waiting, where this Mac may start the account over: the account's devices by name, any of which can let it in. */
  devices?: string[];
  /** While waiting; any one of them can let this Mac in. */
  comparisons?: RemoteComparison[];
  /** Once declined, the device that did so. */
  declinedBy?: string;
  nextTryAt?: number;
  closeCode?: number;
  /** This Mac asked its server for chat. */
  chat?: boolean;
  /** Once connected: the server has chat. */
  hasChat?: boolean;
  account?: RemoteAccount;
  people?: RemotePeople;
  /** The invite this Mac made last, with its link; the server keeps only its hash. */
  invited?: { email: string; code: string; expiresAt: number; link: string };
};

/**
 * What a setup line's, an invite's or a sign-in's code is for: whose account, whether an admin's, who invited them, who they are on
 * GitHub. `nextDevice` when a sign-in's email has an account with devices already, so this Mac asks one of them to let it in.
 */
export type RemoteInvitation = { email: string; admin: boolean; invitedBy?: string; expiresAt?: number; github?: RemoteGitHubUser; nextDevice?: boolean };

/** A setup line's or an invite's code, with the server it's for. */
export type RemoteServerCode = { host: string; fingerprint?: string; code: string };

/**
 * Joins with a code as an account's first device, or asks to join the account with this email as its next device, with a sign-in's
 * code where anyone may sign up.
 */
export type RemoteServerJoin = { host: string; fingerprint?: string; code?: string; email?: string; name: string };
export type RemoteChoice = 'approve' | 'decline' | 'remove';
export type RemotePeopleAction = 'invite' | 'uninvite' | 'github' | 'admin' | 'member' | 'remove';

export type RemoteBridge = {
  /** An invite link clicked in another app waits for the Remote server page. */
  remoteInviteWaiting: () => Promise<boolean>;
  /** The waiting invite link, which only one reader gets. */
  takeRemoteInvite: () => Promise<string | null>;
  onRemoteInvite: (callback: () => void) => () => void;
  getRemoteServer: () => Promise<RemoteServerStatus | null>;
  /** Joins a server, or with null leaves the current one and forgets it. */
  setRemoteServer: (join: RemoteServerJoin | null) => Promise<RemoteServerStatus | null>;
  /** Connects at once instead of waiting for the next try. */
  retryRemoteServer: () => Promise<RemoteServerStatus | null>;
  /** Fails when the server won't take the code. */
  checkRemoteCode: (code: RemoteServerCode) => Promise<RemoteInvitation | null>;
  /** Compares six digits with a device asking to join this Mac's account; asked again without an answer, it starts over. */
  compareRemoteDevice: (deviceID: string) => Promise<RemoteServerStatus | null>;
  /** While this Mac asks to join: its person says these digits match another device's. */
  confirmRemoteDigits: (digits: string) => Promise<RemoteServerStatus | null>;
  decideRemoteDevice: (deviceID: string, choice: RemoteChoice) => Promise<RemoteServerStatus | null>;
  /** An invite names who the person is on GitHub; `github` says it for someone with an account. */
  manageRemotePerson: (action: RemotePeopleAction, email: string, github?: RemoteGitHubUser) => Promise<RemoteServerStatus | null>;
  changeRemoteInviteCodes: (change: RemoteInviteCodes) => Promise<RemoteServerStatus | null>;
  /** Opens the Cloud host's own window, or brings it forward; fails while the host isn't on the server. */
  openRemoteHost: (deviceID: string) => Promise<void>;
  /** The server the app names for Sign in, or null: then it's the one a link named or this Mac signed in to last. */
  remoteSignInServer: () => Promise<string | null>;
  /** Opens a server's sign-in page in the browser, with the invite code of a link pasted here; the link it hands back comes in as an invite. */
  signInToRemote: (host: string, inviteCode?: string) => Promise<void>;
  /**
   * Opens GitHub in the browser, which says who this Mac's person is there, and gives the server its word. Null once it's cancelled or
   * asked anew.
   */
  connectGitHub: () => Promise<RemoteGitHubAnswer | null>;
  cancelGitHub: () => Promise<void>;
  /**
   * While this Mac waits: every other device leaves the account, which goes on with this Mac alone; fails, changing nothing, unless
   * the server lets it in.
   */
  startRemoteAccountOver: () => Promise<RemoteServerStatus | null>;
  /** Deletes this person's account on the server, then forgets the server; fails, changing nothing, unless the server says it's gone. */
  deleteRemoteAccount: () => Promise<RemoteServerStatus | null>;
  /** Chat as this Mac holds it now; `onChat` says what happens after it. */
  getChat: () => Promise<ChatSnapshot>;
  onChat: (callback: (update: ChatUpdate) => void) => () => void;
  /** Chat on or off with the current server. */
  turnChat: (on: boolean) => Promise<RemoteServerStatus | null>;
  /** One thing to ask the server for, which comes back through `onChat`; fails while chat isn't connected, but for a message, which waits. */
  chat: (action: ChatAction) => Promise<void>;
  /** Drops a message that didn't go. */
  discardChatMessage: (id: string) => Promise<void>;
  /** The conversation a clicked notification opens. */
  onOpenChat: (callback: (conversation: string) => void) => () => void;
};

export const HOST = /^[a-z0-9.-]+(:[0-9]{1,5})?$/;
export const FINGERPRINT = /^[0-9A-F]{4}-[0-9A-F]{4}$/;
export const CODE = /^[A-HJ-NP-Z2-9]{4}(-[A-HJ-NP-Z2-9]{4}){3}$/;
export const EMAIL = /^[^@\s]+@[^@\s]+$/;
/** GitHub's usernames: letters, digits and hyphens, at most 39, not starting with a hyphen. */
export const GITHUB_LOGIN = /^[A-Za-z0-9][A-Za-z0-9-]{0,38}$/;
export const MAC_NAME = /^[^\p{Cc}]{1,64}$/u;

/**
 * What people paste: an address as an admin shares it, `shifting.example.com` or `10.0.4.20 · 7F3A-91C2`; the setup line a new
 * server prints, which adds `/ABCD-EFGH-JKLM-NPQR`; or an invite link, `shifting://join?server=…&key=7F3A-91C2&invite=…`. A private
 * address needs its fingerprint; this Mac's own address may go without.
 */
export function parseAddress(text: string): { host: string; fingerprint?: string; code?: string } | null {
  const trimmed = text.trim();
  let parts: (string | null | undefined)[];
  if (/^shifting:\/\/join\?/i.test(trimmed)) {
    const query = new URLSearchParams(trimmed.slice(trimmed.indexOf('?') + 1));
    parts = [query.get('server'), query.get('key'), query.get('invite')];
  } else {
    const match = /^([^\s·/]+)(?:\s*·\s*|\s+)?([0-9a-f]{4}-[0-9a-f]{4})?(?:\/(\S+))?$/i.exec(trimmed);
    if (match === null) return null;
    parts = match.slice(1);
  }
  const host = parts[0]?.toLowerCase();
  const fingerprint = parts[1]?.toUpperCase();
  const code = parts[2]?.toUpperCase();
  if (host === undefined || !HOST.test(host) || host.length > 253 || fingerprint !== undefined && !FINGERPRINT.test(fingerprint)
    || code !== undefined && !CODE.test(code)) return null;
  const name = host.split(':')[0];
  if (fingerprint === undefined && /^[0-9.]+$/.test(name) && name !== '127.0.0.1') return null;
  return { host, ...(fingerprint === undefined ? {} : { fingerprint }), ...(code === undefined ? {} : { code }) };
}

/**
 * Where a link says to sign in: `shifting://sign-in?server=…`, as an invite's page opens Shifting, or that page's own address when it's
 * pasted here, `https://…/invite/ABCD-EFGH-JKLM-NPQR`, with its code.
 */
export function parseSignIn(text: string): { host: string; code?: string } | null {
  const link = /^shifting:\/\/sign-in\?(.+)$/i.exec(text.trim());
  const invite = /^https?:\/\/([^/]+)\/invite\/([^/?#]+)$/i.exec(text.trim());
  const server = parseAddress(link === null ? invite?.[1] ?? '' : new URLSearchParams(link[1]).get('server') ?? '');
  const code = invite?.[2].toUpperCase();
  if (server === null || server.fingerprint !== undefined || server.code !== undefined || code !== undefined && !CODE.test(code)) return null;
  return { host: server.host, ...(code === undefined ? {} : { code }) };
}

/** A server's own web pages: over HTTPS, unless the server runs on this Mac. */
export function webAddress(host: string): string {
  const name = host.replace(/:[0-9]+$/, '');
  return `${name === 'localhost' || name === '127.0.0.1' ? 'http' : 'https'}://${host}`;
}

/** The address as people share it: the host, and a private address's fingerprint after a dot. */
export function addressText(server: { host: string; fingerprint?: string }): string {
  return server.fingerprint === undefined ? server.host : `${server.host} · ${server.fingerprint}`;
}
