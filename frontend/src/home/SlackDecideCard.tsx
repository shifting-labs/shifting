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
import { AtSign, Check, ChevronDown, Clock, FilePen, LoaderCircle, MessageSquare, Send, Sparkles, Users } from 'lucide-react';
import { useEffect, useRef, useState, type ReactNode } from 'react';
import type { SlackCardDto, SlackReplyInput, SlackThreadDto } from '../types';
import { errorMessage } from '../errorMessage';
import { SlackText } from '../slack/slackText';
import { CardHead, FailTile, type CardKind } from './HomeCard';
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

/** A choice in a card's More menu, as Decide draws it. */
export type SlackMoreChoice = { id: string; label: string; icon: ReactNode; hint: string; run: () => void };

// What the user typed for each conversation stays while they step to other cards and back.
const replies = new Map<string, string>();

/** The draft's last line, when it reads as a word about the polish, such as "more formal", named back while it runs. */
export function polishAsk(draft: string): string | null {
  const lines = draft.trim().split('\n');
  const last = lines[lines.length - 1].trim();
  return lines.length > 1 && last.length <= 32 && !/[.?!:]$/.test(last) ? last : null;
}

/**
 * A Slack thread or DM conversation in Decide: the messages for the user in their senders' words, the rest of the thread folded, a reply
 * box, then Send, Polish, Done and Later. The thread is read when the card comes up, since Slack's search returns no replies. Send posts
 * as the user after the usual five seconds with Undo; Polish only suggests words.
 */
