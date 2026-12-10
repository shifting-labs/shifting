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
import { Check, ChevronDown, CircleDashed, FileDiff, GitPullRequest, List, MessagesSquare, Network, PanelRight, SearchCheck, X } from 'lucide-react';
import { useCallback, useState, type ReactNode } from 'react';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import { setPinned, usePinnedItems, type PinnedItem } from '../home/pinned';
import { useRenameDraft } from '../renameDraft';
import '../css/top-bar.css';

/*
 * One top bar over both panes, split where they split: the task's half names it and holds its menu and state; the panel's
 * half switches the panel with icons, labels in tooltips.
 */

export type StateKind = 'running' | 'approval' | 'waiting' | 'connecting' | 'idle' | 'closing' | 'completed' | 'failed' | 'blocked';

/** Where the task stands, as one chip; a long activity line shrinks with an ellipsis. */
export function StateChip({ kind, label }: { kind: StateKind; label: string }): React.JSX.Element {
  const spin = kind === 'running' || kind === 'connecting' || kind === 'closing';
  return <span className={`tb-state is-${kind}`} title={label}>
    {spin ? <CircleDashed className="tb-state__spin" aria-hidden="true" />
      : kind === 'completed' ? <Check aria-hidden="true" />
        : kind === 'failed' || kind === 'blocked' ? <X aria-hidden="true" /> : <i aria-hidden="true" />}
    <span>{label}</span>
  </span>;
}

/** The task's title, opening its menu: Rename, Pin, Mark complete and Archive. Double-clicking the title still renames. */
export function TaskTitleMenu({ title, suffix, provisional = false, onRename, pin, complete, archive, extra = [] }: {
  title: string;
  /** Sits after the title, such as a pull request's number. */
  suffix?: string;
  provisional?: boolean;
  onRename?: (title: string) => void;
  pin?: PinnedItem;
  complete?: { onComplete: () => void; disabled: boolean; reason: string };
  archive?: { archived: boolean; disabled: boolean; onArchive: (archived: boolean) => void };
  /** Further items, such as Open on GitHub. */
  extra?: { label: string; onSelect: () => void }[];
}): React.JSX.Element {
  const rename = useRenameDraft(title, onRename);
  const [open, setOpen] = useState(false);
  const close = useCallback(() => setOpen(false), []);
  const menu = usePopoverDismiss<HTMLDivElement>(close, true, open);
  const pinned = usePinnedItems().some(candidate => pin !== undefined && candidate.key === pin.key);
  const className = `tb-title${provisional ? ' is-provisional' : ''}`;
  if (rename.editing) return <input className="agt-title-edit" {...rename.inputProps} />;
  const hasMenu = onRename !== undefined || pin !== undefined || complete !== undefined || archive !== undefined || extra.length > 0;
  if (!hasMenu) return <span className={className} title={title}><span>{title}</span></span>;
  const run = (action: () => void) => () => { setOpen(false); action(); };
  return <span className="tb-title-host">
    <button type="button" className={className} aria-haspopup="menu" aria-expanded={open}
      title={provisional ? `${title} · using your first message while a short name is generated` : title}
      onClick={() => setOpen(value => !value)} onDoubleClick={() => { setOpen(false); rename.start(); }}>
      <span>{title}</span>{suffix !== undefined && <span className="tb-title__suffix">{suffix}</span>}<ChevronDown aria-hidden="true" />
    </button>
    <div ref={menu} className="tb-menu" role="menu" aria-label="Task" hidden={!open}>
      {onRename !== undefined && <button type="button" role="menuitem" title="Double-click the title to rename too" onClick={run(rename.start)}>Rename</button>}
      {pin !== undefined && <button type="button" role="menuitem" onClick={run(() => setPinned(pin, !pinned))}>{pinned ? 'Unpin' : 'Pin'}</button>}
      {extra.map(item => <button key={item.label} type="button" role="menuitem" onClick={run(item.onSelect)}>{item.label}</button>)}
      {complete !== undefined && <button type="button" role="menuitem" aria-disabled={complete.disabled} title={complete.reason}
        onClick={complete.disabled ? undefined : run(complete.onComplete)}>Mark complete</button>}
      {archive !== undefined && <>
        <hr />
        <button type="button" role="menuitem" aria-disabled={archive.disabled}
          onClick={archive.disabled ? undefined : run(() => archive.onArchive(!archive.archived))}>{archive.archived ? 'Restore' : 'Archive'}</button>
      </>}
    </div>
  </span>;
}

