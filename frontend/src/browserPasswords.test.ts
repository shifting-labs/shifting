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
import { createHash } from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';

vi.mock('electron', () => ({ safeStorage: {} }));
import { BrowserPasswords, weakPassword, type Cipher } from './browserPasswords';

// Reverses the text, so a test can see a stored password is not the plain one.
const cipher: Cipher = { available: () => true, encrypt: text => `enc:${[...text].reverse().join('')}`, decrypt: data => [...data.slice(4)].reverse().join('') };
let file: string;
beforeEach(() => { file = path.join(fs.mkdtempSync(path.join(os.tmpdir(), 'shifting-passwords-')), 'passwords.json'); });
afterEach(() => { fs.rmSync(path.dirname(file), { recursive: true, force: true }); });

it('saves https sign-ins encrypted, compares a new sign-in with them, and updates a changed password', () => {
  const passwords = new BrowserPasswords(() => file, cipher);
  passwords.save('https://wiki.example.com/login', 'dev@example.com', 'first');
  expect(fs.readFileSync(file, 'utf8')).not.toContain('first');
  expect(fs.statSync(file).mode & 0o777).toBe(0o600);
  expect(passwords.match('https://wiki.example.com', 'dev@example.com', 'first')).toBe('same');
  expect(passwords.match('https://wiki.example.com', 'dev@example.com', 'second')).toBe('changed');
  expect(passwords.match('https://wiki.example.com', 'other', 'first')).toBe('new');
  passwords.save('https://wiki.example.com', 'dev@example.com', 'second');
  const [login] = passwords.list();
  expect(passwords.list()).toHaveLength(1);
  expect(new BrowserPasswords(() => file, cipher).password(login.id)).toBe('second');
  expect(login).not.toHaveProperty('password');
  expect(() => passwords.save('http://intranet.example.com', 'dev', 'x')).toThrow('Passwords are kept only for https sites.');
  expect(() => new BrowserPasswords(() => file, { ...cipher, available: () => false }).save('https://a.example.com', 'dev', 'x')).toThrow('Keychain');
});

it('edits, removes, remembers sites never to save, and imports without duplicates', () => {
  const passwords = new BrowserPasswords(() => file, cipher);
  passwords.save('https://a.example.com', 'one', 'p1');
  passwords.save('https://a.example.com', 'two', 'p2');
  const [one, two] = passwords.list();
  expect(() => passwords.edit(two.id, 'one', '')).toThrow('This site already has a sign-in with that name.');
  passwords.edit(two.id, 'three', '');
  expect(passwords.password(two.id)).toBe('p2');
  passwords.remove(one.id);
  expect(passwords.forOrigin('https://a.example.com').map(login => login.username)).toEqual(['three']);
  passwords.setNever('https://b.example.com/x', true);
  expect([passwords.isNever('https://b.example.com'), passwords.never()]).toEqual([true, ['https://b.example.com']]);
  passwords.save('https://b.example.com', 'dev', 'p');
  expect(passwords.isNever('https://b.example.com')).toBe(false);
  expect(passwords.import([{ origin: 'https://a.example.com', username: 'three', password: 'x' }, { origin: 'https://c.example.com', username: 'dev', password: 'c' },
    { origin: 'https://c.example.com', username: 'dev', password: 'again' }])).toEqual({ added: 1, skipped: 2 });
  passwords.setOffers(false);
  expect(new BrowserPasswords(() => file, cipher).offers()).toBe(false);
  expect(() => passwords.remove(one.id)).toThrow('This sign-in is no longer saved.');
});

it('finds a password sent to another site among the saved ones, most recently used first', () => {
  const passwords = new BrowserPasswords(() => file, cipher);
  vi.useFakeTimers();
  try {
    vi.setSystemTime(new Date('2026-12-01T00:00:00Z'));
    passwords.save('https://github.com', 'dev', 'correct horse');
    vi.setSystemTime(new Date('2026-12-02T00:00:00Z'));
    passwords.save('https://wiki.example.com', 'dev', 'correct horse');
    passwords.save('https://short.example.com', 'dev', 'seven77');
  }
  finally { vi.useRealTimers(); }
  expect(passwords.reusedOn('https://github-login.example', 'correct horse')).toEqual(['https://wiki.example.com', 'https://github.com']);
  passwords.used(passwords.list().find(login => login.origin === 'https://github.com')?.id ?? '');
  expect(passwords.reusedOn('http://github-login.example', 'correct horse')).toEqual(['https://github.com', 'https://wiki.example.com']);
  // The same site, a host inside it or around it, and another password are no reuse; a password under 8 characters isn't checked.
  expect(passwords.reusedOn('https://www.github.com', 'correct horse')).toEqual(['https://wiki.example.com']);
  expect(passwords.reusedOn('https://gist.github.com', 'correct horse')).toEqual(['https://wiki.example.com']);
  expect(passwords.reusedOn('https://example.com', 'correct horse')).toEqual(['https://github.com']);
  expect(passwords.reusedOn('https://github-login.example', 'another one')).toEqual([]);
  expect(passwords.reusedOn('https://github-login.example', 'seven77')).toEqual([]);
  passwords.trust('https://github-login.example');
  expect(new BrowserPasswords(() => file, cipher).reusedOn('https://github-login.example', 'correct horse')).toEqual([]);
  expect(new BrowserPasswords(() => file, { ...cipher, available: () => false }).reusedOn('https://other.example', 'correct horse')).toEqual([]);
});

