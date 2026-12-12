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
import StarButton from '../starred/StarButton';
import { Button } from '@shifting/ui/slate';
import { ago, relativeTime } from '@shifting/ui/relativeTime';
import { ArrowUpRight, Inbox, Link, LoaderCircle, MessageCircleQuestion, RefreshCw, Search, SlidersHorizontal, Undo2, X } from 'lucide-react';
import { useEffect, useId, useMemo, useState } from 'react';
import type { SlackCardDto } from '../types';
import { errorMessage } from '../errorMessage';
import { useNow } from '../useNow';
import { useModalDialog } from '../useModalDialog';
import { settingsRoute } from '../settings/routes';
import { SlackDecideCard, slackKind, slackWhere } from '../home/SlackDecideCard';
import { SLACK_CARDS_CHANGED, useSlackCards } from '../home/useSlackCards';
import { MoreMenu } from '../home/MoreMenu';
import { undoSeconds, useHolds, type Held } from '../home/hold';
import { HANDLED_CHANGED, loadHandled, saveHandled } from '../home/attention';
import { openAssistant } from '../assistant/model';
import { SlackConnections } from './SlackConnections';
import { ChannelList, ChannelReader, useAddedChannels, type OpenChannel } from './SlackChannels';
import { SlackFace, refreshSlackPictures } from './SlackFace';
import { SlackMark } from './SlackMark';
import { Chevron } from '../Chevron';
import { publishSlackView, useSlackView, useSlackWorkspaceNames } from './slackWorkspaces';
import '../css/settings-window.css';
import '../css/slack-page.css';

type Group = { name: string; cards: SlackCardDto[] };

/** The inbox's sections: mentions of the user or their groups, others' replies in the user's threads, DMs, and channels read whole or caught up on; newest first in each. */
export function inboxGroups(cards: SlackCardDto[], filter: string): Group[] {
  const words = filter.trim().toLowerCase().split(/\s+/).filter(word => word !== '');
  const shown = cards
    .filter(card => {
      const haystack = [slackWhere(card), ...card.posts.flatMap(post => [post.authorName, post.text])].join('\n').toLowerCase();
      return words.every(word => haystack.includes(word));
    })
    .sort((left, right) => latest(right).localeCompare(latest(left)));
  return ([['Mentions', ['MENTION', 'GROUP']], ['Threads', ['THREAD']], ['DMs', ['DM']], ['Channels', ['CHANNEL', 'CATCHUP']]] as const)
    .map(([name, kinds]) => ({ name, cards: shown.filter(card => (kinds as readonly string[]).includes(card.kind)) }))
    .filter(group => group.cards.length > 0);
}

