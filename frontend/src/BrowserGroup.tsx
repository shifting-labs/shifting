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
import { Columns2, Ellipsis, EyeOff, Globe, Layers, LoaderCircle, LogIn, Pencil, Plus, Radio, Settings2, Trash2, X } from 'lucide-react';
import { ConfirmDialog } from './ConfirmDialog';
import { PageIcon } from './BrowserTiles';
import { MenuItem } from './PageMenu';
import { SlackMark } from './slack/SlackMark';
import { fitsType, groupPageName, groupPageState, PAGE_TYPES, typeFor, type GroupPageState } from './browserGroups';
import { useRenameDraft } from './renameDraft';
import type { BrowserSpace, InAppBrowserTab, PageType } from './types';
import { normalizeWebAddress } from './webAddress';
import './css/browser-group.css';

/** A group as the app draws it: the space and its pages, in rail order. */
export type BrowserGroup = { space: BrowserSpace; pages: InAppBrowserTab[] };

const TONES = 6;
const STATE_LABEL: Record<GroupPageState, string> = { live: 'Live', loading: 'Loading', 'signed-out': 'Signed out', 'not-read': 'Not read' };

function message(cause: unknown, fallback: string): string {
  return cause instanceof Error ? cause.message : fallback;
}

export function GroupMark({ size = 16 }: { size?: number }) {
  return <Layers size={size} aria-hidden="true" />;
}

/** A workspace's letter in a tint of its own, the same wherever the workspace shows. */
export function WorkspaceTile({ name }: { name: string }) {
  const tone = [...name].reduce((sum, letter) => sum + letter.charCodeAt(0), 0) % TONES;
  return <span className="space-tile" data-tone={tone} aria-hidden="true">{[...name][0]?.toUpperCase() ?? '?'}</span>;
}

/** Whether Shifting reads the page: its type is live and its address fits that type. */
function read(tab: InAppBrowserTab): boolean {
  return PAGE_TYPES[tab.type].live && fitsType(tab.type, tab.url);
}

/** A page's mark in its group: the workspace's tile for a page Shifting reads, else the site's icon. */
function PageMark({ tab }: { tab: InAppBrowserTab }) {
  return read(tab) ? <WorkspaceTile name={groupPageName(tab)} /> : <PageIcon tab={tab} />;
}

/** The type a typed address starts as, and whether it can be Slack; a type the user picked holds while it fits. */
function addressType(address: string, picked: PageType | null): { type: PageType; slack: boolean } {
  let url: string | null = null;
  try { url = address.trim() ? normalizeWebAddress(address) : null; }
  catch { url = null; }
  const slack = url !== null && fitsType('slack', url);
  return { type: picked === 'slack' && !slack ? 'plain' : picked ?? (url === null ? 'plain' : typeFor(url)), slack };
}

/** Plain or Slack for a page; Slack only for a Slack address. */
function TypeChoice({ value, slack, onPick }: { value: PageType; slack: boolean; onPick: (type: PageType) => void }) {
  return <div className="group-new__types" role="radiogroup" aria-label="Type">
    {(['plain', 'slack'] as const).map(option => <button key={option} type="button" role="radio" aria-checked={value === option}
      disabled={option === 'slack' && !slack} className={`group-new__type${value === option ? ' is-on' : ''}`} onClick={() => onPick(option)}>
      <span className="group-new__radio" aria-hidden="true" />
      <span><span className="group-new__type-name">{option === 'slack' ? <SlackMark size={16} /> : <Globe size={16} aria-hidden="true" />}{PAGE_TYPES[option].label}</span>
        <span className="group-new__hint">{option === 'plain' ? 'A page you keep open' : slack ? 'Reads new messages and brings what needs you to Home' : 'Only for a slack.com address'}</span></span>
    </button>)}
  </div>;
}

function StateIcon({ state }: { state: GroupPageState }) {
  const props = { size: 14, role: 'img', 'aria-label': STATE_LABEL[state] } as const;
  return <span className={`group-state is-${state}`} title={STATE_LABEL[state]}>
    {state === 'live' ? <Radio {...props} /> : state === 'loading' ? <span className="sh-spinner is-spinning"><LoaderCircle {...props} /></span>
      : state === 'signed-out' ? <LogIn {...props} /> : <EyeOff {...props} />}
  </span>;
}

/** The address box that adds a page to a group, with the page's type. */
function AddPage({ group, onDone }: { group: BrowserSpace; onDone: () => void }) {
  const [address, setAddress] = useState('');
  const [picked, setPicked] = useState<PageType | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const { type, slack } = addressType(address, picked);
  const submit = (event?: FormEvent) => {
    event?.preventDefault();
    let url: string;
    try { url = normalizeWebAddress(address); }
    catch (cause) { setError(message(cause, 'Enter a web address.')); return; }
    setBusy(true);
    void window.bridge.addBrowserGroupPage(group.id, url, type).then(onDone, cause => { setError(message(cause, 'Unable to add the page.')); setBusy(false); });
  };
  return <form className="group-add" onSubmit={submit}>
    <input className="group-add__field" aria-label="Address" value={address} autoFocus disabled={busy} placeholder="Address"
      spellCheck={false} onChange={event => { setAddress(event.target.value); setError(null); }} />
    <TypeChoice value={type} slack={slack} onPick={setPicked} />
    {error !== null && <div className="group-add__error" role="alert">{error}</div>}
    <div className="group-add__buttons">
      <Button variant="outline" size="sm" type="button" onClick={onDone}>Cancel</Button>
      <Button size="sm" type="submit" disabled={busy || address.trim() === ''}>Add page</Button>
    </div>
  </form>;
}

