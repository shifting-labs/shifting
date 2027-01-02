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
import type { ChatAction, ChatFile, ChatSnapshot, ChatUpdate } from './chat';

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
  /** How many days the server keeps what's said in chat; left out where that's for good. */
  chatDays?: number;
  /** The server keeps the account's book; without that this person's other Macs go on with a phone removed here. */
  hasBook?: boolean;
  admin: boolean;
  /** How many devices it can have at most, where people sign in. */
  mostDevices?: number;
  /** `confirmed` once the asking device's person says the digits match; only then may this Mac approve it, with the ones that device shows. */
  waiting: { deviceID: string; name: string; kind: RemoteDeviceKind; askedAt: number; expiresAt: number; address?: string; digits?: string; confirmed: boolean }[];
  devices: RemoteDevice[];
};

/**
 * A device of this Mac's account, with what the account's book says of it, where this Mac has one: which let it in, for a phone each computer it's
 * paired with, and whether this Mac takes it for its person's. A `hidden` one is only in the book, as when whoever runs the server hides it. A `late`
 * one hasn't heard that a device was removed, as far as it last said: it's away, or whoever runs the server doesn't tell it.
 */
export type RemoteDevice = {
  deviceID: string; name: string; kind: RemoteDeviceKind; joinedAt: number; approvedBy?: string; thisDevice: boolean; online: boolean;
  letInBy?: string[]; counts?: boolean; hidden?: boolean; late?: boolean;
};

/** The helper checks membership against this device's account book. A listing alone cannot authorize backend calls. */
export function taskHost(status: RemoteServerStatus | null | undefined, deviceID?: string): RemoteDevice | undefined {
  const devices = status?.state === 'connected' ? status.account?.devices : undefined;
  if (!devices?.some(device => device.thisDevice && device.counts === true && !device.hidden)) return undefined;
  return devices.find(device => device.kind === 'host' && device.counts === true && !device.hidden && !device.thisDevice
    && (deviceID === undefined || device.deviceID.toLowerCase() === deviceID.toLowerCase()));
}

/** Who a person is on GitHub, as an admin or GitHub named them: the ID GitHub gave their account, which a rename keeps, and their username. */
export type RemoteGitHubUser = { id: number; login: string };

/** Leaving and joining again gives a device a new joinedAt, even under the same GitHub identity. */
export type ChatMembership = { server: string; key?: string; from: number; deviceID: string; joinedAt: number };

export function chatMembership(now: RemoteServerStatus | null | undefined, from = now?.account?.github?.id): ChatMembership | null {
  const device = now?.account?.devices?.find(each => each.thisDevice);
  if (!now || from === undefined || device === undefined || device.joinedAt <= 0 || now.key !== undefined && !/^[0-9a-f]{64}$/i.test(now.key)) return null;
  return { server: now.host, key: now.key?.toUpperCase(), from, deviceID: device.deviceID.toLowerCase(), joinedAt: device.joinedAt };
}

export async function chatMembershipId(membership: ChatMembership): Promise<string> {
  const bytes = new TextEncoder().encode(JSON.stringify(membership));
  return [...new Uint8Array(await crypto.subtle.digest('SHA-256', bytes))].map(byte => byte.toString(16).padStart(2, '0')).join('');
}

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
  /** A private server's key: its hash in hex, whole once it answered, and before that as much as the fingerprint says. */
  key?: string;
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
 * code where people sign in.
 */
export type RemoteServerJoin = { host: string; fingerprint?: string; code?: string; email?: string; name: string };
export type RemoteChoice = 'approve' | 'decline' | 'remove';
export type RemotePeopleAction = 'invite' | 'uninvite' | 'github' | 'admin' | 'member' | 'remove';

