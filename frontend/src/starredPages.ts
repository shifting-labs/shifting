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
import fs from 'node:fs';
import type { BrowserWindow, IpcMain, IpcMainInvokeEvent } from 'electron';
import { writePrivateJson } from './privateFile';
import { STAR_SLOTS, parseCard, starKey } from './starred/model';
import type { StarCard, StarredList, StarredPage } from './types';

const time = (value: unknown): string | null => typeof value === 'string' && !Number.isNaN(Date.parse(value)) ? value : null;

function page(card: StarCard, starredAt: string, openedAt: string, gone = false): StarredPage {
  return { ...card, key: starKey(card.target), starredAt, openedAt, ...(gone ? { gone: true } : {}) };
}

/** The pages starred for ⌘L, in eight slots that keep their places so each page keeps its number key. */
export class StarredPages {
  private saved: StarredList | null = null;

  constructor(private readonly file: () => string) {}

  list(): StarredList {
    return this.read();
  }

  /** Stars a page in the first empty slot; a page starred already stays where it is. Full changes nothing. */
  add(value: unknown): { full: boolean } {
    const card = parseCard(value);
    const slots = [...this.read().slots];
    if (slots.some(other => other?.key === starKey(card.target))) return { full: false };
    const free = slots.indexOf(null);
    if (free < 0) return { full: true };
    const now = new Date().toISOString();
    slots[free] = page(card, now, now);
    this.write({ slots });
    return { full: false };
  }

  /** Puts a page in this slot in place of whatever was there; times it carries are kept, so Undo restores a card as it was. */
  replace(slot: unknown, value: unknown): void {
    if (typeof slot !== 'number' || !Number.isInteger(slot) || slot < 0 || slot >= STAR_SLOTS) throw new Error('That slot doesn\'t exist.');
    const card = parseCard(value);
    const { starredAt, openedAt } = value as Record<string, unknown>;
    const now = new Date().toISOString();
    const slots = this.read().slots.map(other => other?.key === starKey(card.target) ? null : other);
    slots[slot] = page(card, time(starredAt) ?? now, time(openedAt) ?? now);
    this.write({ slots });
  }

  remove(key: unknown): void {
    this.write({ slots: this.read().slots.map(other => other !== null && other.key === key ? null : other) });
  }

  /** The page was shown: it was opened now, and its card takes what the page shows. Pages that aren't starred are left alone. */
  visit(value: unknown): boolean {
    const card = parseCard(value);
    return this.update(starKey(card.target), saved => page(card, saved.starredAt, new Date().toISOString()));
  }

  /** What local data says about the page now, without counting a visit: a fresher card, or that the page is gone. */
  refresh(key: unknown, changes: unknown): boolean {
    const { card, gone } = changes && typeof changes === 'object' ? changes as Record<string, unknown> : {};
    const fresh = card === undefined ? null : parseCard(card);
    if (fresh && starKey(fresh.target) !== key) throw new Error('That card is for another page.');
    return this.update(key, saved => page(fresh ?? parseCard(saved), saved.starredAt, saved.openedAt, gone === true));
  }

  private update(key: unknown, change: (saved: StarredPage) => StarredPage): boolean {
    const slots = this.read().slots;
    const at = slots.findIndex(other => other !== null && other.key === key);
    if (at < 0) return false;
    const next = change(slots[at] as StarredPage);
    if (JSON.stringify(next) === JSON.stringify(slots[at])) return false;
    this.write({ slots: slots.map((other, index) => index === at ? next : other) });
    return true;
  }

  private read(): StarredList {
    if (this.saved) return this.saved;
    const slots: Array<StarredPage | null> = Array.from({ length: STAR_SLOTS }, () => null);
    try {
      const value = JSON.parse(fs.readFileSync(this.file(), 'utf8')) as Record<string, unknown>;
      (Array.isArray(value.slots) ? value.slots : []).slice(0, STAR_SLOTS).forEach((entry: unknown, index) => {
        if (!entry || typeof entry !== 'object') return;
        const { starredAt, openedAt, gone } = entry as Record<string, unknown>;
        try {
          const started = time(starredAt);
          const opened = time(openedAt);
          if (started && opened) slots[index] = page(parseCard(entry), started, opened, gone === true);
        }
        catch {
          // A slot this version can't read stays empty rather than hiding the others.
        }
      });
    }
    catch (error) {
      if ((error as NodeJS.ErrnoException).code !== 'ENOENT') console.warn('Unable to read starred pages', error);
    }
    this.saved = { slots };
    return this.saved;
  }

  private write(next: StarredList): void {
    writePrivateJson(this.file(), next);
    this.saved = next;
  }
}

/** Changes come only from the app's own page; each one is sent back so every open view draws the same list. */
export function registerStarredPagesIpc(ipc: Pick<IpcMain, 'handle'>, window: () => BrowserWindow | null, store: StarredPages): void {
  const trusted = (event: IpcMainInvokeEvent) => {
    const owner = window();
    if (!owner || owner.isDestroyed() || event.sender !== owner.webContents || event.senderFrame !== owner.webContents.mainFrame) {
      throw new Error('Starred pages can only be changed from Shifting.');
    }
    return owner;
  };
  const changed = (owner: BrowserWindow) => owner.webContents.send('starred:changed', store.list());
  ipc.handle('starred:list', event => { trusted(event); return store.list(); });
  ipc.handle('starred:add', (event, card: unknown) => {
    const owner = trusted(event);
    const result = store.add(card);
    if (!result.full) changed(owner);
    return result;
  });
  ipc.handle('starred:replace', (event, slot: unknown, card: unknown) => { const owner = trusted(event); store.replace(slot, card); changed(owner); });
  ipc.handle('starred:remove', (event, key: unknown) => { const owner = trusted(event); store.remove(key); changed(owner); });
  ipc.handle('starred:visit', (event, card: unknown) => { const owner = trusted(event); if (store.visit(card)) changed(owner); });
  ipc.handle('starred:refresh', (event, key: unknown, changes: unknown) => { const owner = trusted(event); if (store.refresh(key, changes)) changed(owner); });
}
