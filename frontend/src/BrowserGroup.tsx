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
import { useState, type FormEvent, type MouseEvent } from 'react';
import { Button } from '@shifting/ui/slate';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import { Columns2, Ellipsis, EyeOff, Layers, LoaderCircle, LogIn, Pencil, Plus, Radio, Settings2, Trash2, TriangleAlert, X } from 'lucide-react';
import { ConfirmDialog } from './ConfirmDialog';
import { PageIcon } from './BrowserTiles';
import { MenuItem } from './PageMenu';
import { SlackMark } from './slack/SlackMark';
import { fitsGroup, GROUP_TYPES, groupPageName, groupPageState, type GroupPageState } from './browserGroups';
import { useRenameDraft } from './renameDraft';
import type { BrowserGroupType, BrowserSpace, InAppBrowserTab } from './types';
import { normalizeWebAddress } from './webAddress';
import './css/browser-group.css';

/** A group as the app draws it: the space and its pages, in rail order. */
export type BrowserGroup = { space: BrowserSpace & { type: BrowserGroupType }; pages: InAppBrowserTab[] };

const TONES = 6;
const STATE_LABEL: Record<GroupPageState, string> = { live: 'Live', loading: 'Loading', 'signed-out': 'Signed out', 'not-read': 'Not read' };

function message(cause: unknown, fallback: string): string {
  return cause instanceof Error ? cause.message : fallback;
}

export function GroupMark({ type, size = 16 }: { type: BrowserGroupType; size?: number }) {
  return type === 'slack' ? <SlackMark size={size} /> : <Layers size={size} aria-hidden="true" />;
}

/** A workspace's letter in a tint of its own, the same wherever the workspace shows. */
export function WorkspaceTile({ name }: { name: string }) {
  const tone = [...name].reduce((sum, letter) => sum + letter.charCodeAt(0), 0) % TONES;
  return <span className="space-tile" data-tone={tone} aria-hidden="true">{[...name][0]?.toUpperCase() ?? '?'}</span>;
}

/** A page's mark in its group: the workspace's tile for a page the group reads, else the site's icon. */
function PageMark({ type, tab }: { type: BrowserGroupType; tab: InAppBrowserTab }) {
  if (!GROUP_TYPES[type].live || !fitsGroup(type, tab.url)) return <PageIcon tab={tab} />;
  return <WorkspaceTile name={groupPageName(type, tab)} />;
}

function StateIcon({ state }: { state: GroupPageState }) {
  const props = { size: 14, role: 'img', 'aria-label': STATE_LABEL[state] } as const;
  return <span className={`group-state is-${state}`} title={STATE_LABEL[state]}>
    {state === 'live' ? <Radio {...props} /> : state === 'loading' ? <span className="sh-spinner is-spinning"><LoaderCircle {...props} /></span>
      : state === 'signed-out' ? <LogIn {...props} /> : <EyeOff {...props} />}
  </span>;
}

/**
 * The address box that adds a page to a group. A page the group's type can't read asks first, and is then added as a
 * plain page that isn't read.
 */
function AddPage({ group, onDone }: { group: BrowserGroup['space']; onDone: () => void }) {
  const type = group.type;
  const [address, setAddress] = useState('');
  const [unfit, setUnfit] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const submit = (event?: FormEvent) => {
    event?.preventDefault();
    let url: string;
    try { url = normalizeWebAddress(address); }
    catch (cause) { setError(message(cause, 'Enter a web address.')); return; }
    if (!unfit && !fitsGroup(type, url)) { setUnfit(true); return; }
    setBusy(true);
    void window.bridge.addBrowserGroupPage(group.id, url, unfit).then(onDone, cause => { setError(message(cause, 'Unable to add the page.')); setBusy(false); });
  };
  const kind = GROUP_TYPES[type];
  return <form className="group-add" onSubmit={submit}>
    <input className="group-add__field" aria-label="Address" value={address} autoFocus disabled={busy} placeholder={type === 'slack' ? 'acme.slack.com' : 'Address'}
      spellCheck={false} onChange={event => { setAddress(event.target.value); setUnfit(false); setError(null); }} />
    {unfit && <div className="group-add__warn" role="alert">
      <span className="group-tile is-warn" aria-hidden="true"><TriangleAlert size={14} /></span>
      <span><span className="group-add__title">Not a {kind.label} page</span>
        <span className="group-add__detail">Shifting can't read messages from it. Added anyway, it's a plain page in this group.</span></span>
    </div>}
    {error !== null && <div className="group-add__error" role="alert">{error}</div>}
    <div className="group-add__buttons">
      <Button variant="outline" size="sm" type="button" onClick={onDone}>Cancel</Button>
      <Button size="sm" type="submit" disabled={busy || address.trim() === ''}>{unfit ? 'Add anyway' : 'Add page'}</Button>
    </div>
  </form>;
}

