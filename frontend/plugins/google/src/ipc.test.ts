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
import { expect, it, vi } from 'vitest';
import { registerGoogleIpc, type GoogleMainHost } from './main';
import { createGoogleBridge } from './preload';

it('sends account actions to that account only', async () => {
  const invoke = vi.fn(async () => null);
  await createGoogleBridge({ invoke }).reconnectGoogleAccount('profile');
  expect(invoke).toHaveBeenCalledWith('google:accounts:reconnect', 'profile');
});

it('refuses an account path that is not a sign-in id', async () => {
  const handlers = new Map<string, (event: unknown, ...args: unknown[]) => unknown>();
  const backend = vi.fn(async () => null);
  registerGoogleIpc({ ipc: { handle: (channel: string, handler: (event: unknown, ...args: unknown[]) => unknown) => { handlers.set(channel, handler); } } as never,
    backend: backend as unknown as GoogleMainHost['backend'] });
  expect(() => handlers.get('google:accounts:remove')?.({}, '../install')).toThrow('Unknown Google account.');
  await handlers.get('google:accounts:remove')?.({}, '0d6c6a54-5d2b-4b8e-9a51-1d7f5e0e2c11');
  expect(backend).toHaveBeenCalledWith('/api/google/accounts/0d6c6a54-5d2b-4b8e-9a51-1d7f5e0e2c11', { method: 'DELETE' });
});
