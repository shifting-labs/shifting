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
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { PassThrough } from 'node:stream';
import type { spawn } from 'node:child_process';
import { describe, expect, it, vi } from 'vitest';
import { ClientLink, linkKey } from './clientLink';

vi.mock('electron', () => ({ safeStorage: {} }));

const folder = () => fs.mkdtempSync(path.join(os.tmpdir(), 'shifting-client-'));

/** A key store that seals by reversing, so the stored bytes are never the key itself. */
const store = (available = true) => ({
  isEncryptionAvailable: () => available,
  getSelectedStorageBackend: () => 'gnome_libsecret',
  encryptString: (text: string) => Buffer.from([...text].reverse().join('')),
  decryptString: (data: Buffer) => [...data.toString()].reverse().join(''),
}) as unknown as Parameters<typeof linkKey>[1];

describe('the key that seals a client’s link keys', () => {
  it('is made once, kept only as the key store sealed it, and read back the same', () => {
    const file = path.join(folder(), 'link-key');
    const key = linkKey(file, store());
    expect(Buffer.from(key ?? '', 'base64')).toHaveLength(32);
    expect(fs.readFileSync(file).toString()).not.toBe(key);
    expect(fs.statSync(file).mode & 0o777).toBe(0o600);
    expect(linkKey(file, store())).toBe(key);
  });

  it('is none on a computer with no key store to keep it in', () => {
    const file = path.join(folder(), 'link-key');
    expect(linkKey(file, store(false))).toBeNull();
    expect(fs.existsSync(file)).toBe(false);
  });
});

describe('a client’s link', () => {
  it('starts its helper with its own folder and key, and calls the account’s Cloud host only while it’s in', async () => {
    const child = Object.assign(new EventEmitter(), { stdin: new PassThrough(), stdout: new PassThrough(), stderr: new PassThrough(), kill: vi.fn() });
    const launch = vi.fn(() => child) as unknown as typeof spawn;
    const place = path.join(folder(), 'link');
    const chat = vi.fn();
    const link = new ClientLink('/client-link', place, 'c2VhbGVk', chat, launch);
    expect(fs.statSync(place).mode & 0o777).toBe(0o700);
    const host = 'A3A3A3A3-0000-4000-8000-000000000001';
    // The helper answers each request as it comes: the status a test puts in, and the host on the server for the forwarder's look.
    const statuses: unknown[] = [];
    let held = '';
    child.stdin.on('data', (chunk: Buffer) => {
      const lines = (held + chunk.toString()).split('\n');
      held = lines.pop() ?? '';
      for (const line of lines) {
        const request = JSON.parse(line) as { id: string; operation: string };
        const reply = request.operation === 'serverStatus' ? { server: statuses.shift() } : { answers: [], computersOnline: [host] };
        child.stdout.write(JSON.stringify({ id: request.id, status: 'ok', ...reply }) + '\n');
      }
    });
    const answer = async (server: unknown) => {
      statuses.push(server);
      await link.request('serverStatus');
    };
    await answer({ host: 'shifting.example.com', state: 'waiting', joining: 'ask' });
    expect(link.forwarder.host).toBe('');
    await answer({ host: 'shifting.example.com', state: 'connected', account: { email: 'jane@example.com', admin: false, waiting: [],
      devices: [{ deviceID: host, name: 'Cloud host', kind: 'host', joinedAt: 1, thisDevice: false, online: true }] } });
    expect(link.forwarder.host).toBe(host);
    expect(launch).toHaveBeenCalledWith('/client-link', [], { stdio: 'pipe',
      env: expect.objectContaining({ SHIFTING_CLIENT_LINK_DIR: place, SHIFTING_CLIENT_LINK_KEY: 'c2VhbGVk' }) });
    child.stdout.write('{"version":1,"event":"chatChanged"}\n');
    expect(chat).toHaveBeenCalledOnce();
    // Removed, it calls no host.
    await answer({ host: 'shifting.example.com', state: 'removed', joining: null });
    expect(link.forwarder.host).toBe('');
    link.close();
    expect(child.kill).toHaveBeenCalled();
  });
});
