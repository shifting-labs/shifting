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
import type { IpcMain } from 'electron';
import { realpathSync } from 'node:fs';
import path from 'node:path';
import { OPENABLE_ATTACHMENT } from './contracts';

export type GoogleMainHost = {
  ipc: Pick<IpcMain, 'handle'>;
  backend: <T>(path: string, init?: RequestInit) => Promise<T>;
  /** The temporary folder the backend shares with this process; attachments arrive in its shifting-google-attachments folder. */
  temporary: string;
  /** A site's logo as a data URL, null when it has none. */
  logo: (domain: unknown) => Promise<string | null>;
  /** Opens a file in its own app; resolves to an error message, empty when it opened. */
  openPath: (file: string) => Promise<string>;
  /** Asks where to save a copy and writes it there; false when the user cancels. */
  saveCopy: (file: string) => Promise<boolean>;
};

const ATTACHMENTS = 'shifting-google-attachments';
const json = (method: string, body: unknown): RequestInit => ({ method, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) });

const profilePath = (profile: unknown) => {
  if (typeof profile !== 'string' || !/^[a-f0-9-]{36}$/.test(profile)) throw new Error('Unknown Google account.');
  return encodeURIComponent(profile);
};
const idPath = (id: unknown) => {
  if (typeof id !== 'string' || !/^[A-Za-z0-9_-]{1,4096}$/.test(id)) throw new Error('Unknown Gmail item.');
  return id;
};

/** The real path of a file the backend saved, refused unless it sits in the attachments folder. */
export function attachmentFile(file: unknown, temporary: string): string {
  if (typeof file !== 'string') throw new Error('Gmail did not save the attachment.');
  const root = realpathSync(path.join(temporary, ATTACHMENTS)) + path.sep;
  const real = realpathSync(file);
  if (!real.startsWith(root)) throw new Error('Shifting refused a file outside its attachment folder.');
  return real;
}

export function registerGoogleIpc({ ipc, backend, temporary, logo, openPath, saveCopy }: GoogleMainHost): void {
  const mail = (profile: unknown, rest = '') => `/api/google/accounts/${profilePath(profile)}/mail${rest}`;
  const download = async (profile: unknown, messageId: unknown, attachmentId: unknown) => attachmentFile((await backend<{ path: string }>(
    mail(profile, `/${idPath(messageId)}/attachments/${idPath(attachmentId)}/download`), { method: 'POST' })).path, temporary);
  ipc.handle('google:status', () => backend('/api/google'));
  ipc.handle('google:install', () => backend('/api/google/install', { method: 'POST' }));
  ipc.handle('google:accounts:add', () => backend('/api/google/accounts', { method: 'POST' }));
  ipc.handle('google:accounts:reconnect', (_event, profile: unknown) => backend(`/api/google/accounts/${profilePath(profile)}/reconnect`, { method: 'POST' }));
  ipc.handle('google:accounts:remove', (_event, profile: unknown) => backend(`/api/google/accounts/${profilePath(profile)}`, { method: 'DELETE' }));
  ipc.handle('google:sign-in:cancel', () => backend('/api/google/cancel', { method: 'POST' }));
  ipc.handle('google:sign-in:dismiss', () => backend('/api/google/dismiss', { method: 'POST' }));
  ipc.handle('google:agent-server', (_event, profile: unknown) => backend(`/api/google/accounts/${profilePath(profile)}/agent-server`));
  ipc.handle('google:mail:search', (_event, profile: unknown, query: unknown, pageToken: unknown) =>
    backend(mail(profile, `?${new URLSearchParams({ query: String(query ?? ''), pageToken: String(pageToken ?? '') })}`)));
  ipc.handle('google:mail:logo', (_event, domain: unknown) => logo(domain));
  ipc.handle('google:mail:open', (_event, profile: unknown, messageId: unknown) => backend(mail(profile, `/${idPath(messageId)}/open`), { method: 'POST' }));
  ipc.handle('google:mail:send', (_event, profile: unknown, outgoing: unknown) => backend(mail(profile), json('POST', outgoing)));
  ipc.handle('google:mail:archive', (_event, profile: unknown, messageId: unknown) => backend(mail(profile, `/${idPath(messageId)}/archive`), { method: 'POST' }));
  ipc.handle('google:mail:star', (_event, profile: unknown, messageId: unknown, starred: unknown) =>
    backend(mail(profile, `/${idPath(messageId)}/star`), json('PUT', { starred: starred === true })));
  ipc.handle('google:mail:unread', (_event, profile: unknown, messageId: unknown) => backend(mail(profile, `/${idPath(messageId)}/unread`), { method: 'POST' }));
  ipc.handle('google:mail:attachment:open', async (_event, profile: unknown, messageId: unknown, attachmentId: unknown) => {
    const file = await download(profile, messageId, attachmentId);
    if (!OPENABLE_ATTACHMENT.test(file)) throw new Error('Save this file first, then open it from Finder.');
    const failure = await openPath(file);
    if (failure) throw new Error(failure);
  });
  const account = (profile: unknown, rest: string) => `/api/google/accounts/${profilePath(profile)}${rest}`;
  const calendar = (calendarId: unknown) => {
    if (typeof calendarId !== 'string' || !/^[^\s\p{Cc}]{1,1000}$/u.test(calendarId)) throw new Error('Unknown calendar.');
    return encodeURIComponent(calendarId);
  };
  const time = (value: unknown) => { if (typeof value !== 'string' || Number.isNaN(Date.parse(value))) throw new Error('Invalid time.'); return encodeURIComponent(value); };
  ipc.handle('google:calendar:list', (_event, profile: unknown) => backend(account(profile, '/calendars')));
  ipc.handle('google:calendar:events', (_event, profile: unknown, calendarId: unknown, from: unknown, to: unknown) =>
    backend(account(profile, `/events?calendarId=${calendar(calendarId)}&from=${time(from)}&to=${time(to)}`)));
  ipc.handle('google:calendar:event', (_event, profile: unknown, calendarId: unknown, eventId: unknown) =>
    backend(account(profile, `/events/${idPath(eventId)}?calendarId=${calendar(calendarId)}`)));
  ipc.handle('google:calendar:create', (_event, profile: unknown, draft: unknown) => backend(account(profile, '/events'), json('POST', draft)));
  ipc.handle('google:calendar:update', (_event, profile: unknown, eventId: unknown, draft: unknown) => backend(account(profile, `/events/${idPath(eventId)}`), json('PUT', draft)));
  ipc.handle('google:calendar:delete', (_event, profile: unknown, calendarId: unknown, eventId: unknown) =>
    backend(account(profile, `/events/${idPath(eventId)}?calendarId=${calendar(calendarId)}`), { method: 'DELETE' }));
  ipc.handle('google:calendar:reply', (_event, profile: unknown, calendarId: unknown, eventId: unknown, reply: unknown) =>
    backend(account(profile, `/events/${idPath(eventId)}/reply?calendarId=${calendar(calendarId)}`), json('POST', { reply })));
  ipc.handle('google:mail:attachment:save', async (_event, profile: unknown, messageId: unknown, attachmentId: unknown) =>
    saveCopy(await download(profile, messageId, attachmentId)));
}
