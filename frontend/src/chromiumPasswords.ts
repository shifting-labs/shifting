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
import { execFile } from 'node:child_process';
import { createDecipheriv, pbkdf2Sync } from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import type { DatabaseSync } from 'node:sqlite';
import { chromeProfiles } from './chromeBookmarks';
import type { ImportedLogin } from './passwordCsv';
import type { PasswordSource } from './types';

/** The Chrome-family browsers whose saved passwords Shifting reads: their folder and the Keychain item that holds their key. */
const BROWSERS = [
  { id: 'chrome', name: 'Chrome', folder: 'Google/Chrome', service: 'Chrome Safe Storage' },
  { id: 'edge', name: 'Edge', folder: 'Microsoft Edge', service: 'Microsoft Edge Safe Storage' },
  { id: 'brave', name: 'Brave', folder: 'BraveSoftware/Brave-Browser', service: 'Brave Safe Storage' },
  { id: 'arc', name: 'Arc', folder: 'Arc/User Data', service: 'Arc Safe Storage' },
  { id: 'vivaldi', name: 'Vivaldi', folder: 'Vivaldi', service: 'Vivaldi Safe Storage' },
  { id: 'chromium', name: 'Chromium', folder: 'Chromium', service: 'Chromium Safe Storage' },
] as const;

const SUPPORT = path.join(os.homedir(), 'Library', 'Application Support');
// Vite rewrites a static `node:sqlite` import to a `sqlite` package that doesn't exist; Node hands its own module over directly.
const sqlite = () => process.getBuiltinModule('node:sqlite');
/** Passwords on this Mac only, and those saved to the browser's account, which it also keeps here. */
const FILES = ['Login Data', 'Login Data For Account'];
/** The user may take a while over macOS's password prompt. */
const KEY_WAIT_MS = 5 * 60_000;

type Row = { origin_url: string; username_value: string; password_value: Uint8Array; blacklisted_by_user: number; scheme: number };
export type BrowserLogins = { logins: ImportedLogin[]; notHttps: number; unreadable: number };

/** Reads another browser's database from a private copy, so the browser can stay open and its file is never touched. */
export function readCopy<T>(file: string, read: (database: DatabaseSync) => T, missing: T): T {
  if (!fs.existsSync(file)) return missing;
  const folder = fs.mkdtempSync(path.join(os.tmpdir(), 'shifting-browser-copy-'));
  try {
    const copy = path.join(folder, 'copy.db');
    fs.copyFileSync(file, copy);
    // A write the browser had under way is rolled back in the copy, as SQLite would on the original; Firefox keeps its newest
    // changes in the write-ahead log until it closes.
    for (const suffix of ['-journal', '-wal']) if (fs.existsSync(`${file}${suffix}`)) fs.copyFileSync(`${file}${suffix}`, `${copy}${suffix}`);
    const database = new (sqlite().DatabaseSync)(copy);
    try { return read(database); }
    finally { database.close(); }
  }
  finally { fs.rmSync(folder, { recursive: true, force: true }); }
}

function logins(file: string): Row[] {
  return readCopy(file, database => database.prepare('SELECT origin_url, username_value, password_value, blacklisted_by_user, scheme FROM logins').all() as Row[], []);
}

function saved(file: string): number {
  return readCopy(file, database => Number((database.prepare('SELECT count(*) AS count FROM logins WHERE blacklisted_by_user = 0 AND length(password_value) > 0')
    .get() as { count: number }).count), 0);
}

/** Every profile of these browsers on this Mac with saved passwords, named as Settings lists it. */
export function passwordSources(support = SUPPORT): PasswordSource[] {
  return BROWSERS.flatMap(browser => {
    const base = path.join(support, browser.folder);
    const profiles = chromeProfiles(base, 'Login Data');
    return profiles.flatMap(profile => {
      const [here, account] = FILES.map(file => {
        try { return saved(path.join(base, profile.dir, file)); }
        catch { return 0; }
      });
      if (here + account === 0) return [];
      return [{ id: `${browser.id}/${profile.dir}`, name: profiles.length === 1 ? browser.name : `${browser.name} · ${profile.name}`, account: account > 0 }];
    });
  });
}

