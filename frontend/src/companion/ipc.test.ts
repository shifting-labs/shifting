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
import type { BrowserWindow, IpcMain, IpcMainInvokeEvent } from 'electron';
import { expect, it, vi } from 'vitest';
import type { CompanionHost } from './CompanionHost';
import { registerCompanionIpc } from './ipc';

it('admits only the owned main frame and exposes no arbitrary native operation', () => {
  const handlers = new Map<string, (event: IpcMainInvokeEvent, ...args: unknown[]) => unknown>();
  const ipc = { handle: (name: string, handler: (event: IpcMainInvokeEvent, ...args: unknown[]) => unknown) => handlers.set(name, handler) } as Pick<IpcMain, 'handle'>;
  const mainFrame = {};
  const sender = { mainFrame };
  const owner = { webContents: sender, isDestroyed: () => false } as unknown as BrowserWindow;
  const host = { enable: vi.fn(), rename: vi.fn(), renamePhone: vi.fn() } as unknown as CompanionHost;
  registerCompanionIpc(ipc, () => owner, host);
  const handle = handlers.get('companion:enable');
  if (handle === undefined) throw new Error('Missing enable handler');
  expect(() => handle({ sender: {}, senderFrame: mainFrame } as IpcMainInvokeEvent, 'Office Mac')).toThrow('only');
  expect(() => handle({ sender, senderFrame: {} } as IpcMainInvokeEvent, 'Office Mac')).toThrow('only');
  handle({ sender, senderFrame: mainFrame } as IpcMainInvokeEvent, 'Office Mac');
  expect(host.enable).toHaveBeenCalledOnce();
  expect(host.enable).toHaveBeenCalledWith('Office Mac');
  handlers.get('companion:rename')?.({ sender, senderFrame: mainFrame } as IpcMainInvokeEvent, 'Studio Mac');
  expect(host.rename).toHaveBeenCalledWith('Studio Mac');
  handlers.get('companion:phone-rename')?.({ sender, senderFrame: mainFrame } as IpcMainInvokeEvent, 'grant', 'Work iPhone');
  expect(host.renamePhone).toHaveBeenCalledWith('grant', 'Work iPhone');
  expect([...handlers.keys()]).not.toContain('companion:request');
});
