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
import { moveTab } from './tabNavigation';
import { useEffect, useState, type DragEvent } from 'react';
import { Button } from '@shifting/ui/slate';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import { ChevronDown, Columns2, Ellipsis, EyeOff, FolderPlus, Layers, LoaderCircle, LogIn, Pencil, Plus, Radio, Trash2 } from 'lucide-react';
import { ConfirmDialog } from './ConfirmDialog';
import { PageIcon } from './BrowserTiles';
import { MenuItem, TypeItems } from './PageMenu';
import { SlackMark } from './slack/SlackMark';
import { fitsType, GROUP_LIMIT, GROUP_PAGE_LIMIT, groupPageName, groupPageState, PAGE_TYPES, typeFor, unreadOf, type GroupPageState } from './browserGroups';
import { useRenameDraft } from './renameDraft';
import type { BrowserSpace, InAppBrowserTab, PageType, RecentWebPage } from './types';
import { host, normalizeWebAddress } from './webAddress';
import './css/browser-group.css';

/** A group as the app draws it: the space, its pages in rail order, and the pages opened in it but not added yet. */
export type BrowserGroup = { space: BrowserSpace; pages: InAppBrowserTab[]; loose: InAppBrowserTab[] };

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

/** A page opened in a group but not added goes by the name it would have once added, such as its Slack workspace's. */
function looseName(tab: InAppBrowserTab): string {
  return groupPageName({ ...tab, type: typeFor(tab.url) });
}

/** Whether Shifting reads the page: its type is live and its address fits that type. */
function read(tab: InAppBrowserTab): boolean {
  return PAGE_TYPES[tab.type].live && fitsType(tab.type, tab.url);
}

/** Slack's workspace icon, falling back to its letter if the image is missing or fails to load. */
function PageMark({ tab }: { tab: InAppBrowserTab }) {
  const [failed, setFailed] = useState<string>();
  if (!read(tab)) return <PageIcon tab={tab} />;
  const icon = tab.workspaceIcon;
  return icon && icon !== failed
    ? <img src={icon} alt="" referrerPolicy="no-referrer" draggable={false} onError={() => setFailed(icon)} />
    : <WorkspaceTile name={groupPageName(tab)} />;
}

