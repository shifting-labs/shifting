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
import { Star } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import type { Bookmark, BookmarkList, InAppBrowserTab } from './types';

const TOP = '';
const NEW_FOLDER = '+new';

/** Every folder, each followed by the folders inside it, with how deep it sits. */
export function folderTree(items: Bookmark[], parentId: string | null = null, depth = 0): { folder: Bookmark; depth: number }[] {
  return items.filter(item => item.kind === 'folder' && item.parentId === parentId)
    .flatMap(folder => [{ folder, depth }, ...folderTree(items, folder.id, depth + 1)]);
}

/** A folder picker: the top level, every folder indented by depth, and optionally a new one. */
export function FolderSelect({ items, value, onChange, label, withNew = false, skip }: {
  items: Bookmark[];
  value: string;
  onChange: (value: string) => void;
  label: string;
  withNew?: boolean;
  /** A folder that can't hold the item, with everything inside it: the item itself, when it is a folder. */
  skip?: string;
}) {
  const inside = (folder: Bookmark | undefined): boolean => folder !== undefined
    && (folder.id === skip || (folder.parentId !== null && inside(items.find(item => item.id === folder.parentId))));
  return <select className="sh-input" aria-label={label} value={value} onChange={event => onChange(event.target.value)}>
    <option value={TOP}>Bookmarks</option>
    {folderTree(items).filter(({ folder }) => skip === undefined || !inside(folder)).map(({ folder, depth }) =>
      <option key={folder.id} value={folder.id}>{' '.repeat(depth + 1)}{folder.title}</option>)}
    {withNew && <option value={NEW_FOLDER}>New folder…</option>}
  </select>;
}

/** The star's box: the page is saved already; rename it, move it to another folder or a new one, or remove it. */
export function BookmarkBox({ tab, run, onClose }: { tab: InAppBrowserTab; run: (action: Promise<void>) => void; onClose: () => void }) {
  const [list, setList] = useState<BookmarkList | null>(null);
  const [name, setName] = useState('');
  const [folder, setFolder] = useState(TOP);
  const [newFolder, setNewFolder] = useState('');
  const done = useRef(false);
  const bookmark = list?.items.find(item => item.kind === 'page' && item.url === tab.url) ?? null;
  useEffect(() => {
    let current = true;
    void window.bridge.listBookmarks().then(next => {
      if (!current) return;
      const found = next.items.find(item => item.kind === 'page' && item.url === tab.url);
      setList(next);
      setName(found?.title ?? '');
      setFolder(found?.parentId ?? TOP);
    }, () => onClose());
    return () => { current = false; };
  }, [tab.url, onClose]);
  /** Keeps the edits, as closing the box any way but Remove does. */
  const finish = () => {
    if (done.current) return;
    done.current = true;
    if (!bookmark) return onClose();
    run((async () => {
      const parentId = folder === NEW_FOLDER
        ? newFolder.trim() ? (await window.bridge.addBookmarkFolder(newFolder, null)).id : bookmark.parentId
        : folder === TOP ? null : folder;
      const changes = { ...(name.trim() && name.trim() !== bookmark.title ? { title: name } : {}), ...(parentId !== bookmark.parentId ? { parentId } : {}) };
      if (Object.keys(changes).length) await window.bridge.editBookmark(bookmark.id, changes);
    })().finally(onClose));
  };
  const ref = usePopoverDismiss<HTMLDivElement>(finish, true);
  const remove = () => {
    if (!bookmark || done.current) return;
    done.current = true;
    run(window.bridge.removeBookmark(bookmark.id).then(() => undefined).finally(onClose));
  };
  return <div ref={ref} className="bookmark-box" role="dialog" aria-label="Edit bookmark">
    <div className="bookmark-box__head"><Star size={14} fill="currentColor" aria-hidden="true" />Bookmark saved</div>
    {/* The box sits inside the address bar's form, so it has none of its own, and Enter is kept from sending that form. */}
    {list !== null && <div className="bookmark-box__fields" onKeyDown={event => {
      if (event.key !== 'Enter' || event.target instanceof HTMLSelectElement) return;
      event.preventDefault();
      finish();
    }}>
      <label className="bookmark-box__field"><span>Name</span>
        <input className="sh-input" aria-label="Name" value={name} autoFocus onChange={event => setName(event.target.value)} /></label>
      <label className="bookmark-box__field"><span>Folder</span>
        <FolderSelect items={list.items} value={folder} onChange={setFolder} label="Folder" withNew /></label>
      {folder === NEW_FOLDER && <label className="bookmark-box__field"><span>New folder</span>
        <input className="sh-input" aria-label="New folder name" value={newFolder} autoFocus onChange={event => setNewFolder(event.target.value)} /></label>}
      <div className="bookmark-box__actions">
        <button type="button" className="sh-button" onClick={remove}>Remove</button>
        <button type="button" className="sh-button sh-button--primary" onClick={finish}>Done</button>
      </div>
    </div>}
  </div>;
}
