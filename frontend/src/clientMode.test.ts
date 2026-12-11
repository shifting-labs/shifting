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
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

let userData = '';
const setPath = vi.fn();
vi.mock('electron', () => ({ app: { getPath: () => userData, setPath, isPackaged: false } }));

type Listener = (...args: unknown[]) => unknown;

async function load(environment: { backend?: string; link?: string } = {}) {
  vi.resetModules();
  setPath.mockClear();
  delete process.env.SHIFTING_CLIENT_BACKEND;
  delete process.env.SHIFTING_CLIENT_LINK;
  if (environment.backend !== undefined) process.env.SHIFTING_CLIENT_BACKEND = environment.backend;
  if (environment.link !== undefined) process.env.SHIFTING_CLIENT_LINK = environment.link;
  return import('./clientMode');
}

/** An ipcMain that keeps what was registered on it. */
function ipc(): { main: IpcMain; registered: Map<string, Listener> } {
  const registered = new Map<string, Listener>();
  const main = { handle: (channel: string, listener: Listener) => registered.set(channel, listener), on: (channel: string, listener: Listener) => registered.set(channel, listener) };
  return { main: main as unknown as IpcMain, registered };
}

/** Which of these calls go through, and why the others don't. */
function calls(mode: Awaited<ReturnType<typeof load>>, channels: string[]): Record<string, unknown> {
  const { main, registered } = ipc();
  mode.guardClientCalls(main);
  for (const channel of channels) main.handle(channel, () => 'ran');
  return Object.fromEntries(channels.map(channel => {
    try { return [channel, registered.get(channel)?.()]; }
    catch (error) { return [channel, (error as Error).message]; }
  }));
}

describe('where this computer’s work runs', () => {
  beforeEach(() => { userData = fs.mkdtempSync(path.join(os.tmpdir(), 'shifting-work-')); });
  afterEach(() => { delete process.env.SHIFTING_CLIENT_BACKEND; delete process.env.SHIFTING_CLIENT_LINK; });

  it('waits for its person’s choice on a first start, and runs on this Mac for an install from before there was one', async () => {
    const first = await load();
    expect([first.workRuns, first.firstStart, first.isClient]).toEqual([null, true, false]);
    expect(setPath).not.toHaveBeenCalled();
    fs.writeFileSync(path.join(userData, 'Local State'), '{}');
    const before = await load();
    expect([before.workRuns, before.firstStart, before.isClient]).toEqual(['mac', false, false]);
    expect(setPath).not.toHaveBeenCalled();
  });

  it('keeps the choice for the next start, only its person reading it', async () => {
    const mode = await load();
    mode.chooseWork('host');
    expect(fs.statSync(mode.workFile).mode & 0o777).toBe(0o600);
    const next = await load({ link: '/Users/me/shifting-client-link' });
    expect([next.workRuns, next.firstStart, next.isClient, next.clientLink]).toEqual(['host', false, true, '/Users/me/shifting-client-link']);
    next.chooseWork('mac');
    expect((await load()).workRuns).toBe('mac');
  });

  it('on a Cloud host, is a client with its own data folder and Remote server, which still keeps itself up to date', async () => {
    fs.writeFileSync(path.join(userData, 'work.json'), JSON.stringify({ where: 'host' }));
    const mode = await load({ link: '/Users/me/shifting-client-link' });
    expect(setPath).toHaveBeenCalledWith('userData', path.join(userData, 'Client'));
    expect(calls(mode, ['remote:status', 'remote:open-host', 'app:update-check', 'work:choose', 'companion:read', 'lid-closed:status', 'parts:fetch', 'prs:list'])).toEqual({
      'remote:status': 'ran', 'remote:open-host': 'A client opens onto its Cloud host by itself.', 'app:update-check': 'ran', 'work:choose': 'ran',
      'companion:read': 'iPhone access is for work on this Mac: your iPhone reaches your Cloud host itself.',
      'lid-closed:status': 'What happens when you close the lid matters only for work on this Mac.',
      'parts:fetch': 'Parts are for work on this Mac: your Cloud host has its own.', 'prs:list': 'ran',
    });
  });

  it('in a window the Mac app opens onto its host, keeps its own data and leaves the server, updates and the choice to the Mac app', async () => {
    fs.writeFileSync(path.join(userData, 'work.json'), JSON.stringify({ where: 'mac' }));
    const mode = await load({ backend: 'http://127.0.0.1:51849' });
    expect([mode.clientBackend, mode.workRuns, mode.firstStart, mode.isClient, mode.clientLink]).toEqual(['http://127.0.0.1:51849', null, false, true, null]);
    expect(setPath).toHaveBeenCalledWith('userData', path.join(userData, 'Cloud host'));
    expect(calls(mode, ['remote:status', 'app:update-check', 'work:choose', 'provider:signin:open', 'terminal:write', 'prs:list'])).toEqual({
      'remote:status': 'The Remote server stays in the Mac app.', 'app:update-check': 'The Mac app keeps itself up to date.',
      'work:choose': 'Where work runs is for the Mac app to choose.', 'provider:signin:open': 'Agents sign in on the Cloud host: run shifting-host sign-in there.',
      'terminal:write': 'The editor and the terminal aren’t in a window onto the Cloud host.', 'prs:list': 'ran',
    });
  });

  it('on Linux, works with your Cloud host from the first start, with no choice to make', async () => {
    const platform = Object.getOwnPropertyDescriptor(process, 'platform');
    Object.defineProperty(process, 'platform', { configurable: true, value: 'linux' });
    try {
      const mode = await load({ link: '/opt/shifting-client-link' });
      expect([mode.workRuns, mode.firstStart, mode.isClient, mode.clientLink]).toEqual(['host', false, true, '/opt/shifting-client-link']);
      expect(setPath).toHaveBeenCalledWith('userData', path.join(userData, 'Client'));
    } finally {
      if (platform) Object.defineProperty(process, 'platform', platform);
    }
  });

  it('on this Mac, or with a forwarder that isn’t on this Mac, is the Mac app itself and changes nothing', async () => {
    fs.writeFileSync(path.join(userData, 'work.json'), JSON.stringify({ where: 'mac' }));
    for (const backend of [undefined, 'http://example.com:51849', 'http://127.0.0.1:51849/elsewhere']) {
      const mode = await load(backend === undefined ? {} : { backend });
      expect([mode.isClient, mode.workRuns]).toEqual([false, 'mac']);
      expect(setPath).not.toHaveBeenCalled();
      expect(calls(mode, ['lid-closed:status', 'remote:status'])).toEqual({ 'lid-closed:status': 'ran', 'remote:status': 'ran' });
    }
  });
});
