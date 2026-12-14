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
import { createCipheriv } from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { afterEach, beforeEach, expect, it } from 'vitest';
import { browserSecret, chromiumKey, decryptPassword, passwordSources, profileLogins, sourceOf } from './chromiumPasswords';

const SECRET = Buffer.from('a-test-keychain-secret');
const KEY = chromiumKey(SECRET);
let support = '';

function sealed(password: string, mark = 'v10'): Buffer {
  const cipher = createCipheriv('aes-128-cbc', KEY, Buffer.alloc(16, 0x20));
  return Buffer.concat([Buffer.from(mark), cipher.update(password, 'utf8'), cipher.final()]);
}

type Login = [origin: string, username: string, password: Buffer, never?: number, scheme?: number];
function database(file: string, logins: Login[]): void {
  fs.mkdirSync(path.dirname(file), { recursive: true });
  const db = new (process.getBuiltinModule('node:sqlite').DatabaseSync)(file);
  db.exec('CREATE TABLE logins (origin_url VARCHAR NOT NULL, username_value VARCHAR, password_value BLOB, blacklisted_by_user INTEGER NOT NULL, scheme INTEGER NOT NULL)');
  const insert = db.prepare('INSERT INTO logins VALUES (?, ?, ?, ?, ?)');
  for (const [origin, username, password, never = 0, scheme = 0] of logins) insert.run(origin, username, password, never, scheme);
  db.close();
}

function browser(folder: string, profiles: Record<string, string>): void {
  fs.mkdirSync(path.join(support, folder), { recursive: true });
  const cache = Object.fromEntries(Object.entries(profiles).map(([dir, name]) => [dir, { name }]));
  fs.writeFileSync(path.join(support, folder, 'Local State'), JSON.stringify({ profile: { info_cache: cache } }));
}

const leftovers = () => fs.readdirSync(os.tmpdir()).filter(name => name.startsWith('shifting-browser-copy-')).length;

beforeEach(() => {
  support = fs.mkdtempSync(path.join(os.tmpdir(), 'chromium-support-'));
  browser('Google/Chrome', { Default: 'Work', 'Profile 1': 'Personal', 'Profile 2': 'No passwords', 'Profile 3': 'Never saved' });
  database(path.join(support, 'Google/Chrome/Default/Login Data'), [
    ['https://github.com/login', 'dev@example.com', sealed('hunter2')],
    ['http://intranet.example.com/', 'dev', sealed('plain')],
    ['https://never.example.com/', '', Buffer.alloc(0), 1],
    ['https://wiki.example.com/', 'basic', sealed('realm'), 0, 1],
    ['https://ci.example.com/', 'bot', sealed('later', 'v11')],
    ['android://hash@com.example.app/', 'phone', sealed('app')],
  ]);
  database(path.join(support, 'Google/Chrome/Default/Login Data For Account'), [
    ['https://github.com/', 'dev@example.com', sealed('hunter2')],
    ['https://mail.example.com/', 'me@example.com', sealed('ünïcode ✓')],
  ]);
  database(path.join(support, 'Google/Chrome/Profile 1/Login Data'), [['https://shop.example.com/', 'buyer', sealed('cart')]]);
  database(path.join(support, 'Google/Chrome/Profile 1/Login Data For Account'), []);
  database(path.join(support, 'Google/Chrome/Profile 3/Login Data'), [['https://never.example.com/', '', Buffer.alloc(0), 1]]);
  browser('Arc/User Data', { Default: 'Person 1' });
  database(path.join(support, 'Arc/User Data/Default/Login Data'), [['https://arc.example.com/', 'me', sealed('arc')]]);
});

afterEach(() => fs.rmSync(support, { recursive: true, force: true }));

it('lists each browser profile with saved passwords, named as Settings shows it, and skips one with none', () => {
  expect(passwordSources(support)).toEqual([
    { id: 'chrome/Profile 1', name: 'Chrome · Personal', account: false },
    { id: 'chrome/Default', name: 'Chrome · Work', account: true },
    { id: 'arc/Default', name: 'Arc', account: false },
  ]);
  expect(sourceOf('chrome/Default', support)).toEqual({ name: 'Chrome · Work', service: 'Chrome Safe Storage', folder: path.join(support, 'Google/Chrome/Default') });
  for (const id of ['chrome/Profile 2', 'chrome/Profile 3', 'chrome/../Arc', 'safari/Default', 7]) expect(() => sourceOf(id, support)).toThrow('isn\'t on this Mac');
});

it('takes a profile\'s https sign-ins from both files, once each, without touching the browser\'s files', () => {
  const before = leftovers();
  const original = fs.readFileSync(path.join(support, 'Google/Chrome/Default/Login Data'));
  const found = profileLogins(path.join(support, 'Google/Chrome/Default'), KEY);
  expect(found.logins).toEqual([
    { origin: 'https://github.com', username: 'dev@example.com', password: 'hunter2' },
    { origin: 'https://mail.example.com', username: 'me@example.com', password: 'ünïcode ✓' },
  ]);
  expect([found.notHttps, found.unreadable]).toEqual([2, 1]);
  expect(fs.readFileSync(path.join(support, 'Google/Chrome/Default/Login Data')).equals(original)).toBe(true);
  expect(leftovers()).toBe(before);
});

it('reads only the v10 mark with the right key', () => {
  expect(decryptPassword(sealed('hunter2'), KEY)).toBe('hunter2');
  expect(decryptPassword(sealed('hunter2'), chromiumKey(Buffer.from('another secret')))).toBeNull();
  expect(decryptPassword(sealed('hunter2', 'v11'), KEY)).toBeNull();
  expect(decryptPassword(Buffer.alloc(0), KEY)).toBeNull();
});

it('gets the browser\'s key from the helper and says plainly why it couldn\'t', async () => {
  const helper = (exit: number, out = '') => {
    const file = path.join(support, `helper-${exit}`);
    fs.writeFileSync(file, `#!/bin/sh\n[ "$1" = "--browser-key" ] && [ "$2" = "Chrome Safe Storage" ] || exit 9\nprintf '%s' '${out}'\nexit ${exit}\n`, { mode: 0o755 });
    return file;
  };
  await expect(browserSecret(helper(0, 'abc'), 'Chrome Safe Storage', 'Chrome · Work')).resolves.toEqual(Buffer.from('abc'));
  await expect(browserSecret(helper(3), 'Chrome Safe Storage', 'Chrome · Work')).rejects.toThrow('macOS didn\'t let Shifting use Chrome\'s key');
  await expect(browserSecret(helper(2), 'Chrome Safe Storage', 'Chrome · Work')).rejects.toThrow('Chrome has no key in your Keychain');
  await expect(browserSecret(helper(5), 'Chrome Safe Storage', 'Chrome · Work')).rejects.toThrow('answers only Shifting itself');
  await expect(browserSecret(helper(0), 'Chrome Safe Storage', 'Chrome · Work')).rejects.toThrow('Shifting couldn\'t read Chrome\'s key');
});
