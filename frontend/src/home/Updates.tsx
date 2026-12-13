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
import { Button } from '@shifting/ui/slate';
import { useMemo, useState, type ReactNode } from 'react';
import { ArrowUpRight, Bell, Check, CheckCheck, ChevronDown, ChevronUp, Ellipsis, Pin, Play } from 'lucide-react';
import Avatar from '../Avatar';
import { CardAge, SourceIcon } from '../cards/Card';
import { useTeams } from '../teams/useTeams';
import { ApprovedRow, ChoiceMenu, SNOOZE_OPTIONS, useLookedSince } from './AttentionList';
import { pinTarget } from './AttentionRow';
import { AskLine, CardHead } from './HomeCard';
import { useCardAsk } from './askInCard';
import { useFold } from './foldState';
import { ItemKey, ItemState } from './ItemKey';
import type { HoldWords } from './hold';
import { setPinned, usePinnedItems } from './pinned';
import { useHandled, useSnoozeClock } from './useHandled';
import { useSnoozedAttention } from './useSnoozedAttention';
import {
  approvedPullRequestCards, attentionCards, attentionIsNew, attentionRank, attentionSource, attentionSummary, attentionTime, handledEntry, loadHandled, saveHandled,
  snoozeUntil, visibleAttention, type AttentionItem, type AttentionSummary, type SnoozeId,
} from './attention';

/** How many updates show under the first one before Older updates. */
const SHOWN = 4;
const MORE = 10;
const SNOOZE_WORDS: Record<SnoozeId, string> = { hour: 'Snooze for an hour', tomorrow: 'Snooze until tomorrow', monday: 'Snooze until next Monday' };
const THIS = /\bthis(?: pull request| issue| task)?\b|\bthese changes\b/;

/** One update as a sentence: who did what, its title in place of "this"; without a person, the item's key leads. */
export function updateText(item: AttentionItem, summary: Pick<AttentionSummary, 'actor' | 'verb'>): string {
  const title = `“${item.title}”`;
  if (summary.actor === null) return `${item.reference ?? `#${item.number}`} ${summary.verb.charAt(0).toLowerCase()}${summary.verb.slice(1)}: ${title}`;
  // "reviewed" names no object, but reads best taking the title as one: "sam reviewed “title”".
  const did = THIS.test(summary.verb) ? summary.verb.replace(THIS, title) : summary.verb === 'reviewed' ? `reviewed ${title}` : `${summary.verb} on ${title}`;
  return `${summary.actor.name} ${did}`;
}

/** Where an update's item lives, as its mark and key show it. */
const whereOf = (item: AttentionItem) => ({ kind: item.jira !== undefined ? 'JIRA' as const : item.type === 'pr' ? 'PULL' as const : item.type === 'task' ? 'WORK' as const : 'ISSUE' as const,
  repo: item.repo === '' ? null : item.repo, number: item.number, workspaceId: item.workspaceId, accountId: item.accountId ?? null });
const keyOf = (item: AttentionItem) => item.reference ?? (item.repo === '' ? `#${item.number}` : `${item.repo}#${item.number}`);

/** An item's state and where it lives, before what moved on it. */
function Where({ item }: { item: AttentionItem }) {
  return <span className="home-updates__where"><ItemState target={whereOf(item)} pull={item.pr} withWord={false} /><ItemKey target={whereOf(item)} text={keyOf(item)} /></span>;
}

/**
 * An update after the first, as a line: its item's state and key, who did what, and when. It opens in place to what was said and where,
 * with Open and Ask, and stays open as left.
 */
function UpdateRow({ item, viewerLogin, asks, buttons, asked, onOpen }: {
  item: AttentionItem;
  viewerLogin: string | null;
  asks: boolean;
  /** Mark as read and the row's menu. */
  buttons: React.ReactNode;
  asked: (text: string) => React.ReactNode;
  onOpen: (item: AttentionItem) => void;
}) {
  const [open, setOpen] = useFold(`update:${item.key}`, 'open');
  const summary = attentionSummary(item, viewerLogin);
  const text = updateText(item, summary);
  const said = summary.detail?.kind === 'quote' || summary.detail?.kind === 'text' ? summary.detail : null;
  const file = said?.kind === 'quote' ? said.file : null;
  return (
    <div role="listitem" className={`home-updates__row${open ? ' is-open' : ''}`}>
      <div className="home-updates__line">
        <Where item={item} />
        {asks && <span className="home-updates__ask">{summary.tag.label}</span>}
        <button type="button" className="home-updates__text" title={text} aria-expanded={open} onClick={() => setOpen(!open)}>{text}</button>
        <CardAge at={happened(item)} />
        {buttons}
      </div>
      {open && (
        <div className="home-updates__opened">
          {said !== null && <p className="home-updates__quote">{said.kind === 'quote' ? `“${said.text}”` : said.text}</p>}
          {file !== null && <span className="home-updates__path" title={file}>{file}</span>}
          <div className="home-updates__actions">
            <Button variant="ghost" size="sm" type="button" className="upfront-button" onClick={() => onOpen(item)}>Open<ArrowUpRight size={14} aria-hidden="true" /></Button>
            {asked(said === null ? text : `${text}: ${said.text}`)}
          </div>
        </div>
      )}
    </div>
  );
}

