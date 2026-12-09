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
import { AtSign, Check, ChevronDown, Clock, MessageSquare, Users } from 'lucide-react';
import { useEffect, useRef, useState, type ReactNode } from 'react';
import type { SlackCardDto, SlackThreadDto } from '../types';
import { SlackText } from '../slack/slackText';
import { CardHead, type CardKind } from './HomeCard';
import { Fold, FoldEnd, Folds } from './Folds';
import { SnoozeMenu } from './AttentionList';
import { loadHandled, saveHandled, snoozeUntil, type HandledEntry } from './attention';
import type { HoldSubject, HoldWords } from './hold';
import '../css/slack-card.css';

/** Why a Slack card is in Decide, as its head names it. */
export function slackKind(card: SlackCardDto): CardKind {
  return card.kind === 'MENTION' ? { label: 'Mentioned you', icon: AtSign }
    : card.kind === 'GROUP' ? { label: card.group ?? 'Your group', icon: Users } : { label: 'DM', icon: MessageSquare };
}

/** Where the card's messages are: a channel, or the people in a DM. */
export function slackWhere(card: SlackCardDto): string {
  if (card.kind !== 'DM' && card.channelName !== 'DM') return card.channelName;
  return [...new Set(card.posts.map(post => post.authorName))].join(', ');
}

/** A card's one line for the queue: who wrote, and the first words. */
export function slackVerdict(card: SlackCardDto): string {
  const first = card.posts[0];
  if (first === undefined) return slackWhere(card);
  const line = first.text.split('\n').find(each => each.trim() !== '') ?? '';
  return `${first.authorName}: ${line.replace(/<[^<>|]*\|([^<>]+)>/g, '$1').replace(/<([^<>]+)>/g, '$1')}`.slice(0, 160);
}

/** "now", "4m", "2h", "3d": how long ago, as a card's head says it. */
export function slackAge(sentAt: string, now: number): string {
  const minutes = Math.max(0, Math.floor((now - Date.parse(sentAt)) / 60_000));
  return minutes < 1 ? 'now' : minutes < 60 ? `${minutes}m` : minutes < 1440 ? `${Math.floor(minutes / 60)}h` : `${Math.floor(minutes / 1440)}d`;
}

/** The thread's replies the card does not show already, with who wrote them. */
export function slackReplies(card: SlackCardDto, thread: SlackThreadDto | null): SlackThreadDto['posts'] {
  if (thread === null) return [];
  const shown = new Set(card.posts.map(post => post.ts));
  return thread.posts.filter(post => !shown.has(post.ts));
}

const initials = (name: string) => name.split(/\s+/).filter(part => part !== '').slice(0, 2).map(part => part[0].toUpperCase()).join('');

function SlackPost({ name, text, time, names }: { name: string; text: string; time?: string; names: Record<string, string> }) {
  return (
    <div className="slack-post">
      <span className="slack-ava" aria-hidden="true">{initials(name)}</span>
      <div className="slack-post__body">
        <div className="slack-who"><span>{name}</span>{time !== undefined && <span className="slack-cap">{time}</span>}</div>
        <SlackText text={text} names={names} />
      </div>
    </div>
  );
}

/**
 * A Slack thread or DM conversation in Decide: the messages for the user in their senders' words, the rest of the thread folded,
 * then Done and Later. The thread is read when the card comes up, since Slack's search returns no replies.
 */
