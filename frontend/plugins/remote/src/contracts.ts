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

/** The admin's view of the server: the Macs waiting for an answer and the Macs in. Times are milliseconds since the epoch. */
export type RemoteRoster = {
  requests: { macID: string; name: string; email: string; code: string; askedAt: number; expiresAt: number }[];
  members: { macID: string; name: string; email: string; joinedAt: number; admin: boolean }[];
};

/**
 * Where this Mac stands with its Remote server, as the helper reports it. `paused` while iPhone access is off; `connecting`, with
 * the next try's time after a failure; `waiting` for the admin with the request's code; `connected`, with the roster on the admin's
 * Mac; `declined`, `expired` or `removed`; `wrongKey` when the server's key isn't the fingerprint's; `refused` with a close code.
 */
export type RemoteServerStatus = {
  host: string;
  fingerprint?: string;
  email: string;
  name: string;
  /** Joining as the admin with a setup line, until the server welcomes this Mac. */
  setup: boolean;
  state: 'paused' | 'connecting' | 'waiting' | 'connected' | 'declined' | 'expired' | 'removed' | 'wrongKey' | 'refused';
  admin?: boolean;
  requestCode?: string;
  expiresAt?: number;
  nextTryAt?: number;
  closeCode?: number;
  roster?: RemoteRoster;
};

/** A server to join: the admin's own Mac brings the setup line's code, any other Mac asks. */
export type RemoteServerJoin = { host: string; fingerprint?: string; setupCode?: string; email: string; name: string };
export type RemoteChoice = 'approve' | 'decline' | 'remove';

export type RemoteBridge = {
  getRemoteServer: () => Promise<RemoteServerStatus | null>;
  /** Joins a server, or with null leaves the current one and forgets it. */
  setRemoteServer: (join: RemoteServerJoin | null) => Promise<RemoteServerStatus | null>;
  /** Connects at once instead of waiting for the next try. */
  retryRemoteServer: () => Promise<RemoteServerStatus | null>;
  decideRemoteServer: (macID: string, choice: RemoteChoice) => Promise<RemoteServerStatus | null>;
};

export const HOST = /^[a-z0-9.-]+(:[0-9]{1,5})?$/;
export const FINGERPRINT = /^[0-9A-F]{4}-[0-9A-F]{4}$/;
export const SETUP_CODE = /^[A-HJ-NP-Z2-9]{4}(-[A-HJ-NP-Z2-9]{4}){3}$/;
export const EMAIL = /^[^@\s]+@[^@\s]+$/;
export const MAC_NAME = /^[^\p{Cc}]{1,64}$/u;

/**
 * An address as an admin shares it, `shifting.example.com` or `10.0.4.20 · 7F3A-91C2`, or the setup line a new server prints,
 * which adds `/ABCD-EFGH-JKLM-NPQR`. A private address needs its fingerprint; this Mac's own address may go without.
 */
export function parseAddress(text: string): { host: string; fingerprint?: string; setupCode?: string } | null {
  const match = /^([^\s·/]+)(?:\s*·\s*|\s+)?([0-9a-f]{4}-[0-9a-f]{4})?(?:\/([a-z0-9]{4}(?:-[a-z0-9]{4}){3}))?$/i.exec(text.trim());
  if (match === null) return null;
  const host = match[1].toLowerCase();
  const fingerprint = match[2]?.toUpperCase();
  const setupCode = match[3]?.toUpperCase();
  const name = host.split(':')[0];
  if (!HOST.test(host) || host.length > 253 || setupCode !== undefined && !SETUP_CODE.test(setupCode)) return null;
  if (fingerprint === undefined && /^[0-9.]+$/.test(name) && name !== '127.0.0.1') return null;
  return { host, ...(fingerprint === undefined ? {} : { fingerprint }), ...(setupCode === undefined ? {} : { setupCode }) };
}

/** The address as people share it: the host, and a private address's fingerprint after a dot. */
export function addressText(server: { host: string; fingerprint?: string }): string {
  return server.fingerprint === undefined ? server.host : `${server.host} · ${server.fingerprint}`;
}