/** What removing a page says: a page the group reads moves to scheduled checks and stays signed in. */
function RemovePage({ group, tab, onDone, onError }: { group: BrowserSpace; tab: InAppBrowserTab; onDone: () => void; onError: (message: string) => void }) {
  const name = groupPageName(tab);
  return <ConfirmDialog title={`Remove ${name} from ${group.name}?`} confirmLabel="Remove page" destructive onCancel={onDone}
    onConfirm={() => { void window.bridge.removeBrowserGroupPage(tab.id).catch(cause => onError(message(cause, 'Unable to remove the page.'))); onDone(); }}>
    <p>{read(tab) ? `You stay signed in. ${name} moves to checks every 15 minutes; change that in Settings.` : 'The page closes. The group keeps its sign-ins.'}</p>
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
      const name = groupPageName(tab);
      const state = groupPageState(tab);
      const remove = (event: MouseEvent) => { event.preventDefault(); event.stopPropagation(); setRemoving(tab); };
      return <span key={tab.id} className={`group-tab${on(tab.id) ? ' is-on' : ''}`} onContextMenu={remove}>
        <button type="button" role="tab" aria-selected={on(tab.id)} className="group-tab__page" onClick={() => select(tab.id)}
          title={[name, state === 'not-read' ? `${tab.url} · not read` : state === null ? null : STATE_LABEL[state]].filter(Boolean).join(' · ')}>
          <PageMark tab={tab} />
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

/** Makes a group: a name and, if given, its first page with that page's type; more pages are added from the group. */
export function NewGroupDialog({ onCancel, onMade }: { onCancel: () => void; onMade: (id: string) => void }) {
  const [name, setName] = useState('');
  const [address, setAddress] = useState('');
  const [picked, setPicked] = useState<PageType | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const { type, slack } = addressType(address, picked);
  const create = () => {
    setBusy(true);
    setError(null);
    void window.bridge.addBrowserGroup(name, address.trim() ? [{ url: address.trim(), type }] : []).then(onMade, cause => { setError(message(cause, 'Unable to make the group.')); setBusy(false); });
  };
  return <ConfirmDialog title="New group" confirmLabel="Create group" busy={busy} confirmDisabled={name.trim() === ''} onConfirm={create} onCancel={onCancel}>
    <div className="group-new">
      <label className="group-new__field"><span>Name</span>
        <input value={name} maxLength={40} autoFocus placeholder="Team chat" onChange={event => setName(event.target.value)} /></label>
      <label className="group-new__field"><span>First page</span>
        <input value={address} placeholder="Address" spellCheck={false}
          onChange={event => setAddress(event.target.value)} onKeyDown={event => { if (event.key === 'Enter' && name.trim()) create(); }} /></label>
      <div className="group-new__field"><span>Type</span><TypeChoice value={type} slack={slack} onPick={setPicked} /></div>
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
  const signedOut = pages.filter(tab => groupPageState(tab) === 'signed-out');
  const running = pages.filter(read).length;
  const tip = [space.name, running > 0 ? `${running} ${running === 1 ? 'page' : 'pages'} running` : `${pages.length} ${pages.length === 1 ? 'page' : 'pages'}`,
    ...signedOut.map(tab => `${groupPageName(tab)} needs signing in`), waiting > 0 ? `${waiting} on Home` : null].filter(Boolean).join(' · ');
  return <div className={`browser-rail__row group-row${active ? ' is-active' : ''}`} onContextMenu={event => { event.preventDefault(); setMenu(true); }}>
    {rename.editing
      ? <span className="browser-rail__page"><span className="browser-rail__icon"><GroupMark /></span>
        <input className="browser-rail__rename" {...rename.inputProps} aria-label="Group name" /></span>
      : <button type="button" className="browser-rail__page" onClick={() => pages.length === 0 ? setAdding(open => !open) : onOpen()} title={tip} aria-current={active ? 'page' : undefined}
        aria-label={`${space.name} group${waiting > 0 ? `, ${waiting} on Home` : ''}${signedOut.length > 0 ? ', needs signing in' : ''}`}>
        <span className="browser-rail__icon">
          <GroupMark />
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
      <span className="group-add__detail">No pages yet. Add one to keep it here.</span>
      <AddPage group={space} onDone={() => setAdding(false)} />
    </div>}
    {removing && <ConfirmDialog title={`Remove the ${space.name} group?`} confirmLabel="Remove group" destructive onCancel={() => setRemoving(false)}
      onConfirm={() => { setRemoving(false); void window.bridge.removeBrowserSpace(space.id).catch(cause => onError(message(cause, 'Unable to remove the group.'))); }}>
      <p>Its sign-ins and site data go with it, so Slack workspaces signed in there stop being checked. Cards already on Home stay.</p>
    </ConfirmDialog>}
  </div>;
}
