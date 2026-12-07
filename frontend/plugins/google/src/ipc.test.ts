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
import { mkdirSync, mkdtempSync, realpathSync, writeFileSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { expect, it, vi } from 'vitest';
import { attachmentFile, registerGoogleIpc, type GoogleMainHost } from './main';
import { createGoogleBridge } from './preload';

const PROFILE = '0d6c6a54-5d2b-4b8e-9a51-1d7f5e0e2c11';

function desktop(backendAnswer: unknown = null) {
  const handlers = new Map<string, (event: unknown, ...args: unknown[]) => unknown>();
  const temporary = mkdtempSync(path.join(os.tmpdir(), 'gw-ipc-'));
  const backend = vi.fn(async () => backendAnswer);
  const openPath = vi.fn(async () => '');
  const saveCopy = vi.fn(async () => true);
  const logo = vi.fn(async () => 'data:image/png;base64,AQID');
  registerGoogleIpc({ ipc: { handle: (channel: string, handler: (event: unknown, ...args: unknown[]) => unknown) => { handlers.set(channel, handler); } } as never,
    backend: backend as unknown as GoogleMainHost['backend'], temporary, logo, openPath, saveCopy });
  return { handlers, temporary, backend, logo, openPath, saveCopy };
}

it('sends account actions to that account only', async () => {
  const invoke = vi.fn(async () => null);
  await createGoogleBridge({ invoke }).reconnectGoogleAccount('profile');
  expect(invoke).toHaveBeenCalledWith('google:accounts:reconnect', 'profile');
});

it('refuses an account or message path that is not an id', async () => {
  const { handlers, backend } = desktop();
  expect(() => handlers.get('google:accounts:remove')?.({}, '../install')).toThrow('Unknown Google account.');
  expect(() => handlers.get('google:mail:open')?.({}, PROFILE, '../../accounts')).toThrow('Unknown Gmail item.');
  await handlers.get('google:accounts:remove')?.({}, PROFILE);
  expect(backend).toHaveBeenCalledWith(`/api/google/accounts/${PROFILE}`, { method: 'DELETE' });
  await handlers.get('google:mail:search')?.({}, PROFILE, 'in:inbox from:riley', '');
  expect(backend).toHaveBeenLastCalledWith(`/api/google/accounts/${PROFILE}/mail?query=in%3Ainbox+from%3Ariley&pageToken=`);
});

it('opens only attachments the backend saved in its own folder', async () => {
  const { handlers, temporary, openPath, saveCopy, backend } = desktop();
  const folder = path.join(temporary, 'shifting-google-attachments', 'a1');
  mkdirSync(folder, { recursive: true });
  const pdf = path.join(folder, 'notes.pdf');
  const script = path.join(folder, 'run.command');
  writeFileSync(pdf, '%PDF'); writeFileSync(script, 'echo hi');
  backend.mockResolvedValue({ path: pdf } as never);
  await handlers.get('google:mail:attachment:open')?.({}, PROFILE, 'm1', 'a1');
  expect(openPath).toHaveBeenCalledWith(realpathSync(pdf));
  backend.mockResolvedValue({ path: script } as never);
  await expect(handlers.get('google:mail:attachment:open')?.({}, PROFILE, 'm1', 'a2')).rejects.toThrow('Save this file first, then open it from Finder.');
  await expect(handlers.get('google:mail:attachment:save')?.({}, PROFILE, 'm1', 'a2')).resolves.toBe(true);
  expect(saveCopy).toHaveBeenCalledWith(realpathSync(script));
  const outside = path.join(temporary, 'elsewhere.pdf');
  writeFileSync(outside, '%PDF');
  expect(() => attachmentFile(outside, temporary)).toThrow('Shifting refused a file outside its attachment folder.');
});

it('sends calendar ids as parameters and refuses ones with spaces', async () => {
  const { handlers, backend } = desktop();
  await handlers.get('google:calendar:events')?.({}, PROFILE, 'en.usa#holiday@group.v.calendar.google.com', '2026-12-07T00:00:00.000Z', '2026-12-14T00:00:00.000Z');
  expect(backend).toHaveBeenLastCalledWith(`/api/google/accounts/${PROFILE}/events?calendarId=en.usa%23holiday%40group.v.calendar.google.com`
    + '&from=2026-12-07T00%3A00%3A00.000Z&to=2026-12-14T00%3A00%3A00.000Z');
  expect(() => handlers.get('google:calendar:delete')?.({}, PROFILE, 'a b', 'e1')).toThrow('Unknown calendar.');
  await handlers.get('google:calendar:reply')?.({}, PROFILE, 'primary', 'e1', 'ACCEPTED');
  expect(backend).toHaveBeenLastCalledWith(`/api/google/accounts/${PROFILE}/events/e1/reply?calendarId=primary`, expect.objectContaining({ method: 'POST', body: '{"reply":"ACCEPTED"}' }));
});

it('reads a sender\'s site logo through the desktop host, not the Google backend', async () => {
  const invoke = vi.fn(async () => null);
  await createGoogleBridge({ invoke }).getGoogleSenderLogo('example.com');
  expect(invoke).toHaveBeenCalledWith('google:mail:logo', 'example.com');
  const { handlers, backend, logo } = desktop();
  await expect(handlers.get('google:mail:logo')?.({}, 'example.com')).resolves.toBe('data:image/png;base64,AQID');
  expect(logo).toHaveBeenCalledWith('example.com');
  expect(backend).not.toHaveBeenCalled();
});