export function SlackDecideCard({ card, now, hold, more, failed }: {
  card: SlackCardDto;
  now: number;
  hold: (key: string, words: HoldWords, subject: HoldSubject, run: () => Promise<void>) => void;
  /** Draws the card's More menu with its own choices first, as Decide draws it for every card. */
  more: (choices: SlackMoreChoice[]) => ReactNode;
  /** Why the last Send failed, which brought the card back. */
  failed?: string;
}) {
  const [thread, setThread] = useState<SlackThreadDto | null>(null);
  const [later, setLater] = useState<DOMRect | null>(null);
  const [text, setText] = useState(() => replies.get(card.key) ?? '');
  const [polish, setPolish] = useState<{ phase: 'polishing'; ask: string | null } | { phase: 'polished'; ask: string | null; text: string } | null>(null);
  const [note, setNote] = useState<{ error: boolean; words: string } | null>(null);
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
  const replyList = slackReplies(card, thread);
  const replyWho = [...new Set(replyList.map(post => post.authorName.split(' ')[0]))].slice(0, 4).join(', ');
  const latest = replyList.length === 0 ? null : slackAge(new Date(Number(replyList[replyList.length - 1].ts) * 1000).toISOString(), now);
  const subject: HoldSubject = { verdict: slackVerdict(card), itemKey: where, by: `Slack · ${kind.label}` };
  const mark = (entry: HandledEntry) => async () => { saveHandled({ ...loadHandled(), [card.key]: entry }); };
  const done = () => hold(card.key, { pending: 'Marking done', done: 'Done', icon: Check, tone: 'muted' }, subject,
    mark({ kind: 'ack', until: null, seenUpdatedAt: new Date().toISOString(), label: 'done' }));
  const place = dm ? `Reply to ${where}` : 'Reply in thread';
  const words = text.trim();
  const reply = (body: string): SlackReplyInput => ({ channelId: card.channelId, threadTs: dm ? null : card.threadTs, conversationTs: card.threadTs, text: body });
  const type = (next: string) => {
    setText(next);
    replies.set(card.key, next);
    setNote(null);
  };
  const send = () => {
    if (words === '') return;
    const body = text;
    hold(card.key, { pending: 'Sending reply', done: 'Reply sent', icon: Send, tone: 'link' }, subject, async () => {
      await window.bridge.sendSlackReply(reply(body));
      replies.delete(card.key);
    });
  };
  const polishNow = async () => {
    if (words === '' || polish?.phase === 'polishing') return;
    const ask = polishAsk(text);
    setPolish({ phase: 'polishing', ask });
    setNote(null);
    try {
      setPolish({ phase: 'polished', ask, text: await window.bridge.polishSlackReply(reply(text)) });
    }
    catch (failure) {
      setPolish(null);
      setNote({ error: true, words: errorMessage(failure) });
    }
  };
  const saveDraft = async () => {
    if (words === '') return;
    try {
      await window.bridge.saveSlackDraft(reply(text));
      setNote({ error: false, words: 'Saved as a Slack draft · send it from Slack' });
    }
    catch (failure) {
      setNote({ error: true, words: errorMessage(failure) });
    }
  };
  const polishing = polish?.phase === 'polishing';

  return (
    <div className="upfront-pick is-sheet slack-card" role="group" aria-label={`Slack, ${where}, ${kind.label}`}>
      <CardHead kind={kind} source={where} tip={where}
        meta={last !== undefined && <span className="upfront-pick__wait" title={`Sent ${new Date(last.sentAt).toLocaleString()}`}>
          <Clock size={14} aria-hidden="true" />{slackAge(last.sentAt, now)}
        </span>} />
      {failed !== undefined && <FailTile why={failed} onRetry={send} />}
      <div className="upfront-pick__main">
        <div className="slack-posts">
          {card.posts.map((post, index) => {
            const sameAuthor = index > 0 && card.posts[index - 1].authorId === post.authorId;
            return sameAuthor
              ? <div key={post.ts} className="slack-post is-more"><SlackText text={post.text} names={names} /></div>
              : <SlackPost key={post.ts} name={post.authorName} text={post.text} names={names} time={dm ? slackAge(post.sentAt, now) : undefined} />;
          })}
        </div>
        {!dm && replyList.length > 0 && (
          <Folds>
            <Fold item={card.key} name="replies" label="Replies" count={replyList.length} hint={[replyWho, latest === null ? null : `latest ${latest}`].filter(Boolean).join(' · ')}>
              {() => (
                <div className="slack-replies">
                  {replyList.map(post => <SlackPost key={post.ts} name={post.authorName} text={post.text} names={names} />)}
                  <FoldEnd item={card.key} name="replies" label="Fold replies" />
                </div>
              )}
            </Fold>
          </Folds>
        )}
        {polish !== null && (
          <div className="slack-polish" role="status" aria-live="polite">
            <div className="slack-polish__head">
              {polish.phase === 'polishing' ? <LoaderCircle size={14} className="slack-spin" aria-hidden="true" /> : <Sparkles size={14} aria-hidden="true" />}
              <span className="slack-polish__label">{polish.phase === 'polishing' ? 'Polishing' : 'Polished'}</span>
              {polish.ask !== null && <span className="slack-cap">{polish.ask}</span>}
              <span className="upfront__spacer" />
              {polish.phase === 'polished' && <>
                <Button variant="outline" size="sm" type="button" className="upfront-button" onClick={() => { type(polish.text); setPolish(null); }}>Use</Button>
                <Button variant="ghost" size="sm" type="button" className="upfront-button" onClick={() => setPolish(null)}>Dismiss</Button>
              </>}
            </div>
            {polish.phase === 'polished' ? <p className="slack-polish__text">{polish.text}</p> : <><div className="slack-skel" /><div className="slack-skel is-short" /></>}
          </div>
        )}
      </div>
      <div className="home-reply">
        <label htmlFor={`slack-reply:${card.key}`} className="slack-sr">{place}</label>
        <textarea id={`slack-reply:${card.key}`} value={text} rows={2} placeholder={place} onChange={event => type(event.target.value)} />
      </div>
      {note !== null && <p className={`slack-reply-note${note.error ? ' is-error' : ''}`} role={note.error ? 'alert' : 'status'}>{note.words}</p>}
      <div className="upfront-pick__foot">
        <Button size="sm" type="button" className="upfront-button is-primary" disabled={words === ''} title="Posts it in Slack as you, after 5 seconds with Undo" onClick={send}>
          <Send size={14} aria-hidden="true" />Send
        </Button>
        <Button variant="ghost" size="sm" type="button" className="upfront-button" disabled={words === '' || polishing}
          title="Better words for your reply; the last line can say how, such as “more formal”" onClick={() => void polishNow()}>
          {polishing ? <LoaderCircle size={14} className="slack-spin" aria-hidden="true" /> : <Sparkles size={14} aria-hidden="true" />}{polishing ? 'Polishing' : 'Polish'}
        </Button>
        <Button variant="ghost" size="sm" type="button" className="upfront-button" title="Clears it until someone writes again" onClick={done}>
          <Check size={14} aria-hidden="true" />Done
        </Button>
        <Button ref={laterButton} variant="ghost" size="sm" type="button" className="upfront-button" title="Brings it back later"
          onClick={() => setLater(laterButton.current?.getBoundingClientRect() ?? null)}>
          Later<ChevronDown size={14} aria-hidden="true" />
        </Button>
        {more(words === '' ? [] : [{ id: 'draft', label: 'Save as Slack draft', icon: <FilePen size={14} aria-hidden="true" />, hint: 'send it from Slack', run: () => void saveDraft() }])}
        <span className="upfront__spacer" />
        <span className="slack-cap" title="Slack adds this line under every message sent from Shifting">Slack adds “Sent using Claude”</span>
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