const latest = (card: SlackCardDto) => card.posts[card.posts.length - 1]?.sentAt ?? '';
/** One line of a row, as Slack's words read: <@U0ID|name> is @name, <#C0ID|name> is #name, <url|words> is the words, and code loses its marks. */
export const plainLine = (text: string) => text
  .replace(/<@[^<>|]*\|([^<>]+)>/g, '@$1').replace(/<#[^<>|]*\|([^<>]+)>/g, '#$1').replace(/<[^<>|]*\|([^<>]+)>/g, '$1').replace(/<([^<>]+)>/g, '$1')
  .replace(/`+/g, '').replace(/\s+/g, ' ').trim();

/**
 * The Slack page: what needs the user in every Slack workspace they added, read from what the reader keeps, beside the conversation they
 * pick. It reads nothing on its own; Check now runs one check, as the reader does every five minutes.
 */
export function SlackScreen() {
  const view = useSlackView();
  const cards = useSlackCards();
  const names = useSlackWorkspaceNames();
  const now = useNow(true);
  const filterId = useId();
  const [filter, setFilter] = useState('');
  const [picked, setPicked] = useState<string | null>(null);
  const [checking, setChecking] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [connections, setConnections] = useState(false);
  const { holds, hold, undo } = useHolds();
  const [tab, setTab] = useState<'inbox' | 'channels'>('inbox');
  const [channel, setChannel] = useState<OpenChannel | null>(null);
  const [only, setOnly] = useState<string | null>(null);
  const everyChannel = useAddedChannels();
  // With two or more Slack workspaces, the page can show one at a time.
  const shownCards = only === null ? cards : cards.filter(card => card.serverId === only);
  const added = only === null ? everyChannel : everyChannel.filter(workspace => workspace.serverId === only);

  // The reader also checks every five minutes on its own, so the page reads when it last checked again every minute and after each check.
  useEffect(() => {
    const read = () => {
      void window.bridge.getSlack().then(publishSlackView, () => {});
      refreshSlackPictures();
    };
    const timer = setInterval(read, 60_000);
    window.addEventListener(SLACK_CARDS_CHANGED, read);
    return () => {
      clearInterval(timer);
      window.removeEventListener(SLACK_CARDS_CHANGED, read);
    };
  }, []);

  const groups = useMemo(() => inboxGroups(shownCards, filter), [shownCards, filter]);
  const selected = shownCards.find(card => card.key === picked) ?? null;
  // The first card is open until the user picks another; a card that left (Done, a reply) gives way to the next.
  useEffect(() => {
    if (picked !== null && shownCards.some(card => card.key === picked)) return;
    setPicked(groups[0]?.cards[0]?.key ?? null);
  }, [shownCards, groups, picked]);

  const check = async () => {
    setChecking(true);
    setError(null);
    try {
      await window.bridge.checkSlack();
      window.dispatchEvent(new Event(SLACK_CARDS_CHANGED));
    }
    catch (failure) {
      setError(errorMessage(failure));
    }
    finally {
      setChecking(false);
    }
  };

  if (view === null) return <main className="slk-page" aria-label="Slack" />;
  if (view.workspaces.length === 0 || !view.shown) {
    return (
      <main className="slk-page" aria-label="Slack">
        <div className="slk-center">
          <span className="slk-tile is-lg"><SlackMark size={20} /></span>
          <p>{view.workspaces.length === 0 ? 'Slack is not added.' : 'Slack is hidden.'}</p>
          <a className="slk-link" href={settingsRoute('slack')}>{view.workspaces.length === 0 ? 'Add Slack in Settings' : 'Show Slack in Settings'}</a>
        </div>
      </main>
    );
  }

  const checked = view.checkedAt === null ? 'Not checked yet' : `Checked ${ago(view.checkedAt, now)}`;
  return (
    <main className="slk-page" aria-label="Slack">
      <header className="slk-head">
        <h1>Slack</h1>
        <StarButton card={{ target: { kind: 'page', page: 'slack' }, title: 'Slack', meta: only === null ? [...names.values()].join(', ') : names.get(only) ?? '' }} />
        {names.size > 1 && (
          <label className="slk-workspaces">
            <span className="sr-only">Slack workspace</span>
            <select value={only ?? ''} onChange={event => { setOnly(event.target.value === '' ? null : event.target.value); setChannel(null); }}>
              <option value="">All Slack workspaces</option>
              {[...names].map(([serverId, name]) => <option key={serverId} value={serverId}>{name}</option>)}
            </select>
          </label>
        )}
        <span className="slk-grow" />
        <span className="slk-cap" title="Shifting checks Slack every five minutes while it is open. Each check is a short agent turn.">{checked}</span>
        <Button type="button" variant="ghost" size="icon-sm" aria-label="Check now" title="Check now" disabled={checking} onClick={() => void check()}>
          {checking ? <LoaderCircle className="sh-spinner is-spinning" aria-hidden="true" /> : <RefreshCw aria-hidden="true" />}
        </Button>
        <Button type="button" variant="ghost" size="icon-sm" aria-label="Slack connections" title="Slack connections" onClick={() => setConnections(true)}>
          <SlidersHorizontal aria-hidden="true" />
        </Button>
      </header>
      <div className="slk-toolbar">
        <div className="slk-seg" role="group" aria-label="Show">
          <button type="button" aria-pressed={tab === 'inbox'} onClick={() => setTab('inbox')}>Inbox</button>
          <button type="button" aria-pressed={tab === 'channels'} onClick={() => setTab('channels')}>Channels</button>
        </div>
        {tab === 'inbox' && (
          <label className="slk-search" htmlFor={filterId}>
            <Search aria-hidden="true" />
            <span className="sr-only">Filter the inbox</span>
            <input id={filterId} value={filter} placeholder="Filter the inbox" onChange={event => setFilter(event.target.value)}
              onKeyDown={event => { if (event.key === 'Escape') setFilter(''); }} />
            {filter !== '' && <button type="button" className="slk-clear" aria-label="Clear the filter" onClick={() => setFilter('')}><X aria-hidden="true" /></button>}
          </label>
        )}
      </div>
      {error !== null && <p className="slk-error" role="alert">{error}</p>}
      <div className="slk-panes">
        {tab === 'channels' ? (
          <section className="slk-list" aria-label="Channels">
            <ChannelList view={view} added={added} names={names} open={channel} onOpen={setChannel} />
          </section>
        ) : (
        <section className="slk-list" aria-label="Inbox">
          {groups.length === 0 && (
            <div className="slk-center is-list">
              <span className="slk-tile is-lg"><Inbox aria-hidden="true" /></span>
              <p>{filter === '' ? 'Nothing in Slack needs you.' : 'Nothing matches.'}</p>
            </div>
          )}
          {groups.map(group => (
            <div key={group.name} role="group" aria-label={group.name}>
              <h2 className="slk-group">{group.name}</h2>
              {group.cards.map(card => {
                const last = card.posts[card.posts.length - 1];
                const kind = slackKind(card);
                const Icon = kind.icon;
                const workspace = names.get(card.serverId);
                const fresh = card.posts.length > 1 ? `${card.posts.length} new` : null;
                return (
                  <button key={card.key} type="button" className={`slk-row${card.key === picked ? ' is-on' : ''}`} aria-current={card.key === picked}
                    onClick={() => setPicked(card.key)}>
                    <SlackFace serverId={card.serverId} userId={last?.authorId ?? ''} name={last?.authorName ?? ''} className="slk-avatar" />
                    <span className="slk-line">
                      <span className="slk-cut slk-who">{card.kind === 'DM' ? slackWhere(card) : last?.authorName}</span>
                      <span className="slk-cap">{last === undefined ? '' : relativeTime(last.sentAt, { suffix: false, now })}</span>
                    </span>
                    <span className="slk-text">{plainLine(last?.text ?? '')}</span>
                    <span className="slk-line slk-cap">
                      <Icon size={12} aria-hidden="true" />
                      <span className="slk-cut">{[card.kind === 'DM' ? 'DM' : slackWhere(card), workspace].filter(Boolean).join(' · ')}</span>
                      <span className="slk-meta">{[card.kind === 'THREAD' || card.kind === 'GROUP' ? kind.label : null, fresh].filter(Boolean).join(' · ')}</span>
                    </span>
                  </button>
                );
              })}
            </div>
          ))}
          <DoneThisWeek now={now} />
        </section>
        )}
        {tab === 'channels' ? (
          <section className="slk-reader" aria-label={channel === null ? 'Channel' : `#${channel.channel.name}`}>
            {channel === null
              ? <div className="slk-center slk-muted"><p>Open a channel you added.</p></div>
              : <ChannelReader key={`${channel.serverId}:${channel.channel.id}`} open={channel} workspace={names.get(channel.serverId)} now={now} holds={holds} hold={hold}
                undo={undo} />}
          </section>
        ) : (
          <section className="slk-reader" aria-label={selected === null ? 'Conversation' : slackWhere(selected)}>
            {selected === null
              ? <div className="slk-center slk-muted"><p>Mentions, DMs and new replies in your threads land in the inbox.</p></div>
              : <Reader card={selected} now={now} holds={holds} hold={hold} undo={undo} />}
          </section>
        )}
      </div>
      {connections && <ConnectionsDialog onClose={() => setConnections(false)} />}
    </main>
  );
}

