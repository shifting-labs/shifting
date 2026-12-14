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
import { relativeTime } from '@shifting/ui/relativeTime';
import { Button } from '@shifting/ui/slate';
import { ArrowUpRight, AtSign, CalendarClock, Check, ChevronDown, Clock, FilePen, Hash, LoaderCircle, Lock, MessageSquare, Reply, Send, Sparkles, Users, X } from 'lucide-react';
import { useEffect, useLayoutEffect, useRef, useState, type KeyboardEvent, type ReactNode } from 'react';
import type { SlackCardDto, SlackReplyInput, SlackThreadDto, SlackTicketCreatedDto, SlackTicketDraftDto } from '../types';
import { errorMessage } from '../errorMessage';
import { SlackMessage, slackStructure } from '../slack/SlackMessage';
import { slackPieces } from '../slack/slackText';
import { SHOW_GROUP_PAGE } from '../browserGroups';
import { useCardThread } from './askInCard';
import { SourceIcon } from '../cards/Card';
import { CardHead, FailTile, type CardKind } from './HomeCard';
import { ActingButtons } from '../assistant/Cards';
import { Fold, FoldEnd, Folds } from './Folds';
import { SnoozeMenu } from './AttentionList';
import { loadHandled, saveHandled, snoozeUntil, type HandledEntry } from './attention';
import type { Acting, HoldSubject, HoldWords } from './hold';
import { handoffLive, SlackHandoffTalk } from './SlackHandoffTalk';
import { SlackTicketForm, SlackTicketRow } from './SlackTicket';
import { mentionAt, mentionPeople, offersAssistant, peopleIn, withMentions, type SlackPerson } from './slackMention';
import { SLACK_CARDS_CHANGED } from './useSlackCards';
import type { MoreChoice } from './MoreMenu';
import { useSlackMe, useSlackWorkspaceNames } from '../slack/slackWorkspaces';
import '../css/slack-card.css';
import { SlackFace } from '../slack/SlackFace';
import { SlackMark } from '../slack/SlackMark';

/** Why a Slack card is in Decide, as its head names it. */
export function slackKind(card: SlackCardDto): CardKind {
  return card.kind === 'MENTION' ? { label: 'Mentioned you', icon: AtSign }
    : card.kind === 'GROUP' ? { label: card.group ?? 'Your group', icon: Users }
      : card.kind === 'THREAD' ? { label: card.yours ? 'Your thread' : 'You replied', icon: Reply }
        : card.kind === 'CHANNEL' ? { label: 'Every message', icon: Hash }
          : card.kind === 'CATCHUP' ? { label: 'Catch-up', icon: CalendarClock } : { label: 'DM', icon: MessageSquare };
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
  // People are named from what the reader kept; a team mention's card carries its team's handle.
  const team = /<!subteam\^([A-Z0-9]+)/.exec(line)?.[1];
  const names = { ...slackStructure(first.blocks)?.names, ...(team !== undefined && card.group ? { [team]: card.group.replace(/^@/, '') } : {}) };
  const words = slackPieces(line, names).map(piece => piece.kind === 'code' ? `\`${piece.text}\`` : piece.text).join('');
  return `${first.authorName}: ${words}`.slice(0, 160);
}

type ThreadPost = SlackThreadDto['posts'][number] & { sentAt?: string };

/** The thread in Slack's order, oldest first: its first message, then every reply, the card's own among them. */
export function slackThread(card: SlackCardDto, thread: SlackThreadDto | null): ThreadPost[] {
  const posts = new Map<string, ThreadPost>([...thread?.posts ?? [], ...card.posts].map(post => [post.ts, post]));
  // Slack's ts are all ten digits, a dot and six, so text order is time order.
  return [...posts.values()].sort((a, b) => a.ts < b.ts ? -1 : a.ts > b.ts ? 1 : 0);
}