export type RemoteBridge = {
  /** The server of the service this app signs in to; none in a build that has no address for it. */
  signInServer: string | null;
  /** A link clicked in another app, to join a server or to sign in to one, or the one a sign-in hands back, waits for the page that takes it. */
  remoteInviteWaiting: () => Promise<string | null>;
  /** The waiting link, which only one reader gets. */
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
  /** An approval takes the six digits the asking device shows, and fails with any others; `also` goes with a device that's removed. */
  decideRemoteDevice: (deviceID: string, choice: RemoteChoice, digits?: string, also?: string[]) => Promise<RemoteServerStatus | null>;
  /** An invite names who the person is on GitHub; `github` says it for someone with an account. */
  manageRemotePerson: (action: RemotePeopleAction, email: string, github?: RemoteGitHubUser) => Promise<RemoteServerStatus | null>;
  changeRemoteInviteCodes: (change: RemoteInviteCodes) => Promise<RemoteServerStatus | null>;
  /** Opens the Cloud host's own window, or brings it forward; fails while the host isn't on the server. */
  openRemoteHost: (deviceID: string) => Promise<void>;
  /** Opens a server's sign-in page in the browser; the link it hands back comes in as an invite, and brings what this gives as its `state`. */
  signInToRemote: (host: string) => Promise<string>;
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
  chat: (action: ChatAction, guard?: { membership: string; retry?: boolean }) => Promise<void>;
  /** Drops a message that didn't go. */
  discardChatMessage: (id: string) => Promise<void>;
  /** A file to send, and a picture's small one, which wait in main for the message that has them. */
  giveChatFile: (id: string, bytes: Uint8Array, small?: Uint8Array) => Promise<void>;
  /** Leaves a file out of a message that's on its way. */
  leaveOutChatFile: (message: string, file: string) => Promise<void>;
  /** A file's first bytes, or all of them. */
  readChatFile: (id: string, size: number) => Promise<Uint8Array<ArrayBuffer>>;
  /** Saves a file as the browser saves a download, among which it's listed. */
  saveChatFile: (file: ChatFile) => Promise<void>;
  /** An iPhone's photo as a JPEG, which every app draws. */
  jpegOf: (photo: Uint8Array) => Promise<Uint8Array<ArrayBuffer>>;
  /** The conversation a clicked notification opens. */
  onOpenChat: (callback: (conversation: string) => void) => () => void;
};

export const HOST = /^[a-z0-9.-]+(:[0-9]{1,5})?$/;
/** The start of the SHA-256 of a private server's key, 80 bits of it, as its setup line names it. */
export const FINGERPRINT = /^[0-9A-F]{4}(-[0-9A-F]{4}){4}$/;
export const CODE = /^[A-HJ-NP-Z2-9]{4}(-[A-HJ-NP-Z2-9]{4}){3}$/;
export const EMAIL = /^[^@\s]+@[^@\s]+$/;
/** GitHub's usernames: letters, digits and hyphens, at most 39, not starting with a hyphen. */
export const GITHUB_LOGIN = /^[A-Za-z0-9][A-Za-z0-9-]{0,38}$/;
export const MAC_NAME = /^[^\p{Cc}]{1,64}$/u;

/**
 * What people paste: an address as an admin shares it, `shifting.example.com` or `10.0.4.20 · 7F3A-91C2-0D5E-B846-21AC`; the
 * setup line a new server prints, which adds `/ABCD-EFGH-JKLM-NPQR`; or an invite link, `shifting://join?server=…&key=…&invite=…`. A
 * private address needs its fingerprint; this Mac's own address may go without.
 */
export function parseAddress(text: string): { host: string; fingerprint?: string; code?: string } | null {
  const trimmed = text.trim();
  let parts: (string | null | undefined)[];
  if (/^shifting:\/\/join\?/i.test(trimmed)) {
    const query = new URLSearchParams(trimmed.slice(trimmed.indexOf('?') + 1));
    parts = [query.get('server'), query.get('key'), query.get('invite')];
  } else {
    const match = /^([^\s·/]+)(?:\s*·\s*|\s+)?([0-9a-f]{4}(?:-[0-9a-f]{4}){4})?(?:\/(\S+))?$/i.exec(trimmed);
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

/** Which server a link says to sign in to: `shifting://sign-in?server=…`, as a server's own pages open Shifting. */
export function parseSignIn(text: string): string | null {
  const link = /^shifting:\/\/sign-in\?(.+)$/i.exec(text.trim());
  const server = link === null ? null : parseAddress(new URLSearchParams(link[1]).get('server') ?? '');
  return server === null || server.fingerprint !== undefined || server.code !== undefined ? null : server.host;
}

/** What a sign-in's link brings back of what this Mac opened the page with; null for any other link. */
export function signInState(text: string): string | null {
  const link = /^shifting:\/\/join\?(.+)$/i.exec(text.trim());
  return link === null ? null : new URLSearchParams(link[1]).get('state');
}

/** What the service goes by in the app. */
export const SERVICE_NAME = 'Shifting Anywhere';

/** What a server goes by: the service's by its name, any other by its address, never by what it calls itself. */
export function serverName(host: string, service: string | null): string {
  return host === service ? SERVICE_NAME : host;
}

/** What the settings page about it goes by: the service's name, where the app knows its server. */
export function pageName(service: string | null): string {
  return service === null ? 'Remote server' : SERVICE_NAME;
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