type Holds = ReturnType<typeof useHolds>;

/**
 * The picked conversation: Home's own Slack card, with its whole thread a fold away and its reply box, Polish, Send, Done, Later and
 * hand-off. Each action waits five seconds with Undo, as on Home; while it waits, the card gives way to the action and its Undo.
 */
function Reader({ card, now, holds, hold, undo }: { card: SlackCardDto; now: number; holds: Held[]; hold: Holds['hold']; undo: Holds['undo'] }) {
  const held = holds.find(each => each.key === card.key && (each.phase === 'held' || each.phase === 'running'));
  const failed = holds.find(each => each.key === card.key && each.phase === 'failed')?.error ?? undefined;
  const link = card.posts[0]?.permalink;
  const opens = link === undefined ? [] : [
    { id: 'open', label: 'Open in Slack', icon: <ArrowUpRight size={14} aria-hidden="true" />, hint: 'in the browser', run: () => { void window.bridge.openInAppBrowser(link); } },
    { id: 'copy', label: 'Copy link', icon: <Link size={14} aria-hidden="true" />, hint: '', run: () => { void navigator.clipboard.writeText(link); } },
  ];
  const what = card.kind === 'DM' ? 'conversation' : 'thread';
  const where = slackWhere(card);
  const ask = () => openAssistant({ draft: `What does this ${what} need from me?`,
    about: { kind: 'slack', name: where, detail: what, words: `@slack About the Slack ${what} ${link ?? `in ${where}`}: ` } });
  return (
    <>
      <div className="slk-reader__bar">
        <span className="slk-grow" />
        <Button type="button" variant="ghost" size="sm" onClick={ask}><MessageCircleQuestion aria-hidden="true" />Ask about this</Button>
      </div>
      {held !== undefined
        ? (
          <div className="slk-held" role="status">
            {held.phase === 'running' ? <LoaderCircle size={14} className="sh-spinner is-spinning" aria-hidden="true" /> : <held.icon size={14} aria-hidden="true" />}
            <span>{held.pending}</span>
            <span className="slk-cut slk-muted">{slackWhere(card)}</span>
            <span className="slk-grow" />
            {held.phase === 'held' && (
              <Button type="button" variant="outline" size="sm" onClick={() => undo(held.key)}><Undo2 aria-hidden="true" />Undo {undoSeconds(held, now)}</Button>
            )}
          </div>
        )
        : (
          <div className="slk-card-host">
            <SlackDecideCard key={card.key} card={card} now={now} hold={hold} failed={failed}
              more={own => own.length + opens.length === 0 ? null : <MoreMenu options={[...own, ...opens]} />} />
          </div>
        )}
    </>
  );
}

