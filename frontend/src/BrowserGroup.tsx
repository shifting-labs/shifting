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
import { useEffect, useState, type FormEvent } from 'react';
import { Button } from '@shifting/ui/slate';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import { ChevronDown, Columns2, Ellipsis, EyeOff, FolderPlus, Globe, Layers, LoaderCircle, LogIn, Pencil, Plus, Radio, Trash2 } from 'lucide-react';
import { ConfirmDialog } from './ConfirmDialog';
import { PageIcon } from './BrowserTiles';
import { MenuItem, TypeItems } from './PageMenu';
import { SlackMark } from './slack/SlackMark';
import { fitsType, GROUP_LIMIT, GROUP_PAGE_LIMIT, groupPageName, groupPageState, PAGE_TYPES, typeFor, unreadOf, type GroupPageState } from './browserGroups';
import { useRenameDraft } from './renameDraft';
import type { BrowserSpace, InAppBrowserTab, PageType, RecentWebPage } from './types';
import { host, normalizeWebAddress } from './webAddress';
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
 * The group's pages down the left of the page, as Slack lists its workspaces: a tile each, ringed while Slack counts new
 * items in it, ringed amber while it waits for a sign-in, and ringed dark for the page in front; then Add a page. The
 * browser keeps which box is open, since each opens over the page.
 */
export function GroupRail({ group, activeId, adding, onAdding: setAdding, menuOf, onMenuOf: setMenuOf, run, onError }: {
  group: BrowserGroup; activeId: string; adding: boolean; onAdding: (open: boolean) => void;
  /** The page whose menu is open, if any. */
  menuOf: string | null; onMenuOf: (id: string | null) => void;
  run: (action: Promise<void>) => void;
  onError: (message: string) => void;
}) {
  const { space, pages } = group;
  const [removing, setRemoving] = useState<InAppBrowserTab | null>(null);
  const addHost = usePopoverDismiss<HTMLSpanElement>(() => setAdding(false), false, adding);
  const menuHost = usePopoverDismiss<HTMLDivElement>(() => setMenuOf(null), true, menuOf !== null);
  const full = pages.length >= GROUP_PAGE_LIMIT;
  // ponytail: the group's own menu (rename, beside the app, remove) stays on its row in the app rail.
  return <nav className="group-rail" aria-label={`${space.name} pages`}>
    <span className="group-rail__name" title={space.name}>{space.name}</span>
    <span className="group-rail__sep" aria-hidden="true" />
    <div className="group-rail__pages" role="tablist" aria-orientation="vertical">
      {pages.map(tab => {
        const name = groupPageName(tab);
        const state = groupPageState(tab);
        const unread = unreadOf(tab);
        const on = tab.id === activeId;
        const words = [name, PAGE_TYPES[tab.type].label, state === null ? null : STATE_LABEL[state], unread > 0 ? `${unread} new` : null].filter(Boolean).join(' · ');
        return <span key={tab.id} className="group-rail__tile">
          <button type="button" role="tab" aria-selected={on} aria-label={words} title={words}
            className={`group-rail__page${on ? ' is-on' : ''}${unread > 0 ? ' is-unread' : state === 'signed-out' ? ' is-out' : ''}`}
            onClick={() => run(window.bridge.selectInAppBrowserTab(tab.id))}
            onContextMenu={event => { event.preventDefault(); setMenuOf(tab.id); }}>
            <PageMark tab={tab} />
          </button>
          {menuOf === tab.id && <div ref={menuHost} className="page-menu group-rail__menu" role="menu" aria-label={name}>
            <div className="page-menu__heading" role="presentation">Type</div>
            <TypeItems tab={tab} run={run} onDone={() => setMenuOf(null)} />
            <div className="page-menu__sep" role="separator" />
            <MenuItem icon={<Trash2 size={14} />} label="Remove from group" onSelect={() => { setMenuOf(null); setRemoving(tab); }} />
          </div>}
        </span>;
      })}
    </div>
    <span ref={addHost} className="group-rail__add">
      <button type="button" className="group-rail__plus" aria-label={`Add a page, ${pages.length} of ${GROUP_PAGE_LIMIT}`} aria-expanded={adding} disabled={full}
        title={full ? `${space.name} holds ${GROUP_PAGE_LIMIT} pages, the most a group can. Remove one to add another.` : 'Add a page'}
        onClick={() => setAdding(!adding)}><Plus size={16} /></button>
      <span className="group-rail__count" aria-hidden="true">{pages.length} of {GROUP_PAGE_LIMIT}</span>
      {adding && <div className="group-pop" role="dialog" aria-label="Add a page"><AddPage group={space} onDone={() => setAdding(false)} /></div>}
    </span>
    {removing !== null && <RemovePage group={space} tab={removing} onDone={() => setRemoving(null)} onError={onError} />}
  </nav>;
}

