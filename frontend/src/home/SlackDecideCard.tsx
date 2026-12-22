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
import { plural } from '@shifting/ui/displayText';
import { relativeTime } from '@shifting/ui/relativeTime';
import { Button, Composer, Message, MessageList, MessageMore, SyncStatus } from '@shifting/ui/slate';
import { AlarmClock, ArrowUpRight, AtSign, CalendarClock, Check, Clock, FilePen, Hash, LoaderCircle, Lock, MessageSquare, Reply, Send, Sparkle, Users } from 'lucide-react';
import { Fragment, useEffect, useLayoutEffect, useRef, useState, type KeyboardEvent, type ReactNode } from 'react';
import type { SlackCardDto, SlackReplyInput, SlackThreadDto, SlackTicketCreatedDto, SlackTicketDraftDto } from '../types';
import { errorMessage } from '../errorMessage';
import { SlackMessage, slackStructure } from '../slack/SlackMessage';
import { slackPieces } from '../slack/slackText';
import { SHOW_GROUP_PAGE } from '../browserGroups';
import { useCardThread } from './askInCard';
import { SourceIcon } from '../cards/Card';
import { AiSummary, DecisionHead, FailTile, PersonName, waited, type CardKind } from './HomeCard';
import { AnswerButtons, useAnswer } from '../assistant/Cards';
import { SnoozeMenu } from './AttentionList';
import { loadHandled, saveHandled, snoozeUntil, type HandledEntry } from './attention';
import { useFold } from './foldState';
import type { Acting, HoldSubject, HoldWords } from './hold';
import { handoffLive, SlackHandoffTalk } from './SlackHandoffTalk';
import { SlackTicketForm, SlackTicketRow } from './SlackTicket';
import { mentionAt, mentionPeople, offersAssistant, peopleIn, withMentions, type SlackPerson } from './slackMention';
import { clockTime, stepTime } from './today';
import { SLACK_CARDS_CHANGED } from './useSlackCards';
import type { MoreChoice } from './MoreMenu';
import { useSlackGroupWorkspaces, useSlackView } from '../slack/slackWorkspaces';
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
  const verdict = `${first.authorName}: ${words}`;
  return verdict.length > 160 ? `${verdict.slice(0, 159).trimEnd()}…` : verdict;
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

/** When something was said, as the card's facts say it: "today at 08:12", "yesterday at 17:40", "Dec 17 at 09:05". */
export function slackWhen(at: number, now: number): string {
  const day = new Date(at).toDateString();
  const today = new Date(now);
  const yesterday = new Date(today.getFullYear(), today.getMonth(), today.getDate() - 1).toDateString();
  return `${day === today.toDateString() ? 'today' : day === yesterday ? 'yesterday' : new Date(at).toLocaleDateString('en-US', { month: 'short', day: 'numeric' })} at ${clockTime(at)}`;
}

const sentAt = (post: ThreadPost): number => post.sentAt === undefined ? Number(post.ts) * 1000 : Date.parse(post.sentAt);

/** Replies the thread folds where they fall, behind Slate's link; open or not is kept for the card's item, as every fold is. */
function FoldedMessages({ item, name, label, hide, hint, children }: { item: string; name: string; label: string; hide: string; hint?: string; children: ReactNode }) {
  const [open, setOpen] = useFold(item, name);
  return <>
    <MessageMore aria-expanded={open} title={hint} onClick={() => setOpen(!open)}>{open ? hide : label}</MessageMore>
    {open && children}
  </>;
}

// What the user typed for each conversation, and whether it was to the Assistant, stays while they step to other cards and back.
const replies = new Map<string, string>();
const toAssistant = new Set<string>();
// Conversations whose words an agent drafted and the user has not changed since.
const drafts = new Set<string>();
// Cards whose short reply suggestion was offered once.
const offered = new Set<string>();

/** The draft's last line, when it reads as a word about the polish, such as "more formal", named back while it runs. */
export function polishAsk(draft: string): string | null {
  const lines = draft.trim().split('\n');
  const last = lines[lines.length - 1].trim();
  return lines.length > 1 && last.length <= 32 && !/[.?!:]$/.test(last) ? last : null;
}

/**
 * A Slack thread or DM conversation in Decide, as Slate's SlackThreadCard draws it: where it lives and what happened in it, the ask, then
 * the thread as Slate's message list, its first message on top, the messages for the user highlighted and the other replies folded where
 * they fall, then the composer and Later, Done and more. The thread is read when the card comes up, since Slack's search returns no
 * replies. A draft an agent wrote waits in the composer, marked Drafted. Send posts as the user after the usual five seconds with Undo.
 */