/** A thread's replies in runs: the card's own messages shown, the others between them folded. */
export function slackReplyRuns(card: SlackCardDto, replies: ThreadPost[]): { shown: boolean; posts: ThreadPost[] }[] {
  const own = new Set(card.posts.map(post => post.ts));
  const runs: { shown: boolean; posts: ThreadPost[] }[] = [];
  for (const post of replies) {
    const last = runs.at(-1);
    if (last?.shown === own.has(post.ts)) last.posts.push(post);
    else runs.push({ shown: own.has(post.ts), posts: [post] });
  }
  return runs;
}

/** When a message was sent, as Slack says it beside the name: the clock time, with the day when it was not today. */
export function slackSent(at: number, now: number): string {
  const today = new Date(at).toDateString() === new Date(now).toDateString();
  return new Date(at).toLocaleString([], today ? { hour: 'numeric', minute: '2-digit' } : { month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit' });
}

function SlackPost({ serverId, userId, name, text, blocks, at, now, names }: {
  serverId: string; userId: string; name: string; text: string; blocks?: string | null; at: number; now: number; names: Record<string, string>;
}) {
  return (
    <div className="slack-post">
      <SlackFace serverId={serverId} userId={userId} name={name} className="slack-ava" />
      <div className="slack-post__body">
        <div className="slack-who"><span>{name}</span><span className="slack-cap" title={new Date(at).toLocaleString()}>{slackSent(at, now)}</span></div>
        <SlackMessage text={text} blocks={blocks} names={names} />
      </div>
    </div>
  );
}

/** Messages under one head while one person writes, as Slack groups them, until five minutes pass. */
function SlackPosts({ posts, serverId, now, names }: { posts: ThreadPost[]; serverId: string; now: number; names: Record<string, string> }) {
  return posts.map((post, index) => {
    const before = posts[index - 1];
    if (before !== undefined && before.authorId === post.authorId && Number(post.ts) - Number(before.ts) < 300) {
      return <div key={post.ts} className="slack-post is-more"><SlackMessage text={post.text} blocks={post.blocks} names={names} /></div>;
    }
    const at = post.sentAt === undefined ? Number(post.ts) * 1000 : Date.parse(post.sentAt);
    return <SlackPost key={post.ts} serverId={serverId} userId={post.authorId} name={post.authorName} text={post.text} blocks={post.blocks} at={at} now={now} names={names} />;
  });
}

// What the user typed for each conversation, and whether it was to the Assistant, stays while they step to other cards and back.
const replies = new Map<string, string>();
const toAssistant = new Set<string>();
// Cards whose short reply suggestion the user hid.
const hiddenSuggestions = new Set<string>();

/** The draft's last line, when it reads as a word about the polish, such as "more formal", named back while it runs. */
export function polishAsk(draft: string): string | null {
  const lines = draft.trim().split('\n');
  const last = lines[lines.length - 1].trim();
  return lines.length > 1 && last.length <= 32 && !/[.?!:]$/.test(last) ? last : null;
}

/**
 * A Slack thread or DM conversation in Decide: the thread in Slack's order, its first message on top and the messages for the user in
 * their senders' words, the other replies folded where they fall, a reply box, then Send, Polish, Done and Later. The thread is read when the card comes up, since Slack's search returns no replies. Send posts
 * as the user after the usual five seconds with Undo; Polish only suggests words.
 */
export function SlackDecideCard({ card, now, hold, more, failed, acting }: {
  card: SlackCardDto;
  now: number;
  hold: (key: string, words: HoldWords, subject: HoldSubject, run: () => Promise<void>) => void;
  /** Draws the card's More menu with its own choices first, as Decide draws it for every card. */
  more: (choices: MoreChoice[]) => ReactNode;
  /** Why the last Send failed, which brought the card back. */
  failed?: string;
  /** Its own action while it waits or runs. */
  acting?: Acting;
}) {
  const [thread, setThread] = useState<SlackThreadDto | null>(null);
  const [later, setLater] = useState<DOMRect | null>(null);
  const [text, setText] = useState(() => replies.get(card.key) ?? '');
  // A polish of an empty box drafts a reply from the thread.
  const [polish, setPolish] = useState<{ phase: 'polishing'; ask: string | null; blank: boolean } | { phase: 'polished'; ask: string | null; blank: boolean; text: string } | null>(null);
  // A catch-up's summary: while it is made, then its words, or why there are none.
  const [summary, setSummary] = useState<{ text: string } | { failed: string } | null>(null);
  const [note, setNote] = useState<{ error: boolean; words: string } | null>(null);
  const [assistant, setAssistant] = useState(() => toAssistant.has(card.key));
  const [caret, setCaret] = useState<number | null>(null);
  const [chosen, setChosen] = useState(0);
  const [picked, setPicked] = useState<SlackPerson[]>([]);
  const [drafted, setDrafted] = useState(false);
  const [drafting, setDrafting] = useState(false);
  const [hidden, setHidden] = useState(() => hiddenSuggestions.has(card.key));
  const [sentReply, setSentReply] = useState<{ words: string; permalink: string } | null>(null);
  const [ticketDraft, setTicketDraft] = useState<SlackTicketDraftDto | null>(null);
  const [draftingTicket, setDraftingTicket] = useState(false);
  const [created, setCreated] = useState<SlackTicketCreatedDto | null>(null);
  const box = useRef<HTMLTextAreaElement>(null);
  const token = useRef<HTMLSpanElement>(null);
  const talk = useCardThread(card.key, false);
  const me = useSlackMe(card.serverId);
  const workspace = useSlackWorkspaceNames().get(card.serverId);
  const dm = card.kind === 'DM' && card.channelName === 'DM';
  // A catch-up is a channel's messages, not a thread: a reply goes to the channel.
  const catchUp = card.kind === 'CATCHUP';
  const flat = dm || catchUp;
  const lastTs = card.posts.at(-1)?.ts;
  useEffect(() => {
    if (!catchUp) return;
    let live = true;
    setSummary(null);
    window.bridge.summarizeSlackCatchUp(card.key).then(text => { if (live) setSummary({ text }); }, failure => { if (live) setSummary({ failed: errorMessage(failure) }); });
    return () => { live = false; };
  }, [catchUp, card.key, lastTs]);
  // The Assistant's turn saves the hand-off as it ends, so the cards are read again then.
  const wasRunning = useRef(talk.running);
  useEffect(() => {
    if (wasRunning.current && !talk.running) window.dispatchEvent(new Event(SLACK_CARDS_CHANGED));
    wasRunning.current = talk.running;
  }, [talk.running]);
  // The token sits at the start of the box's first line, so the words begin right after it.
  useLayoutEffect(() => {
    if (box.current !== null) box.current.style.textIndent = assistant && token.current !== null ? `${token.current.offsetWidth + 6}px` : '';
  }, [assistant]);
  useEffect(() => {
    if (flat) return;
    let live = true;
    window.bridge.getSlackThread(card.channelId, card.threadTs, card.serverId).then(read => { if (live) setThread(read); }, () => {});
    return () => { live = false; };
  }, [card.channelId, card.threadTs, card.serverId, flat]);

  const kind = slackKind(card);
  const where = slackWhere(card);
  const last = card.posts[card.posts.length - 1];
  const names = Object.fromEntries([...card.posts, ...(thread?.posts ?? [])].map(post => [post.authorId, post.authorName]));
  const ordered = slackThread(card, thread);
  // Until the thread is read, a card about its replies has no first message to show.
  const root = ordered[0]?.ts === card.threadTs ? ordered[0] : undefined;
  const runs = slackReplyRuns(card, root === undefined ? ordered : ordered.slice(1));
  const subject: HoldSubject = { verdict: slackVerdict(card), itemKey: where, by: `Slack · ${kind.label}` };
  const mark = (entry: HandledEntry) => async () => { saveHandled({ ...loadHandled(), [card.key]: entry }); };
  const done = () => hold(card.key, { pending: 'Marking done', done: 'Done', icon: Check, tone: 'muted' }, subject,
    mark({ kind: 'ack', until: null, seenUpdatedAt: new Date().toISOString(), label: 'done' }));
  const place = dm ? `Reply to ${where}` : catchUp ? `Message ${where}` : 'Reply in thread';
  const words = text.trim();
  // A card is named by its Slack group workspace's team id: its words post through that workspace's page.
  const reply = (body: string): SlackReplyInput => ({ serverId: card.serverId, channelId: card.channelId, threadTs: flat ? null : card.threadTs,
    conversationTs: card.threadTs, text: body });
  const type = (next: string) => {
    setText(next);
    replies.set(card.key, next);
    setNote(null);
    setSentReply(null);
    if (next.trim() === '') setDrafted(false);
  };
  const addressAssistant = (on: boolean) => {
    setAssistant(on);
    if (on) toAssistant.add(card.key);
    else toAssistant.delete(card.key);
  };
  // The user is in the thread too, but never mentions themself.
  const people = peopleIn([...card.posts, ...(thread?.posts ?? [])]).filter(person => person.id !== me);
  const mention = caret === null ? null : mentionAt(text, caret);
  // Words to the Assistant stay in Shifting, so they mention no one in Slack.
  const options: (SlackPerson | 'assistant')[] = mention === null || assistant ? []
    : [...mention.alone && offersAssistant(mention.query) ? ['assistant' as const] : [], ...mentionPeople(people, mention.query)];
  const active = Math.min(chosen, options.length - 1);
  const pick = (option: SlackPerson | 'assistant') => {
    if (mention === null) return;
    const end = mention.start + 1 + mention.query.length;
    const inserted = option === 'assistant' ? '' : `@${option.name} `;
    type(text.slice(0, mention.start) + inserted + text.slice(end));
    if (option === 'assistant') addressAssistant(true);
    else setPicked(current => current.some(person => person.id === option.id) ? current : [...current, option]);
    const at = mention.start + inserted.length;
    setCaret(at);
    setChosen(0);
    requestAnimationFrame(() => { box.current?.focus(); box.current?.setSelectionRange(at, at); });
  };
  const keyDown = (event: KeyboardEvent<HTMLTextAreaElement>) => {
    if (options.length > 0) {
      if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
        event.preventDefault();
        setChosen((active + (event.key === 'ArrowDown' ? 1 : options.length - 1)) % options.length);
        return;
      }
      if (event.key === 'Enter' || event.key === 'Tab') {
        event.preventDefault();
        pick(options[active]);
        return;
      }
      if (event.key === 'Escape') {
        event.preventDefault();
        setCaret(null);
        return;
      }
    }
    // Deleting the token makes the words a Slack reply again.
    const target = event.currentTarget;
    if (assistant && event.key === 'Backspace' && target.selectionStart === 0 && target.selectionEnd === 0) {
      event.preventDefault();
      addressAssistant(false);
    }
  };
  const ask = async (body: string) => {
    if (await talk.send(body, [], card.key, [])) {
      type('');
      addressAssistant(false);
    }
  };
  const replyFromAnswer = async () => {
    setDrafting(true);
    setNote(null);
    try {
      const words = await window.bridge.draftSlackReplyFromAnswer(card.key);
      addressAssistant(false);
      type(words);
      setDrafted(true);
      requestAnimationFrame(() => box.current?.focus());
    }
    catch (failure) {
      setNote({ error: true, words: errorMessage(failure) });
    }
    finally { setDrafting(false); }
  };
  const draftTicket = async () => {
    setDraftingTicket(true);
    setNote(null);
    try { setTicketDraft(await window.bridge.draftSlackTicket(card.key)); }
    catch (failure) { setNote({ error: true, words: errorMessage(failure) }); }
    finally { setDraftingTicket(false); }
  };
  const hideSuggestion = () => {
    hiddenSuggestions.add(card.key);
    setHidden(true);
  };
  const followUp = () => {
    addressAssistant(true);
    requestAnimationFrame(() => box.current?.focus());
  };
  const send = () => {
    if (words === '') return;
    const body = withMentions(text, picked);
    // While the agent still has the question, a reply only tells the sender so: it is a part of the card, which stays on its hand-off.
    const working = handoff !== null && (handoffLive(handoff) || handoff.status === 'NEEDS_YOU');
    hold(working ? `${card.key}:reply` : card.key, { pending: 'Sending reply', done: 'Reply sent', icon: Send, tone: 'link' }, subject, async () => {
      const sent = await window.bridge.sendSlack({ team: card.serverId, channelId: card.channelId, threadTs: flat ? null : card.threadTs, text: body });
      replies.delete(card.key);
      setPicked([]);
      setDrafted(false);
      setSentReply({ words: body, permalink: sent.permalink });
    });
  };
  const polishNow = async () => {
    if (polish?.phase === 'polishing') return;
    const ask = polishAsk(text);
    const blank = words === '';
    setPolish({ phase: 'polishing', ask, blank });
    setNote(null);
    try {
      setPolish({ phase: 'polished', ask, blank, text: await window.bridge.polishSlackReply(reply(text)) });
    }
    catch (failure) {
      setPolish(null);
      setNote({ error: true, words: errorMessage(failure) });
    }
  };
  /** The conversation in the Slack group's page, beside the app. */
  const openInSlack = async () => {
    const tabId = await window.bridge.openSlackInGroup(card.serverId, card.channelId, flat ? null : card.threadTs);
    window.dispatchEvent(new CustomEvent(SHOW_GROUP_PAGE, { detail: tabId }));
    return tabId;
  };
  const putInSlack = async () => {
    if (words === '') return;
    setNote(null);
    try {
      await window.bridge.putInSlack(await openInSlack(), text, !flat);
      setNote({ error: false, words: 'In Slack’s message box · send it there' });
    }
    catch (failure) {
      setNote({ error: true, words: errorMessage(failure) });
    }
  };
  const polishing = polish?.phase === 'polishing';
  const handoff = card.handoff;
  const lastAsk = talk.messages.filter(message => message.mine).at(-1);
  const hasTalk = handoff !== null || talk.messages.length > 0 || talk.running;
  const listId = `slack-mention:${card.key}`;
  const posts = (list: ThreadPost[]) => <SlackPosts posts={list} serverId={card.serverId} now={now} names={names} />;
  const replyCount = ordered.length - (root === undefined ? 0 : 1);
  const conversation = <div className="slack-posts">
    {root !== undefined && posts([root])}
    {/* Slack's rule under the first message; a fold right under it says the count itself. */}
    {root !== undefined && runs[0]?.shown === true && <div className="slack-thread-count">{replyCount === 1 ? '1 reply' : `${replyCount} replies`}</div>}
    {runs.map((run, index) => {
      if (run.shown) return <div key={run.posts[0].ts} className="slack-posts">{posts(run.posts)}</div>;
      const name = `replies:${run.posts[0].ts}`;
      const who = [...new Set(run.posts.map(post => post.authorName.split(' ')[0]))].slice(0, 4).join(', ');
      const latest = relativeTime(Number(run.posts[run.posts.length - 1].ts) * 1000, { suffix: false, now });
      return <Folds key={name}>
        <Fold item={card.key} name={name} label={index < runs.length - 1 ? 'Earlier replies' : 'Replies'} count={run.posts.length} hint={`${who} · latest ${latest}`}>
          {() => <div className="slack-posts">{posts(run.posts)}<FoldEnd item={card.key} name={name} label="Fold replies" /></div>}
        </Fold>
      </Folds>;
    })}
  </div>;
  const source = workspace === undefined ? where : `${where} · ${workspace}`;

  return (
    <div className="upfront-pick is-sheet slack-card" role="group" aria-label={`Slack, ${where}, ${kind.label}`}>
      <CardHead kind={kind} source={<><SlackMark size={14} />{source}</>} tip={source}
        meta={last !== undefined && <span className="upfront-pick__wait" title={`Sent ${new Date(last.sentAt).toLocaleString()}`}>
          <Clock size={14} aria-hidden="true" />{relativeTime(last.sentAt, { suffix: false, now })}
        </span>} />
      {failed !== undefined && <FailTile why={failed} onRetry={send} />}
      <div className="upfront-pick__main">
        {catchUp && <div className="slack-polish slack-summary" role="status" aria-live="polite">
          <div className="slack-polish__head">
            {summary === null ? <span className="sh-spinner is-spinning"><LoaderCircle size={14} aria-hidden="true" /></span> : <Sparkles size={14} aria-hidden="true" />}
            <span className="slack-polish__label">{summary === null ? 'Summarizing' : 'text' in summary ? 'Summary' : 'No summary'}</span>
          </div>
          {summary === null ? <><div className="slack-skel" /><div className="slack-skel is-short" /></>
            : 'text' in summary ? <p className="slack-polish__text">{summary.text}</p> : <p className="slack-polish__text slack-cap">{summary.failed}</p>}
        </div>}
        {catchUp ? <Folds>
          <Fold item={card.key} name="messages" label="Messages" count={card.posts.length}
            hint={[...new Set(card.posts.map(post => post.authorName.split(' ')[0]))].slice(0, 4).join(', ')}>
            {() => <div className="slack-posts">{posts(card.posts)}<FoldEnd item={card.key} name="messages" label="Fold messages" /></div>}
          </Fold>
        </Folds> : flat ? <div className="slack-posts">{posts(card.posts)}</div> : conversation}
        {polish !== null && (
          <div className="slack-polish" role="status" aria-live="polite">
            <div className="slack-polish__head">
              {polish.phase === 'polishing' ? <span className="sh-spinner is-spinning"><LoaderCircle size={14} aria-hidden="true" /></span> : <Sparkles size={14} aria-hidden="true" />}
              <span className="slack-polish__label">{polish.phase === 'polishing' ? polish.blank ? 'Drafting a reply' : 'Polishing' : polish.blank ? 'Drafted' : 'Polished'}</span>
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
        {hasTalk && (
          <SlackHandoffTalk card={card.key} asker={card.posts[0]?.authorName.split(' ')[0] ?? where} handoff={talk.running ? null : handoff} messages={talk.messages}
            handingOff={talk.running} now={now} onChanged={() => window.dispatchEvent(new Event(SLACK_CARDS_CHANGED))}
            onRetry={lastAsk === undefined ? null : () => void ask(lastAsk.text)} onContinue={() => void ask('Continue')}
            answerActions={<>
              <Button variant="outline" size="sm" type="button" className="upfront-button" disabled={drafting} title="Drafts your reply from the answer; Send posts it"
                onClick={() => void replyFromAnswer()}>
                {drafting ? <span className="sh-spinner is-spinning"><LoaderCircle size={14} aria-hidden="true" /></span> : <Reply size={14} aria-hidden="true" />}
                {drafting ? 'Drafting' : 'Use as reply'}
              </Button>
              {handoff?.ticket == null && ticketDraft === null && (
                <Button variant="ghost" size="sm" type="button" className="upfront-button" disabled={draftingTicket} title="Drafts a ticket from the answer; Create makes it"
                  onClick={() => void draftTicket()}>
                  {draftingTicket ? <span className="sh-spinner is-spinning"><LoaderCircle size={14} aria-hidden="true" /></span> : <SourceIcon source="jira" size={14} />}
                  {draftingTicket ? 'Drafting' : 'Draft Jira ticket'}
                </Button>
              )}
              <Button variant="ghost" size="sm" type="button" className="upfront-button" onClick={followUp}>Ask a follow-up</Button>
            </>}
            ticket={handoff?.ticket != null ? <SlackTicketRow ticket={handoff.ticket} warning={created?.warning ?? null} />
              : ticketDraft !== null ? <SlackTicketForm card={card.key} draft={ticketDraft} onDiscard={() => setTicketDraft(null)} onCreated={done => {
                setCreated(done);
                setTicketDraft(null);
                window.dispatchEvent(new Event(SLACK_CARDS_CHANGED));
              }} /> : null} />
        )}
      </div>
      {handoff !== null && handoffLive(handoff) && handoff.letThemKnow !== null && !handoff.replied && !hidden && !assistant && sentReply === null && (
        <div className="slack-suggest">
          <span className="slack-suggest__label"><Sparkles size={14} aria-hidden="true" />Let {card.posts[0]?.authorName.split(' ')[0] ?? 'them'} know</span>
          <Button variant="outline" size="sm" type="button" className="upfront-button slack-suggest__words" title="Puts this in the reply box; Send posts it"
            onClick={() => { type(handoff.letThemKnow ?? ''); requestAnimationFrame(() => box.current?.focus()); }}>
            <Reply size={14} aria-hidden="true" /><span>{handoff.letThemKnow}</span>
          </Button>
          <Button variant="ghost" size="icon-sm" type="button" className="upfront-button" aria-label="Hide this suggestion" title="Hide this suggestion" onClick={hideSuggestion}>
            <X size={14} aria-hidden="true" />
          </Button>
        </div>
      )}
      <div className={`home-reply slack-box${assistant ? ' is-assistant' : ''}`}>
        {assistant
          ? <label htmlFor={`slack-reply:${card.key}`} className="is-ai"><Sparkles size={14} aria-hidden="true" />To the Assistant · stays in Shifting, not posted to Slack</label>
          : drafted
            ? <label htmlFor={`slack-reply:${card.key}`} className="is-ai"><Sparkles size={14} aria-hidden="true" />Reply drafted from the dev agent’s answer</label>
            : <label htmlFor={`slack-reply:${card.key}`} className="sr-only">{place}</label>}
        <div className="slack-box__field">
          {assistant && <span ref={token} className="slack-token"><Sparkles size={14} aria-hidden="true" />Assistant</span>}
          <textarea id={`slack-reply:${card.key}`} ref={box} value={text} rows={2} aria-label={assistant ? 'Ask the Assistant' : undefined} disabled={acting !== undefined}
            placeholder={assistant ? '' : handoff === null ? `${place}, or type @Assistant to hand it off` : place}
            role={options.length > 0 ? 'combobox' : undefined} aria-expanded={options.length > 0 ? true : undefined} aria-controls={options.length > 0 ? listId : undefined}
            aria-autocomplete={options.length > 0 ? 'list' : undefined} aria-activedescendant={options.length > 0 ? `${listId}:${active}` : undefined}
            onChange={event => { type(event.target.value); setCaret(event.target.selectionStart); setChosen(0); }}
            onSelect={event => setCaret(event.currentTarget.selectionStart)} onBlur={() => setCaret(null)} onKeyDown={keyDown} />
          {options.length > 0 && (
            <div className="slack-mentions" id={listId} role="listbox" aria-label="Mention">
              {options[0] === 'assistant' && <span className="slack-cap slack-mentions__group"><Lock size={12} aria-hidden="true" />In Shifting, not posted</span>}
              {options.map((option, index) => {
                const first = index === 0 || options[index - 1] === 'assistant';
                return (
                  <div key={option === 'assistant' ? 'assistant' : option.id}>
                    {option !== 'assistant' && first && <>
                      {index > 0 && <div className="slack-mentions__sep" />}
                      <span className="slack-cap slack-mentions__group">Mention in Slack</span>
                    </>}
                    <div id={`${listId}:${index}`} role="option" aria-selected={index === active} className={`slack-mentions__item${index === active ? ' is-on' : ''}`}
                      onMouseDown={event => { event.preventDefault(); pick(option); }}>
                      {option === 'assistant'
                        ? <><span className="slack-tile is-ai"><Sparkles size={14} aria-hidden="true" /></span><span>Assistant</span>
                          <span className="slack-cap slack-mentions__hint">hands it to an agent</span><kbd>↵</kbd></>
                        : <><SlackFace serverId={card.serverId} userId={option.id} name={option.name} className="slack-ava" /><span className="slack-mentions__name">{option.name}</span>
                          <span className="slack-cap">in this thread</span></>}
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </div>
      </div>
      {note !== null && <p className={`slack-reply-note${note.error ? ' is-error' : ''}`} role={note.error ? 'alert' : 'status'}>{note.words}</p>}
      {talk.error !== null && <p className="slack-reply-note is-error" role="alert">{talk.error}</p>}
      {sentReply !== null && (
        <div className="slack-sent" role="status">
          <Check size={14} className="is-good" aria-hidden="true" /><span>Sent in thread</span><span className="slack-cap slack-sent__words">{sentReply.words}</span>
          <Button variant="ghost" size="sm" type="button" className="upfront-button"
            onClick={() => { void openInSlack().catch(failure => setNote({ error: true, words: errorMessage(failure) })); }}>
            Open in Slack<ArrowUpRight size={14} aria-hidden="true" />
          </Button>
        </div>
      )}
      <div className="upfront-pick__foot"><ActingButtons acting={acting}>
        {assistant ? (
          <Button size="sm" type="button" className="upfront-button is-primary" disabled={words === '' || talk.running}
            title={handoff !== null && handoff.status !== 'FAILED' ? 'Sends your words to the agent that has the question' : 'Hands the question to an agent'}
            onClick={() => void ask(words)}>
            <Sparkles size={14} aria-hidden="true" />Ask Assistant
          </Button>
        ) : <>
          <Button size="sm" type="button" className="upfront-button is-primary" disabled={words === ''} title="Posts it in Slack as you, after 5 seconds with Undo" onClick={send}>
            <Send size={14} aria-hidden="true" />Send
          </Button>
          <Button variant="ghost" size="sm" type="button" className="upfront-button" disabled={polishing}
            title={words === '' ? 'Drafts a reply from the thread for you to change; Send posts it'
              : 'Better words for your reply; the last line can say how, such as “more formal”'} onClick={() => void polishNow()}>
            {polishing ? <span className="sh-spinner is-spinning"><LoaderCircle size={14} aria-hidden="true" /></span> : <Sparkles size={14} aria-hidden="true" />}
            {polishing ? polish?.blank ? 'Drafting' : 'Polishing' : words === '' ? 'Draft a reply' : 'Polish'}
          </Button>
        </>}
        <Button variant="ghost" size="sm" type="button" className="upfront-button" title="Clears it until someone writes again" onClick={done}>
          <Check size={14} aria-hidden="true" />Done
        </Button>
        <Button variant="ghost" size="sm" type="button" className="upfront-button" title="Brings it back later"
          onClick={event => setLater(event.currentTarget.getBoundingClientRect())}>
          Later<ChevronDown size={14} aria-hidden="true" />
        </Button>
        {more([
          { id: 'open', label: 'Open in Slack', icon: <ArrowUpRight size={14} aria-hidden="true" />, hint: 'beside Home',
            run: () => void openInSlack().catch(failure => setNote({ error: true, words: errorMessage(failure) })) },
          ...words === '' || assistant ? [] : [{ id: 'put', label: 'Put in Slack', icon: <FilePen size={14} aria-hidden="true" />, hint: 'send it from Slack', run: () => void putInSlack() }],
        ])}
        <span className="upfront__spacer" />
        {assistant && <span className="slack-cap slack-stays"><Lock size={12} aria-hidden="true" />Stays in Shifting</span>}
      </ActingButtons></div>
      {later !== null && <SnoozeMenu anchor={later} onClose={() => setLater(null)} onPick={option => {
        setLater(null);
        const label = option.label.toLowerCase();
        hold(card.key, { pending: `Snoozing until ${label}`, done: `Snoozed until ${label}`, icon: Clock, tone: 'muted' }, subject,
          mark({ kind: 'snooze', until: snoozeUntil(option.id, Date.now()), seenUpdatedAt: new Date().toISOString(), label }));
      }} />}
    </div>
  );
}
