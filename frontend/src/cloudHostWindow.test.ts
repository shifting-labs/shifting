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
import { EventEmitter } from 'node:events';
import type { spawn } from 'node:child_process';
import { describe, expect, it, vi } from 'vitest';
import { CloudHostWindows } from './cloudHostWindow';

vi.mock('electron', () => ({ app: { isPackaged: false, getAppPath: () => '/Users/me/shifting/frontend' } }));

const host = { deviceID: 'A3A3A3A3-0000-4000-8000-000000000001', name: 'Cloud host', server: 'shifting.example.com' };

/** Each start of the app, with its own exit and kill. */
function launcher() {
  const started: Array<{ command: string; args: string[]; env: Record<string, string | undefined>; child: EventEmitter & { kill: ReturnType<typeof vi.fn> } }> = [];
  const launch = vi.fn((command: string, args: readonly string[], options: { env: Record<string, string | undefined> }) => {
    const child = Object.assign(new EventEmitter(), { kill: vi.fn() });
    started.push({ command, args: [...args], env: options.env, child });
    return child;
  }) as unknown as typeof spawn;
  return { launch, started };
}

describe('a task host’s own window', () => {
  const helper = vi.fn(async () => ({ answers: [], computersOnline: [host.deviceID] }));

  it('starts this app again in client mode, at its own forwarder, and once more only to bring it forward', async () => {
    const { launch, started } = launcher();
    const windows = new CloudHostWindows(helper, launch);
    await windows.show(host);
    expect(started).toHaveLength(1);
    expect(started[0].command).toBe(process.execPath);
    expect(started[0].args).toEqual(['/Users/me/shifting/frontend']);
    const { SHIFTING_CLIENT_BACKEND: backend, SHIFTING_DESKTOP_SESSION_TOKEN: token, SHIFTING_CLIENT_NAME: name, SHIFTING_CLIENT_SERVER: server } = started[0].env;
    expect(backend).toMatch(/^http:\/\/127\.0\.0\.1:\d+$/);
    expect(token).toMatch(/^[0-9a-f]{64}$/);
    expect([name, server]).toEqual(['Cloud host', 'shifting.example.com']);
    // The forwarder answers the window's main side, by the session it was handed.
    expect((await fetch(`${backend}/agent/tasks`)).status).toBe(403);

    await windows.show({ ...host, deviceID: host.deviceID.toLowerCase() });
    expect(started).toHaveLength(2);
    expect(started[1].env.SHIFTING_CLIENT_BACKEND).toBe(backend);
    windows.close();
    expect(started[0].child.kill).toHaveBeenCalledOnce();
    await expect(fetch(`${backend}/hello`)).rejects.toThrow();
  });

  it('keeps one forwarder per host, which this Mac\u2019s status shares, after the window\u2019s process ends', async () => {
    const { launch, started } = launcher();
    const windows = new CloudHostWindows(helper, launch);
    const status = await windows.backend(host.deviceID);
    await windows.show(host);
    expect(started[0].env.SHIFTING_CLIENT_BACKEND).toBe(status.url);
    expect(started[0].env.SHIFTING_DESKTOP_SESSION_TOKEN).toBe(status.token);
    started[0].child.emit('exit', 0);
    expect((await fetch(`${status.url}/agent/tasks`)).status).toBe(403);
    await windows.show(host);
    expect(started).toHaveLength(2);
    expect(started[1].env.SHIFTING_CLIENT_BACKEND).toBe(status.url);
    windows.close();
    await expect(fetch(`${status.url}/hello`)).rejects.toThrow();
  });
});
