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
import { CircleQuestionMark, LoaderCircle, ListChecks, MessagesSquare, Network, Plus, X } from 'lucide-react';
import { Button, WorkStatus } from '@shifting/ui/slate';
import { useCallback, useState, type ReactNode } from 'react';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import { errorMessage } from '../errorMessage';
import { MoreMenu, type MoreChoice } from '../home/MoreMenu';
import { moveTab } from '../tabNavigation';
import '../css/top-bar.css';

/** The bar over a task's conversation: what it is called, what it is doing, and its menu. */
export function TaskBar({ title, status, marks, menu = [], star, onClose, actions }: {
  title: ReactNode;
  status: 'running' | 'needs-you' | null;
  /** What it waits on, or the tasks it split off. */
  marks?: ReactNode;
  menu?: MoreChoice[];
  star?: ReactNode;
  /** Puts the conversation away and leaves the pull request; absent while there is nothing beside it. */
  onClose?: () => void;
  /** The window's own controls, while this bar is at its right edge. */
  actions?: ReactNode;
}): React.JSX.Element {
  return <header className="task-bar">
    {status === 'running' ? <span className="task-bar__spin" role="img" aria-label="Working"><LoaderCircle aria-hidden="true" /></span>
      : status === 'needs-you' ? <CircleQuestionMark className="task-bar__asks" role="img" aria-label="Needs you" /> : <ListChecks aria-hidden="true" />}
    {title}
    {marks}
    <div className="work-head__tools">
      {star}
      {menu.length > 0 && <MoreMenu options={menu} />}
      {onClose !== undefined && <Button variant="ghost" size="icon-sm" type="button" aria-label="Close the task" title="Close the task" onClick={onClose}><X aria-hidden="true" /></Button>}
      {actions}
    </div>
  </header>;
}

export type PageTab = {
  key: string;
  label: string;
  icon?: ReactNode;
  /** The page's whole name, where the label is short. */
  title?: string;
  count?: number;
  running?: boolean;
  onClose: () => void;
};

/** A page open beside a conversation, as a tab: pressed it shows, and its × or Backspace closes it. */
export function PanelExtraTab({ extra, active, onSelect }: { extra: PageTab; active: boolean; onSelect: () => void }): React.JSX.Element {
  const { count = 0 } = extra;
  return <span className={`tb-extra${active ? ' is-active' : ''}`}>
    <button type="button" role="tab" className="tb-view" aria-selected={active} aria-label={extra.label} tabIndex={active ? 0 : -1}
      title={extra.title ?? (count > 0 ? `${extra.label} · ${count}` : extra.label)} onClick={onSelect}
      onKeyDown={event => {
        if (event.key === 'Backspace' || event.key === 'Delete') { event.preventDefault(); extra.onClose(); }
        else moveTab(event);
      }}>
      {extra.icon ?? (extra.key === 'agents' ? <Network aria-hidden="true" /> : <MessagesSquare aria-hidden="true" />)}
      <span className="tb-view__name">{extra.label}</span>
      {count > 0 && <span className="work-count">{count}</span>}
      {extra.running === true && <WorkStatus className="tb-status" status="running" />}
    </button>
    <button type="button" className="tb-extra__close" aria-label={`Close ${extra.label}`} title="Close" onClick={extra.onClose}><X aria-hidden="true" /></button>
  </span>;
}

/** The pages open beside a conversation, as a browser has its tabs, with the window's own controls at the end. */
export function PageTabs({ tabs, active, onSelect, children, add, tools }: {
  tabs: PageTab[];
  active: string | null;
  onSelect: (key: string) => void;
  /** Tabs the conversation draws itself. */
  children?: ReactNode;
  add?: ReactNode;
  tools?: ReactNode;
}): React.JSX.Element {
  return <div className="page-tabs">
    <div className="page-tabs__list" role="tablist" aria-label="Open pages">
      {tabs.map(tab => <PanelExtraTab key={tab.key} extra={tab} active={tab.key === active} onSelect={() => onSelect(tab.key)} />)}
      {children}
    </div>
    {add}
    <div className="work-head__tools">{tools}</div>
  </div>;
}

/** Opens another page in a tab: one the work already knows, or any other by its link or number. */
export function AddPage({ choices, onOpen }: {
  choices: (Pick<MoreChoice, 'id' | 'label' | 'icon'> & { title?: string; run: () => void })[];
  /** Opens what was pasted; false when it names nothing. */
  onOpen: (text: string) => Promise<boolean>;
}): React.JSX.Element {
  const [open, setOpen] = useState(false);
  const [text, setText] = useState('');
  const [error, setError] = useState<string | null>(null);
  const close = useCallback(() => { setOpen(false); setText(''); setError(null); }, []);
  const popover = usePopoverDismiss<HTMLDivElement>(close, true, open);
  const submit = () => {
    onOpen(text.trim()).then(known => { if (known) close(); else setError('Paste a link, or owner/repo#123.'); }, failure => setError(errorMessage(failure)));
  };
  return <span className="page-tabs__add">
    <Button variant="ghost" size="icon-sm" type="button" aria-label="Open a page" title="Open a page" aria-haspopup="dialog" aria-expanded={open} onClick={() => { if (open) close(); else setOpen(true); }}><Plus aria-hidden="true" /></Button>
    {open && <div ref={popover} className="page-add" role="dialog" aria-label="Open a page">
      {choices.map(choice => <button key={choice.id} type="button" className="pull-details__row" title={choice.title} onClick={() => { close(); choice.run(); }}>
        <span className="pull-details__state">{choice.icon}</span><span className="pull-details__name">{choice.label}</span></button>)}
      <form onSubmit={event => { event.preventDefault(); if (text.trim() !== '') submit(); }}>
        <input autoFocus={choices.length === 0} aria-label="Link or number" placeholder="Paste a link, or owner/repo#123" value={text} onChange={event => { setText(event.target.value); setError(null); }} />
      </form>
      {error !== null && <div className="pull-details__error" role="alert">{error}</div>}
    </div>}
  </span>;
}