/** A Slack page's type and how it stands, at the end of the address bar; it opens the page's Type choice. */
export function TypeChip({ tab, open, onOpen, run }: { tab: InAppBrowserTab; open: boolean; onOpen: (open: boolean) => void; run: (action: Promise<void>) => void }) {
  const state = groupPageState(tab);
  const host = usePopoverDismiss<HTMLDivElement>(() => onOpen(false), true, open);
  const label = PAGE_TYPES[tab.type].label;
  return <span className="type-chip__host">
    <button type="button" className={`type-chip${open ? ' is-open' : ''}`} aria-haspopup="menu" aria-expanded={open}
      aria-label={`Type: ${label}${state === null ? '' : `, ${STATE_LABEL[state]}`}. Change the type`}
      title={`${label}${state === null ? '' : ` · ${STATE_LABEL[state]}`}`} onClick={() => onOpen(!open)}>
      {state !== null && <StateIcon state={state} />}
      <span className="type-chip__words">{label}{state !== null && <span className="type-chip__state">· {STATE_LABEL[state]}</span>}</span>
      <ChevronDown size={12} aria-hidden="true" />
    </button>
    {open && <div ref={host} className="page-menu type-chip__menu" role="menu" aria-label="Type"><TypeItems tab={tab} run={run} onDone={() => onOpen(false)} /></div>}
  </span>;
}

type Choice = { url: string; title: string; favicon: string | null; on: boolean; type: PageType };

/** Each address once, newest first, from the pages visited lately. */
function recentPicks(history: RecentWebPage[], taken: Set<string>): Choice[] {
  return history.flatMap(page => {
    if (taken.has(page.url)) return [];
    taken.add(page.url);
    return [{ url: page.url, title: page.title, favicon: page.favicon, on: false, type: typeFor(page.url) }];
  }).slice(0, GROUP_PAGE_LIMIT);
}

/**
 * Makes a group: a name, and up to 8 pages ticked from the pages visited lately or pasted, each with its type. A
 * slack.com page starts as Slack; the others are plain.
 */
