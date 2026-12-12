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
import { useCallback, useEffect, useRef, useState, type DragEvent, type KeyboardEvent, type ReactNode } from 'react';
import { Bookmark, ChevronDown, ChevronRight, ChevronsLeft, ChevronsRight, EyeOff, Globe, History, Pencil, Pin, Plus, TriangleAlert, Volume2, VolumeX, X } from 'lucide-react';
import { useRenameDraft } from './renameDraft';
import type { BrowserSpace, InAppBrowserState, InAppBrowserTab } from './types';
import { GroupRow, type BrowserGroup } from './BrowserGroup';
import { host } from './webAddress';

type Props = {
  /** The browser, its spaces without the groups. */
  state: InAppBrowserState;
  /** Each group, as one row above the spaces; its pages show in the group, not in the column. */
  groups: BrowserGroup[];
  /** Items each group has waiting on Home, by group id. */
  groupWaiting: Record<string, number>;
  onOpenGroup: (groupId: string) => void;
  onGroupBeside: (groupId: string) => void;
  onGroupError: (message: string) => void;
  /** Popped out from its foot: the column shows its names over the page beside it, moving nothing. */
  peek: boolean;
  onPeek: (open: boolean) => void;
  error: string | null;
  /** The app's places, above the pages. */
  places: ReactNode;
  /** The app's tools, below the pages. */
  tools: ReactNode;
  /** A new page in the given space, else in the last space used. */
  onNewPage: (spaceId?: string) => void;
  /** Closes every private page, which ends the private session. */
  onClosePrivate: () => void;
  onSelect: (id: string) => void;
  onClose: (id: string) => void;
  onRename: (id: string, name: string) => void;
  /** Puts a page before another, or at the end of its group when `before` is null. */
  onMove: (id: string, before: string | null, pinned: boolean) => void;
  onMute: (id: string, muted: boolean) => void;
};

/** Where a dragged page would land. Pages stay in their space, whose session holds their sign-ins. */
type Drop = { before: string | null; pinned: boolean; spaceId: string };

const TONES = 6;

const FOLDED_KEY = 'shifting.web-spaces-folded';
const readFolded = (): string[] => {
  try {
    const value: unknown = JSON.parse(localStorage.getItem(FOLDED_KEY) ?? '[]');
    return Array.isArray(value) ? value.filter((id): id is string => typeof id === 'string') : [];
  }
  catch { return []; }
};
const saveFolded = (ids: string[]) => { try { localStorage.setItem(FOLDED_KEY, JSON.stringify(ids)); } catch { /* the fold is a preference */ } };

/** Where a page lives, for its tooltip in the folded column. */
/** A space's letter in its own tint, the same in the rail, the toolbar, the New page and Settings. */
export function SpaceTile({ space, spaces }: { space: BrowserSpace; spaces: BrowserSpace[] }) {
  return <span className="space-tile" data-tone={Math.max(0, spaces.findIndex(other => other.id === space.id)) % TONES} aria-hidden="true">
    {[...space.name][0]?.toUpperCase() ?? '?'}
  </span>;
}

export function PageIcon({ tab }: { tab: { favicon: string | null; loading?: boolean; history?: boolean; bookmarks?: boolean } }) {
  const [failedUrl, setFailedUrl] = useState<string | null>(null);
  return (
    <span className="browser-rail__icon" aria-hidden="true">
      {tab.history ? <History size={16} /> : tab.bookmarks ? <Bookmark size={16} /> : tab.favicon && tab.favicon !== failedUrl
        ? <img src={tab.favicon} alt="" referrerPolicy="no-referrer" onError={() => setFailedUrl(tab.favicon)} />
        : <Globe size={16} />}
      {tab.loading && <span className="browser-rail__loading" />}
    </span>
  );
}

