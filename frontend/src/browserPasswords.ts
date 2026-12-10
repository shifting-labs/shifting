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
import { createHash, randomUUID } from 'node:crypto';
import fs from 'node:fs';
import { net, safeStorage } from 'electron';
import type { ImportedLogin } from './passwordCsv';
import { writePrivateJson } from './privateFile';
import type { PasswordCheckUp, SavedLogin } from './types';

export type { SavedLogin };

/** Encrypts each password apart; in the app, with the key Electron keeps in the macOS Keychain. */
export type Cipher = { available(): boolean; encrypt(text: string): string; decrypt(data: string): string };

export const keychainCipher: Cipher = {
  available: () => safeStorage.isEncryptionAvailable(),
  encrypt: text => safeStorage.encryptString(text).toString('base64'),
  decrypt: data => safeStorage.decryptString(Buffer.from(data, 'base64')),
};

/** `leaked`: the last leak check found this password; a new password drops it. */
type Stored = SavedLogin & { password: string; leaked?: boolean };
type Saved = { offer: boolean; logins: Stored[]; never: string[]; trusted: string[]; leaksCheckedAt: string | null };

/** A sign-in compared with the saved ones for its site: the same, a new password for a saved name, or new. */
export type Match = 'same' | 'changed' | 'new';

function httpsOrigin(value: unknown): string {
  try {
    const url = new URL(String(value));
    if (url.protocol === 'https:') return url.origin;
  }
  catch { /* Not an address. */ }
  throw new Error('Passwords are kept only for https sites.');
}

/** One site, by host, with a host inside the other counting as the same: accounts.github.com is github.com. */
function sameSite(left: string, right: string): boolean {
  const [a, b] = [left, right].map(origin => new URL(origin).hostname.replace(/^www\./, ''));
  return a === b || a.endsWith(`.${b}`) || b.endsWith(`.${a}`);
}

/**
 * Under 10 characters, or under 16 of only one kind: lower-case letters, capitals or digits. No word list: a common password
 * shows up as leaked instead, since it is in breach data.
 */
export function weakPassword(password: string): boolean {
  const length = [...password].length;
  return length < 10 || (length < 16 && /^(?:[a-z]+|[A-Z]+|\d+)$/.test(password));
}

/** The known-breached password hashes that start with a 5-character SHA-1 prefix, as `SUFFIX:COUNT` lines. */
export type LeakLookup = (prefix: string) => Promise<string>;

/**
 * Have I Been Pwned's Pwned Passwords range service. Only the prefix leaves the Mac; padding hides the answer's real size, and
 * its made-up entries have a count of 0.
 */
export const pwnedPasswords: LeakLookup = async prefix => {
  const response = await net.fetch(`https://api.pwnedpasswords.com/range/${prefix}`,
    { headers: { 'Add-Padding': 'true', 'User-Agent': 'Shifting' }, signal: AbortSignal.timeout(10_000) });
  if (!response.ok) throw new Error(`Have I Been Pwned answered ${response.status}`);
  return response.text();
};

const LEAK_LOOKUPS_AT_ONCE = 4;

/** Sign-ins saved in Shifting, shared by every space. Passwords leave this store only for Touch ID-approved uses. */
export class BrowserPasswords {
  private saved: Saved | null = null;

  constructor(private readonly file: () => string, private readonly cipher: Cipher = keychainCipher) {}

  list(): SavedLogin[] {
    return this.read().logins.map(({ password: _, leaked: __, ...login }) => login)
      .sort((left, right) => left.origin.localeCompare(right.origin) || left.username.localeCompare(right.username));
  }

  forOrigin(origin: string): SavedLogin[] {
    return this.list().filter(login => login.origin === origin);
  }

  match(origin: string, username: string, password: string): Match {
    const login = this.read().logins.find(saved => saved.origin === origin && saved.username === username);
    if (!login) return 'new';
    return this.cipher.decrypt(login.password) === password ? 'same' : 'changed';
  }

  /**
   * The saved sites, other than this one, whose password was just sent here; the most recently used first. Shorter passwords
   * are too common to mean anything, as Chrome also judges.
   */
  reusedOn(origin: string, password: string): string[] {
    if (password.length < 8 || this.read().trusted.includes(origin) || !this.cipher.available()) return [];
    const logins = this.read().logins.filter(login => !sameSite(login.origin, origin) && this.cipher.decrypt(login.password) === password)
      .sort((left, right) => (right.usedAt ?? right.savedAt).localeCompare(left.usedAt ?? left.savedAt));
    return [...new Set(logins.map(login => login.origin))];
  }