/** When the update itself happened, which a pull request's or ticket's latest event says; otherwise when the item last moved. */
const happened = (item: AttentionItem): string => item.pr?.latestActivity?.timestamp ?? item.jira?.latestActivity?.at ?? attentionTime(item);

type Menu = { item: AttentionItem; anchor: DOMRect };
type Choice = { id: string; label: string; icon: React.ReactNode; run: () => void };

/**
 * Updates: what moved on the items that involve you, newest news since your last visit first, and until issues reach Decide, what asks
 * something of you first, with what it asks. The first shows in full; each opens its item, asks about it, or is pinned, snoozed or started
 * from its menu. Mark as read clears one, Mark all read all of them, with the marks Needs attention used, five seconds after the click.
 */
export default function UpdatesCard({ attention, skip, viewerLogin, marking, finished, onMarkRead, onOpen, onStart }: {
  attention: readonly AttentionItem[];
  /** What the window lists elsewhere, such as the user's own work. */
  skip: (item: AttentionItem) => boolean;
  viewerLogin: string | null;
  /** The keys a mark as read still holds: they are gone until it runs or is undone. */
  marking: ReadonlySet<string>;
  /** What was finished in the last day, folded last. */
  finished?: ReactNode;
  onMarkRead: (keys: string[], words: HoldWords, run: () => Promise<void>) => void;
  onOpen: (item: AttentionItem) => void;
  onStart?: (item: AttentionItem) => void;
}) {
  const handled = useHandled();
  const clock = useSnoozeClock(handled);
  const reminders = useSnoozedAttention([...attention], handled, Math.max(clock, Date.now()));
  const directories = useTeams().directories;
  const since = useLookedSince('home');
  const pinned = usePinnedItems();
  const [shown, setShown] = useState(SHOWN);
  const [menu, setMenu] = useState<Menu | null>(null);
  const [approvedOpen, setApprovedOpen] = useState(false);
  const ask = useCardAsk({ id: 'updates', itemRef: 'updates', visible: 'updates', agents: [],
    about: { label: 'Updates', tip: 'What moved on the items that involve you' } });
  const { items, more, approved } = useMemo(() => {
    const at = Math.max(clock, Date.now());
    const team = { directories: directories ?? [], viewerLogin };
    const live = visibleAttention(reminders, handled, at).filter(item => !skip(item) && !marking.has(item.key));
    const listed = attentionCards(live, 'all', shown + 2, team, at, since);
    // Until issues and tickets reach Decide, what asks something of the user comes first.
    const asks = (item: AttentionItem) => attentionRank(item, team.directories, viewerLogin) === 1;
    const ordered = [...listed.filter(asks), ...listed.filter(item => !asks(item))];
    return { items: ordered.slice(0, shown + 1), more: ordered.length > shown + 1,
      approved: approvedPullRequestCards(reminders, handled, viewerLogin, at).filter(item => !skip(item)) };
  }, [clock, directories, viewerLogin, reminders, handled, skip, marking, shown, since]);
  const fresh = items.some(item => attentionIsNew(item, since));
  const fresher = items.filter(item => attentionIsNew(item, since)).length;
  const [lead, ...rest] = items;
  const startable = (item: AttentionItem) => onStart !== undefined && item.type === 'issue' && item.canStartDevelopment !== false && item.issueState !== 'closed'
    && (item.jira === undefined || item.jira.status.category !== 'done' && item.jira.task === null);

  const choices = (item: AttentionItem): Choice[] => {
    const target = pinTarget(item);
    const reference = item.reference ?? `#${item.number}`;
    const isPinned = pinned.some(each => each.key === item.key);
    return [
      ...target === null ? [] : [{ id: 'pin', label: isPinned ? 'Unpin from the sidebar' : 'Pin to the sidebar', icon: <Pin size={14} aria-hidden="true" />,
        run: () => setPinned({ key: item.key, title: item.title, reference, target }, !isPinned) }],
      ...SNOOZE_OPTIONS.map(option => ({ id: `snooze:${option.id}`, label: SNOOZE_WORDS[option.id], icon: option.icon,
        run: () => saveHandled({ ...handled, [item.key]: handledEntry(item, 'snooze', snoozeUntil(option.id, Date.now()), option.label.toLowerCase()) }) })),
      ...startable(item) ? [{ id: 'start', label: 'Start development', icon: <Play size={14} aria-hidden="true" />, run: () => onStart?.(item) }] : [],
    ];
  };
  const menuButton = (item: AttentionItem) => (
    <Button variant="ghost" size="icon-sm" type="button" aria-label="More for this update" title="More" aria-expanded={menu?.item.key === item.key}
      onClick={event => setMenu({ item, anchor: event.currentTarget.getBoundingClientRect() })}>
      <Ellipsis size={16} aria-hidden="true" />
    </Button>
  );
  const asked = (text: string) => ask.quote === undefined ? null : <AskLine label="Ask about this update" onAsk={() => ask.quote?.(text)} />;
  const markRead = (marked: readonly AttentionItem[]) => {
    const keys = marked.map(item => item.key);
    onMarkRead(keys, { pending: `Marking ${keys.length === 1 ? 'it' : `${keys.length}`} as read`, done: 'Marked as read', icon: CheckCheck, tone: 'muted' },
      async () => {
        // The marks as they are when the hold ends, so another mark made meanwhile is kept.
        const now = { ...loadHandled() };
        for (const item of marked) now[item.key] = handledEntry(item, 'ack', null, 'acknowledged');
        saveHandled(now);
      });
  };
  const buttons = (item: AttentionItem) => <>
    <Button variant="ghost" size="icon-sm" type="button" aria-label="Mark as read" title="Mark as read" onClick={() => markRead([item])}>
      <Check size={16} aria-hidden="true" />
    </Button>
    {menuButton(item)}
  </>;

  const leadSummary = lead === undefined ? null : attentionSummary(lead, viewerLogin);
  const leadText = lead === undefined || leadSummary === null ? '' : updateText(lead, leadSummary);
  const said = leadSummary?.detail?.kind === 'quote' || leadSummary?.detail?.kind === 'text' ? leadSummary.detail : null;
  const file = said?.kind === 'quote' ? said.file : null;
  return (
    <article className={`home-updates${ask.active ? ' is-asking' : ''}`} aria-label="Updates">
      <CardHead kind={{ label: 'Updates', icon: Bell }} lead={lead !== undefined && <>
        <span className="home-updates__since">{fresh ? 'Since your last visit' : 'Nothing new since your last visit'}</span>
        {fresher > 0 && <span className="home-updates__new" title={`${fresher} new since your last visit`}>{fresher} new</span>}
      </>}
        meta={ask.back ?? (lead !== undefined && <Button variant="ghost" size="sm" type="button" className="upfront-button" onClick={() => markRead(items)}>
          <CheckCheck size={14} aria-hidden="true" />Mark all read</Button>)} />
      {ask.active ? <div className="home-updates__talk">{ask.thread}</div> : (
        <div className="home-updates__body">
          {lead === undefined || leadSummary === null ? <div className="upfront-note" role="status">No updates right now.</div> : <>
          <div className="home-updates__lead">
            {leadSummary.actor !== null ? <Avatar login={leadSummary.actor.name} avatarUrl={leadSummary.actor.avatarUrl} size={28} />
              : <span className="home-updates__icon"><SourceIcon source={attentionSource(lead)} size={16} /></span>}
            <div className="home-updates__said">
              <Where item={lead} />
              {asksYou(lead, viewerLogin, directories ?? []) && <span className="home-updates__ask">{leadSummary.tag.label}</span>}
              <button type="button" className="home-updates__title" title={leadText} onClick={() => onOpen(lead)}>{leadText}</button>
              {said !== null && <p className="home-updates__quote">{said.kind === 'quote' ? `“${said.text}”` : said.text}</p>}
              {file !== null && (
                <button type="button" className="home-updates__file" title={file} onClick={() => onOpen(lead)}>{file.slice(file.lastIndexOf('/') + 1)}</button>
              )}
            </div>
            <CardAge at={happened(lead)} />
            {asked(said === null ? leadText : `${leadText}: ${said.text}`)}
            {buttons(lead)}
          </div>
          <div className="home-updates__list" role="list" aria-label="More updates">
            {rest.map(item => <UpdateRow key={item.key} item={item} viewerLogin={viewerLogin} asks={asksYou(item, viewerLogin, directories ?? [])}
              buttons={buttons(item)} asked={asked} onOpen={onOpen} />)}
          </div>
          </>}
          {approved.length > 0 && <>
            <button type="button" className="home-updates__approved" aria-expanded={approvedOpen} onClick={() => setApprovedOpen(open => !open)}
              title="Pull requests you approved that wait to merge">
              <span>Approved by me</span><span className="home-updates__count">{approved.length}</span><span className="upfront__spacer" />
              {approvedOpen ? <ChevronUp size={14} aria-hidden="true" /> : <ChevronDown size={14} aria-hidden="true" />}
            </button>
            {approvedOpen && <div className="item-list" role="list" aria-label="Approved by me, waiting to merge">
              {approved.map(item => <ApprovedRow key={item.key} item={item} onOpen={() => onOpen(item)} />)}
            </div>}
          </>}
          {finished}
        </div>
      )}
      {!ask.active && ask.line}
      {!ask.active && more && (
        <footer className="home-updates__foot">
          <Button variant="ghost" size="sm" type="button" onClick={() => setShown(count => count + MORE)}>Older updates</Button>
        </footer>
      )}
      {menu !== null && (
        <ChoiceMenu anchor={menu.anchor} label="This update" options={choices(menu.item)} onClose={() => setMenu(null)}
          onPick={choice => { setMenu(null); choice.run(); }} />
      )}
    </article>
  );
}

/** Whether an update asks something of the user, which leads with what it asks. */
function asksYou(item: AttentionItem, viewerLogin: string | null, directories: Parameters<typeof attentionRank>[1]): boolean {
  return attentionRank(item, directories, viewerLogin) === 1;
}