function PageRow({ tab, space, active, expanded, dropBefore, onSelect, onClose, onRename, onMute, onKeyMove, drag }: {
  tab: InAppBrowserTab;
  /** The page's space, named in its tooltip when there is more than one. */
  space: string | null;
  active: boolean;
  expanded: boolean;
  dropBefore: boolean;
  onSelect: (id: string) => void;
  onClose: (id: string) => void;
  onRename: (id: string, name: string) => void;
  onMute: (id: string, muted: boolean) => void;
  onKeyMove: (event: KeyboardEvent) => void;
  drag: { onDragStart: (event: DragEvent) => void; onDragEnd: () => void; onDragOver: (event: DragEvent) => void; onDrop: (event: DragEvent) => void };
}) {
  const label = tab.name ?? (tab.title || tab.url);
  const rename = useRenameDraft(label, name => onRename(tab.id, name));
  return (
    <div className={`browser-rail__row${active ? ' is-active' : ''}${tab.asleep ? ' is-asleep' : ''}${dropBefore ? ' is-drop-before' : ''}`}
      draggable={!rename.editing && !tab.private} {...drag}>
      {rename.editing
        ? <span className="browser-rail__page"><PageIcon tab={tab} /><input className="browser-rail__rename" {...rename.inputProps} aria-label="Page name" /></span>
        : <>
          <button type="button" className="browser-rail__page" onClick={() => onSelect(tab.id)} onKeyDown={onKeyMove}
            title={`${label}\n${[space, host(tab.url), tab.pinned ? 'pinned' : null, tab.asleep ? 'sleeping' : null].filter(Boolean).join(' · ')}\nDrag or press ⌥↑ ⌥↓ to move`}
            aria-label={`${label}${tab.pinned ? ' (pinned)' : ''}${tab.asleep ? ', sleeping' : ''}`}
            aria-current={active ? 'page' : undefined}>
            <PageIcon tab={tab} />
            {expanded && <span className="browser-rail__label">{label}</span>}
          </button>
          {expanded && (tab.audible || tab.muted) && <button type="button" className="browser-rail__tool browser-rail__sound"
            onClick={() => onMute(tab.id, !tab.muted)} aria-pressed={tab.muted}
            title={tab.muted ? 'Unmute this page' : 'Mute this page'} aria-label={`${tab.muted ? 'Unmute' : 'Mute'} ${label}`}>
            {tab.muted ? <VolumeX size={14} /> : <Volume2 size={14} />}
          </button>}
          {expanded && <button type="button" className="browser-rail__tool" onClick={rename.start}
            title="Rename this page" aria-label={`Rename ${label}`}><Pencil size={14} /></button>}
          {expanded && <button type="button" className="browser-rail__tool browser-rail__close" onClick={() => onClose(tab.id)}
            title={tab.pinned ? 'Minimize page and keep pin' : 'Close page'} aria-label={`${tab.pinned ? 'Minimize' : 'Close'} ${label}`}><X size={14} /></button>}
        </>}
    </div>
  );
}