  /**
   * Each sign-in's marks: how many sites share its password (0 when none other does), weak, and leaked as the last leak check
   * found. Passwords are compared here in main; only the marks leave.
   */
  checkUp(): PasswordCheckUp {
    const { logins, leaksCheckedAt } = this.read();
    const passwords = this.cipher.available() ? logins.map(login => this.cipher.decrypt(login.password)) : null;
    const marks: PasswordCheckUp['marks'] = {};
    logins.forEach((login, index) => {
      const password = passwords?.[index];
      const sites = [login.origin];
      logins.forEach((other, at) => {
        if (password !== undefined && passwords?.[at] === password && !sites.some(site => sameSite(site, other.origin))) sites.push(other.origin);
      });
      marks[login.id] = { reusedOn: sites.length > 1 ? sites.length : 0, weak: password !== undefined && weakPassword(password), leaked: login.leaked === true };
    });
    return { marks, leaksCheckedAt };
  }

  /**
   * Marks the sign-ins whose password is in known breach data, asking once per hash prefix. A failure changes nothing. A
   * password changed while the check runs keeps its own mark.
   */
  async checkLeaks(lookup: LeakLookup): Promise<PasswordCheckUp> {
    if (!this.cipher.available()) throw new Error('macOS Keychain encryption is unavailable, so passwords can\'t be checked.');
    const checked = new Map(this.read().logins.map(login => [login.id, {
      stored: login.password, hash: createHash('sha1').update(this.cipher.decrypt(login.password)).digest('hex').toUpperCase(),
    }]));
    const prefixes = [...new Set([...checked.values()].map(({ hash }) => hash.slice(0, 5)))];
    const found = new Set<string>();
    try {
      for (let at = 0; at < prefixes.length; at += LEAK_LOOKUPS_AT_ONCE) {
        await Promise.all(prefixes.slice(at, at + LEAK_LOOKUPS_AT_ONCE).map(async prefix => {
          for (const line of (await lookup(prefix)).split('\n')) {
            const [suffix, count] = line.trim().split(':');
            if (suffix && Number(count) > 0) found.add(prefix + suffix.toUpperCase());
          }
        }));
      }
    }
    catch (error) {
      console.warn('Password leak check failed', error);
      throw new Error('Couldn\'t reach Have I Been Pwned, so nothing changed.');
    }
    const logins = this.read().logins.map(login => {
      const check = checked.get(login.id);
      return check && check.stored === login.password ? { ...login, leaked: found.has(check.hash) } : login;
    });
    this.write({ ...this.read(), logins, leaksCheckedAt: new Date().toISOString() });
    return this.checkUp();
  }

  trustedSites(): string[] {
    return [...this.read().trusted].sort();
  }

  /** A site the user says may have a password saved for another one. */
  trust(origin: string): void {
    if (!this.read().trusted.includes(origin)) this.write({ ...this.read(), trusted: [...this.read().trusted, origin] });
  }

  untrust(origin: unknown): void {
    this.write({ ...this.read(), trusted: this.read().trusted.filter(other => other !== origin) });
  }

  /** Saves a new sign-in, or a new password for a saved name. */
  save(origin: unknown, username: unknown, password: unknown): void {
    const site = httpsOrigin(origin);
    if (typeof username !== 'string' || typeof password !== 'string' || !password) throw new Error('A sign-in needs a password.');
    if (!this.cipher.available()) throw new Error('macOS Keychain encryption is unavailable, so the password was not saved.');
    const now = new Date().toISOString();
    const existing = this.read().logins.find(login => login.origin === site && login.username === username);
    const login: Stored = { id: existing?.id ?? randomUUID(), origin: site, username, password: this.cipher.encrypt(password), savedAt: now, usedAt: existing?.usedAt ?? null };
    this.write({ ...this.read(), logins: [...this.read().logins.filter(other => other !== existing), login], never: this.read().never.filter(other => other !== site) });
  }

  password(id: string): string {
    return this.cipher.decrypt(this.require(id).password);
  }

