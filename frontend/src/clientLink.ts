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
import { safeStorage } from 'electron';
import { randomBytes } from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { Forwarder } from '@shifting/remote/main';
import type { RemoteServerStatus } from '@shifting/remote/contracts';
import { sessionToken } from './backendSession';
import { HelperClient, type HelperOperation, type HelperReply } from './companion/HelperClient';

type KeyStore = Pick<typeof safeStorage, 'isEncryptionAvailable' | 'getSelectedStorageBackend' | 'encryptString' | 'decryptString'>;

/**
 * The key that seals a client's link keys, made once and kept in this computer's key store, as the in-app browser keeps its
 * passwords: the Keychain on a Mac, the secret service on Linux. Null on a computer with no key store, where Electron would keep it
 * under a fixed key. One that no longer opens is an error, never a reason for new keys: those would make another device.
 */
export function linkKey(file: string, store: KeyStore = safeStorage): string | null {
  if (!store.isEncryptionAvailable() || process.platform === 'linux' && store.getSelectedStorageBackend() === 'basic_text') return null;
  if (fs.existsSync(file)) return store.decryptString(fs.readFileSync(file));
  const key = randomBytes(32).toString('base64');
  fs.mkdirSync(path.dirname(file), { recursive: true, mode: 0o700 });
  fs.writeFileSync(file, store.encryptString(key), { mode: 0o600 });
  return key;
}

/**
 * A client of your account: its own link helper, which keeps this computer's keys and its server, and the forwarder that answers
 * the app as its backend, onto the account's Cloud host. Every server status the helper gives points the forwarder at that host,
 * so the window reaches it once this computer is in, and nothing before.
 */
export class ClientLink {
  readonly forwarder: Forwarder;
  private readonly helper: HelperClient;

  constructor(executable: string, folder: string, key: string, onChatChange: () => void, launch?: ConstructorParameters<typeof HelperClient>[1]) {
    fs.mkdirSync(folder, { recursive: true, mode: 0o700 });
    this.helper = new HelperClient(executable, launch, undefined, undefined, { SHIFTING_CLIENT_LINK_DIR: folder, SHIFTING_CLIENT_LINK_KEY: key });
    // The app's own session, which main calls every backend with.
    this.forwarder = new Forwarder((operation, payload) => this.helper.request(operation, payload), '', sessionToken());
    this.helper.onCallsChange = () => this.forwarder.hint();
    this.helper.onChatChange = onChatChange;
  }

  async request(operation: HelperOperation, payload?: object): Promise<HelperReply> {
    const reply = await this.helper.request(operation, payload);
    if (reply.server !== undefined) {
      const status = reply.server as RemoteServerStatus | null;
      this.forwarder.host = (status?.state === 'connected' ? status.account?.devices.find(device => device.kind === 'host')?.deviceID : undefined) ?? '';
    }
    return reply;
  }

  close(): void {
    this.forwarder.close();
    this.helper.stop();
  }
}
