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

import type { IpcMainInvokeEvent } from 'electron';
import { expect, it, vi } from 'vitest';
import { registerRemoteIpc, type RemoteMainHost } from './main';
import { createRemoteBridge } from './preload';

function connect() {
  const handlers = new Map<string, Parameters<RemoteMainHost['ipc']['handle']>[1]>();
  const helper = vi.fn<Parameters<RemoteMainHost['helper']>, ReturnType<RemoteMainHost['helper']>>(
    async () => ({ server: { host: 'shifting.example.com', state: 'connecting' } }));
  registerRemoteIpc({ ipc: { handle: (channel, handler) => { handlers.set(channel, handler); } }, helper });
  const bridge = createRemoteBridge({ invoke: async (channel, ...args: unknown[]) => {
    const handler = handlers.get(channel);
    if (!handler) throw new Error(`Unregistered Remote channel: ${channel}`);
    return handler({} as IpcMainInvokeEvent, ...args);
  } });
  return { bridge, helper };
}

it('passes each server operation to the helper as it expects', async () => {
  const { bridge, helper } = connect();
  expect(await bridge.getRemoteServer()).toEqual({ host: 'shifting.example.com', state: 'connecting' });
  expect(helper).toHaveBeenLastCalledWith('serverStatus', undefined);
  await bridge.setRemoteServer({ host: '10.0.4.20', fingerprint: '7F3A-91C2', setupCode: 'ABCD-EFGH-JKMN-PQRS', email: 'admin@example.com', name: 'Studio Mac' });
  expect(helper).toHaveBeenLastCalledWith('configureServer',
    { host: '10.0.4.20', fingerprint: '7F3A-91C2', setupCode: 'ABCD-EFGH-JKMN-PQRS', email: 'admin@example.com', name: 'Studio Mac' });
  await bridge.setRemoteServer({ host: 'shifting.example.com', email: 'jane@example.com', name: 'Jane’s MacBook Pro' });
  expect(helper).toHaveBeenLastCalledWith('configureServer', { host: 'shifting.example.com', email: 'jane@example.com', name: 'Jane’s MacBook Pro' });
  await bridge.setRemoteServer(null);
  expect(helper).toHaveBeenLastCalledWith('configureServer', {});
  await bridge.retryRemoteServer();
  expect(helper).toHaveBeenLastCalledWith('serverRetry', undefined);
  await bridge.decideRemoteServer('0F8FAD5B-D9CB-469F-A165-70867728950E', 'approve');
  expect(helper).toHaveBeenLastCalledWith('serverDecide', { macID: '0F8FAD5B-D9CB-469F-A165-70867728950E', choice: 'approve' });
  helper.mockResolvedValueOnce({});
  expect(await bridge.getRemoteServer()).toBeNull();
});

it('refuses anything else before it reaches the helper', async () => {
  const { bridge, helper } = connect();
  const join = { host: 'shifting.example.com', email: 'jane@example.com', name: 'Studio Mac' };
  for (const bad of [{ ...join, host: 'Shifting.Example.com' }, { ...join, host: 'a b' }, { ...join, email: 'jane' }, { ...join, name: ' ' },
    { ...join, name: 'Studio\nMac' }, { ...join, fingerprint: '7f3a-91c2' }, { ...join, setupCode: 'ABCD' }, { ...join, more: 1 }, 'shifting.example.com', []]) {
    await expect(bridge.setRemoteServer(bad as never), JSON.stringify(bad)).rejects.toThrow('Invalid Remote server request.');
  }
  await expect(bridge.decideRemoteServer('not-a-mac', 'approve')).rejects.toThrow('Invalid Remote server request.');
  await expect(bridge.decideRemoteServer('0F8FAD5B-D9CB-469F-A165-70867728950E', 'ban' as never)).rejects.toThrow('Invalid Remote server request.');
  expect(helper).not.toHaveBeenCalled();
});