  /** Changes a saved name or password; an empty password keeps the old one. */
  edit(id: unknown, username: unknown, password: unknown): void {
    const login = this.require(id);
    if (typeof username !== 'string' || typeof password !== 'string') throw new Error('Invalid sign-in.');
    if (this.read().logins.some(other => other !== login && other.origin === login.origin && other.username === username)) {
      throw new Error('This site already has a sign-in with that name.');
    }
    const updated: Stored = { ...login, username, ...(password ? { password: this.cipher.encrypt(password), leaked: false } : {}) };
    this.write({ ...this.read(), logins: this.read().logins.map(other => other === login ? updated : other) });
  }

  used(id: string): void {
    const login = this.require(id);
    this.write({ ...this.read(), logins: this.read().logins.map(other => other === login ? { ...login, usedAt: new Date().toISOString() } : other) });
  }

  remove(id: unknown): void {
    const login = this.require(id);
    this.write({ ...this.read(), logins: this.read().logins.filter(other => other !== login) });
  }

  offers(): boolean {
    return this.read().offer;
  }

  setOffers(offer: unknown): void {
    if (typeof offer !== 'boolean') throw new Error('Invalid choice.');
    this.write({ ...this.read(), offer });
  }

  never(): string[] {
    return [...this.read().never].sort();
  }

  isNever(origin: string): boolean {
    return this.read().never.includes(origin);
  }

  setNever(origin: unknown, never: boolean): void {
    const site = httpsOrigin(origin);
    const others = this.read().never.filter(other => other !== site);
    this.write({ ...this.read(), never: never ? [...others, site] : others });
  }

  /** Adds sign-ins from an export; one already saved under the same site and name is skipped. */
  import(logins: ImportedLogin[]): { added: number; skipped: number } {
    if (!this.cipher.available()) throw new Error('macOS Keychain encryption is unavailable, so nothing was imported.');
    const now = new Date().toISOString();
    const known = new Set(this.read().logins.map(login => `${login.origin} ${login.username}`));
    const added: Stored[] = [];
    for (const login of logins) {
      const key = `${login.origin} ${login.username}`;
      if (known.has(key)) continue;
      known.add(key);
      added.push({ id: randomUUID(), origin: login.origin, username: login.username, password: this.cipher.encrypt(login.password), savedAt: now, usedAt: null });
    }
    this.write({ ...this.read(), logins: [...this.read().logins, ...added] });
    return { added: added.length, skipped: logins.length - added.length };
  }

  private require(id: unknown): Stored {
    const login = this.read().logins.find(saved => saved.id === id);
    if (!login) throw new Error('This sign-in is no longer saved.');
    return login;
  }

  private read(): Saved {
    if (this.saved) return this.saved;
    try {
      const value = JSON.parse(fs.readFileSync(this.file(), 'utf8')) as Record<string, unknown>;
      const logins = (Array.isArray(value.logins) ? value.logins : []).flatMap((item: unknown) => {
        const login = item && typeof item === 'object' ? item as Record<string, unknown> : {};
        const { id, origin, username, password, savedAt, usedAt, leaked } = login;
        if (typeof id !== 'string' || typeof origin !== 'string' || typeof username !== 'string' || typeof password !== 'string' || typeof savedAt !== 'string') return [];
        return [{ id, origin, username, password, savedAt, usedAt: typeof usedAt === 'string' ? usedAt : null, leaked: leaked === true }];
      });
      const never = (Array.isArray(value.never) ? value.never : []).filter((origin: unknown): origin is string => typeof origin === 'string');
      const trusted = (Array.isArray(value.trusted) ? value.trusted : []).filter((origin: unknown): origin is string => typeof origin === 'string');
      this.saved = { offer: value.offer !== false, logins, never, trusted, leaksCheckedAt: typeof value.leaksCheckedAt === 'string' ? value.leaksCheckedAt : null };
    }
    catch (error) {
      if ((error as NodeJS.ErrnoException).code !== 'ENOENT') console.warn('Unable to read saved passwords', error);
      this.saved = { offer: true, logins: [], never: [], trusted: [], leaksCheckedAt: null };
    }
    return this.saved;
  }

  private write(next: Saved): void {
    writePrivateJson(this.file(), next);
    this.saved = next;
  }
}