/** The IDE: a window with its file tree and code, so it never reads as a terminal. */
export function IdeIcon(): React.JSX.Element {
  // On Lucide's 24 grid, so the bar's one stroke width draws it as heavy as its neighbors.
  return <svg className="lucide" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
    <rect x="3" y="3.75" width="18" height="16.5" rx="2.25" /><path d="M3 8.25h18M7.875 8.25v12M13.35 12 11.4 14.25l1.95 2.25M16.65 12l1.95 2.25-1.95 2.25" />
  </svg>;
}

export const VIEW_ICONS = { pr: <GitPullRequest aria-hidden="true" />, changes: <FileDiff aria-hidden="true" />, summary: <List aria-hidden="true" />, code: <IdeIcon /> };

export type PanelView = { key: string; label: string; icon: ReactNode; count?: number; disabled?: string };
export type PanelExtra = { key: string; label: string; count: number; running?: boolean; onClose: () => void };
export type Reviewer = { tip: string; findings?: number; dot?: 'reviewing' | 'failed'; onOpen: () => void };

/** The panel's half of the bar: its views, Reviewer, the views the conversation opened, the active view's own controls, then the panel toggle. */
export function TaskPanelBar({ views, active, onSelect, reviewer, extras, onHidePanel, lead, trailing }: {
  views: PanelView[];
  active: string;
  onSelect: (key: string) => void;
  reviewer?: Reviewer | null;
  extras: PanelExtra[];
  onHidePanel?: () => void;
  /** The active view's own controls after the views, such as which pull request is on screen. */
  lead?: ReactNode;
  /** The active view's actions before the panel toggle. */
  trailing?: ReactNode;
}): React.JSX.Element {
  return <div className="tb-panel" role="tablist" aria-label="Side panel">
    <PanelViewButtons views={views} active={active} onSelect={onSelect} />
    {(reviewer || extras.length > 0) && <span className="tb-sep" aria-hidden="true" />}
    {reviewer && <button type="button" className="tb-view tb-reviewer" title={reviewer.tip} aria-label={reviewer.tip} onClick={reviewer.onOpen}>
      <SearchCheck aria-hidden="true" />
      {reviewer.findings !== undefined && reviewer.findings > 0 && <span className="tb-reviewer__count">{reviewer.findings}</span>}
      {reviewer.dot !== undefined && <i className={`tb-dot is-${reviewer.dot}`} aria-hidden="true" />}
    </button>}
    {extras.map(extra => <PanelExtraTab key={extra.key} extra={extra} active={active === extra.key} onSelect={() => onSelect(extra.key)} />)}
    {lead !== null && lead !== undefined && lead !== false && <><span className="tb-sep" aria-hidden="true" />{lead}</>}
    <span className="tb-gap" />
    {trailing}
    {onHidePanel !== undefined && <button type="button" className="tb-view" aria-label="Hide side panel" title="Hide side panel" aria-pressed="true" onClick={onHidePanel}>
      <PanelRight aria-hidden="true" />
    </button>}
  </div>;
}

/** A view the conversation opened, such as Subagents or Discussions: icon and count, closed by its × or Backspace. Both bars draw this one. */
export function PanelExtraTab({ extra, active, onSelect }: { extra: PanelExtra; active: boolean; onSelect: () => void }): React.JSX.Element {
  return <span className={`tb-extra${active ? ' is-active' : ''}`}>
    <button type="button" role="tab" className="tb-view" aria-selected={active} aria-label={extra.label}
      title={extra.count > 0 ? `${extra.label} · ${extra.count}` : extra.label} onClick={onSelect}
      onKeyDown={event => { if (event.key === 'Backspace' || event.key === 'Delete') { event.preventDefault(); extra.onClose(); } }}>
      {extra.key === 'agents' ? <Network aria-hidden="true" /> : <MessagesSquare aria-hidden="true" />}
      {extra.count > 0 && <span>{extra.count}</span>}
      {extra.running === true && <i className="tb-dot is-reviewing" aria-hidden="true" />}
    </button>
    <button type="button" className="tb-extra__close" aria-label={`Close ${extra.label}`} title={`Close ${extra.label}`} onClick={extra.onClose}><X aria-hidden="true" /></button>
  </span>;
}

/** The panel's views as icon buttons, the label in the tooltip; the PR page's bar draws the same ones. */
export function PanelViewButtons({ views, active, onSelect }: { views: PanelView[]; active: string; onSelect: (key: string) => void }): React.JSX.Element {
  return <>{views.map(view => <button key={view.key} type="button" role="tab" className="tb-view" aria-selected={active === view.key} aria-label={view.label}
    aria-disabled={view.disabled !== undefined} title={view.disabled ?? (view.count === undefined ? view.label : `${view.label} · ${view.count}`)}
    onClick={view.disabled === undefined ? () => onSelect(view.key) : undefined}>
    {view.icon}{view.count !== undefined && view.count > 0 && <span>{view.count}</span>}
  </button>)}</>;
}