export function SlackDecideCard({ card, now, hold, more }: {
  card: SlackCardDto;
  now: number;
  hold: (key: string, words: HoldWords, subject: HoldSubject, run: () => Promise<void>) => void;
  /** The card's More menu, which Decide draws as for every card. */
  more: ReactNode;
}) {
  const [thread, setThread] = useState<SlackThreadDto | null>(null);
  const [later, setLater] = useState<DOMRect | null>(null);
  const laterButton = useRef<HTMLButtonElement>(null);
  const dm = card.kind === 'DM' && card.channelName === 'DM';
  useEffect(() => {
    if (dm) return;
    let live = true;
    window.bridge.getSlackThread(card.channelId, card.threadTs).then(read => { if (live) setThread(read); }, () => {});
    return () => { live = false; };
  }, [card.channelId, card.threadTs, dm]);

  const kind = slackKind(card);
  const where = slackWhere(card);
  const last = card.posts[card.posts.length - 1];
  const names = Object.fromEntries([...card.posts, ...(thread?.posts ?? [])].map(post => [post.authorId, post.authorName]));
  const replies = slackReplies(card, thread);
  const replyWho = [...new Set(replies.map(post => post.authorName.split(' ')[0]))].slice(0, 4).join(', ');
  const latest = replies.length === 0 ? null : slackAge(new Date(Number(replies[replies.length - 1].ts) * 1000).toISOString(), now);
  const subject: HoldSubject = { verdict: slackVerdict(card), itemKey: where, by: `Slack · ${kind.label}` };
  const mark = (entry: HandledEntry) => async () => { saveHandled({ ...loadHandled(), [card.key]: entry }); };
  const done = () => hold(card.key, { pending: 'Marking done', done: 'Done', icon: Check, tone: 'muted' }, subject,
    mark({ kind: 'ack', until: null, seenUpdatedAt: new Date().toISOString(), label: 'done' }));

  return (
    <div className="upfront-pick is-sheet slack-card" role="group" aria-label={`Slack, ${where}, ${kind.label}`}>
      <CardHead kind={kind} source={where} tip={where}
        meta={last !== undefined && <span className="upfront-pick__wait" title={`Sent ${new Date(last.sentAt).toLocaleString()}`}>
          <Clock size={14} aria-hidden="true" />{slackAge(last.sentAt, now)}
        </span>} />
      <div className="upfront-pick__main">
        <div className="slack-posts">
          {card.posts.map((post, index) => {
            const sameAuthor = index > 0 && card.posts[index - 1].authorId === post.authorId;
            return sameAuthor
              ? <div key={post.ts} className="slack-post is-more"><SlackText text={post.text} names={names} /></div>
              : <SlackPost key={post.ts} name={post.authorName} text={post.text} names={names} time={dm ? slackAge(post.sentAt, now) : undefined} />;
          })}
        </div>
        {!dm && replies.length > 0 && (
          <Folds>
            <Fold item={card.key} name="replies" label="Replies" count={replies.length} hint={[replyWho, latest === null ? null : `latest ${latest}`].filter(Boolean).join(' · ')}>
              {() => (
                <div className="slack-replies">
                  {replies.map(post => <SlackPost key={post.ts} name={post.authorName} text={post.text} names={names} />)}
                  <FoldEnd item={card.key} name="replies" label="Fold replies" />
                </div>
              )}
            </Fold>
          </Folds>
        )}
      </div>
      <div className="upfront-pick__foot">
        <Button variant="ghost" size="sm" type="button" className="upfront-button" title="Clears it until someone writes again" onClick={done}>
          <Check size={14} aria-hidden="true" />Done
        </Button>
        <Button ref={laterButton} variant="ghost" size="sm" type="button" className="upfront-button" title="Brings it back later"
          onClick={() => setLater(laterButton.current?.getBoundingClientRect() ?? null)}>
          Later<ChevronDown size={14} aria-hidden="true" />
        </Button>
        {more}
      </div>
      {later !== null && <SnoozeMenu anchor={later} onClose={() => setLater(null)} onPick={option => {
        setLater(null);
        const label = option.label.toLowerCase();
        hold(card.key, { pending: `Snoozing until ${label}`, done: `Snoozed until ${label}`, icon: Clock, tone: 'muted' }, subject,
          mark({ kind: 'snooze', until: snoozeUntil(option.id, Date.now()), seenUpdatedAt: new Date().toISOString(), label }));
      }} />}
    </div>
  );
}
