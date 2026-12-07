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
import { EMAIL, FINGERPRINT, HOST, MAC_NAME, SETUP_CODE, type RemoteServerJoin, type RemoteServerStatus } from './contracts';

export type RemoteOperation = 'configureServer' | 'serverStatus' | 'serverRetry' | 'serverDecide';
export type RemoteMainHost = {
  ipc: Pick<IpcMain, 'handle'>;
  /** One operation on this Mac's iPhone connection helper, which keeps the server connection. */
  helper: (operation: RemoteOperation, payload?: object) => Promise<{ server?: unknown }>;
};

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const invalid = () => new Error('Invalid Remote server request.');
const text = (value: unknown, pattern: RegExp, most: number) => typeof value === 'string' && value.length <= most && pattern.test(value);

/** Only what the page may ask the helper for, field by field; the helper checks it again. */
function checkedJoin(value: unknown): RemoteServerJoin | null {
  if (value === null) return null;
  if (typeof value !== 'object' || Array.isArray(value)) throw invalid();
  const join = value as Record<string, unknown>;
  const { host, fingerprint, setupCode, email, name } = join;
  if (Object.keys(join).some(key => !['host', 'fingerprint', 'setupCode', 'email', 'name'].includes(key))
    || !text(host, HOST, 253) || !text(email, EMAIL, 254) || !text(name, MAC_NAME, 256) || (name as string).trim() === ''
    || fingerprint !== undefined && !text(fingerprint, FINGERPRINT, 9) || setupCode !== undefined && !text(setupCode, SETUP_CODE, 19)) throw invalid();
  return { host: host as string, email: email as string, name: name as string,
    ...(fingerprint === undefined ? {} : { fingerprint: fingerprint as string }), ...(setupCode === undefined ? {} : { setupCode: setupCode as string }) };
}

export function registerRemoteIpc({ ipc, helper }: RemoteMainHost): void {
  const status = async (operation: RemoteOperation, payload?: object) => ((await helper(operation, payload)).server ?? null) as RemoteServerStatus | null;
  ipc.handle('remote:status', () => status('serverStatus'));
  ipc.handle('remote:set', (_event, join: unknown) => status('configureServer', checkedJoin(join) ?? {}));
  ipc.handle('remote:retry', () => status('serverRetry'));
  ipc.handle('remote:decide', (_event, macID: unknown, choice: unknown) => {
    if (!text(macID, UUID, 36) || !['approve', 'decline', 'remove'].includes(String(choice))) throw invalid();
    return status('serverDecide', { macID, choice });
  });
}
