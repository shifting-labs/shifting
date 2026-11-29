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
import type { BrowserWindow, IpcMain } from 'electron';
import type { CompanionHost } from './CompanionHost';

export function registerCompanionIpc(ipc: Pick<IpcMain, 'handle'>, window: () => BrowserWindow | null, host: CompanionHost): void {
  const operations: Record<string, (...args: unknown[]) => unknown> = {
    read: () => host.read(), check: () => host.check(), enable: name => host.enable(name), rename: name => host.rename(name), disable: () => host.disable(),
    'pairing-create': () => host.invite(), 'pairing-approve': (invitation, claim) => host.approve(invitation, claim), 'pairing-revoke': grant => host.revoke(grant),
    'phone-rename': (grant, name) => host.renamePhone(grant, name),
  };
  for (const [operation, run] of Object.entries(operations)) {
    ipc.handle(`companion:${operation}`, (event, ...args: unknown[]) => {
      const owner = window();
      if (!owner || owner.isDestroyed() || event.sender !== owner.webContents || event.senderFrame !== owner.webContents.mainFrame) {
        throw new Error('iPhone access can only be changed from Shifting.');
      }
      return run(...args);
    });
  }
}
