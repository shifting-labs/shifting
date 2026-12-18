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
import { Check, ChevronDown, CircleDashed, MessagesSquare, Network, PanelRight, SearchCheck, X } from 'lucide-react';
import { useCallback, useLayoutEffect, useRef, useState, type ReactNode } from 'react';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import { WorkStatus } from '@shifting/ui/slate';
import { setPinned, usePinnedItems, type PinnedItem } from '../home/pinned';
import { moveTab } from '../tabNavigation';
import { useRenameDraft } from '../renameDraft';
import '../css/top-bar.css';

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

export type PanelExtra = { key: string; label: string; count: number; running?: boolean; onClose: () => void };
export type Reviewer = { tip: string; findings?: number; dot?: 'reviewing' | 'failed'; onOpen: () => void };

export function TaskPanelBar({ reviewer, onHidePanel, lead, trailing }: {
  reviewer?: Reviewer | null;
  onHidePanel?: () => void;
  lead?: ReactNode;
  trailing?: ReactNode;
}): React.JSX.Element {
  const bar = useRef<HTMLDivElement>(null);
  const [narrow, setNarrow] = useState(false);
  useLayoutEffect(() => {
    if (!bar.current) return;
    // Leave room for the PR picker and actions beside the full Assistant field.
    const observer = new ResizeObserver(([entry]) => setNarrow(entry.contentRect.width < 660));
    observer.observe(bar.current);
    return () => observer.disconnect();
  }, []);
  return <div ref={bar} className={`tb-task${narrow ? ' is-narrow' : ''}`}>
    <div className="tb-panel">
      {lead}
      <span className="tb-gap" />
      {reviewer && <button type="button" className="tb-view tb-reviewer" title={reviewer.tip} aria-label={reviewer.tip} onClick={reviewer.onOpen}>
        <SearchCheck aria-hidden="true" />
        {reviewer.findings !== undefined && reviewer.findings > 0 && <span className="tb-reviewer__count">{reviewer.findings}</span>}
        {reviewer.dot !== undefined && <WorkStatus className="tb-status" status={reviewer.dot === 'failed' ? 'failed' : 'running'} label={reviewer.dot === 'failed' ? 'Review failed' : 'Reviewing'} />}
      </button>}
      {trailing}
      {onHidePanel !== undefined && <button type="button" className="tb-view" aria-label="Hide side panel" title="Hide side panel" aria-pressed="true" onClick={onHidePanel}>
        <PanelRight aria-hidden="true" />
      </button>}
    </div>
  </div>;
}

/** A view the conversation opened, such as Subagents or Discussions: icon and count, closed by its × or Backspace. Both bars draw this one. */
export function PanelExtraTab({ extra, active, onSelect }: { extra: PanelExtra; active: boolean; onSelect: () => void }): React.JSX.Element {
  return <span className={`tb-extra${active ? ' is-active' : ''}`}>
    <button type="button" role="tab" className="tb-view" aria-selected={active} aria-label={extra.label} tabIndex={active ? 0 : -1}
      title={extra.count > 0 ? `${extra.label} · ${extra.count}` : extra.label} onClick={onSelect}
      onKeyDown={event => {
        if (event.key === 'Backspace' || event.key === 'Delete') { event.preventDefault(); extra.onClose(); }
        else moveTab(event);
      }}>
      {extra.key === 'agents' ? <Network aria-hidden="true" /> : <MessagesSquare aria-hidden="true" />}
      {extra.count > 0 && <span>{extra.count}</span>}
      {extra.running === true && <WorkStatus className="tb-status" status="running" />}
    </button>
    <button type="button" className="tb-extra__close" aria-label={`Close ${extra.label}`} title={`Close ${extra.label}`} onClick={extra.onClose}><X aria-hidden="true" /></button>
  </span>;
}