/** What removing a page says: a page the group reads moves to scheduled checks and stays signed in. */
function RemovePage({ group, tab, onDone, onError }: { group: BrowserGroup['space']; tab: InAppBrowserTab; onDone: () => void; onError: (message: string) => void }) {
  const name = groupPageName(group.type, tab);
  const read = GROUP_TYPES[group.type].live && fitsGroup(group.type, tab.url);
  return <ConfirmDialog title={`Remove ${name} from ${group.name}?`} confirmLabel="Remove page" destructive onCancel={onDone}
    onConfirm={() => { void window.bridge.removeBrowserGroupPage(tab.id).catch(cause => onError(message(cause, 'Unable to remove the page.'))); onDone(); }}>
    <p>{read ? `You stay signed in. ${name} moves to checks every 15 minutes; change that in Settings.` : 'The page closes. The group keeps its sign-ins.'}</p>
  </ConfirmDialog>;
}

/**
 * The group's own row of pages, in place of the address bar: one tab each, with how it stands, then Add a page, then
 * Settings for a type that has them. The browser keeps whether Add a page is open, since its box opens over the page.
 */
export function GroupTabs({ group, activeId, settings = null, adding, onAdding: setAdding, onError }: {
  group: BrowserGroup; activeId: string; settings?: { open: boolean; onOpen: (open: boolean) => void } | null;
  adding: boolean; onAdding: (open: boolean) => void; onError: (message: string) => void;
}) {
  const { space, pages } = group;
  const [removing, setRemoving] = useState<InAppBrowserTab | null>(null);
  const addHost = usePopoverDismiss<HTMLSpanElement>(() => setAdding(false), false, adding);
  const select = (id: string) => {
    settings?.onOpen(false);
    void window.bridge.selectInAppBrowserTab(id).catch(cause => onError(message(cause, 'Unable to open the page.')));
  };
  const on = (id: string) => id === activeId && settings?.open !== true;
  return <div className="group-tabs" role="tablist" aria-label={`${space.name} pages`}>
    {pages.map(tab => {
      const name = groupPageName(space.type, tab);
      const state = groupPageState(space.type, tab);
      const remove = (event: MouseEvent) => { event.preventDefault(); event.stopPropagation(); setRemoving(tab); };
      return <span key={tab.id} className={`group-tab${on(tab.id) ? ' is-on' : ''}`} onContextMenu={remove}>
        <button type="button" role="tab" aria-selected={on(tab.id)} className="group-tab__page" onClick={() => select(tab.id)}
          title={[name, state === 'not-read' ? `${tab.url} · not read` : state === null ? null : STATE_LABEL[state]].filter(Boolean).join(' · ')}>
          <PageMark type={space.type} tab={tab} />
          <span className="group-tab__name">{name}</span>
          {state !== null && <StateIcon state={state} />}
        </button>
        <button type="button" className="group-tab__remove" aria-label={`Remove ${name}`} title="Remove this page from the group" onClick={remove}><X size={12} /></button>
      </span>;
    })}
    <span ref={addHost} className="group-tabs__add">
      <button type="button" className="inapp-browser__nav-btn" aria-label="Add a page" title="Add a page" aria-expanded={adding} onClick={() => setAdding(!adding)}>
        <Plus size={16} />
      </button>
      {adding && <div className="group-pop" role="dialog" aria-label="Add a page"><AddPage group={space} onDone={() => setAdding(false)} /></div>}
    </span>
    {settings !== null && <span className={`group-tab group-tab--settings${settings.open ? ' is-on' : ''}`}>
      <button type="button" role="tab" aria-selected={settings.open} className="group-tab__page" aria-label="Settings" title="Settings" onClick={() => settings.onOpen(true)}>
        <Settings2 size={14} aria-hidden="true" /><span className="group-tab__name">Settings</span>
      </button>
    </span>}
    {removing !== null && <RemovePage group={space} tab={removing} onDone={() => setRemoving(null)} onError={onError} />}
  </div>;
}

