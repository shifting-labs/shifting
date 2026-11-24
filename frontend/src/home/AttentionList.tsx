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
import { useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { plural } from '@bytequay/ui/displayText';
import { AlarmClock, Check, ChevronDown, ChevronUp, EyeOff, LoaderCircle, Undo2, X, type LucideIcon } from 'lucide-react';
import Toast from '../Toast';
import Avatar from '../Avatar';
import { anchorPanel } from '../ReferenceCard';
import { CardAge, ItemRow, SourceIcon } from '../cards/Card';
import AttentionRow from './AttentionRow';
import { pullRequestIsMine } from '../pulls/model';
import { useSnoozedAttention } from './useSnoozedAttention';
import { useSnoozeClock } from './useHandled';
import { useTeams } from '../teams/useTeams';
import { teamAttentionMatch } from '../teams/priority';
import {
  ATTENTION_CARD_LIMIT,
  ATTENTION_SOURCES,
  approvedPullRequestCards,
  attentionCards,
  attentionEnded,
  attentionIsNew,
  attentionSource,
  attentionTime,
  handledEntry,
  handledSummary,
  myPullRequestCards,
  SNOOZE_OPTIONS,
  snoozeHint,
  snoozeUntil,
  visibleAttention,
  type AttentionFilter,
  type AttentionItem,
  type Handled,
  type HandledEntry,
  type SnoozeId,
} from './attention';

const MENU_WIDTH = 210;
/** The header's and each option's height; kept in step with .atn-menu in home.css. */
const MENU_HEAD = 28;
const MENU_ROW = 34;
const FILTERS: AttentionFilter[] = ['all', 'pr', 'issue', 'jira', 'task'];
/** Home lists only what others ask of you; tickets and tasks, being your own work, are in My work. */
const HOME_FILTERS: AttentionFilter[] = ['all', 'pr', 'issue'];
const OPEN_ONLY_KEY = 'bytequay.attention.openOnly';
const MY_PR_PREVIEW_LIMIT = 2;
/** How many more cards each Show more adds. */
const MORE_STEP = 10;
/** A look away shorter than this keeps the visit, so a glance at another window does not clear what is new. */
const AWAY_MS = 60_000;
const LOOKED_KEY = 'bytequay.attention.looked.';

function loadOpenOnly(): boolean {
  try { return window.localStorage.getItem(OPEN_ONLY_KEY) === 'true'; } catch { return false; }
}

type Props = {
  candidates: AttentionItem[];
  handled: Handled;
  onHandledChange: (handled: Handled) => void;
  onOpen: (item: AttentionItem) => void;
  onStartIssue?: (item: AttentionItem) => void;
  /** The signed-in login, so a review request can say it was yours. */
  viewerLogin?: string | null;
  /** Home spans every watched repository and names each card's; a workspace shows only its own. */
  variant?: 'home' | 'workspace';
  section?: 'attention' | 'my-prs';
  scope?: { workspaceId: string; repository: string };
  /** Whether Jira is connected; without it there is no Jira tab unless a Jira card is listed anyway. */
  jiraConnected?: boolean;
  /** The lower-case keys of today's open agenda items, which a row marks with a Today tag. */
  todayKeys?: ReadonlySet<string>;
  /** Items another section lists, which this one leaves out, snoozed reminders included. */
  skip?: (item: AttentionItem) => boolean;
};

type Anchored = { item: AttentionItem; anchor: DOMRect };
type ToastState = { id: number; text: string; key: string };

export default function AttentionList({
  candidates, handled, onHandledChange, onOpen, onStartIssue, viewerLogin = null, variant = 'home', section = 'attention', scope, jiraConnected = false, todayKeys, skip,
}: Props) {
  const myPrs = section === 'my-prs';
  const title = myPrs ? 'My PRs' : 'Needs attention';
  const [filter, setFilter] = useState<AttentionFilter>('all');
  const [onlyTeam, setOnlyTeam] = useState(false);
  const [openOnly, setOpenOnly] = useState(loadOpenOnly);
  const [showAllMyPrs, setShowAllMyPrs] = useState(false);
  const [showAllApproved, setShowAllApproved] = useState(false);
  // On Home, Approved by me folds to one line under Needs attention until opened.
  const [approvedOpen, setApprovedOpen] = useState(false);
  const [showHandled, setShowHandled] = useState(false);
  const [shown, setShown] = useState(ATTENTION_CARD_LIMIT);
  const since = useLookedSince(myPrs ? null : scope?.workspaceId ?? variant);
  const loaded = useTeams().directories;
  const directories = useMemo(() => loaded ?? [], [loaded]);
  const [snooze, setSnooze] = useState<Anchored | null>(null);
  const [toast, setToast] = useState<ToastState | null>(null);
  const [session, setSession] = useState<string[]>([]);
  const toastId = useRef(0);
  const now = useSnoozeClock(handled);

  // Handled items drop out before the cap, so the next eligible item takes a handled card's place.
  const reminders = useSnoozedAttention(candidates, handled, Math.max(now, Date.now()), scope);
  // These passes cover thousands of items, and the page re-renders for toasts, menus and other lists' polls.
  const { filters, cards, approved } = useMemo(() => {
    const at = Math.max(now, Date.now());
    const live = visibleAttention(reminders, handled, at)
      .filter(item => !(variant === 'workspace' && item.pr?.state === 'open' && pullRequestIsMine(item.pr, viewerLogin))
        && (!openOnly || attentionEnded(item) === null) && skip?.(item) !== true);
    const filters = (variant === 'home' ? HOME_FILTERS : FILTERS).filter(id => id !== 'jira' || jiraConnected || live.some(item => attentionSource(item) === 'jira'));
    // One card past those shown says whether Show more has more to show.
    const cards = myPrs ? myPullRequestCards(reminders, handled, viewerLogin, at)
      : attentionCards(live, filters.includes(filter) ? filter : 'all', shown + 1, { directories, viewerLogin, onlyTeam }, at, since);
    const approved = myPrs ? [] : approvedPullRequestCards(reminders, handled, viewerLogin, at);
    return { filters, cards, approved };
  }, [reminders, handled, now, variant, viewerLogin, openOnly, skip, jiraConnected, myPrs, filter, directories, onlyTeam, shown, since]);
  const listed = myPrs ? showAllMyPrs ? cards : cards.slice(0, MY_PR_PREVIEW_LIMIT) : cards.slice(0, shown);
  const fresh = listed.filter(item => attentionIsNew(item, since));
  const earlier = listed.filter(item => !attentionIsNew(item, since));
  const sessionEntries = session
    .map(key => handled[key])
    .filter((entry): entry is HandledEntry => entry !== undefined);
  const summary = handledSummary(sessionEntries);
  const sessionItems = session.flatMap(key => handled[key] === undefined ? [] : reminders.filter(item => item.key === key));
  // Show more while more wait; once past the first page, Show less folds back to it at any point.
  const more = !myPrs && cards.length > shown;
  const less = !myPrs && shown > ATTENTION_CARD_LIMIT;

  function handle(item: AttentionItem, entry: HandledEntry, text: string) {
    const key = item.key;
    setSnooze(null);
    onHandledChange({ ...handled, [key]: entry });
    setSession(previous => previous.includes(key) ? previous : [...previous, key]);
    toastId.current += 1;
    setToast({ id: toastId.current, text, key });
  }

  function acknowledge(item: AttentionItem) {
    handle(
      item,
      handledEntry(item, 'ack', null, 'acknowledged'),
      `Acknowledged ${item.reference ?? `#${item.number}`} — cleared from your list`,
    );
  }

  function applySnooze(item: AttentionItem, option: SnoozeId, label: string) {
    handle(
      item,
      handledEntry(item, 'snooze', snoozeUntil(option, Date.now()), label.toLowerCase()),
      `Snoozed ${item.reference ?? `#${item.number}`} · ${label.toLowerCase()}`,
    );
  }

  function restore(keys: string[]) {
    const next = { ...handled };
    for (const key of keys) delete next[key];
    onHandledChange(next);
    setSession(previous => previous.filter(key => !keys.includes(key)));
    if (session.every(key => keys.includes(key))) setShowHandled(false);
    setToast(null);
  }

  const startable = (item: AttentionItem) => item.type === 'issue' && item.canStartDevelopment !== false && onStartIssue !== undefined && item.issueState !== 'closed'
    && (item.jira === undefined || item.jira.status.category !== 'done' && item.jira.task === null);

  const circleOf = (item: AttentionItem) => {
    const match = teamAttentionMatch(item, directories);
    return match === null ? null : { match, circles: [match.circle] };
  };

  const row = (item: AttentionItem, isNew = false) => {
    return (
      <AttentionRow
        key={item.key}
        item={item}
        circle={circleOf(item)}
        viewerLogin={viewerLogin}
        showRepo={variant === 'home'}
        compact
        isNew={isNew}
        onToday={todayKeys?.has(item.key.toLowerCase()) ?? false}
        onOpen={() => onOpen(item)}
        onAcknowledge={myPrs ? undefined : () => acknowledge(item)}
        onSnooze={anchor => setSnooze({ item, anchor })}
        onStart={startable(item) ? () => onStartIssue?.(item) : undefined}
      />
    );
  };

  // Needs attention takes the full width; on Home, Approved by me folds to one line under it.
  // Who asked for each approval, once each, with their own avatar.
  const approvedAuthors = [...new Map(approved.flatMap(item => item.author === null || item.author === '' ? []
    : [[item.author, { login: item.author, avatarUrl: item.authorAvatarUrl }] as const])).values()];
  return <div className={`atn-pair is-${variant}${approved.length > 0 ? ' has-approved' : ''}`}>
    <section className={`atn-section is-${variant}`} aria-label={title}>
      <div className="atn-head">
        <span className="atn-head__label">{title}</span>
        {myPrs && cards.length > MY_PR_PREVIEW_LIMIT && (
          <button type="button" className="card-iconbtn atn-my-prs__toggle" aria-expanded={showAllMyPrs}
            aria-label={showAllMyPrs ? 'Show fewer PRs' : 'View all my PRs'}
            title={showAllMyPrs ? 'Show fewer PRs' : `View all my PRs (${cards.length})`}
            onClick={() => setShowAllMyPrs(value => !value)}>
            {showAllMyPrs ? <ChevronUp size={16} aria-hidden="true" /> : <ChevronDown size={16} aria-hidden="true" />}
          </button>
        )}
        {!myPrs && <>
          {(directories.some(directory => directory.circles.length > 0) || onlyTeam) && (
            <button type="button" className={`atn-toggle${onlyTeam ? ' is-active' : ''}`} aria-pressed={onlyTeam} onClick={() => setOnlyTeam(value => !value)}>Circles</button>
          )}
          <button type="button" className={`atn-toggle${openOnly ? ' is-active' : ''}`} aria-pressed={openOnly} title="Hide merged, closed and completed items"
            onClick={() => {
              const next = !openOnly;
              setOpenOnly(next);
              try { window.localStorage.setItem(OPEN_ONLY_KEY, String(next)); } catch { /* the toggle still works for this visit */ }
            }}>Open only</button>
          <div className="atn-filters" role="tablist" aria-label="Filter what needs attention">
            {filters.map(id => (
              <button key={id} type="button" role="tab" aria-selected={filter === id}
                className={`atn-filter${filter === id ? ' is-active' : ''}`} onClick={() => setFilter(id)}>
                {id === 'all' ? 'All' : ATTENTION_SOURCES[id].filter}
              </button>
            ))}
          </div>
          {(summary !== '' || more || less) && (
            <div className="atn-head__side">
              {summary !== '' && <>
                <span className="atn-head__hidden" title="Hidden this session. Snoozed items come back when their snooze ends; acknowledged ones come back when something new happens on them.">
                  <EyeOff size={13} aria-hidden="true" />{summary}
                </span>
                <span className="atn-head__dot" aria-hidden="true">·</span>
                <button type="button" className="atn-head__link" aria-expanded={showHandled} onClick={() => setShowHandled(value => !value)}>{showHandled ? 'Hide' : 'View'}</button>
                <span className="atn-head__dot" aria-hidden="true">·</span>
                <button type="button" className="atn-head__link" title="Bring every acknowledged and snoozed item back into the list" onClick={() => restore(session)}>Bring back</button>
              </>}
              {(more || less) && <>
                {summary !== '' && <span className="atn-head__rule" aria-hidden="true" />}
                {more && <button type="button" className="atn-head__link" title={`Show ${MORE_STEP} more`} onClick={() => setShown(shown + MORE_STEP)}>
                  Show more<ChevronDown size={13} aria-hidden="true" />
                </button>}
                {more && less && <span className="atn-head__dot" aria-hidden="true">·</span>}
                {less && <button type="button" className="atn-head__link" title={`Back to the first ${ATTENTION_CARD_LIMIT}`} onClick={() => setShown(ATTENTION_CARD_LIMIT)}>
                  Show less<ChevronUp size={13} aria-hidden="true" />
                </button>}
              </>}
            </div>
          )}
        </>}
      </div>

      {showHandled && sessionItems.length > 0 && (
        <div className="atn-tray" role="list" aria-label="Hidden this session">
          {sessionItems.map(item => {
            const entry = handled[item.key];
            const reference = item.reference ?? `#${item.number}`;
            return (
              <div key={item.key} role="listitem" className="atn-tray__row" title={item.title}>
                {entry?.kind === 'snooze' ? <AlarmClock size={14} aria-hidden="true" /> : <Check size={14} aria-hidden="true" />}
                <button type="button" className="atn-tray__title" onClick={() => onOpen(item)}>{item.title}</button>
                <span className="atn-tray__key">{reference}</span>
                <span className="atn-tray__state">{entry?.kind === 'snooze' ? `Snoozed · ${entry.label}` : 'Acknowledged'}</span>
                <button type="button" className="card-iconbtn atn-tray__back" aria-label={`Bring back ${reference}`} title="Bring back" onClick={() => restore([item.key])}>
                  <Undo2 size={14} aria-hidden="true" />
                </button>
              </div>
            );
          })}
        </div>
      )}

      {cards.length > 0 ? <>
        {variant === 'home'
          // Home's design is one list, newest news first.
          ? <div className="item-list" role="list">{fresh.map(item => row(item, true))}{earlier.map(item => row(item))}</div>
          : <>
            {fresh.length > 0 && <>
              <div className="atn-group">New since you looked</div>
              <div className="item-list" role="list" aria-label="New since you looked">{fresh.map(item => row(item, true))}</div>
            </>}
            {earlier.length > 0 && <>
              {fresh.length > 0 && <div className="atn-group">Earlier</div>}
              <div className="item-list" role="list" aria-label={fresh.length > 0 ? 'Earlier' : undefined}>{earlier.map(item => row(item))}</div>
            </>}
          </>}
      </> : !myPrs && summary !== '' ? (
        <div className="atn-clear is-hidden"><EyeOff size={14} aria-hidden="true" />All acknowledged or snoozed for now.</div>
      ) : (
        <div className="atn-clear">{myPrs ? 'No pull requests to show right now.' : onlyTeam ? 'Nothing from your circles needs you right now.' : openOnly ? 'Nothing open needs you right now.' : 'Nothing needs you right now.'}</div>
      )}

      {snooze && <SnoozeMenu anchor={snooze.anchor} onClose={() => setSnooze(null)} onPick={option => applySnooze(snooze.item, option.id, option.label)} />}

      {toast && (
        <Toast
          key={toast.id}
          className={variant === 'workspace' ? 'is-raised' : ''}
          text={toast.text}
          onUndo={() => restore([toast.key])}
          onDismiss={() => setToast(null)}
        />
      )}
    </section>
    {approved.length > 0 && variant === 'home' && (
      <section className="atn-approved" aria-label="Approved by me">
        <button type="button" className="atn-approved-line" aria-expanded={approvedOpen} onClick={() => setApprovedOpen(open => !open)}
          title={approvedOpen ? 'Fold the approved pull requests' : `Show the ${plural(approved.length, 'pull request')} you approved that ${approved.length === 1 ? 'is' : 'are'} waiting to merge`}>
          <span className="atn-head__label">Approved by me</span>
          <span className="atn-approved-line__count">{approved.length}</span>
          <span className="atn-approved-line__who" aria-hidden="true" title={approvedAuthors.map(author => author.login).join(', ')}>
            {approvedAuthors.slice(0, 4).map(author => <Avatar key={author.login} login={author.login} avatarUrl={author.avatarUrl} size={18} />)}
          </span>
          <span className="atn-approved-line__note">waiting to merge</span>
          <span className="atn-approved-line__all">
            {approvedOpen ? 'Show less' : 'Show all'}{approvedOpen ? <ChevronUp size={13} aria-hidden="true" /> : <ChevronDown size={13} aria-hidden="true" />}
          </span>
        </button>
        {approvedOpen && (
          <div className="item-list" role="list" aria-label="Approved by me, waiting to merge">
            {approved.map(item => <ApprovedRow key={item.key} item={item} onOpen={() => onOpen(item)} />)}
          </div>
        )}
      </section>
    )}
    {approved.length > 0 && variant !== 'home' && (
      <section className={`atn-section is-${variant}`} aria-label="Approved by me">
        <div className="atn-head">
          <span className="atn-head__label">Approved by me</span>
          {approved.length > ATTENTION_CARD_LIMIT && (
            <button type="button" className="atn-approved__toggle" aria-expanded={showAllApproved} onClick={() => setShowAllApproved(value => !value)}>
              {showAllApproved ? 'Show less' : `Show all (${approved.length})`}
            </button>
          )}
        </div>
        <div className="item-list" role="list">
          {(showAllApproved ? approved : approved.slice(0, ATTENTION_CARD_LIMIT)).map(item => (
            <AttentionRow key={item.key} item={item} viewerLogin={viewerLogin} showRepo={false} compact circle={circleOf(item)}
              onToday={todayKeys?.has(item.key.toLowerCase()) ?? false} onOpen={() => onOpen(item)} />
          ))}
        </div>
      </section>
    )}
  </div>;
}

const CHECKS: Record<'PASSING' | 'PENDING' | 'FAILING', { icon: LucideIcon; tone: string }> = {
  PASSING: { icon: Check, tone: 'pass' },
  PENDING: { icon: LoaderCircle, tone: 'run' },
  FAILING: { icon: X, tone: 'fail' },
};

/** A pull request you approved, waiting to merge: who asked and where, then how its checks stand. */
function ApprovedRow({ item, onOpen }: { item: AttentionItem; onOpen: () => void }) {
  const reference = item.reference ?? `#${item.number}`;
  const where = item.workspaceName || item.repo;
  const ci = item.pr?.ciStatus;
  const checks = ci === 'PASSING' || ci === 'PENDING' || ci === 'FAILING' ? CHECKS[ci] : null;
  const failing = item.pr?.failingChecks?.length ?? 0;
  const text = ci === 'PASSING' ? 'checks pass' : ci === 'PENDING' ? 'checks running' : failing > 0 ? plural(failing, 'failing check') : 'checks failing';
  return (
    <div role="listitem">
      <ItemRow className="atn-row is-compact" label={`Pull request ${reference}: ${item.title}`} onOpen={onOpen}
        icon={<SourceIcon source="pr" size={16} tinted />} title={item.title} marks={<span className="card-key">{reference}</span>} meta={null}
        age={<CardAge at={attentionTime(item)} />}>
        <div className="item-row__latest">
          <div className="item-row__meta item-row__line">
            {item.author !== null && item.author !== '' && (
              <span className="item-person"><Avatar login={item.author} avatarUrl={item.authorAvatarUrl} size={18} /><span>{item.author}</span></span>
            )}
            {where !== '' && <><span className="item-row__sep">·</span><span className="item-row__muted">{where}</span></>}
            {checks !== null && <>
              <span className="item-row__sep">·</span>
              <span className={`item-row__event atn-checks is-${checks.tone}`}><checks.icon size={13} aria-hidden="true" /><span>{text}</span></span>
            </>}
          </div>
        </div>
      </ItemRow>
    </div>
  );
}

function readLooked(list: string): number {
  try {
    const stored = Number(window.localStorage.getItem(LOOKED_KEY + list));
    return Number.isFinite(stored) && stored > 0 ? stored : Date.now();
  }
  catch {
    return Date.now();
  }
}

/**
 * When the viewer last looked at this list, fixed for the visit, so what came since stays grouped and dotted while they work through it.
 * Leaving the list or its window records the time; coming back after a minute or more starts the next visit from it. A first visit has
 * nothing new.
 */
function useLookedSince(list: string | null): number {
  const [since, setSince] = useState(() => list === null ? Infinity : readLooked(list));
  useEffect(() => {
    if (list === null) return;
    // A list drawn behind another window has not been looked at yet: its visit starts from the last look once the window is in front.
    let away: number | null = document.hasFocus() ? null : since;
    const leave = () => {
      away ??= Date.now();
      try { window.localStorage.setItem(LOOKED_KEY + list, String(away)); } catch { /* the next visit starts from the last saved look */ }
    };
    const back = () => {
      if (away !== null && Date.now() - away >= AWAY_MS) setSince(away);
      away = null;
    };
    window.addEventListener('blur', leave);
    window.addEventListener('focus', back);
    window.addEventListener('pagehide', leave);
    return () => {
      leave();
      window.removeEventListener('blur', leave);
      window.removeEventListener('focus', back);
      window.removeEventListener('pagehide', leave);
    };
    // A list's visit reads its start once; a later visit sets it.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [list]);
  return since;
}

/** The snooze choices, under the button that asked for them; a click anywhere else closes them. */
export function SnoozeMenu({ anchor, onPick, onClose }: { anchor: DOMRect; onPick: (option: typeof SNOOZE_OPTIONS[number]) => void; onClose: () => void }) {
  return <ChoiceMenu anchor={anchor} label="SNOOZE UNTIL" options={SNOOZE_OPTIONS} hint={option => snoozeHint(option.id, Date.now())} onPick={onPick} onClose={onClose} />;
}

/** A few labelled choices under the button that asked for them, such as when to snooze; a click anywhere else closes them. */
export function ChoiceMenu<T extends { id: string; label: string; icon: ReactNode }>({ anchor, label, options, hint, onPick, onClose }: {
  anchor: DOMRect;
  label: string;
  options: readonly T[];
  hint?: (option: T) => string;
  onPick: (option: T) => void;
  onClose: () => void;
}) {
  return createPortal(
    <div className="atn-menu-catcher" onClick={onClose}>
      <div className="atn-menu" style={anchorPanel(anchor, MENU_WIDTH, MENU_HEAD + MENU_ROW * options.length, anchor.right - MENU_WIDTH)}
        onClick={event => event.stopPropagation()}>
        <div className="atn-menu__label">{label}</div>
        {options.map(option => (
          <button className="atn-menu__item" key={option.id} type="button" onClick={() => onPick(option)}>
            <span className="atn-menu__icon">{option.icon}</span>
            <span className="atn-menu__text">{option.label}</span>
            {hint !== undefined && <span className="atn-menu__hint">{hint(option)}</span>}
          </button>
        ))}
      </div>
    </div>,
    document.body,
  );
}