export function NewGroupDialog({ first, onCancel, onMade }: { first?: Pick<RecentWebPage, 'url' | 'title' | 'favicon'>; onCancel: () => void; onMade: (id: string) => void }) {
  const [name, setName] = useState('');
  const [picks, setPicks] = useState<Choice[]>(() => first ? [{ ...first, on: true, type: typeFor(first.url) }] : []);
  const [address, setAddress] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    let current = true;
    // A window whose bridge has no history to give, such as Settings in a test, offers only pasted pages.
    void Promise.resolve().then(() => window.bridge.getRecentWebPages()).catch((): RecentWebPage[] => [])
      .then(history => { if (current) setPicks(shown => [...shown, ...recentPicks(history, new Set(shown.map(pick => pick.url)))]); });
    return () => { current = false; };
  }, []);
  const chosen = picks.filter(pick => pick.on);
  const change = (url: string, next: Partial<Choice>) => setPicks(shown => shown.map(pick => pick.url === url ? { ...pick, ...next } : pick));
  const paste = () => {
    let url: string;
    try { url = normalizeWebAddress(address); }
    catch (cause) { setError(message(cause, 'Enter a web address.')); return; }
    setError(null);
    setAddress('');
    if (picks.some(pick => pick.url === url)) change(url, { on: true });
    else setPicks(shown => [{ url, title: host(url, true), favicon: null, on: true, type: typeFor(url) }, ...shown]);
  };
  const create = () => {
    setBusy(true);
    setError(null);
    void window.bridge.addBrowserGroup(name, chosen.map(({ url, type }) => ({ url, type }))).then(onMade, cause => { setError(message(cause, 'Unable to make the group.')); setBusy(false); });
  };
  return <ConfirmDialog title="New group" confirmLabel="Create group" busy={busy} confirmDisabled={name.trim() === ''} onConfirm={create} onCancel={onCancel}>
    <div className="group-new">
      <label className="group-new__field"><span>Name</span>
        <input value={name} maxLength={40} autoFocus placeholder="Team chat" onChange={event => setName(event.target.value)} /></label>
      <div className="group-new__field">
        <span className="group-new__head">Pages<span className="group-new__hint">{chosen.length} of {GROUP_PAGE_LIMIT}</span></span>
        {picks.length > 0 && <div className="group-new__list" role="list" aria-label="Pages">
          {picks.map(pick => {
            const slack = fitsType('slack', pick.url);
            const label = pick.title || host(pick.url, true);
            return <div key={pick.url} role="listitem" className="group-new__pick">
              <label className="group-new__pick-page">
                <input type="checkbox" checked={pick.on} disabled={!pick.on && chosen.length >= GROUP_PAGE_LIMIT} onChange={() => change(pick.url, { on: !pick.on })} />
                <PageIcon tab={pick} />
                <span className="group-new__pick-text"><span>{label}</span><span className="group-new__hint">{host(pick.url, true)}</span></span>
              </label>
              {pick.on && <button type="button" className="type-chip" disabled={!slack} aria-label={`${label} is ${PAGE_TYPES[pick.type].label}${slack ? '. Change the type' : ''}`}
                title={slack ? 'Slack is read for Home; plain is only shown' : 'Only a slack.com page can be Slack'}
                onClick={() => change(pick.url, { type: pick.type === 'slack' ? 'plain' : 'slack' })}>{PAGE_TYPES[pick.type].label}</button>}
            </div>;
          })}
        </div>}
        <div className="group-new__paste">
          <input value={address} placeholder="Or paste an address" aria-label="Page address" spellCheck={false}
            onChange={event => setAddress(event.target.value)} onKeyDown={event => { if (event.key === 'Enter') { event.preventDefault(); paste(); } }} />
          <Button variant="outline" size="sm" type="button" disabled={address.trim() === '' || chosen.length >= GROUP_PAGE_LIMIT} onClick={paste}>Add</Button>
        </div>
        <span className="group-new__hint">The group keeps its own sign-ins, so you sign in again in its pages. A slack.com page starts as Slack, which Shifting reads.</span>
      </div>
      {error !== null && <div className="group-add__error" role="alert">{error}</div>}
    </div>
  </ConfirmDialog>;
}

/** Which of a group's pages have new items and which wait for a sign-in, and the ring that says so: new items first. */
function groupState(pages: InAppBrowserTab[]) {
  const signedOut = pages.filter(tab => groupPageState(tab) === 'signed-out');
  const unread = pages.filter(tab => unreadOf(tab) > 0);
  return { signedOut, unread, ring: unread.length > 0 ? ' is-unread' : signedOut.length > 0 ? ' is-out' : '' };
}

