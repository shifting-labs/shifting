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
import { useState, type DragEvent, type KeyboardEvent } from 'react';
import { Globe, History, PanelLeftClose, PanelLeftOpen, Pencil, Pin, Plus, Ship, TriangleAlert, Volume2, VolumeX, X } from 'lucide-react';
import { useRenameDraft } from './renameDraft';
import type { BrowserSpace, InAppBrowserState, InAppBrowserTab } from './types';

type Props = {
  state: InAppBrowserState;
  expanded: boolean;
  error: string | null;
  onToggle: () => void;
  onApp: () => void;
  /** A new page in the given space, else in the last space used. */
  onNewPage: (spaceId?: string) => void;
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

/** A space's letter in its own tint, the same in the rail, the toolbar, the New page and Settings. */
export function SpaceTile({ space, spaces }: { space: BrowserSpace; spaces: BrowserSpace[] }) {
  return <span className="space-tile" data-tone={Math.max(0, spaces.findIndex(other => other.id === space.id)) % TONES} aria-hidden="true">
    {[...space.name][0]?.toUpperCase() ?? '?'}
  </span>;
}

export function PageIcon({ tab }: { tab: { favicon: string | null; loading?: boolean; history?: boolean } }) {
  const [failedUrl, setFailedUrl] = useState<string | null>(null);
  return (
    <span className="browser-rail__icon" aria-hidden="true">
      {tab.history ? <History size={16} strokeWidth={1.7} /> : tab.favicon && tab.favicon !== failedUrl
        ? <img src={tab.favicon} alt="" referrerPolicy="no-referrer" onError={() => setFailedUrl(tab.favicon)} />
        : <Globe size={16} strokeWidth={1.7} />}
      {tab.loading && <span className="browser-rail__loading" />}
    </span>
  );
}

function PageRow({ tab, active, expanded, dropBefore, onSelect, onClose, onRename, onMute, onKeyMove, drag }: {
  tab: InAppBrowserTab;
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
    <div className={`browser-rail__row${active ? ' is-active' : ''}${dropBefore ? ' is-drop-before' : ''}`}
      draggable={!rename.editing} {...drag}>
      {rename.editing
        ? <span className="browser-rail__page"><PageIcon tab={tab} /><input className="browser-rail__rename" {...rename.inputProps} aria-label="Page name" /></span>
        : <>
          <button type="button" className="browser-rail__page" onClick={() => onSelect(tab.id)} onKeyDown={onKeyMove}
            title={`${label}\n${tab.url}${tab.pinned ? '\nPinned' : ''}\nDrag or press ⌥↑ ⌥↓ to move`}
            aria-label={`${label}${tab.pinned ? ' (pinned)' : ''}`}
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
            title="Rename this page" aria-label={`Rename ${label}`}><Pencil size={13} /></button>}
          {expanded && <button type="button" className="browser-rail__tool browser-rail__close" onClick={() => onClose(tab.id)}
            title={tab.pinned ? 'Minimize page and keep pin' : 'Close page'} aria-label={`${tab.pinned ? 'Minimize' : 'Close'} ${label}`}><X size={14} /></button>}
        </>}
    </div>
  );
}

export default function BrowserRail({ state, expanded, error, onToggle, onApp, onNewPage, onSelect, onClose, onRename, onMove, onMute }: Props) {
  const [dragging, setDragging] = useState<string | null>(null);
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
      if (!event.altKey || (event.key !== 'ArrowUp' && event.key !== 'ArrowDown')) return;
      event.preventDefault();
      if (event.key === 'ArrowUp' && index > 0) onMove(tab.id, group[index - 1].id, tab.pinned);
      if (event.key === 'ArrowDown' && index < group.length - 1) onMove(tab.id, group[index + 2]?.id ?? null, tab.pinned);
    };
    return (
      <PageRow key={tab.id} tab={tab} active={state.activeTabId === tab.id} expanded={expanded}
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
    <nav id="browser-rail" className={`browser-rail${expanded ? ' is-expanded' : ''}`} aria-label="Web pages">
      <button type="button" className="browser-rail__action browser-rail__toggle" onClick={onToggle}
        title={expanded ? 'Collapse web pages' : 'Expand web pages'} aria-label={expanded ? 'Collapse web pages' : 'Expand web pages'} aria-expanded={expanded}>
        {expanded ? <PanelLeftClose size={16} strokeWidth={1.7} /> : <PanelLeftOpen size={16} strokeWidth={1.7} />}
        {expanded && <span>Web pages</span>}
      </button>
      <button type="button" className={`browser-rail__action${state.activeTabId === null ? ' is-active' : ''}`}
        onClick={onApp} title="Back to Shifting" aria-label="Back to Shifting" aria-current={state.activeTabId === null ? 'page' : undefined}>
        <Ship size={16} strokeWidth={1.7} />{expanded && <span>Shifting</span>}
      </button>
      <div className="browser-rail__pages">
        {state.spaces.length < 2 ? pages(state.tabs, state.spaces[0]?.id ?? '', '') : state.spaces.map(space => (
          <section key={space.id} className="browser-rail__space" aria-label={`${space.name} space`}>
            <div className="browser-rail__space-head" title={`Pages in ${space.name} share its sign-ins`}>
              <SpaceTile space={space} spaces={state.spaces} />
              {expanded && <span className="browser-rail__space-name">{space.name}</span>}
              {expanded && <button type="button" className="browser-rail__tool browser-rail__space-new" onClick={() => onNewPage(space.id)}
                title={`Open a new page in ${space.name}`} aria-label={`New page in ${space.name}`}><Plus size={14} /></button>}
            </div>
            {pages(state.tabs.filter(tab => tab.spaceId === space.id), space.id, `${space.name}: `)}
          </section>
        ))}
        <button type="button" className="browser-rail__action browser-rail__new"
          onClick={() => onNewPage()} title="Open a new web page" aria-label="Open a new web page">
          <Plus size={18} strokeWidth={1.7} />{expanded && <span>New page</span>}
        </button>
        {expanded && state.tabs.length === 0 && <p className="browser-rail__empty">Open a page, then pin it here.</p>}
      </div>
      {error && <div className="browser-rail__error" role="alert" title={error}><TriangleAlert size={16} strokeWidth={1.7} />{expanded && <span>{error}</span>}</div>}
    </nav>
  );
}
