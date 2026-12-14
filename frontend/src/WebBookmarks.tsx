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
import { Button } from '@shifting/ui/slate';
import { ChevronRight, Compass, Folder, Info, Pencil, Search, Star, Trash2 } from 'lucide-react';
import { useCallback, useEffect, useRef, useState } from 'react';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import { PageIcon, SpaceTile } from './BrowserTiles';
import { CardActions, IconButton, ItemRow } from './cards/Card';
import { ConfirmDialog } from './ConfirmDialog';
import { ipcFailure } from './errorMessage';
import { ImportSource } from './ImportSource';
import WebChoices from './WebChoices';
import type { Bookmark, BookmarkFileImport, BookmarkList, BookmarkSource, BrowserSpace, InAppBrowserTab } from './types';
import { host } from './webAddress';

const TOP = '';
const NEW_FOLDER = '+new';

/** Every folder, each followed by the folders inside it, with how deep it sits. */
function folderTree(items: Bookmark[], parentId: string | null = null, depth = 0): { folder: Bookmark; depth: number }[] {
  return items.filter(item => item.kind === 'folder' && item.parentId === parentId)
    .flatMap(folder => [{ folder, depth }, ...folderTree(items, folder.id, depth + 1)]);
}

/** A folder picker: the top level, every folder indented by depth, and optionally a new one. */
function FolderSelect({ items, value, onChange, label, withNew = false, skip }: {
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

function message(cause: unknown): string {
  return cause instanceof Error ? ipcFailure(cause).message : 'Unable to change bookmarks.';
}

/** Renames a bookmark or folder, changes a page's address, moves either; or names a new folder (`item` null) in `parentId`. */
function EditBookmark({ item, items, parentId, onDone, onCancel }: {
  item: Bookmark | null;
  items: Bookmark[];
  parentId: string | null;
  onDone: () => void;
  onCancel: () => void;
}) {
  const [name, setName] = useState(item?.title ?? '');
  const [url, setUrl] = useState(item?.url ?? '');
  const [folder, setFolder] = useState(item?.parentId ?? TOP);
  const [error, setError] = useState<string | null>(null);
  const save = () => {
    setError(null);
    const saved = item === null ? window.bridge.addBookmarkFolder(name, parentId)
      : window.bridge.editBookmark(item.id, { title: name, ...(item.kind === 'page' ? { url } : {}), parentId: folder === TOP ? null : folder });
    void saved.then(onDone, cause => setError(message(cause)));
  };
  return <ConfirmDialog title={item === null ? 'New folder' : item.kind === 'folder' ? 'Edit folder' : 'Edit bookmark'} confirmLabel="Save"
    confirmDisabled={!name.trim() || (item?.kind === 'page' && !url.trim())} onConfirm={save} onCancel={onCancel}>
    <div className="bookmark-edit">
      <label className="bookmark-box__field"><span>Name</span>
        <input className="sh-input" aria-label="Name" value={name} autoFocus onChange={event => setName(event.target.value)} /></label>
      {item?.kind === 'page' && <label className="bookmark-box__field"><span>Address</span>
        <input className="sh-input" aria-label="Address" value={url} onChange={event => setUrl(event.target.value)} /></label>}
      {item !== null && <label className="bookmark-box__field"><span>Folder</span>
        <FolderSelect items={items} value={folder} onChange={setFolder} label="Folder" skip={item.kind === 'folder' ? item.id : undefined} /></label>}
      {error !== null && <p className="bookmark-edit__error" role="alert">{error}</p>}
    </div>
  </ConfirmDialog>;
}

type ImportStep = { kind: 'pick'; chosen: string | null } | { kind: 'safari' } | { kind: 'trash'; result: BookmarkFileImport };
const SAFARI = 'safari';
const addedTo = (count: number, folder: string) => `Added ${count === 1 ? '1 bookmark' : `${count} bookmarks`} to ${folder}.`;

/** Picks where bookmarks come from: a Chrome or Firefox profile read on this Mac, or Safari through the file it exports. */
export function ImportBookmarks({ onDone, onCancel }: { onDone: (note: string) => void; onCancel: () => void }) {
  const [sources, setSources] = useState<BookmarkSource[] | null>(null);
  const [step, setStep] = useState<ImportStep>({ kind: 'pick', chosen: null });
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    let current = true;
    void window.bridge.listBookmarkSources().then(found => {
      if (!current) return;
      setSources(found);
      setStep(now => now.kind === 'pick' && now.chosen === null ? { kind: 'pick', chosen: found[0]?.id ?? SAFARI } : now);
    }, () => { if (current) setSources([]); });
    return () => { current = false; };
  }, []);
  const fail = (cause: unknown) => { setBusy(false); setError(message(cause)); };
  const chooseFile = () => {
    setBusy(true);
    setError(null);
    void window.bridge.importBookmarkFile().then(result => {
      setBusy(false);
      if (result === null) return;
      if (result.more) setStep({ kind: 'trash', result });
      else onDone(addedTo(result.added, result.folder));
    }, fail);
  };
  const failure = error !== null && <p className="bookmark-edit__error" role="alert">{error}</p>;

  if (step.kind === 'safari') {
    return <ConfirmDialog title="Import from Safari" confirmLabel="Choose file…" busy={busy} onConfirm={chooseFile} onCancel={onCancel}>
      <p className="pwimp-lede">macOS keeps Safari’s bookmarks from other apps, so it takes a file:</p>
      <ol className="pwimp-steps">
        <li><span className="pwimp-num">1</span><span className="pwimp-step">Open Safari.
          <Button variant="outline" size="sm" type="button" onClick={() => { void window.bridge.openSafari().catch(fail); }}>Open Safari</Button></span></li>
        <li><span className="pwimp-num">2</span>Choose File → Export Browsing Data to File…, tick only Bookmarks, and save.</li>
        <li><span className="pwimp-num">3</span>Choose the file you saved.</li>
      </ol>
      {failure}
    </ConfirmDialog>;
  }

  if (step.kind === 'trash') {
    const done = () => onDone(addedTo(step.result.added, step.result.folder));
    return <ConfirmDialog title="Bookmarks imported" confirmLabel="Move to Trash" cancelLabel="Keep the file"
      onConfirm={() => { void window.bridge.trashImportedFile().then(done, fail); }} onCancel={done}>
      <p className="pwimp-lede">{addedTo(step.result.added, step.result.folder)}</p>
      <div className="pwimp-notice"><span className="pwimp-notice-icon" aria-hidden="true"><Info size={14} /></span>
        <span>{step.result.file} also holds the other things you exported from Safari, such as passwords, in plain text.</span></div>
      {failure}
    </ConfirmDialog>;
  }

  const { chosen } = step;
  const choose = (id: string) => setStep({ kind: 'pick', chosen: id });
  const next = () => {
    if (chosen === SAFARI) {
      setError(null);
      setStep({ kind: 'safari' });
      return;
    }
    const source = sources?.find(each => each.id === chosen);
    if (!source) return;
    setBusy(true);
    setError(null);
    void window.bridge.importBookmarks(source.id).then(({ added }) => onDone(addedTo(added, source.name)), fail);
  };
  return <ConfirmDialog title="Import bookmarks" confirmLabel={chosen === SAFARI ? 'Continue' : 'Import'} busy={busy} confirmDisabled={chosen === null}
    onConfirm={next} onCancel={onCancel}>
    <p className="pwimp-lede">Pick where your bookmarks are now. Each comes over as a folder; importing it again adds only pages you haven’t bookmarked.</p>
    <div className="pwimp-sources" role="radiogroup" aria-label="Import from">
      {sources === null ? <div className="pwimp-group" role="status">Looking for browsers on this Mac…</div>
        : sources.length > 0 && <div className="pwimp-group">Browsers on this Mac</div>}
      {sources?.map(source => <ImportSource key={source.id} id={source.id} chosen={chosen} icon={source.name.slice(0, 1)} name={source.name}
        detail="Read on this Mac" onChoose={choose} />)}
      <div className="pwimp-group">Other places</div>
      <ImportSource id={SAFARI} chosen={chosen} icon={<Compass size={16} />} name="Safari" detail="Export a file from Safari, then pick it" onChoose={choose} />
    </div>
    {failure}
  </ConfirmDialog>;
}