export default function BrowserRail({ state, groups, groupWaiting, onOpenGroup, onGroupBeside, onGroupError, peek, onPeek, error, places, tools, onNewPage, onClosePrivate, onSelect, onClose, onRename, onMove, onMute }: Props) {
  const [dragging, setDragging] = useState<string | null>(null);
  const expanded = peek;
  const rail = useRef<HTMLDivElement>(null);
  const peekButton = useRef<HTMLButtonElement>(null);
  const closing = useRef<number | undefined>(undefined);
  useEffect(() => () => window.clearTimeout(closing.current), []);
  // Each icon's name, shown at once beside it. Native title tips come late and would double this one,
  // so the column takes a title over the first time it is pointed at. An item that sets data-tip itself may add a second line.
  const [tip, setTip] = useState<{ text: string; top: number; opened?: boolean } | null>(null);
  const showTip = useCallback((target: EventTarget | null, opened = false) => {
    const item = target instanceof Element ? target.closest<HTMLElement>('[title], [data-tip]') : null;
    const rect = item?.getBoundingClientRect();
    if (peek || item === null || !rect?.width || !rail.current?.contains(item) || item.closest('[popover]') !== null) {
      setTip(null);
      return;
    }
    if (item.title) {
      item.dataset.tip = item.title.split('\n')[0];
      item.removeAttribute('title');
    }
    setTip({ text: item.dataset.tip ?? '', top: rect.top + rect.height / 2, opened });
  }, [peek]);
  // An item can open its own tip for a while, as the update button does when it fails; pointing anywhere takes it over.
  useEffect(() => {
    const node = rail.current;
    if (!node) return;
    let timer: number | undefined;
    const open = (event: Event) => {
      showTip(event.target, true);
      window.clearTimeout(timer);
      timer = window.setTimeout(() => setTip(current => current?.opened ? null : current), (event as CustomEvent<number>).detail);
    };
    node.addEventListener('rail-tip', open);
    return () => { node.removeEventListener('rail-tip', open); window.clearTimeout(timer); };
  }, [showTip]);
  const [folded, setFolded] = useState(readFolded);
  const fold = (spaceId: string) => setFolded(current => {
    const next = current.includes(spaceId) ? current.filter(id => id !== spaceId) : [...current, spaceId];
    saveFolded(next);
    return next;
  });
  const draggedSpace = state.tabs.find(tab => tab.id === dragging)?.spaceId ?? null;
  const [drop, setDrop] = useState<Drop | null>(null);
  const finish = () => { setDragging(null); setDrop(null); };
  const dropHere = (event: DragEvent, target: Drop) => {
    if (dragging === null || target.spaceId !== draggedSpace) return;
    event.preventDefault();
    event.stopPropagation();
    if (event.type === 'drop') {
      onMove(dragging, target.before, target.pinned);
      finish();
    }
    else setDrop(current => current?.before === target.before && current.pinned === target.pinned && current.spaceId === target.spaceId ? current : target);
  };
  const groupDrop = (isPinned: boolean, spaceId: string) => ({
    onDragOver: (event: DragEvent) => dropHere(event, { before: null, pinned: isPinned, spaceId }),
    onDrop: (event: DragEvent) => dropHere(event, { before: null, pinned: isPinned, spaceId }),
  });
  const row = (tab: InAppBrowserTab, group: InAppBrowserTab[]) => {
    const index = group.indexOf(tab);
    // The lower half of a row drops after it, which is before the next page of its group.
    const target = (event: DragEvent): Drop => {
      const rect = event.currentTarget.getBoundingClientRect();
      const after = event.clientY > rect.top + rect.height / 2;
      return { before: after ? group[index + 1]?.id ?? null : tab.id, pinned: tab.pinned, spaceId: tab.spaceId };
    };
    const keyMove = (event: KeyboardEvent) => {
      if (tab.private || !event.altKey || (event.key !== 'ArrowUp' && event.key !== 'ArrowDown')) return;
      event.preventDefault();
      if (event.key === 'ArrowUp' && index > 0) onMove(tab.id, group[index - 1].id, tab.pinned);
      if (event.key === 'ArrowDown' && index < group.length - 1) onMove(tab.id, group[index + 2]?.id ?? null, tab.pinned);
    };
    return (
      <PageRow key={tab.id} tab={tab} space={tab.private ? 'Private' : state.spaces.length < 2 ? null : state.spaces.find(space => space.id === tab.spaceId)?.name ?? null}
        active={state.activeTabId === tab.id} expanded={expanded}
        dropBefore={dragging !== null && drop?.before === tab.id}
        onSelect={onSelect} onClose={onClose} onRename={onRename} onMute={onMute} onKeyMove={keyMove}
        drag={{
          onDragStart: event => { event.dataTransfer.effectAllowed = 'move'; event.dataTransfer.setData('text/plain', tab.url); setDragging(tab.id); },
          onDragEnd: finish,
          onDragOver: event => dropHere(event, target(event)),
          onDrop: event => dropHere(event, target(event)),
        }} />
    );
  };
  const endMark = (isPinned: boolean, spaceId: string) =>
    dragging !== null && drop?.before === null && drop.pinned === isPinned && drop.spaceId === spaceId ? ' is-drop-end' : '';
  const inGroups = new Set(groups.map(group => group.space.id));
  const shared = state.tabs.filter(tab => !tab.private && !inGroups.has(tab.spaceId));
  const activeGroup = groups.find(group => group.pages.some(tab => tab.id === state.activeTabId))?.space.id ?? null;
  const privately = state.tabs.filter(tab => tab.private);
  const pages = (tabs: InAppBrowserTab[], spaceId: string, label: string) => {
    const pinned = tabs.filter(tab => tab.pinned);
    const unpinned = tabs.filter(tab => !tab.pinned);
    return <>
      {pinned.length > 0 && <div className={`browser-rail__group${endMark(true, spaceId)}`} role="group" aria-label={`${label}Pinned pages`} {...groupDrop(true, spaceId)}>
        {pinned.map(tab => row(tab, pinned))}
      </div>}
      {pinned.length === 0 && draggedSpace === spaceId && <div className={`browser-rail__pin-zone${endMark(true, spaceId)}`} {...groupDrop(true, spaceId)}>
        <Pin size={14} aria-hidden="true" />{expanded && <span>Drop here to pin</span>}
      </div>}
      {pinned.length > 0 && <hr />}
      {unpinned.length > 0 && <div className={`browser-rail__group${endMark(false, spaceId)}`} role="group" aria-label={`${label}Open pages`} {...groupDrop(false, spaceId)}>
        {unpinned.map(tab => row(tab, unpinned))}
      </div>}
    </>;
  };
  return (
    <div id="browser-rail" ref={rail} className={`browser-rail${peek ? ' is-expanded is-peek' : ''}`}
      // Only keyboard focus names an icon: focus that came back to a clicked row, as it does when a page closes,
      // would leave the name up with no pointer here to take it down.
      onPointerOver={event => showTip(event.target)} onScroll={() => setTip(null)}
      onFocus={event => { if (event.target.matches(':focus-visible')) showTip(event.target); }}
      onPointerEnter={() => window.clearTimeout(closing.current)}
      onPointerLeave={() => {
        setTip(null);
        if (peek) closing.current = window.setTimeout(() => onPeek(false), 200);
      }}
      onBlur={event => {
        if (event.currentTarget.contains(event.relatedTarget as Node | null)) return;
        setTip(current => current?.opened ? current : null);
        if (peek) onPeek(false);
      }}
      onKeyDown={event => {
        if (event.key !== 'Escape' || !peek) return;
        event.preventDefault();
        onPeek(false);
        peekButton.current?.focus();
      }}
      // Picking a place or a page while popped out goes there and puts the column back.
      onClickCapture={event => {
        if (peek && (event.target as Element).closest('.app-sidebar__item:not([aria-expanded]), .browser-rail__page:not(.group-row .browser-rail__page), .browser-rail__new')) onPeek(false);
      }}>
      {places}
      <nav className="browser-rail__pages" aria-label="Web pages">
        {groups.length > 0 && <>
          <div className="browser-rail__group" role="group" aria-label="Groups">
            {groups.map(group => <GroupRow key={group.space.id} group={group} active={activeGroup === group.space.id} expanded={expanded}
              waiting={groupWaiting[group.space.id] ?? 0} onOpen={() => onOpenGroup(group.space.id)} onBeside={() => onGroupBeside(group.space.id)}
              onError={onGroupError} />)}
          </div>
          <hr />
        </>}
        {state.spaces.length < 2 ? pages(shared, state.spaces[0]?.id ?? '', '') : state.spaces.map(space => {
          const own = shared.filter(tab => tab.spaceId === space.id);
          const open = !folded.includes(space.id);
          return (
            <section key={space.id} className="browser-rail__space" aria-label={`${space.name} space`}>
              <div className="browser-rail__space-head">
                <button type="button" className="browser-rail__space-fold" aria-expanded={open} onClick={() => fold(space.id)}
                  title={`${open ? 'Fold' : 'Show'} ${space.name}: its pages share its sign-ins`}>
                  {expanded && (open ? <ChevronDown size={12} aria-hidden="true" /> : <ChevronRight size={12} aria-hidden="true" />)}
                  <SpaceTile space={space} spaces={state.spaces} />
                  {expanded && <span className="browser-rail__space-name">{space.name}</span>}
                  {expanded && own.length > 0 && <span className="browser-rail__space-count">{own.length}</span>}
                </button>
                {expanded && <button type="button" className="browser-rail__tool browser-rail__space-new" onClick={() => onNewPage(space.id)}
                  title={`Open a new page in ${space.name}`} aria-label={`New page in ${space.name}`}><Plus size={14} /></button>}
              </div>
              {/* A folded space still shows the page you are on. */}
              {pages(open ? own : own.filter(tab => tab.id === state.activeTabId), space.id, `${space.name}: `)}
            </section>
          );
        })}
        {privately.length > 0 && <section className="browser-rail__space browser-rail__private" aria-label="Private pages">
          <div className="browser-rail__space-head">
            <span className="browser-rail__space-fold" title="Private pages: their sign-ins and site data go when the last one closes">
              <EyeOff size={14} aria-hidden="true" />
              {expanded && <span className="browser-rail__space-name">Private</span>}
              {expanded && <span className="browser-rail__space-count">{privately.length}</span>}
            </span>
            {expanded && <button type="button" className="browser-rail__tool browser-rail__space-new" onClick={onClosePrivate}
              title="Close all private pages" aria-label="Close all private pages"><X size={14} /></button>}
          </div>
          <div className="browser-rail__group" role="group" aria-label="Private pages">{privately.map(tab => row(tab, privately))}</div>
        </section>}
        {expanded && shared.length === 0 && privately.length === 0 && groups.length === 0 && <p className="browser-rail__empty">Open a page, then pin it here.</p>}
      </nav>
      <button type="button" className="browser-rail__action browser-rail__new"
        onClick={() => onNewPage()} title="Open a new web page" aria-label="Open a new web page">
        <Plus size={16} />{expanded && <span>New page</span>}
      </button>
      {error && <div className="browser-rail__error" role="alert" title={error}><TriangleAlert size={16} />{expanded && <span>{error}</span>}</div>}
      {tools}
      <button type="button" ref={peekButton} className="browser-rail__action browser-rail__peek" aria-label={peek ? 'Hide names' : 'Show names'} aria-expanded={peek}
        onPointerEnter={() => onPeek(true)} onClick={() => onPeek(!peek)}>
        {peek ? <ChevronsLeft size={16} aria-hidden="true" /> : <ChevronsRight size={16} aria-hidden="true" />}
      </button>
      {tip && !peek && <div className="browser-rail__tip" aria-hidden="true" style={{ top: tip.top }}>
        {tip.text.split('\n').map((line, index) => index === 0 ? line : <div key={index} className="browser-rail__tip-more">{line}</div>)}
      </div>}
    </div>
  );
}
