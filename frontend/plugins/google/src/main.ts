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

export type GoogleMainHost = {
  ipc: Pick<IpcMain, 'handle'>;
  backend: <T>(path: string, init?: RequestInit) => Promise<T>;
};

const profilePath = (profile: unknown) => {
  if (typeof profile !== 'string' || !/^[a-f0-9-]{36}$/.test(profile)) throw new Error('Unknown Google account.');
  return encodeURIComponent(profile);
};

export function registerGoogleIpc({ ipc, backend }: GoogleMainHost): void {
  ipc.handle('google:status', () => backend('/api/google'));
  ipc.handle('google:install', () => backend('/api/google/install', { method: 'POST' }));
  ipc.handle('google:accounts:add', () => backend('/api/google/accounts', { method: 'POST' }));
  ipc.handle('google:accounts:reconnect', (_event, profile: unknown) => backend(`/api/google/accounts/${profilePath(profile)}/reconnect`, { method: 'POST' }));
  ipc.handle('google:accounts:remove', (_event, profile: unknown) => backend(`/api/google/accounts/${profilePath(profile)}`, { method: 'DELETE' }));
  ipc.handle('google:sign-in:cancel', () => backend('/api/google/cancel', { method: 'POST' }));
  ipc.handle('google:sign-in:dismiss', () => backend('/api/google/dismiss', { method: 'POST' }));
}