/** The Bookmarks page: folders, then pages; search looks in every folder. A page opens in the space picked under Open in. */
export default function WebBookmarksPage({ spaces, spaceId, run }: { spaces: BrowserSpace[]; spaceId: string; run: (action: Promise<void>) => void }) {
  const [list, setList] = useState<BookmarkList | null>(null);
  const [path, setPath] = useState<string | null>(null);
  const [query, setQuery] = useState('');
  const [openIn, setOpenIn] = useState(spaceId);
  const [editing, setEditing] = useState<Bookmark | 'new-folder' | null>(null);
  const [removing, setRemoving] = useState<Bookmark | null>(null);
  const [importing, setImporting] = useState(false);
  const [note, setNote] = useState<string | null>(null);
  const load = useCallback(() => {
    let current = true;
    void window.bridge.listBookmarks().then(next => { if (current) setList(next); }, () => { if (current) setList({ items: [], lastFolder: null }); });
    return () => { current = false; };
  }, []);
  useEffect(load, [load]);

  const items = list?.items ?? [];
  const byId = new Map(items.map(item => [item.id, item]));
  const trail = (id: string | null): Bookmark[] => {
    const folders: Bookmark[] = [];
    for (let at = id === null ? undefined : byId.get(id); at; at = at.parentId === null ? undefined : byId.get(at.parentId)) folders.unshift(at);
    return folders;
  };
  const here = path !== null && byId.has(path) ? path : null;
  const words = query.trim().toLowerCase();
  const shown = words
    ? items.filter(item => item.kind === 'page' && `${item.title} ${item.url ?? ''}`.toLowerCase().includes(words))
    : [...items.filter(item => item.parentId === here && item.kind === 'folder'), ...items.filter(item => item.parentId === here && item.kind === 'page')];
  const inside = (id: string) => items.filter(item => item.parentId === id).length;
  const pagesUnder = (id: string): number => items.filter(item => item.parentId === id).reduce((sum, item) => sum + (item.kind === 'page' ? 1 : pagesUnder(item.id)), 0);
  const changed = () => { setEditing(null); load(); };
  const remove = (item: Bookmark) => run(window.bridge.removeBookmark(item.id).then(() => { setRemoving(null); load(); }));

  return (
    <div className="web-recent web-history web-bookmarks">
      <section className="web-recent__content" aria-labelledby="web-bookmarks-title">
        <div className="web-recent__head">
          <h1 id="web-bookmarks-title">Bookmarks</h1>
          <span className="web-bookmarks__head-actions">
            <Button variant="ghost" size="sm" type="button" className="sh-button sh-button--ghost" onClick={() => setEditing('new-folder')}>New folder</Button>
            <Button variant="ghost" size="sm" type="button" className="sh-button sh-button--ghost" onClick={() => setImporting(true)}>Import from…</Button>
          </span>
        </div>
        <div className="web-history__tools">
          <label className="web-history__search">
            <Search size={14} aria-hidden="true" />
            <input type="search" className="sh-input" placeholder="Search bookmarks" aria-label="Search bookmarks" value={query} autoFocus
              onChange={event => setQuery(event.target.value)} />
          </label>
          {spaces.length > 1 && <WebChoices label="Open in" value={openIn} onChange={setOpenIn}
            options={spaces.map(option => ({ value: option.id, label: <><SpaceTile space={option} spaces={spaces} />{option.name}</> }))} />}
        </div>
        {note !== null && <p className="web-history__note" role="status">{note}</p>}
        {!words && here !== null && <nav className="web-bookmarks__path" aria-label="Folder">
          <button type="button" onClick={() => setPath(null)}>Bookmarks</button>
          {trail(here).map(folder => <span key={folder.id}><ChevronRight size={12} aria-hidden="true" />
            <button type="button" aria-current={folder.id === here ? 'page' : undefined} onClick={() => setPath(folder.id)}>{folder.title}</button></span>)}
        </nav>}
        {list !== null && shown.length === 0 && <p className="web-history__empty">{items.length === 0
          ? 'No bookmarks yet. Click the star in the address bar, or press ⌘D, to save a page.' : words ? 'No bookmarks match.' : 'This folder is empty.'}</p>}
        <div className="item-list web-bookmarks__list" role="list">
          {shown.map(item => {
            const actions = <CardActions label={`Actions for ${item.title}`}>
              <IconButton label={`Edit ${item.title}`} title="Edit" onClick={() => setEditing(item)}><Pencil size={14} aria-hidden="true" /></IconButton>
              <IconButton label={`Delete ${item.title}`} title="Delete" tone="danger"
                onClick={() => item.kind === 'folder' ? setRemoving(item) : remove(item)}><Trash2 size={14} aria-hidden="true" /></IconButton>
            </CardActions>;
            if (item.kind === 'folder') {
              const count = inside(item.id);
              return <div role="listitem" key={item.id}>
                <ItemRow label={`${item.title}, folder`} onOpen={() => { setPath(item.id); setQuery(''); }} icon={<Folder size={16} aria-hidden="true" />}
                  title={item.title} meta={<span className="web-recent__host">{count === 1 ? '1 item' : `${count} items`}</span>} actions={actions} age={null} />
              </div>;
            }
            const site = host(item.url ?? '', true);
            const where = words && item.parentId !== null ? `${trail(item.parentId).map(folder => folder.title).join(' › ')} · ` : '';
            return <div role="listitem" key={item.id}>
              <ItemRow label={`${item.title}, ${site}`} onOpen={() => run(window.bridge.openInAppBrowser(item.url ?? '', openIn))}
                icon={<PageIcon tab={{ favicon: item.favicon ?? null }} />} title={item.title}
                meta={<span className="web-recent__host" title={item.url}>{where}{site}</span>} actions={actions} age={null} />
            </div>;
          })}
        </div>
      </section>
      {editing !== null && <EditBookmark item={editing === 'new-folder' ? null : editing} items={items} parentId={here} onDone={changed}
        onCancel={() => setEditing(null)} />}
      {removing !== null && <ConfirmDialog title={`Delete "${removing.title}"?`} confirmLabel="Delete" destructive onConfirm={() => remove(removing)}
        onCancel={() => setRemoving(null)}>
        <p>{pagesUnder(removing.id) === 0 ? 'The folder is empty.' : `Its ${pagesUnder(removing.id) === 1 ? 'bookmark goes' : `${pagesUnder(removing.id)} bookmarks go`} with it.`}</p>
      </ConfirmDialog>}
      {importing && <ImportBookmarks onCancel={() => setImporting(false)} onDone={done => { setImporting(false); setNote(done); load(); }} />}
    </div>
  );
}