it('calls a password weak when short, or not long enough for one kind of character', () => {
  for (const weak of ['', 'Tr0ub4dor', 'abcdefghijklmno', 'ABCDEFGHIJKLMNO', '123456789012345']) expect(weakPassword(weak), weak).toBe(true);
  for (const strong of ['Tr0ub4dor&3', 'correct horse', 'abcdefghijklmnop', '1234567890123456', 'pässwörd-äöü']) expect(weakPassword(strong), strong).toBe(false);
});

it('marks reused and weak passwords across sites, not within one, and remembers allowed sites until removed', () => {
  const passwords = new BrowserPasswords(() => file, cipher);
  passwords.save('https://github.com', 'dev', 'correct horse');
  passwords.save('https://accounts.github.com', 'dev', 'correct horse');
  passwords.save('https://wiki.example.com', 'dev', 'correct horse');
  passwords.save('https://jira.example.org', 'dev', 'short');
  passwords.save('https://mail.example.net', 'dev', 'another long one');
  const id = (origin: string) => passwords.list().find(login => login.origin === origin)?.id ?? '';
  const { marks, leaksCheckedAt } = passwords.checkUp();
  expect(leaksCheckedAt).toBeNull();
  expect(marks[id('https://github.com')]).toEqual({ reusedOn: 2, weak: false, leaked: false });
  expect(marks[id('https://accounts.github.com')]).toEqual({ reusedOn: 2, weak: false, leaked: false });
  expect(marks[id('https://wiki.example.com')]).toEqual({ reusedOn: 2, weak: false, leaked: false });
  expect(marks[id('https://jira.example.org')]).toEqual({ reusedOn: 0, weak: true, leaked: false });
  expect(marks[id('https://mail.example.net')]).toEqual({ reusedOn: 0, weak: false, leaked: false });
  passwords.edit(id('https://wiki.example.com'), 'dev', 'a new long password');
  expect(passwords.checkUp().marks[id('https://github.com')].reusedOn).toBe(0);
  passwords.trust('https://github-login.example');
  expect(new BrowserPasswords(() => file, cipher).trustedSites()).toEqual(['https://github-login.example']);
  passwords.untrust('https://github-login.example');
  expect(passwords.trustedSites()).toEqual([]);
});

it('marks leaked passwords from one lookup per hash prefix, ignores padding, and changes nothing when the lookup fails', async () => {
  const passwords = new BrowserPasswords(() => file, cipher);
  passwords.save('https://github.com', 'dev', 'Password123!');
  passwords.save('https://wiki.example.com', 'dev', 'Password123!');
  passwords.save('https://mail.example.net', 'dev', 'a long unique one');
  const hash = (password: string) => createHash('sha1').update(password).digest('hex').toUpperCase();
  const [leaked, padded] = [hash('Password123!'), hash('a long unique one')];
  const asked: string[] = [];
  const lookup = async (prefix: string) => {
    asked.push(prefix);
    return [prefix === leaked.slice(0, 5) ? `${leaked.slice(5)}:42` : '0000000000000000000000000000000000A:3',
      prefix === padded.slice(0, 5) ? `${padded.slice(5)}:0` : ''].join('\r\n');
  };
  const id = (origin: string) => passwords.list().find(login => login.origin === origin)?.id ?? '';
  const result = await passwords.checkLeaks(lookup);
  expect(asked.sort()).toEqual([leaked.slice(0, 5), padded.slice(0, 5)].sort());
  expect(result.marks[id('https://github.com')].leaked).toBe(true);
  expect(result.marks[id('https://wiki.example.com')].leaked).toBe(true);
  expect(result.marks[id('https://mail.example.net')].leaked).toBe(false);
  expect(result.leaksCheckedAt).not.toBeNull();
  expect(JSON.stringify(fs.readFileSync(file, 'utf8'))).not.toContain(leaked);
  await expect(passwords.checkLeaks(async () => { throw new Error('offline'); })).rejects.toThrow('Couldn\'t reach Have I Been Pwned');
  expect(new BrowserPasswords(() => file, cipher).checkUp()).toEqual(result);
  passwords.edit(id('https://github.com'), 'dev', 'a brand new password');
  expect(passwords.checkUp().marks[id('https://github.com')].leaked).toBe(false);
  // A password changed while the check runs keeps its own mark.
  const slow = passwords.checkLeaks(async prefix => { passwords.edit(id('https://wiki.example.com'), 'dev', 'changed meanwhile'); return lookup(prefix); });
  expect((await slow).marks[id('https://wiki.example.com')].leaked).toBe(false);
});
