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
import { randomUUID } from 'node:crypto';
import fs from 'node:fs';
import { GROUP_LIMIT } from './browserGroups';
import type { BrowserSpace } from './types';
import { writePrivateJson } from './privateFile';

/** Its pages use the session every page used before spaces existed, so no one is signed out. */
export const FIRST_SPACE = 'default';
const NAME_LIMIT = 40;
const SPACE_ID = /^[\w-]{1,64}$/;

type Saved = { spaces: BrowserSpace[]; linksSpace: string | null };

/** Each space is an Electron session of its own: its cookies, storage and Touch ID passkeys. */
export function partitionOf(spaceId: string): string {
  return spaceId === FIRST_SPACE ? 'persist:inapp-browser' : `persist:inapp-browser-${spaceId}`;
}

function spaceName(value: unknown): string {
  const name = typeof value === 'string' ? value.trim() : '';
  if (!name) throw new Error('Name the space.');
  if (name.length > NAME_LIMIT) throw new Error(`Keep the name under ${NAME_LIMIT} characters.`);
  return name;
}

function savedSpaces(value: unknown): Saved {
  const record = value && typeof value === 'object' ? value as Record<string, unknown> : {};
  const ids = new Set<string>();
  const spaces = (Array.isArray(record.spaces) ? record.spaces : []).flatMap((item: unknown) => {
    const { id, name, group } = item && typeof item === 'object' ? item as Record<string, unknown> : {};
    if (typeof id !== 'string' || !SPACE_ID.test(id) || ids.has(id) || typeof name !== 'string' || !name.trim()) return [];
    // The first space keeps the session pages used before spaces, so it never becomes a group.
    ids.add(id);
    return [{ id, name: name.trim().slice(0, NAME_LIMIT), ...id !== FIRST_SPACE && group === true ? { group: true as const } : {} }];
  });
  if (!spaces.some(space => !space.group)) spaces.unshift({ id: FIRST_SPACE, name: 'Work' });
  const links = spaces.find(space => space.id === record.linksSpace && !space.group);
  return { spaces, linksSpace: links ? links.id : null };
}

/** The named sign-in spaces, kept on this Mac only. */
export class BrowserSpaces {
  private saved: Saved | null = null;

  constructor(private readonly file: () => string) {}

  list(): BrowserSpace[] {
    return this.read().spaces;
  }

  has(id: unknown): id is string {
    return this.read().spaces.some(space => space.id === id);
  }

  /** The space links open in, from Shifting or another app; null means the last space used. */
  linksSpace(): string | null {
    return this.read().linksSpace;
  }

  /** Whether the space is a group; false for an ordinary space or one that is gone. */
  isGroup(id: unknown): boolean {
    return this.read().spaces.some(space => space.id === id && space.group);
  }

  add(name: unknown, group = false): BrowserSpace {
    if (group && this.read().spaces.filter(space => space.group).length >= GROUP_LIMIT) {
      throw new Error(`You have ${GROUP_LIMIT} groups, the most you can keep. Remove one to make another.`);
    }
    const space: BrowserSpace = { id: randomUUID(), name: spaceName(name), ...(group ? { group: true as const } : {}) };
    this.write({ ...this.read(), spaces: [...this.read().spaces, space] });
    return space;
  }

  rename(id: unknown, name: unknown): void {
    const next = spaceName(name);
    this.write({ ...this.read(), spaces: this.read().spaces.map(space => space.id === this.existing(id) ? { ...space, name: next } : space) });
  }

  remove(id: unknown): void {
    const gone = this.existing(id);
    const { spaces, linksSpace } = this.read();
    if (!this.isGroup(gone) && spaces.filter(space => !space.group).length === 1) throw new Error('Keep at least one space.');
    this.write({ spaces: spaces.filter(space => space.id !== gone), linksSpace: linksSpace === gone ? null : linksSpace });
  }

  setLinksSpace(id: unknown): void {
    if (id !== null && this.isGroup(id)) throw new Error('Links open in a space, not a group.');
    this.write({ ...this.read(), linksSpace: id === null ? null : this.existing(id) });
  }

  existing(id: unknown): string {
    if (!this.has(id)) throw new Error('This space no longer exists.');
    return id;
  }

  private read(): Saved {
    if (this.saved) return this.saved;
    try { this.saved = savedSpaces(JSON.parse(fs.readFileSync(this.file(), 'utf8'))); }
    catch (error) {
      if ((error as NodeJS.ErrnoException).code !== 'ENOENT') console.warn('Unable to read browser spaces', error);
      this.saved = savedSpaces(null);
    }
    return this.saved;
  }

  private write(next: Saved): void {
    writePrivateJson(this.file(), next);
    this.saved = next;
  }
}