function StateIcon({ state }: { state: GroupPageState }) {
  const props = { size: 14, role: 'img', 'aria-label': STATE_LABEL[state] } as const;
  return <span className={`group-state is-${state}`} title={STATE_LABEL[state]}>
    {state === 'live' ? <Radio {...props} /> : state === 'loading' ? <span className="sh-spinner is-spinning"><LoaderCircle {...props} /></span>
      : state === 'signed-out' ? <LogIn {...props} /> : <EyeOff {...props} />}
  </span>;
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
 * items in it, ringed amber while it waits for a sign-in, and ringed dark for the page in front; then the pages opened
 * here but not added, dashed; then New page. The browser keeps which menu and which removal are open, since both open
 * over the page.
 */
export function GroupRail({ group, activeId, menuOf, onMenuOf: setMenuOf, removing, onRemoving: setRemoving, run, onError }: {
  group: BrowserGroup; activeId: string;
  /** The page whose menu is open, if any. */
  menuOf: string | null; onMenuOf: (id: string | null) => void;
  /** The page whose removal waits for an answer, if any. */
  removing: InAppBrowserTab | null; onRemoving: (tab: InAppBrowserTab | null) => void;
  run: (action: Promise<void>) => void;
  onError: (message: string) => void;
}) {
  const { space, pages, loose } = group;
  const menuHost = usePopoverDismiss<HTMLDivElement>(() => setMenuOf(null), true, menuOf !== null);
  const full = pages.length >= GROUP_PAGE_LIMIT;
  // ponytail: the group's own menu (rename, beside the app, remove) stays on its row in the app rail.
  return <nav className="group-rail" aria-label={`${space.name} pages`}>
    <span className="group-rail__name" title={space.name}>{space.name}</span>
    <span className="group-rail__sep" aria-hidden="true" />
    <div className="group-rail__pages" role="tablist" aria-orientation="vertical" aria-label="Pages" onKeyDown={moveTab}>
      {pages.map(tab => {
        const name = groupPageName(tab);
        const state = groupPageState(tab);
        const unread = unreadOf(tab);
        const on = tab.id === activeId;
        const words = [name, PAGE_TYPES[tab.type].label, state === null ? null : STATE_LABEL[state], unread > 0 ? `${unread} new` : null].filter(Boolean).join(' · ');
        return <span key={tab.id} className="group-rail__tile">
          <button type="button" role="tab" aria-selected={on} tabIndex={on ? 0 : -1} aria-label={words} title={words}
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
      {loose.map(tab => {
        const words = `${looseName(tab)} · Not added`;
        return <button key={tab.id} type="button" role="tab" aria-selected={tab.id === activeId} tabIndex={tab.id === activeId ? 0 : -1} aria-label={words} title={words}
          className={`group-rail__page is-loose${tab.id === activeId ? ' is-on' : ''}`} onClick={() => run(window.bridge.selectInAppBrowserTab(tab.id))}>
          <PageIcon tab={tab} />
        </button>;
      })}
    </div>
    <span className="group-rail__add">
      <button type="button" className="group-rail__plus" aria-label={`New page, ${pages.length} of ${GROUP_PAGE_LIMIT}`} disabled={full}
        title={full ? `${space.name} holds ${GROUP_PAGE_LIMIT} pages, the most a group can. Remove one to add another.` : `New page, with ${space.name}'s sign-ins. Add it to the group from its toolbar.`}
        onClick={() => run(window.bridge.newInAppBrowserPage(space.id))}><Plus size={16} /></button>
      <span className="group-rail__count" aria-hidden="true">{pages.length} of {GROUP_PAGE_LIMIT}</span>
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

/**
 * Adds a page opened in a group to it. A Slack address is offered as Slack, which Shifting reads; the page menu changes
 * the type later.
 */
export function AddPageButton({ tab, group, run }: { tab: InAppBrowserTab; group: BrowserGroup; run: (action: Promise<void>) => void }) {
  const type = typeFor(tab.url);
  const full = group.pages.length >= GROUP_PAGE_LIMIT;
  const slack = type === 'slack';
  return <button type="button" className="inapp-browser__open-external" disabled={!tab.url || full}
    title={full ? `${group.space.name} holds ${GROUP_PAGE_LIMIT} pages, the most a group can. Remove one to add another.`
      : !tab.url ? 'Open a web address first' : slack ? `Add to ${group.space.name} as Slack: Shifting reads it and brings what needs you to Home` : `Add to ${group.space.name}`}
    onClick={() => run(window.bridge.addPageToGroup(tab.id, type))}>
    {slack ? <SlackMark size={16} /> : <Plus size={16} aria-hidden="true" />}<span className="inapp-browser__label">{slack ? 'Add as Slack' : 'Add to group'}</span>
  </button>;
}

/** A page to tick for a group, with its type once ticked; only a Slack address can be Slack. */
function PagePick({ page, picked, type, disabled, onTick, onType }: {
  page: { url: string; title: string; favicon: string | null }; picked: boolean; type: PageType; disabled: boolean; onTick: () => void; onType: (type: PageType) => void;
}) {
  const slack = fitsType('slack', page.url);
  const label = page.title || host(page.url, true);
  return <div role="listitem" className="group-new__pick">
    <label className="group-new__pick-page">
      <input type="checkbox" checked={picked} disabled={disabled} onChange={onTick} />
      <PageIcon tab={page} />
      <span className="group-new__pick-text"><span>{label}</span><span className="group-new__hint">{host(page.url, true)}</span></span>
    </label>
    {picked && <button type="button" className="type-chip" disabled={!slack} aria-label={`${label} is ${PAGE_TYPES[type].label}${slack ? '. Change the type' : ''}`}
      title={slack ? 'Slack is read for Home; plain is only shown' : 'Only a slack.com page can be Slack'}
      onClick={() => onType(type === 'slack' ? 'plain' : 'slack')}>{PAGE_TYPES[type].label}</button>}
  </div>;
}

/**
 * Leaving a group, however it was left, asks about the pages opened in it but not added: the ticked ones join the group
 * with their types, the rest close. Back to the group leaves them open. A New page that never got an address just closes.
 */
export function LeaveGroup({ groups, shown, onBack, onError }: { groups: BrowserGroup[]; shown: string | null; onBack: (id: string) => void; onError: (message: string) => void }) {
  const [left, setLeft] = useState<string | null>(null);
  const [last, setLast] = useState(shown);
  if (shown !== last) {
    setLast(shown);
    setLeft(last);
  }
  const group = left === null || left === shown ? undefined : groups.find(found => found.space.id === left);
  const blank = group !== undefined && group.loose.every(tab => !tab.url);
  useEffect(() => {
    if (!blank || group === undefined) return;
    for (const tab of group.loose) void window.bridge.closeInAppBrowserTab(tab.id).catch(() => {});
    setLeft(null);
  }, [blank, group]);
  if (group === undefined || group.loose.length === 0 || blank) return null;
  return <AddLeftPages key={group.space.id} group={group} onDone={() => setLeft(null)} onError={onError}
    onBack={() => { setLeft(null); onBack(group.space.id); }} />;
}

function AddLeftPages({ group, onBack, onDone, onError }: { group: BrowserGroup; onBack: () => void; onDone: () => void; onError: (message: string) => void }) {
  const pages = group.loose.filter(tab => tab.url);
  const room = GROUP_PAGE_LIMIT - group.pages.length;
  const [picks, setPicks] = useState<Record<string, { picked: boolean; type: PageType }>>(() =>
    Object.fromEntries(pages.map((tab, index) => [tab.id, { picked: index < room, type: typeFor(tab.url) }])));
  const pick = (tab: InAppBrowserTab) => picks[tab.id] ?? { picked: false, type: typeFor(tab.url) };
  const chosen = pages.filter(tab => pick(tab).picked).length;
  const change = (tab: InAppBrowserTab, next: Partial<{ picked: boolean; type: PageType }>) => setPicks(shown => ({ ...shown, [tab.id]: { ...pick(tab), ...next } }));
  const finish = () => {
    onDone();
    for (const tab of group.loose) {
      const { picked, type } = pick(tab);
      const done = picked && tab.url ? window.bridge.addPageToGroup(tab.id, type) : window.bridge.closeInAppBrowserTab(tab.id);
      void done.catch(cause => onError(message(cause, 'Unable to add the page.')));
    }
  };
  return <ConfirmDialog title={`Add pages to ${group.space.name}?`} confirmLabel={chosen === 0 ? 'Close pages' : `Add ${chosen === 1 ? 'page' : `${chosen} pages`}`}
    cancelLabel="Back to group" onConfirm={finish} onCancel={onBack}>
    <div className="group-new">
      <span className="group-new__hint">{`These pages aren't in ${group.space.name} yet. The ones you don't tick close.`}</span>
      <div className="group-new__list" role="list" aria-label="Pages">
        {pages.map(tab => {
          const { picked, type } = pick(tab);
          return <PagePick key={tab.id} page={{ ...tab, title: looseName(tab) }} picked={picked} type={type} disabled={!picked && chosen >= room}
            onTick={() => change(tab, { picked: !picked })} onType={next => change(tab, { type: next })} />;
        })}
      </div>
    </div>
  </ConfirmDialog>;
}

type Choice = { url: string; title: string; favicon: string | null; picked: boolean; type: PageType };

/** Each address once, newest first, from the pages visited lately. */
function recentPicks(history: RecentWebPage[], taken: Set<string>): Choice[] {
  return history.flatMap(page => {
    if (taken.has(page.url)) return [];
    taken.add(page.url);
    return [{ url: page.url, title: page.title, favicon: page.favicon, picked: false, type: typeFor(page.url) }];
  }).slice(0, GROUP_PAGE_LIMIT);
}

/**
 * Makes a group: a name, and up to 8 pages ticked from the pages visited lately or pasted, each with its type. A
 * slack.com page starts as Slack; the others are plain.
 */
export function NewGroupDialog({ first, onCancel, onMade }: { first?: Pick<RecentWebPage, 'url' | 'title' | 'favicon'>; onCancel: () => void; onMade: (id: string) => void }) {
  const [name, setName] = useState('');
  const [picks, setPicks] = useState<Choice[]>(() => first ? [{ ...first, picked: true, type: typeFor(first.url) }] : []);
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
  const chosen = picks.filter(pick => pick.picked);
  const change = (url: string, next: Partial<Choice>) => setPicks(shown => shown.map(pick => pick.url === url ? { ...pick, ...next } : pick));
  const paste = () => {
    let url: string;
    try { url = normalizeWebAddress(address); }
    catch (cause) { setError(message(cause, 'Enter a web address.')); return; }
    setError(null);
    setAddress('');
    if (picks.some(pick => pick.url === url)) change(url, { picked: true });
    else setPicks(shown => [{ url, title: host(url, true), favicon: null, picked: true, type: typeFor(url) }, ...shown]);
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
          {picks.map(pick => <PagePick key={pick.url} page={pick} picked={pick.picked} type={pick.type} disabled={!pick.picked && chosen.length >= GROUP_PAGE_LIMIT}
            onTick={() => change(pick.url, { picked: !pick.picked })} onType={type => change(pick.url, { type })} />)}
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

/** The web home's groups: a card each, opening the group, or a New page in an empty one; then New group, up to 5. */
export function GroupCards({ groups, onOpen }: { groups: BrowserGroup[]; onOpen: (id: string) => void }) {
  const [making, setMaking] = useState(false);
  const full = groups.length >= GROUP_LIMIT;
  return <section className="web-groups" aria-labelledby="web-groups-title">
    <div className="web-recent__head"><h1 id="web-groups-title">Groups</h1><span className="web-groups__count">{groups.length} of {GROUP_LIMIT}</span></div>
    <div className="web-groups__cards">
      {groups.map(({ space, pages }) => {
        const { signedOut, unread, ring } = groupState(pages);
        const meta = pages.length === 0 ? 'No pages yet' : [`${pages.length} ${pages.length === 1 ? 'page' : 'pages'}`,
          unread.length > 0 ? 'new messages' : signedOut.length > 0 ? 'needs signing in' : null].filter(Boolean).join(' · ');
        return <span key={space.id} className="web-groups__slot">
          <button type="button" className="web-groups__card" aria-label={`${space.name} group, ${meta}`} onClick={() => onOpen(space.id)}>
            <span className={`group-row__icon${ring}`}><GroupTile pages={pages} /></span>
            <span className="web-groups__name">{space.name}</span>
            <span className="web-groups__meta">{meta}</span>
          </button>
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
 * pages, else amber while one waits for a sign-in; the counts are in its tooltip, never on the tile. A page dragged
 * from the column drops on it to move in, while the group has room.
 */
export function GroupRow({ group, active, expanded, onOpen, onBeside, onError, onDropPage }: {
  group: BrowserGroup;
  active: boolean;
  expanded: boolean;
  onOpen: () => void;
  onBeside: () => void;
  onError: (message: string) => void;
  /** Set while a page that can join a group is being dragged. */
  onDropPage?: () => void;
}) {
  const { space, pages } = group;
  const [over, setOver] = useState(false);
  const accept = onDropPage !== undefined && pages.length < GROUP_PAGE_LIMIT;
  const drop = (event: DragEvent) => {
    event.preventDefault();
    event.stopPropagation();
    if (event.type !== 'drop') return setOver(true);
    setOver(false);
    onDropPage?.();
  };
  const [menu, setMenu] = useState(false);
  const [removing, setRemoving] = useState(false);
  const menuHost = usePopoverDismiss<HTMLDivElement>(() => setMenu(false), true, menu);
  // The column cuts off whatever is wider than itself, so the menu opens in the top layer, beside the row.
  useEffect(() => { if (menu) menuHost.current?.showPopover(); }, [menu, menuHost]);
  const rename = useRenameDraft(space.name, name => void window.bridge.renameBrowserSpace(space.id, name).catch(cause => onError(message(cause, 'Unable to rename the group.'))));
  const { signedOut, unread, ring } = groupState(pages);
  const tip = [space.name, `${pages.length} of ${GROUP_PAGE_LIMIT} pages`, ...unread.map(tab => `${groupPageName(tab)}: ${unreadOf(tab)} new`),
    ...signedOut.map(tab => `${groupPageName(tab)} needs signing in`)].join(' · ');
  return <div className={`browser-rail__row group-row${active ? ' is-active' : ''}${accept && over ? ' is-drop' : ''}`} onContextMenu={event => { event.preventDefault(); setMenu(true); }}
    {...accept ? { onDragOver: drop, onDrop: drop, onDragLeave: (event: DragEvent) => { if (!event.currentTarget.contains(event.relatedTarget as Node | null)) setOver(false); } } : {}}>
    {rename.editing
      ? <span className="browser-rail__page"><span className="browser-rail__icon group-row__icon"><GroupTile pages={pages} /></span>
        <input className="browser-rail__rename" {...rename.inputProps} aria-label="Group name" /></span>
      : <button type="button" className="browser-rail__page" onClick={onOpen} title={tip} aria-current={active ? 'page' : undefined}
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
    {removing && <ConfirmDialog title={`Remove the ${space.name} group?`} confirmLabel="Remove group" destructive onCancel={() => setRemoving(false)}
      onConfirm={() => { setRemoving(false); void window.bridge.removeBrowserSpace(space.id).catch(cause => onError(message(cause, 'Unable to remove the group.'))); }}>
      <p>Its sign-ins and site data go with it, so Slack workspaces signed in there stop being checked. Cards already on Home stay.</p>
    </ConfirmDialog>}
  </div>;
}
