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
import { writePrivateJson } from './privateFile';
import type { Bookmark, BookmarkList } from './types';
import { normalizeWebAddress } from './webAddress';

/** A page or folder read from another browser, before it is saved here. */
export type ImportedBookmark = { title: string; url?: string; children?: ImportedBookmark[] };

const TITLE_LIMIT = 500;

function title(value: unknown): string {
  if (typeof value !== 'string' || !value.trim()) throw new Error('A bookmark needs a name.');
  return value.trim().slice(0, TITLE_LIMIT);
}

/**
 * Bookmarks shared by every space: one list in display order, where a folder's contents are the items naming it as their
 * parent. The folder used last is where the next bookmark goes.
 */
export class BrowserBookmarks {
  private saved: BookmarkList | null = null;

  constructor(private readonly file: () => string) {}

  list(): BookmarkList {
    return this.read();
  }

  private find(url: string): Bookmark | undefined {
    return this.read().items.find(item => item.kind === 'page' && item.url === url);
  }

  /** Saves a page in the folder used last, or returns its bookmark when it is saved already. */
  addPage(url: unknown, name: unknown, favicon?: string | null): Bookmark {
    const address = normalizeWebAddress(url);
    const existing = this.find(address);
    if (existing) return existing;
    const { items, lastFolder } = this.read();
    const page: Bookmark = { id: randomUUID(), parentId: this.folder(lastFolder) ? lastFolder : null, kind: 'page',
      title: typeof name === 'string' && name.trim() ? title(name) : address, url: address, ...(favicon ? { favicon } : {}), addedAt: new Date().toISOString() };
    this.write({ items: [...items, page], lastFolder: page.parentId });
    return page;
  }

  addFolder(name: unknown, parentId: unknown): Bookmark {
    const folder: Bookmark = { id: randomUUID(), parentId: this.parent(parentId), kind: 'folder', title: title(name), addedAt: new Date().toISOString() };
    this.write({ ...this.read(), items: [...this.read().items, folder] });
    return folder;
  }

  /** Renames, changes a page's address, or moves an item; a folder can't move into itself. Moving remembers the folder. */
  edit(id: unknown, changes: unknown): void {
    const item = this.require(id);
    const { title: name, url, parentId } = changes && typeof changes === 'object' ? changes as Record<string, unknown> : {};
    const next: Bookmark = { ...item };
    if (name !== undefined) next.title = title(name);
    if (url !== undefined && item.kind === 'page') next.url = normalizeWebAddress(url);
    let { lastFolder } = this.read();
    if (parentId !== undefined) {
      next.parentId = this.parent(parentId);
      for (let at = next.parentId; at !== null; at = this.require(at).parentId) {
        if (at === item.id) throw new Error('A folder can\'t go inside itself.');
      }
      lastFolder = next.parentId;
    }
    this.write({ items: this.read().items.map(other => other === item ? next : other), lastFolder });
  }

  /** Removes an item; a folder takes everything in it. Returns how many pages went. */
  remove(id: unknown): number {
    const gone = new Set([this.require(id).id]);
    for (let grew = true; grew;) {
      grew = false;
      for (const item of this.read().items) if (item.parentId !== null && gone.has(item.parentId) && !gone.has(item.id)) { gone.add(item.id); grew = true; }
    }
    const { items, lastFolder } = this.read();
    this.write({ items: items.filter(item => !gone.has(item.id)), lastFolder: lastFolder !== null && gone.has(lastFolder) ? null : lastFolder });
    return items.filter(item => gone.has(item.id) && item.kind === 'page').length;
  }

  /**
   * Adds another browser's bookmarks under a top folder of this name, reusing that folder and folders of the same name inside it,
   * so importing again adds only pages that aren't bookmarked anywhere yet.
   */
  import(folderName: string, nodes: ImportedBookmark[]): { added: number } {
    const items = [...this.read().items];
    const known = new Set(items.flatMap(item => item.kind === 'page' && item.url ? [item.url] : []));
    const now = new Date().toISOString();
    let added = 0;
    const folderIn = (parentId: string | null, name: string): string => {
      const found = items.find(item => item.kind === 'folder' && item.parentId === parentId && item.title === name);
      if (found) return found.id;
      const folder: Bookmark = { id: randomUUID(), parentId, kind: 'folder', title: name.slice(0, TITLE_LIMIT), addedAt: now };
      items.push(folder);
      return folder.id;
    };
    const add = (parentId: string, node: ImportedBookmark) => {
      if (node.children) {
        const folder = folderIn(parentId, node.title || 'Folder');
        node.children.forEach(child => add(folder, child));
        return;
      }
      let url: string;
      try { url = normalizeWebAddress(node.url); }
      catch { return; }
      if (known.has(url)) return;
      known.add(url);
      items.push({ id: randomUUID(), parentId, kind: 'page', title: (node.title || url).slice(0, TITLE_LIMIT), url, addedAt: now });
      added++;
    };
    const top = folderIn(null, folderName);
    nodes.forEach(node => add(top, node));
    this.write({ ...this.read(), items });
    return { added };
  }

  private folder(id: string | null): Bookmark | undefined {
    return id === null ? undefined : this.read().items.find(item => item.id === id && item.kind === 'folder');
  }

  private parent(id: unknown): string | null {
    if (id === null || id === undefined) return null;
    if (typeof id !== 'string' || !this.folder(id)) throw new Error('That folder no longer exists.');
    return id;
  }

  private require(id: unknown): Bookmark {
    const item = this.read().items.find(other => other.id === id);
    if (!item) throw new Error('This bookmark no longer exists.');
    return item;
  }

  private read(): BookmarkList {
    if (this.saved) return this.saved;
    try {
      const value = JSON.parse(fs.readFileSync(this.file(), 'utf8')) as Record<string, unknown>;
      const items = (Array.isArray(value.items) ? value.items : []).flatMap((entry: unknown): Bookmark[] => {
        const item = entry && typeof entry === 'object' ? entry as Record<string, unknown> : {};
        const { id, parentId, kind, title: name, url, favicon, addedAt } = item;
        if (typeof id !== 'string' || (parentId !== null && typeof parentId !== 'string') || (kind !== 'page' && kind !== 'folder')
          || typeof name !== 'string' || typeof addedAt !== 'string' || (kind === 'page' && typeof url !== 'string')) return [];
        return [{ id, parentId, kind, title: name, ...(kind === 'page' ? { url: url as string } : {}), ...(typeof favicon === 'string' ? { favicon } : {}), addedAt }];
      });
      this.saved = { items, lastFolder: typeof value.lastFolder === 'string' ? value.lastFolder : null };
    }
    catch (error) {
      if ((error as NodeJS.ErrnoException).code !== 'ENOENT') console.warn('Unable to read bookmarks', error);
      this.saved = { items: [], lastFolder: null };
    }
    return this.saved;
  }

  private write(next: BookmarkList): void {
    writePrivateJson(this.file(), next);
    this.saved = next;
  }
}
