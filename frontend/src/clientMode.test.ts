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
import { afterEach, describe, expect, it, vi } from 'vitest';

const setPath = vi.fn();
vi.mock('electron', () => ({ app: { getPath: () => '/Users/me/Library/Application Support/Shifting', setPath } }));

type Listener = (...args: unknown[]) => unknown;

async function load(backend: string | undefined) {
  vi.resetModules();
  setPath.mockClear();
  if (backend === undefined) delete process.env.SHIFTING_CLIENT_BACKEND;
  else process.env.SHIFTING_CLIENT_BACKEND = backend;
  return import('./clientMode');
}

/** An ipcMain that keeps what was registered on it. */
function ipc(): { main: IpcMain; registered: Map<string, Listener> } {
  const registered = new Map<string, Listener>();
  const main = { handle: (channel: string, listener: Listener) => registered.set(channel, listener), on: (channel: string, listener: Listener) => registered.set(channel, listener) };
  return { main: main as unknown as IpcMain, registered };
}

describe('a window onto a Cloud host', () => {
  afterEach(() => { delete process.env.SHIFTING_CLIENT_BACKEND; delete process.env.SHIFTING_CLIENT_LINK; });

  it('keeps its own data folder and answers each call it can’t make with why', async () => {
    const mode = await load('http://127.0.0.1:51849');
    expect(mode.isClient).toBe(true);
    expect(mode.clientBackend).toBe('http://127.0.0.1:51849');
    expect(setPath).toHaveBeenCalledWith('userData', '/Users/me/Library/Application Support/Shifting/Cloud host');
    const { main, registered } = ipc();
    mode.guardClientCalls(main);
    main.handle('lid-closed:status', () => 'this Mac');
    main.handle('provider:signin:open', () => 'a terminal here');
    main.handle('prs:list', () => 'the host’s pull requests');
    main.on('terminal:write', () => 'typed here');
    expect(() => registered.get('lid-closed:status')?.()).toThrow('What happens when you close the lid stays in the Mac app.');
    expect(() => registered.get('provider:signin:open')?.()).toThrow('run shifting-host sign-in there');
    expect(registered.get('prs:list')?.()).toBe('the host’s pull requests');
    expect(registered.get('terminal:write')?.()).toBeUndefined();
  });

  it('is a client of your account with a link helper of its own: its own data folder, and its own Remote server', async () => {
    process.env.SHIFTING_CLIENT_LINK = '/Users/me/shifting-client-link';
    const mode = await load(undefined);
    expect([mode.isClient, mode.clientLink, mode.clientBackend, mode.clientHost]).toEqual([true, '/Users/me/shifting-client-link', null, null]);
    expect(setPath).toHaveBeenCalledWith('userData', '/Users/me/Library/Application Support/Shifting/Client');
    const { main, registered } = ipc();
    mode.guardClientCalls(main);
    main.handle('remote:status', () => 'its own server');
    main.handle('remote:open-host', () => 'a window');
    main.handle('companion:read', () => 'iPhone access');
    expect(registered.get('remote:status')?.()).toBe('its own server');
    expect(() => registered.get('remote:open-host')?.()).toThrow('A client opens onto its Cloud host by itself.');
    expect(() => registered.get('companion:read')?.()).toThrow('iPhone access stays in the Mac app.');
  });

  it('is the Mac app itself without a forwarder on this Mac, and changes nothing then', async () => {
    for (const backend of [undefined, 'http://example.com:51849', 'http://127.0.0.1:51849/elsewhere']) {
      const mode = await load(backend);
      expect(mode.isClient).toBe(false);
      expect(setPath).not.toHaveBeenCalled();
      const { main, registered } = ipc();
      mode.guardClientCalls(main);
      main.handle('lid-closed:status', () => 'this Mac');
      expect(registered.get('lid-closed:status')?.()).toBe('this Mac');
    }
  });
});