/** The browser and profile folder a source names, or an error for one that isn't on this Mac. */
export function sourceOf(id: unknown, support = SUPPORT): { name: string; service: string; folder: string } {
  const source = passwordSources(support).find(each => each.id === id);
  const browser = source === undefined ? undefined : BROWSERS.find(each => source.id.startsWith(`${each.id}/`));
  if (source === undefined || browser === undefined) throw new Error('That browser profile isn\'t on this Mac.');
  return { name: source.name, service: browser.service, folder: path.join(support, browser.folder, source.id.slice(browser.id.length + 1)) };
}

/** Chromium's key on macOS: PBKDF2-SHA1 of the Keychain secret, salt "saltysalt", 1003 rounds, 16 bytes. */
export function chromiumKey(secret: Buffer): Buffer {
  return pbkdf2Sync(secret, 'saltysalt', 1003, 16, 'sha1');
}

/** A saved password, AES-128-CBC after the "v10" mark, with an IV of 16 spaces; null for any other mark or a wrong key. */
export function decryptPassword(value: Uint8Array, key: Buffer): string | null {
  const data = Buffer.from(value);
  if (data.subarray(0, 3).toString('latin1') !== 'v10') return null;
  try {
    const decipher = createDecipheriv('aes-128-cbc', key, Buffer.alloc(16, 0x20));
    return Buffer.concat([decipher.update(data.subarray(3)), decipher.final()]).toString('utf8');
  }
  catch { return null; }
}

/**
 * The https sign-ins of one profile, as the CSV import takes them: never "never save" entries or empty passwords, and the
 * account's copy of a sign-in already saved on this Mac only once.
 */
export function profileLogins(folder: string, key: Buffer): BrowserLogins {
  const found = new Map<string, ImportedLogin>();
  let notHttps = 0;
  let unreadable = 0;
  for (const row of FILES.flatMap(file => logins(path.join(folder, file)))) {
    if (row.blacklisted_by_user !== 0 || row.scheme !== 0 || row.password_value.length === 0) continue;
    let origin: string | null = null;
    try { origin = new URL(row.origin_url).protocol === 'https:' ? new URL(row.origin_url).origin : null; }
    catch { origin = null; }
    if (origin === null) { notHttps++; continue; }
    const password = decryptPassword(row.password_value, key);
    if (password === null || password === '') { unreadable++; continue; }
    const id = `${origin} ${row.username_value}`;
    if (!found.has(id)) found.set(id, { origin, username: row.username_value, password });
  }
  return { logins: [...found.values()], notHttps, unreadable };
}

/** The browser's Keychain secret, through Shifting Passwords, which macOS names when it asks the user. */
export function browserSecret(helper: string, service: string, name: string): Promise<Buffer> {
  const browser = name.split(' · ')[0];
  return new Promise((resolve, reject) => {
    execFile(helper, ['--browser-key', service], { encoding: 'buffer', timeout: KEY_WAIT_MS }, (error, stdout) => {
      if (error === null && stdout.length > 0) { resolve(stdout); return; }
      const code = error === null ? 1 : (error as { code?: unknown }).code;
      reject(new Error(code === 3 ? `macOS didn't let Shifting use ${browser}'s key, so nothing was imported.`
        : code === 2 ? `${browser} has no key in your Keychain, so its passwords can't be read here. Export a CSV from ${browser} instead.`
          : code === 5 ? 'Shifting\'s helper answers only Shifting itself, and this copy of Shifting isn\'t signed as one.'
          : `Shifting couldn't read ${browser}'s key, so nothing was imported.`));
    });
  });
}