/** The web home's groups: a card each, opening the group or, empty, asking for its first page; then New group, up to 5. */
export function GroupCards({ groups, onOpen }: { groups: BrowserGroup[]; onOpen: (id: string) => void }) {
  const [making, setMaking] = useState(false);
  const [adding, setAdding] = useState<string | null>(null);
  const addHost = usePopoverDismiss<HTMLDivElement>(() => setAdding(null), true, adding !== null);
  const full = groups.length >= GROUP_LIMIT;
  return <section className="web-groups" aria-labelledby="web-groups-title">
    <div className="web-recent__head"><h1 id="web-groups-title">Groups</h1><span className="web-groups__count">{groups.length} of {GROUP_LIMIT}</span></div>
    <div className="web-groups__cards">
      {groups.map(({ space, pages }) => {
        const { signedOut, unread, ring } = groupState(pages);
        const meta = pages.length === 0 ? 'No pages yet' : [`${pages.length} ${pages.length === 1 ? 'page' : 'pages'}`,
          unread.length > 0 ? 'new messages' : signedOut.length > 0 ? 'needs signing in' : null].filter(Boolean).join(' · ');
        return <span key={space.id} className="web-groups__slot">
          <button type="button" className="web-groups__card" aria-label={`${space.name} group, ${meta}`} aria-expanded={pages.length === 0 ? adding === space.id : undefined}
            onClick={() => pages.length === 0 ? setAdding(adding === space.id ? null : space.id) : onOpen(space.id)}>
            <span className={`group-row__icon${ring}`}><GroupTile pages={pages} /></span>
            <span className="web-groups__name">{space.name}</span>
            <span className="web-groups__meta">{meta}</span>
          </button>
          {adding === space.id && <div ref={addHost} className="group-pop" role="dialog" aria-label={`Add a page to ${space.name}`}>
            <AddPage group={space} onDone={() => setAdding(null)} />
          </div>}
        </span>;
      })}
      <button type="button" className="web-groups__card is-new" disabled={full} onClick={() => setMaking(true)}
        title={full ? `You have ${GROUP_LIMIT} groups, the most you can keep. Remove one to make another.` : undefined}>
        <span className="web-groups__plus"><Plus size={16} aria-hidden="true" /></span>
        <span className="web-groups__name">New group</span>
        <span className="web-groups__meta">{full ? `${GROUP_LIMIT} is the most` : `Up to ${GROUP_PAGE_LIMIT} pages`}</span>
      </button>
    </div>
    {making && <NewGroupDialog onCancel={() => setMaking(false)} onMade={() => setMaking(false)} />}
  </section>;
}

/** A page from history put in a group with room, as its type starts, or in a new group made with it. */
export function AddToGroup({ page, groups, onAdded }: { page: RecentWebPage; groups: BrowserGroup[]; onAdded: (action: Promise<void>) => void }) {
  const [open, setOpen] = useState(false);
  const [making, setMaking] = useState(false);
  const menuHost = usePopoverDismiss<HTMLDivElement>(() => setOpen(false), true, open);
  return <span className="web-recent__add" onClick={event => event.stopPropagation()} onKeyDown={event => event.stopPropagation()}>
    <Button variant="ghost" size="sm" type="button" aria-haspopup="menu" aria-expanded={open} aria-label={`Add ${page.title || page.url} to a group`}
      onClick={() => setOpen(!open)}><FolderPlus size={14} aria-hidden="true" />Add to group</Button>
    {open && <div ref={menuHost} className="page-menu" role="menu" aria-label="Add to group">
      {groups.map(({ space, pages }) => <MenuItem key={space.id} icon={<GroupTile pages={pages} />} label={space.name}
        detail={`${pages.length} of ${GROUP_PAGE_LIMIT}`} disabled={pages.length >= GROUP_PAGE_LIMIT}
        onSelect={() => { setOpen(false); onAdded(window.bridge.addBrowserGroupPage(space.id, page.url, typeFor(page.url))); }} />)}
      {groups.length > 0 && <div className="page-menu__sep" role="separator" />}
      <MenuItem icon={<Plus size={14} />} label="New group…" disabled={groups.length >= GROUP_LIMIT}
        detail={groups.length >= GROUP_LIMIT ? `${GROUP_LIMIT} is the most` : undefined} onSelect={() => { setOpen(false); setMaking(true); }} />
    </div>}
    {making && <NewGroupDialog first={page} onCancel={() => setMaking(false)} onMade={() => { setMaking(false); onAdded(Promise.resolve()); }} />}
  </span>;
}

/** A group's mark: its first four pages' marks in a square, like a folder of pages, so it never reads as one page. */
export function GroupTile({ pages }: { pages: InAppBrowserTab[] }) {
  return <span className="group-tile" aria-hidden="true">
    {[0, 1, 2, 3].map(index => <span key={index} className="group-tile__mini">{pages[index] !== undefined && <PageMark tab={pages[index]} />}</span>)}
  </span>;
}