/** Makes a group: a name, a type that stays, and its first page, where a Slack group signs in next. */
export function NewGroupDialog({ onCancel, onMade }: { onCancel: () => void; onMade: (id: string) => void }) {
  const [name, setName] = useState('Slack');
  const [type, setType] = useState<BrowserGroupType>('slack');
  const [address, setAddress] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const create = () => {
    setBusy(true);
    setError(null);
    void window.bridge.addBrowserGroup(name, type, address.trim() || undefined).then(onMade, cause => { setError(message(cause, 'Unable to make the group.')); setBusy(false); });
  };
  const pick = (next: BrowserGroupType) => {
    if (name === GROUP_TYPES[type].label) setName(GROUP_TYPES[next].label);
    setType(next);
  };
  return <ConfirmDialog title="New group" confirmLabel="Create group" busy={busy} confirmDisabled={name.trim() === ''} onConfirm={create} onCancel={onCancel}>
    <div className="group-new">
      <label className="group-new__field"><span>Name</span>
        <input value={name} maxLength={40} autoFocus onChange={event => setName(event.target.value)} /></label>
      <div className="group-new__field" role="radiogroup" aria-label="Type">
        <span>Type</span>
        <div className="group-new__types">
          {(['slack', 'plain'] as const).map(option => <button key={option} type="button" role="radio" aria-checked={type === option}
            className={`group-new__type${type === option ? ' is-on' : ''}`} onClick={() => pick(option)}>
            <span className="group-new__radio" aria-hidden="true" />
            <span><span className="group-new__type-name"><GroupMark type={option} />{GROUP_TYPES[option].label}</span>
              <span className="group-new__hint">{option === 'slack' ? 'Reads new messages and brings what needs you to Home' : 'Holds pinned pages'}</span></span>
          </button>)}
        </div>
        <span className="group-new__hint">Set once. The group keeps its own sign-ins.</span>
      </div>
      <label className="group-new__field"><span>{type === 'slack' ? 'First workspace' : 'First page'}</span>
        <input value={address} placeholder={type === 'slack' ? 'acme.slack.com' : 'Address'} spellCheck={false}
          onChange={event => setAddress(event.target.value)} onKeyDown={event => { if (event.key === 'Enter' && name.trim()) create(); }} />
        {type === 'slack' && <span className="group-new__hint">You sign in on Slack's own page next.</span>}</label>
      {error !== null && <div className="group-add__error" role="alert">{error}</div>}
    </div>
  </ConfirmDialog>;
}

/**
 * A group's row in the column: its mark, name and, for a group Shifting reads, how many of its items wait on Home and
 * whether a page needs signing in again. Folded, those show as a badge and a dot.
 */
export function GroupRow({ group, active, expanded, waiting, onOpen, onBeside, onError }: {
  group: BrowserGroup;
  active: boolean;
  expanded: boolean;
  /** Items of this group waiting on Home; zero shows nothing. */
  waiting: number;
  onOpen: () => void;
  onBeside: () => void;
  onError: (message: string) => void;
}) {
  const { space, pages } = group;
  const [menu, setMenu] = useState(false);
  const [removing, setRemoving] = useState(false);
  // An empty group has no page to open, so opening it asks for one.
  const [adding, setAdding] = useState(false);
  const menuHost = usePopoverDismiss<HTMLDivElement>(() => setMenu(false), true, menu);
  const addHost = usePopoverDismiss<HTMLDivElement>(() => setAdding(false), true, adding);
  const rename = useRenameDraft(space.name, name => void window.bridge.renameBrowserSpace(space.id, name).catch(cause => onError(message(cause, 'Unable to rename the group.'))));
  const signedOut = pages.filter(tab => groupPageState(space.type, tab) === 'signed-out');
  const running = GROUP_TYPES[space.type].live ? pages.filter(tab => fitsGroup(space.type, tab.url)).length : 0;
  const tip = [space.name, running > 0 ? `${running} ${running === 1 ? 'page' : 'pages'} running` : `${pages.length} ${pages.length === 1 ? 'page' : 'pages'}`,
    ...signedOut.map(tab => `${groupPageName(space.type, tab)} needs signing in`), waiting > 0 ? `${waiting} on Home` : null].filter(Boolean).join(' · ');
  return <div className={`browser-rail__row group-row${active ? ' is-active' : ''}`} onContextMenu={event => { event.preventDefault(); setMenu(true); }}>
    {rename.editing
      ? <span className="browser-rail__page"><span className="browser-rail__icon"><GroupMark type={space.type} /></span>
        <input className="browser-rail__rename" {...rename.inputProps} aria-label="Group name" /></span>
      : <button type="button" className="browser-rail__page" onClick={() => pages.length === 0 ? setAdding(open => !open) : onOpen()} title={tip} aria-current={active ? 'page' : undefined}
        aria-label={`${space.name} group${waiting > 0 ? `, ${waiting} on Home` : ''}${signedOut.length > 0 ? ', needs signing in' : ''}`}>
        <span className="browser-rail__icon">
          <GroupMark type={space.type} />
          {!expanded && waiting > 0 && <span className="group-row__badge" aria-hidden="true">{waiting}</span>}
          {!expanded && signedOut.length > 0 && <span className="group-row__dot" aria-hidden="true" />}
        </span>
        {expanded && <span className="browser-rail__label">{space.name}</span>}
        {expanded && (waiting > 0 || signedOut.length > 0) && <span className="group-row__meta">
          {signedOut.length > 0 && <LogIn size={14} className="group-row__out" aria-hidden="true" />}
          {waiting > 0 && <span>{waiting}</span>}
        </span>}
      </button>}
    {expanded && !rename.editing && <button type="button" className="browser-rail__tool" aria-label={`${space.name} group menu`} aria-expanded={menu}
      onClick={() => setMenu(open => !open)}><Ellipsis size={14} /></button>}
    {menu && <div ref={menuHost} className="page-menu group-menu" role="menu" aria-label={`${space.name} group`}>
      <MenuItem icon={<Columns2 size={14} />} label="Open beside the app" disabled={pages.length === 0} onSelect={() => { setMenu(false); onBeside(); }} />
      <MenuItem icon={<Pencil size={14} />} label="Rename" onSelect={() => { setMenu(false); rename.start(); }} />
      <div className="page-menu__sep" role="separator" />
      <MenuItem icon={<Trash2 size={14} />} label="Remove group" disabled={pages.length > 0}
        detail={pages.length > 0 ? `Remove its ${pages.length === 1 ? 'page' : `${pages.length} pages`} first` : undefined}
        onSelect={() => { setMenu(false); setRemoving(true); }} />
    </div>}
    {adding && <div ref={addHost} className="group-pop group-row__add" role="dialog" aria-label={`Add a page to ${space.name}`}>
      <span className="group-add__detail">{space.type === 'slack' ? 'No pages yet. Add a Slack workspace to read it here.' : 'No pages yet. Add one to keep it here.'}</span>
      <AddPage group={space} onDone={() => setAdding(false)} />
    </div>}
    {removing && <ConfirmDialog title={`Remove the ${space.name} group?`} confirmLabel="Remove group" destructive onCancel={() => setRemoving(false)}
      onConfirm={() => { setRemoving(false); void window.bridge.removeBrowserSpace(space.id).catch(cause => onError(message(cause, 'Unable to remove the group.'))); }}>
      <p>{GROUP_TYPES[space.type].live
        ? 'Its sign-ins go with it, so its workspaces stop being checked. Cards already on Home stay.'
        : 'Its sign-ins and site data go with it.'}</p>
    </ConfirmDialog>}
  </div>;
}