/** What the user marked done this week, folded under the inbox; Reopen brings a card back. */
function DoneThisWeek({ now }: { now: number }) {
  const [done, setDone] = useState<SlackCardDto[]>([]);
  const [open, setOpen] = useState(false);
  useEffect(() => {
    const read = () => { void window.bridge.getSlackDoneCards?.().then(setDone, () => {}); };
    read();
    window.addEventListener(HANDLED_CHANGED, read);
    window.addEventListener(SLACK_CARDS_CHANGED, read);
    return () => {
      window.removeEventListener(HANDLED_CHANGED, read);
      window.removeEventListener(SLACK_CARDS_CHANGED, read);
    };
  }, []);
  if (done.length === 0) return null;
  const reopen = (key: string) => {
    const marks = { ...loadHandled() };
    delete marks[key];
    saveHandled(marks);
  };
  return (
    <div className="slk-done">
      <button type="button" className="slk-done__row" aria-expanded={open} onClick={() => setOpen(!open)}>
        <Chevron open={open} />
        <span>Done</span>
        <span className="slk-cap">{done.length} this week</span>
      </button>
      {open && done.map(card => {
        const last = card.posts[card.posts.length - 1];
        return (
          <div key={card.key} className="slk-done__item">
            <span className="slk-cut">{card.kind === 'DM' ? slackWhere(card) : `${last?.authorName ?? ''} · ${slackWhere(card)}`}</span>
            <span className="slk-cap">{last === undefined ? '' : relativeTime(last.sentAt, { suffix: false, now })}</span>
            <Button type="button" variant="ghost" size="sm" onClick={() => reopen(card.key)}>Reopen</Button>
          </div>
        );
      })}
    </div>
  );
}

function ConnectionsDialog({ onClose }: { onClose: () => void }) {
  const dialog = useModalDialog();
  return (
    <dialog ref={dialog} className="slk-dialog" aria-labelledby="slk-connections-title" onCancel={event => { event.preventDefault(); onClose(); }}>
      <div className="slk-dialog__head">
        <h2 id="slk-connections-title">Slack connections</h2>
        <Button type="button" variant="ghost" size="icon-sm" aria-label="Close" onClick={onClose}><X aria-hidden="true" /></Button>
      </div>
      <div className="setw-page slack-settings slk-dialog__body">
        <SlackConnections onOpenModels={() => { onClose(); window.location.hash = settingsRoute('models'); }} />
      </div>
    </dialog>
  );
}