export function SlackDecideCard({ card, now, hold, more, failed, acting }: {
  card: SlackCardDto;
  now: number;
  hold: (key: string, words: HoldWords, subject: HoldSubject, run: () => Promise<void>) => void;
  /** Draws the card's More menu with its own choices, as Decide draws it for every card. */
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
  const [polishing, setPolishing] = useState<{ ask: string | null; blank: boolean } | null>(null);
  // A catch-up's summary: while it is made, then its words, or why there are none.
  const [summary, setSummary] = useState<{ text: string } | { failed: string } | null>(null);
  const [note, setNote] = useState<{ error: boolean; words: string } | null>(null);
  const [assistant, setAssistant] = useState(() => toAssistant.has(card.key));
  const [caret, setCaret] = useState<number | null>(null);
  const [chosen, setChosen] = useState(0);
  const [picked, setPicked] = useState<SlackPerson[]>([]);
  const [drafted, setDrafted] = useState(() => drafts.has(card.key));
  const [drafting, setDrafting] = useState(false);
  const [sentReply, setSentReply] = useState<{ words: string; permalink: string } | null>(null);
  const [ticketDraft, setTicketDraft] = useState<SlackTicketDraftDto | null>(null);
  const [draftingTicket, setDraftingTicket] = useState(false);
  const [created, setCreated] = useState<SlackTicketCreatedDto | null>(null);
  const [refreshing, setRefreshing] = useState(false);
  const [synced, setSynced] = useState<number | null>(null);
  const box = useRef<HTMLTextAreaElement>(null);
  const token = useRef<HTMLSpanElement>(null);
  const answer = useAnswer(`${card.key}:${card.posts.at(-1)?.ts ?? ''}`);
  const talk = useCardThread(card.key, false);
  const group = useSlackGroupWorkspaces().find(workspace => workspace.team === card.serverId);
  const me = group?.userId ?? null;
  const view = useSlackView();
  // A Slack page's workspace is named by the page; one an MCP server reads, by the profile read through it.
  const workspace = group?.name || view?.workspaces.find(each => each.serverId === card.serverId)?.profile?.workspace || undefined;
  const dm = card.kind === 'DM' && card.channelName === 'DM';
  // A catch-up is a channel's messages, not a thread: a reply goes to the channel.
  const catchUp = card.kind === 'CATCHUP';
  const flat = dm || catchUp;
  const lastTs = card.posts.at(-1)?.ts;
  const handoff = card.handoff;
  const suggestion = handoff !== null && handoffLive(handoff) && !handoff.replied ? handoff.letThemKnow : null;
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
  // While an agent works on the question, the short reply it suggests waits in an empty composer, once; clearing it is how it is declined.
  useEffect(() => {
    if (suggestion === null || offered.has(card.key)) return;
    offered.add(card.key);
    if (assistant || text.trim() !== '') return;
    replies.set(card.key, suggestion);
    drafts.add(card.key);
    setText(suggestion);
    setDrafted(true);
  }, [suggestion, card.key, assistant, text]);

  const kind = slackKind(card);
  const where = slackWhere(card);
  const names = Object.fromEntries([...card.posts, ...(thread?.posts ?? [])].map(post => [post.authorId, post.authorName]));
  const ordered = slackThread(card, thread);
  // Until the thread is read, a card about its replies has no first message to show.
  const root = flat || ordered[0]?.ts !== card.threadTs ? undefined : ordered[0];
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
  /** The composer's words: the user's own, or an agent's draft, marked so until the user changes it. */
  const put = (next: string, draft: boolean) => {
    setText(next);
    replies.set(card.key, next);
    setNote(null);
    setSentReply(null);
    if (draft) drafts.add(card.key);
    else drafts.delete(card.key);
    setDrafted(draft);
  };
  const type = (next: string) => put(next, false);
  const addressAssistant = (on: boolean) => {
    setAssistant(on);
    if (on) toAssistant.add(card.key);
    else toAssistant.delete(card.key);
  };
  // The user is in the thread too, but never mentions themself.
  const everyone = peopleIn(ordered);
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
      put(words, true);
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
      drafts.delete(card.key);
      setPicked([]);
      setDrafted(false);
      setSentReply({ words: body, permalink: sent.permalink });
    });
  };
  // Polish puts its words in the composer, marked Drafted; with nothing typed it drafts a reply from the thread.
  const polishNow = async () => {
    if (polishing !== null) return;
    setPolishing({ ask: polishAsk(text), blank: words === '' });
    setNote(null);
    try { put(await window.bridge.polishSlackReply(reply(text)), true); }
    catch (failure) { setNote({ error: true, words: errorMessage(failure) }); }
    finally { setPolishing(null); }
  };
  /** The conversation in the Slack group's page, beside the app. */
  const openInSlack = async () => {
    const tabId = await window.bridge.openSlackInGroup(card.serverId, card.channelId, flat ? null : card.threadTs);
    window.dispatchEvent(new CustomEvent(SHOW_GROUP_PAGE, { detail: tabId }));
    return tabId;
  };
  const sendWords = () => { if (assistant) void ask(words); else send(); };
  const openHere = () => { void openInSlack().catch(failure => setNote({ error: true, words: errorMessage(failure) })); };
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
  // Reads every signed-in workspace now; the cards are read again after it.
  const refresh = () => {
    setRefreshing(true);
    window.bridge.checkSlack().then(() => {
      setSynced(Date.now());
      window.dispatchEvent(new Event(SLACK_CARDS_CHANGED));
    }, failure => setNote({ error: true, words: errorMessage(failure) })).finally(() => setRefreshing(false));
  };
  const lastAsk = talk.messages.filter(message => message.mine).at(-1);
  const hasTalk = handoff !== null || talk.messages.length > 0 || talk.running;
  const listId = `slack-mention:${card.key}`;

  // The messages for the user: a mention's own, or any that names them.
  const own = new Set(card.posts.map(post => post.ts));
  const forYou = (post: ThreadPost) => own.has(post.ts) && (card.kind === 'MENTION' || card.kind === 'GROUP')
    || me !== null && (post.text.includes(`<@${me}`) || (post.blocks ?? '').includes(`"user_id":"${me}"`));
  /** Messages under one head while one person writes, as Slack groups them, until five minutes pass. */
  const messages = (posts: ThreadPost[]) => posts.map((post, index) => {
    const before = posts[index - 1];
    const at = new Date(sentAt(post)).toISOString();
    return <Message key={post.ts} author={post.authorName} time={stepTime(at, now)} dateTime={at} highlighted={forYou(post)}
      continued={before !== undefined && before.authorId === post.authorId && Number(post.ts) - Number(before.ts) < 300}
      avatar={<SlackFace serverId={card.serverId} userId={post.authorId} name={post.authorName} className="slack-ava" />}>
      <SlackMessage text={post.text} blocks={post.blocks} names={names} me={me} />
    </Message>;
  });
  const firstNames = (posts: ThreadPost[]) => [...new Set(posts.map(post => post.authorName.split(' ')[0]))].slice(0, 4).join(', ');
  const conversation = catchUp
    ? <FoldedMessages item={card.key} name="messages" label={`Show ${plural(card.posts.length, 'message')}`} hide={`Hide ${plural(card.posts.length, 'message')}`}
      hint={firstNames(card.posts)}>{messages(card.posts)}</FoldedMessages>
    : flat ? messages(card.posts) : <>
      {root !== undefined && messages([root])}
      {runs.map((run, index) => {
        if (run.shown) return <Fragment key={run.posts[0].ts}>{messages(run.posts)}</Fragment>;
        const count = run.posts.length;
        const latest = relativeTime(sentAt(run.posts[count - 1]), { suffix: false, now });
        return <FoldedMessages key={run.posts[0].ts} item={card.key} name={`replies:${run.posts[0].ts}`}
          label={`Show ${count} ${index < runs.length - 1 ? 'earlier' : 'more'} ${count === 1 ? 'reply' : 'replies'}`} hide={`Hide ${plural(count, 'reply', 'replies')}`}
          hint={`${firstNames(run.posts)} · latest ${latest}`}>{messages(run.posts)}</FoldedMessages>;
      })}
    </>;

  // The head's facts, from what the card and its thread hold: who started it and when, who wrote to the user and when, then the crowd.
  const latest = card.posts.at(-1);
  const last = ordered.at(-1);
  const said = card.kind === 'MENTION' ? 'mentioned you' : card.kind === 'GROUP' ? `mentioned ${card.group ?? 'your group'}` : card.kind === 'THREAD' ? 'replied' : 'wrote';
  // The user is "you", never drawn as a person.
  const who = (post: ThreadPost) => post.authorId === me ? 'you' : <PersonName login={post.authorName} />;
  const story = [
    root !== undefined && root.ts !== latest?.ts && <>Thread by {who(root)} {slackWhen(sentAt(root), now)}</>,
    latest !== undefined && !catchUp && <>{who(latest)} {said} {slackWhen(sentAt(latest), now).replace(/^today /, '')}</>,
    root !== undefined && plural(ordered.length - 1, 'reply', 'replies'),
  ].filter(Boolean);
  const crowd = [plural(everyone.length, 'person', 'people'), plural(ordered.length, 'message'),
    last === undefined ? null : `last ${last.ts === card.threadTs || flat ? 'message' : 'reply'} ${relativeTime(sentAt(last), { style: 'long', now }).replace(/^now$/, 'just now')}`];
  const wait = latest === undefined ? undefined : waited(latest.sentAt, now);
  const syncedAt = synced ?? group?.checkedAt ?? null;
  const myName = [...card.posts, ...(thread?.posts ?? [])].find(post => post.authorId === me)?.authorName ?? 'you';

  return (
    <div className="upfront-pick is-sheet is-request slack-card" role="group" aria-label={`Slack, ${where}, ${kind.label}`}>
      <DecisionHead mark={SlackMark} kind="Slack" tip={workspace === undefined ? where : `${workspace} / ${where}`}
        title={<>{workspace !== undefined && <><span className="slack-card__workspace">{workspace}</span><span className="slack-card__slash">/</span></>}{where}</>}
        side={group !== undefined && syncedAt !== null && <SyncStatus monitoring={group.live || group.everyMinutes > 0}
          synced={relativeTime(syncedAt, { style: 'long', now }).replace(/^now$/, 'just now')} onRefresh={refresh} refreshing={refreshing} />}
        open={{ label: 'Open in Slack', run: openHere }}
        facts={<>
          {story.length > 0 && <div className="slack-card__story">{story.map((piece, index) => <Fragment key={index}>{index > 0 && ' · '}{piece}</Fragment>)}</div>}
          <div className="slack-card__crowd">
            <span className="slack-card__faces" aria-hidden="true">
              {everyone.slice(0, 4).map(person => <SlackFace key={person.id} serverId={card.serverId} userId={person.id} name={person.name} className="slack-ava" />)}
            </span>
            <span>{crowd.filter(piece => piece !== null).join(' · ')}</span>
            {wait !== undefined && <span className="decision-waiting">{wait}</span>}
          </div>
        </>}
        ask={{ icon: kind.icon, tone: 'needs', text: slackVerdict(card) }} people={people.map(person => person.name)} />
      {failed !== undefined && <FailTile why={failed} onRetry={send} />}
      <div className="upfront-pick__main">
        {catchUp && (summary !== null && 'text' in summary ? <AiSummary>{summary.text}</AiSummary>
          : <div className="home-summary" role="status">
            <span className="home-summary__label">{summary === null ? <span className="slate-spin"><LoaderCircle size={14} aria-hidden="true" /></span> : <Sparkle size={14} aria-hidden="true" />}
              {summary === null ? 'Summarizing' : 'No summary'}</span>
            {summary !== null && <p className="slack-cap">{summary.failed}</p>}
          </div>)}
        <MessageList className="slack-card__messages" aria-label={flat ? 'Messages' : 'Thread messages'}>{conversation}</MessageList>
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
      <div ref={answer.ref} className="decision-answer slack-answer">
        <Composer ref={box} id={`slack-reply:${card.key}`} value={text} disabled={acting !== undefined || polishing !== null}
          aria-label={assistant ? 'Ask the Assistant' : place} placeholder={assistant ? '' : handoff === null ? `${place}, or type @Assistant to hand it off` : place}
          destination={assistant
            ? <span className="slack-dest is-ai"><Sparkle aria-hidden="true" />To the Assistant · stays in Shifting, not posted to Slack</span>
            : <>
              <SlackMark size={14} />
              <span className="slack-dest">{dm ? 'Replies to' : catchUp ? 'Posts in' : 'Replies in'} <span>{where}</span> on Slack as <span>{myName}</span></span>
              {drafted && <span className="slack-drafted" title="Not posted until you send it"><Sparkle aria-hidden="true" />Drafted</span>}
            </>}
          sendDisabled={assistant && talk.running} onSend={sendWords}
          onChange={value => { type(value); setCaret(box.current?.selectionStart ?? value.length); setChosen(0); }}
          onSelect={event => setCaret(event.currentTarget.selectionStart)} onBlur={() => setCaret(null)} onKeyDown={keyDown}
          role={options.length > 0 ? 'combobox' : undefined} aria-expanded={options.length > 0 ? true : undefined} aria-controls={options.length > 0 ? listId : undefined}
          aria-autocomplete={options.length > 0 ? 'list' : undefined} aria-activedescendant={options.length > 0 ? `${listId}:${active}` : undefined}>
          {assistant && <span ref={token} className="slack-token"><Sparkle size={14} aria-hidden="true" />Assistant</span>}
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
                        ? <><span className="slack-tile is-ai"><Sparkle size={14} aria-hidden="true" /></span><span>Assistant</span>
                          <span className="slack-cap slack-mentions__hint">hands it to an agent</span><kbd>↵</kbd></>
                        : <><SlackFace serverId={card.serverId} userId={option.id} name={option.name} className="slack-ava" /><span className="slack-mentions__name">{option.name}</span>
                          <span className="slack-cap">in this thread</span></>}
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </Composer>
        {note !== null && <p className={`slack-reply-note${note.error ? ' is-error' : ''}`} role={note.error ? 'alert' : 'status'}>{note.words}</p>}
        {talk.error !== null && <p className="slack-reply-note is-error" role="alert">{talk.error}</p>}
        {sentReply !== null && (
          <div className="slack-sent" role="status">
            <Check size={14} className="is-good" aria-hidden="true" /><span>Sent in thread</span><span className="slack-cap slack-sent__words">{sentReply.words}</span>
          </div>
        )}
        <AnswerButtons acting={acting}
          end={<Button variant="ghost" size="sm" type="button" className="upfront-button" onClick={openHere}>Open in Slack<ArrowUpRight size={14} aria-hidden="true" /></Button>}>
          <Button size="sm" type="button" className="upfront-button is-primary" disabled={words === '' || polishing !== null || (assistant && talk.running)}
            title={assistant ? 'Stays in Shifting; nothing is posted (Enter)' : `Posts your reply in ${where} (Enter)`} onClick={sendWords}>
            {assistant ? <Sparkle size={14} aria-hidden="true" /> : <Send size={14} aria-hidden="true" />}{assistant ? 'Ask Assistant' : 'Send'}
          </Button>
          {!assistant && <Button variant="ghost" size="sm" type="button" className="upfront-button slack-polish-button" disabled={polishing !== null}
            title={words === '' ? 'Drafts a reply from the thread for you to change; Send posts it'
              : 'Better words for your reply; the last line can say how, such as “more formal”'} onClick={() => void polishNow()}>
            {polishing !== null ? <span className="slate-spin"><LoaderCircle size={14} aria-hidden="true" /></span> : <Sparkle size={14} aria-hidden="true" />}
            {polishing !== null ? polishing.blank ? 'Drafting' : 'Polishing' : words === '' ? 'Draft reply' : 'Polish'}
          </Button>}
          {polishing?.ask != null && <span className="slack-cap">{polishing.ask}</span>}
          <Button variant="ghost" size="sm" type="button" className="upfront-button" title="Brings it back later"
            onClick={event => setLater(event.currentTarget.getBoundingClientRect())}>
            <AlarmClock size={14} aria-hidden="true" />Later
          </Button>
          <Button variant="ghost" size="sm" type="button" className="upfront-button" title="Clears it until someone writes again" onClick={done}>
            <Check size={14} aria-hidden="true" />Done
          </Button>
          {more(words === '' || assistant ? [] : [{ id: 'put', label: 'Put in Slack', icon: <FilePen size={14} aria-hidden="true" />, hint: 'send it from Slack', run: () => void putInSlack() }])}
        </AnswerButtons>
      </div>
      {answer.jump({ icon: kind.icon, text: slackVerdict(card) })}
      {later !== null && <SnoozeMenu anchor={later} onClose={() => setLater(null)} onPick={option => {
        setLater(null);
        const label = option.label.toLowerCase();
        hold(card.key, { pending: `Snoozing until ${label}`, done: `Snoozed until ${label}`, icon: Clock, tone: 'muted' }, subject,
          mark({ kind: 'snooze', until: snoozeUntil(option.id, Date.now()), seenUpdatedAt: new Date().toISOString(), label }));
      }} />}
    </div>
  );
}
