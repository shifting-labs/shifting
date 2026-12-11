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
import type { RemoteServerStatus } from '@shifting/remote/contracts';
import { AGAIN_MS, HostStatus } from './hostStatus';

const host = '22222222-2222-4222-8222-222222222222';
const connected = { state: 'connected', account: { devices: [{ deviceID: host, kind: 'host' }] } } as unknown as RemoteServerStatus;

it('tells the account’s task host this Mac’s status only while its phones use the server, when it changes and every few minutes', async () => {
  let flow: { server: boolean; chosenAt: number } | null = null;
  let status = { version: 1, repositories: [], tasks: [] as unknown[] };
  let now = 1_000;
  const send = vi.fn(async (_url: string, _init: RequestInit) => new Response(null, { status: 200 }));
  const call = vi.fn(async () => ({ url: 'http://127.0.0.1:9', token: 'window-token' }));
  const sender = new HostStatus({
    backend: async path => path === '/agent/companion/state' ? { enabled: true, flow } : status,
    serverStatus: async () => connected,
    call,
    now: () => now,
    send: send as unknown as typeof fetch,
  });

  await sender.tick();
  expect(send).not.toHaveBeenCalled();

  flow = { server: true, chosenAt: 5 };
  await sender.tick();
  expect(call).toHaveBeenCalledWith(host);
  expect(send).toHaveBeenCalledTimes(1);
  const [url, init] = send.mock.calls[0];
  expect(url).toBe('http://127.0.0.1:9/agent/companion/computers');
  expect(init.headers).toEqual({ 'Content-Type': 'application/json', 'X-Shifting-Session': 'window-token' });
  expect(JSON.parse(String(init.body))).toEqual(status);

  await sender.tick();
  expect(send).toHaveBeenCalledTimes(1);
  status = { ...status, tasks: [{ taskID: 't', workspaceID: 'w', title: 'Fix', state: 'OPEN', pullRequestNumber: 7 }] };
  await sender.tick();
  expect(send).toHaveBeenCalledTimes(2);
  now += AGAIN_MS;
  await sender.tick();
  expect(send).toHaveBeenCalledTimes(3);

  // A send the host didn't take goes again at the next look.
  send.mockResolvedValueOnce(new Response(null, { status: 503 }));
  now += AGAIN_MS;
  await sender.tick();
  await sender.tick();
  expect(send).toHaveBeenCalledTimes(5);
});
