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
import { relativeTime } from '@shifting/ui/relativeTime';
import { Inbox, LoaderCircle, RefreshCw, Search, SlidersHorizontal, X } from 'lucide-react';
import { useEffect, useId, useMemo, useState, type ReactNode } from 'react';
import type { SlackCardDto } from '../types';
import { errorMessage } from '../errorMessage';
import { useNow } from '../useNow';
import { useModalDialog } from '../useModalDialog';
import { settingsRoute } from '../settings/routes';
import { slackKind, slackWhere } from '../home/SlackDecideCard';
import { SLACK_CARDS_CHANGED, useSlackCards } from '../home/useSlackCards';
import { SlackConnections } from './SlackConnections';
import { SlackMark } from './SlackMark';
import { useSlackView, useSlackWorkspaceNames } from './slackWorkspaces';
import '../css/settings-window.css';
import '../css/slack-page.css';

type Group = { name: string; cards: SlackCardDto[] };

/** The inbox's sections: mentions of the user or their groups, others' replies in the user's threads, and DMs; newest first in each. */
export function inboxGroups(cards: SlackCardDto[], filter: string): Group[] {
  const words = filter.trim().toLowerCase().split(/\s+/).filter(word => word !== '');
  const shown = cards
    .filter(card => {
      const haystack = [slackWhere(card), ...card.posts.flatMap(post => [post.authorName, post.text])].join('\n').toLowerCase();
      return words.every(word => haystack.includes(word));
    })
    .sort((left, right) => latest(right).localeCompare(latest(left)));
  return ([['Mentions', ['MENTION', 'GROUP']], ['Threads', ['THREAD']], ['DMs', ['DM']]] as const)
    .map(([name, kinds]) => ({ name, cards: shown.filter(card => (kinds as readonly string[]).includes(card.kind)) }))
    .filter(group => group.cards.length > 0);
}

const latest = (card: SlackCardDto) => card.posts[card.posts.length - 1]?.sentAt ?? '';
const initials = (name: string) => name.split(/\s+/).filter(part => part !== '').slice(0, 2).map(part => part[0].toUpperCase()).join('');
/** One line of a row, as Slack's words read: <@U0ID|name> is @name, <#C0ID|name> is #name, <url|words> is the words, and code loses its marks. */
export const plainLine = (text: string) => text
  .replace(/<@[^<>|]*\|([^<>]+)>/g, '@$1').replace(/<#[^<>|]*\|([^<>]+)>/g, '#$1').replace(/<[^<>|]*\|([^<>]+)>/g, '$1').replace(/<([^<>]+)>/g, '$1')
  .replace(/`+/g, '').replace(/\s+/g, ' ').trim();

/**
 * The Slack page: what needs the user in every Slack workspace they added, read from what the reader keeps, beside the conversation they
 * pick. It reads nothing on its own; Check now runs one check, as the reader does every five minutes.
 */
export function SlackScreen({ reader }: { reader?: (card: SlackCardDto) => ReactNode }) {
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

  const groups = useMemo(() => inboxGroups(cards, filter), [cards, filter]);
  const selected = cards.find(card => card.key === picked) ?? null;
  // The first card is open until the user picks another; a card that left (Done, a reply) gives way to the next.
  useEffect(() => {
    if (picked !== null && cards.some(card => card.key === picked)) return;
    setPicked(groups[0]?.cards[0]?.key ?? null);
  }, [cards, groups, picked]);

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
  if (view.workspaces.length === 0) {
    return (
      <main className="slk-page" aria-label="Slack">
        <div className="slk-center">
          <span className="slk-tile is-lg"><SlackMark size={20} /></span>
          <p>Slack is off.</p>
          <a className="slk-link" href={settingsRoute('slack')}>Add Slack in Settings</a>
        </div>
      </main>
    );
  }

  const checked = view.checkedAt === null ? 'Not checked yet' : `Checked ${relativeTime(view.checkedAt, { now })}`;
  return (
    <main className="slk-page" aria-label="Slack">
      <header className="slk-head">
        <h1>Slack</h1>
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
        <label className="slk-search" htmlFor={filterId}>
          <Search aria-hidden="true" />
          <span className="sr-only">Filter the inbox</span>
          <input id={filterId} value={filter} placeholder="Filter the inbox" onChange={event => setFilter(event.target.value)}
            onKeyDown={event => { if (event.key === 'Escape') setFilter(''); }} />
          {filter !== '' && <button type="button" className="slk-clear" aria-label="Clear the filter" onClick={() => setFilter('')}><X aria-hidden="true" /></button>}
        </label>
      </div>
      {error !== null && <p className="slk-error" role="alert">{error}</p>}
      <div className="slk-panes">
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
                    <span className="slk-avatar" aria-hidden="true">{initials(last?.authorName ?? '')}</span>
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
        </section>
        <section className="slk-reader" aria-label={selected === null ? 'Conversation' : slackWhere(selected)}>
          {selected === null || reader === undefined
            ? <div className="slk-center slk-muted"><p>Mentions, DMs and new replies in your threads land in the inbox.</p></div>
            : reader(selected)}
        </section>
      </div>
      {connections && <ConnectionsDialog onClose={() => setConnections(false)} />}
    </main>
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