/**
 * A group's row in the column: its tile and name. The tile is ringed blue while Slack counts new items in one of its
 * pages, else amber while one waits for a sign-in; the counts are in its tooltip, never on the tile.
 */
export function GroupRow({ group, active, expanded, onOpen, onBeside, onError }: {
  group: BrowserGroup;
  active: boolean;
  expanded: boolean;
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
  // The column cuts off whatever is wider than itself, so both open in the top layer, beside the row. A hidden popover
  // can't take focus, so the address field takes it only once its box shows.
  useEffect(() => { if (menu) menuHost.current?.showPopover(); }, [menu, menuHost]);
  useEffect(() => {
    if (!adding) return;
    addHost.current?.showPopover();
    addHost.current?.querySelector('input')?.focus();
  }, [adding, addHost]);
  const rename = useRenameDraft(space.name, name => void window.bridge.renameBrowserSpace(space.id, name).catch(cause => onError(message(cause, 'Unable to rename the group.'))));
  const { signedOut, unread, ring } = groupState(pages);
  const tip = [space.name, `${pages.length} of ${GROUP_PAGE_LIMIT} pages`, ...unread.map(tab => `${groupPageName(tab)}: ${unreadOf(tab)} new`),
    ...signedOut.map(tab => `${groupPageName(tab)} needs signing in`)].join(' · ');
  return <div className={`browser-rail__row group-row${active ? ' is-active' : ''}`} onContextMenu={event => { event.preventDefault(); setMenu(true); }}>
    {rename.editing
      ? <span className="browser-rail__page"><span className="browser-rail__icon group-row__icon"><GroupTile pages={pages} /></span>
        <input className="browser-rail__rename" {...rename.inputProps} aria-label="Group name" /></span>
      : <button type="button" className="browser-rail__page" onClick={() => pages.length === 0 ? setAdding(open => !open) : onOpen()} title={tip} aria-current={active ? 'page' : undefined}
        aria-label={`${space.name} group${unread.length > 0 ? ', new messages' : ''}${signedOut.length > 0 ? ', needs signing in' : ''}`}>
        <span className={`browser-rail__icon group-row__icon${ring}`}><GroupTile pages={pages} /></span>
        {expanded && <span className="browser-rail__label">{space.name}</span>}
      </button>}
    {expanded && !rename.editing && <button type="button" className="browser-rail__tool" aria-label={`${space.name} group menu`} aria-expanded={menu}
      onClick={() => setMenu(open => !open)}><Ellipsis size={14} /></button>}
    {menu && <div ref={menuHost} className="page-menu group-menu" role="menu" popover="manual" aria-label={`${space.name} group`}>
      <MenuItem icon={<Columns2 size={14} />} label="Open beside the app" disabled={pages.length === 0} onSelect={() => { setMenu(false); onBeside(); }} />
      <MenuItem icon={<Pencil size={14} />} label="Rename" onSelect={() => { setMenu(false); rename.start(); }} />
      <div className="page-menu__sep" role="separator" />
      <MenuItem icon={<Trash2 size={14} />} label="Remove group" disabled={pages.length > 0}
        detail={pages.length > 0 ? `Remove its ${pages.length === 1 ? 'page' : `${pages.length} pages`} first` : undefined}
        onSelect={() => { setMenu(false); setRemoving(true); }} />
    </div>}
    {adding && <div ref={addHost} className="group-pop group-row__add" role="dialog" popover="manual" aria-label={`Add a page to ${space.name}`}>
      <span className="group-add__detail">No pages yet. Add one to keep it here.</span>
      <AddPage group={space} onDone={() => setAdding(false)} />
    </div>}
    {removing && <ConfirmDialog title={`Remove the ${space.name} group?`} confirmLabel="Remove group" destructive onCancel={() => setRemoving(false)}
      onConfirm={() => { setRemoving(false); void window.bridge.removeBrowserSpace(space.id).catch(cause => onError(message(cause, 'Unable to remove the group.'))); }}>
      <p>Its sign-ins and site data go with it, so Slack workspaces signed in there stop being checked. Cards already on Home stay.</p>
    </ConfirmDialog>}
  </div>;
}
