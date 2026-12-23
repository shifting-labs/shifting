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
import { Fragment, memo, useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, type ReactNode, type RefObject } from 'react';
import { ArrowDown, Check, Copy, Ellipsis, Flag, MessagesSquare, Pencil, Pin, PinOff, Reply, SmilePlus, Trash2, UserMinus, UserPlus, X } from 'lucide-react';
import { CHAT_PAGE, MOST_PINS, MOST_TEXT, NEWEST, type ChatAction, type ChatConversation, type ChatMessage, type ChatPin, type RemoteGitHubUser } from '@shifting/remote/contracts';
import { badgeCount, clock, plural } from '@shifting/ui/displayText';
import { Button, Message, MessageAction, MessageActions, MessageDivider, MessageList, Reaction, Reactions, SystemMessage, ThreadSummary } from '@shifting/ui/slate';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import Avatar from '../Avatar';
import { ConfirmDialog } from '../ConfirmDialog';
import Composer from '../Composer';
import { keptMap } from '../home/keptMap';
import MarkdownBody, { PeopleInChat } from '../pulls/MarkdownBody';
import { REACTION_CHOICES } from '../pulls/PullReactions';
import UserAvatar from '../UserAvatar';
import { RowMenu, useAnchoredPopover, type OpenRowMenu, type RowMenuItem } from '../WorkRowMenu';
import { useChat, useChatAct } from './chatStore';
import { GitHubReplyLine } from './githubReplies';
import { arrived, jumpToMessage, useJump } from './jump';
import LinkCards from './LinkCards';
import { canReport, cleaned, eventText, keptWords, listTime, logRows, wordsOf, type LogRow } from './model';
import { usePreviews, useReads } from './previews';
import { Kept, ReportDialog } from './Report';
import { mentions, ReviewRow, reviewLines } from './reviewLines';
import { markIn } from './search';
import { useItemPicker } from './useItemPicker';
import { useNear } from './useNear';

/** Words not sent yet, by who or what they're for, kept on this Mac. */
const drafts = keptMap('shifting.chat-drafts', 50, (value): value is string => typeof value === 'string');
/** This near the newest message counts as reading it. */
const NEAR = 80;
/** What was approved or merged is kept up to date for this many of the pull requests last brought up; their cards on screen see to the others. */
const FOLLOWED = 3;
/** This many messages are drawn at first, and as many more each time: a busy chat holds thousands by the end of a day, and drawing all took a second. */
const DRAWN = 100;
const NO_MESSAGES: ChatMessage[] = [];

export type Asked = { title: string; body: string; confirm: string; action: ChatAction };

/** What people wrote and the box for the next words: in a direct chat, a group's topic, or, given `under`, the thread of that message. */
export function Talk({ name, conversation, githubID, under, empty, instead, people, admin = false, deleting, openThread, onThread, onSent, end, placeholder = `Message ${name}` }: {
  /** Who or what it's with, as the log and the box say it. */
  name: string;
  conversation: ChatConversation | undefined;
  /** Whom a first message goes to, before there's a conversation. */
  githubID?: number;
  under?: ChatMessage;
  empty: string;
  /** Stands in the box's place, saying why there's none. */
  instead?: ReactNode;
  /** Everyone in the group, for `@`. */
  people?: RemoteGitHubUser[];
  /** Whether you may delete what others wrote. */
  admin?: boolean;
  /** What deleting a message does to the others. */
  deleting: string;
  /** The message whose thread is open beside it. */
  openThread?: string;
  onThread?: (message: string) => void;
  /** After the words went, to do more with them. */
  onSent?: (id: string, text: string) => void;
  /** In the hint's place in the box. */
  end?: ReactNode;
  placeholder?: string;
}) {
  const state = useChat(all => all);
  const now = Date.now();
  const kept = under?.id ?? (conversation?.topic === undefined ? String(githubID) : conversation.id);
  const [draft, setDraft] = useState(() => drafts.get(kept) ?? '');
  const [replyTo, setReplyTo] = useState<LogRow['message'] | null>(null);
  const [editing, setEditing] = useState<{ id: string; text: string } | null>(null);
  const [menu, setMenu] = useState<OpenRowMenu | null>(null);
  const [reacting, setReacting] = useState<{ message: ChatMessage; anchor: HTMLElement } | null>(null);
  const [asked, setAsked] = useState<Asked | null>(null);
  const [reporting, setReporting] = useState<ChatMessage | null>(null);
  // The threads opened here, and the last message there was as each was: what's up to there isn't new any more.
  const [opened, setOpened] = useState<Record<string, number>>({});
  const { act, error } = useChatAct();
  const log = useRef<HTMLDivElement>(null);
  const input = useRef<HTMLTextAreaElement>(null);

  // Around a message jumped to that's further back than the newest ones held: those instead, until they meet or you go back down.
  const [back, setBack] = useState(false);
  const [away, setAway] = useState(false);
  const [shown, setShown] = useState<{ id: string; query?: string } | null>(null);
  const jump = useJump();

  const thread = under === undefined ? undefined : conversation?.threads[under.id];
  const past = back && under === undefined ? conversation?.past ?? null : null;
  const held = under === undefined ? past ?? conversation : thread;
  const loading = (under === undefined ? conversation : thread)?.loading === true;
  const me = conversation?.members[0];
  const unread = under === undefined ? conversation?.unread ?? 0 : 0;
  // A topic is read to its last message, in a thread or not: the message it's under says when a thread has a new reply.
  const newest = conversation?.topic?.last ?? conversation?.messages.at(-1)?.number;
  const readTo = useNewSince(conversation?.id, me?.read ?? 0, unread, newest);

  // Seen once it's on screen in front of you; a request stays unread, so its sender isn't told until you accept.
  const conversationID = conversation?.status === 'request' ? undefined : conversation?.id;
  const markRead = useCallback(() => {
    if (conversationID === undefined || newest === undefined || unread === 0 || past !== null || !document.hasFocus() || Math.abs(log.current?.scrollTop ?? 0) > NEAR) return;
    void window.bridge.chat({ kind: 'read', conversation: conversationID, number: newest }).catch(() => undefined);
  }, [conversationID, newest, unread, past]);
  useEffect(() => {
    markRead();
    window.addEventListener('focus', markRead);
    return () => window.removeEventListener('focus', markRead);
  }, [markRead]);

  const ready = conversation !== undefined && !state.catching && state.link === 'connected';
  // A thread is asked for as it opens, and again when a long time away left what's held of it behind.
  const missing = ready && under !== undefined && thread === undefined ? { conversation: conversation.id, thread: under.id } : null;
  const missingIn = missing?.conversation;
  const missingID = missing?.thread;
  useEffect(() => {
    if (missingIn !== undefined && missingID !== undefined) void window.bridge.chat({ kind: 'older', conversation: missingIn, thread: missingID, before: NEWEST }).catch(() => undefined);
  }, [missingIn, missingID]);

  // Of the newest messages held, only the last ones are drawn, and more each time their start comes near. Once all are, older ones load
  // then, and the ones after a stretch further back as its end comes near.
  const [drawn, setDrawn] = useState(DRAWN);
  const all = held?.messages ?? NO_MESSAGES;
  const undrawn = past === null ? Math.max(0, all.length - drawn) : 0;
  const start = useRef<HTMLDivElement>(null);
  const finish = useRef<HTMLDivElement>(null);
  const first = held?.messages[0]?.number;
  const older = ready && held !== undefined && !held.whole && !loading && first !== undefined && first > 1 ? first : null;
  const newer = ready && past !== null && !loading ? past.end + CHAT_PAGE : null;
  const underID = under?.id;
  const load = useCallback((before: number) => {
    if (conversationID !== undefined) void window.bridge.chat({ kind: 'older', conversation: conversationID, thread: underID, before }).catch(() => undefined);
  }, [conversationID, underID]);
  useNear(start, log, undrawn > 0 ? `${conversationID} drawn ${drawn}` : older === null ? null : `${conversationID} ${older}`, () => {
    if (undrawn > 0) setDrawn(drawn + DRAWN);
    else if (older !== null) load(older);
  });
  useNear(finish, log, newer === null ? null : `${conversationID} ${newer}`, () => { if (newer !== null) load(newer); });

  // At the very end the browser stays there as newer ones come in under it, which would run through all of them: here the place stays.
  const lowest = useRef<string | undefined>(undefined);
  const bottom = past?.messages.at(-1)?.id;
  useLayoutEffect(() => {
    const before = lowest.current;
    lowest.current = bottom;
    const view = log.current;
    const row = before === undefined || before === bottom ? null : view?.querySelector(`[id="${before}"]`);
    if (view !== null && row != null && Math.abs(view.scrollTop) <= 1) view.scrollTop = row.getBoundingClientRect().bottom - view.getBoundingClientRect().bottom;
  }, [bottom]);

  // A message to go to: here, or in a thread, which opens beside the message it's under. One further back is asked for with those around it.
  const target = jump === null || jump.conversation !== conversation?.id ? null : under !== undefined ? jump.thread?.id === under.id ? jump : null
    : jump.thread === undefined ? jump : jump.thread.id === openThread ? null : jump.thread;
  const targetID = target?.id;
  const has = (messages: ChatMessage[] | undefined) => messages?.some(message => message.id === targetID) === true;
  const place = target === null ? null : under?.id === targetID || has(under === undefined ? conversation?.messages : thread?.messages) ? 'here' : under === undefined && has(conversation?.past?.messages) ? 'back' : null;
  const wanted = !ready || target === null || place !== null ? null : under === undefined ? target.number + CHAT_PAGE / 2 + 1 : older;
  useEffect(() => { if (wanted !== null) load(wanted); }, [jump, wanted, load]);
  const opens = useRef(onThread);
  opens.current = onThread;
  const newestHeld = useRef(NO_MESSAGES);
  newestHeld.current = (under === undefined ? conversation : thread)?.messages ?? NO_MESSAGES;
  useLayoutEffect(() => {
    if (jump === null || targetID === undefined || place === null) return;
    const inThread = underID === undefined && jump.thread !== undefined;
    // From a stretch further back on everything is drawn, so nothing goes from the screen as it meets the newest messages.
    const at = newestHeld.current.findIndex(message => message.id === targetID);
    setDrawn(now => place === 'back' ? Infinity : at < 0 ? now : Math.max(Number.isFinite(now) ? now : DRAWN, newestHeld.current.length - at + DRAWN / 2));
    setBack(place === 'back');
    setShown({ id: targetID, query: inThread ? undefined : jump.query });
    if (inThread) opens.current?.(targetID);
    else arrived(jump);
  }, [jump, targetID, place, underID]);
  useLayoutEffect(() => {
    const row = shown === null ? null : log.current?.querySelector(`[id="${shown.id}"]`);
    if (row == null) return;
    row.scrollIntoView({ block: 'center' });
    row.animate([{ backgroundColor: 'var(--chat-lit)' }, { backgroundColor: 'var(--chat-lit)', offset: 0.8 }, {}], 4000);
    return shown?.query === undefined ? undefined : markIn(row, shown.query);
  }, [shown]);

  const toLatest = () => {
    log.current?.scrollTo({ top: 0, behavior: past === null && !matchMedia('(prefers-reduced-motion: reduce)').matches ? 'smooth' : 'instant' });
    if (past !== null) setDrawn(DRAWN);
    setBack(false);
    setShown(null);
  };

  useEffect(() => { input.current?.focus(); }, []);

  const keep = (text: string) => {
    setDraft(text);
    if (text === '') drafts.delete(kept);
    else drafts.set(kept, text);
  };
  const typed = editing?.text ?? draft;
  const type = (text: string) => editing === null ? keep(text) : setEditing({ ...editing, text });
  // Your first message ever has no conversation yet to say who you are.
  const you: RemoteGitHubUser = (me ?? Object.values(state.conversations)[0]?.members[0])?.github ?? { id: 0, login: 'You' };
  const picker = useItemPicker(typed, type, input, people?.filter(each => each.id !== you.id));
  const named = useMemo(() => people === undefined ? null : { names: new Set(people.map(each => each.login.toLowerCase())), you: you.login.toLowerCase() }, [people, you.login]);
  const outbox = state.outbox.filter(waiting => (waiting.githubID !== undefined && waiting.githubID === githubID || waiting.conversation === conversation?.id && waiting.conversation !== undefined)
    && waiting.thread === under?.id);
  const messages = undrawn > 0 ? all.slice(undrawn) : all;
  const topic = conversation?.topic?.name;
  const mentioned = useMemo(() => mentions(underID === undefined ? all : NO_MESSAGES, topic), [all, topic, underID]);
  useReads([...mentioned.values()].slice(-FOLLOWED).map(each => each.reference), log);
  const lines = reviewLines(mentioned, usePreviews(), past?.messages.at(-1)?.sentAt).filter(line => undrawn === 0 || line.at >= messages[0].sentAt);
  const rows = logRows(under === undefined ? messages : [under, ...messages], past === null ? outbox : [], you, readTo, now, lines);
  const byID = new Map<string, LogRow['message']>([...(conversation?.pins ?? []).map(pin => pin.message), ...all, ...rows.map(row => row.message)].map(message => [message.id, message]));
  const direct = conversation?.topic === undefined ? conversation : undefined;
  const theirRead = direct?.members[1]?.read ?? 0;
  const lastMine = direct?.messages.findLast(message => message.from.id === you.id && message.event === undefined);

  const text = cleaned(typed);
  const over = text.length - MOST_TEXT;
  const submit = () => {
    if (editing !== null) {
      if (text !== byID.get(editing.id)?.text) void act({ kind: 'edit', id: editing.id, text });
      setEditing(null);
      return;
    }
    const id = crypto.randomUUID();
    void act({ kind: 'send', id, ...(conversation === undefined ? { githubID } : { conversation: conversation.id }), text,
      ...(replyTo === null ? {} : { replyTo: replyTo.id }), ...(under === undefined ? {} : { thread: under.id }) }).then(went => { if (went) onSent?.(id, text); });
    keep('');
    setReplyTo(null);
    // Your own words are where you look next.
    toLatest();
  };

  const messageMenu = (message: ChatMessage, anchor: HTMLElement) => setMenu({ label: 'Message', anchor, items: [
    { label: 'Copy text', icon: <Copy aria-hidden="true" />, run: () => void navigator.clipboard.writeText(message.text) },
    ...(conversation?.status !== 'open' || instead !== undefined || message.thread !== undefined ? [] : [conversation.pins.some(pin => pin.message.id === message.id)
      ? { label: 'Unpin message', icon: <PinOff aria-hidden="true" />, run: () => void act({ kind: 'pin', id: message.id, pinned: false }) }
      : { label: 'Pin message', icon: <Pin aria-hidden="true" />, run: () => void act({ kind: 'pin', id: message.id, pinned: true }),
        disabled: conversation.pins.length < MOST_PINS ? undefined : `${MOST_PINS} messages are pinned here already. Unpin one first.` }] satisfies RowMenuItem[]),
    ...(message.from.id !== you.id && canReport(state.people, message.from, message.id) ? [{ label: 'Report message', icon: <Flag aria-hidden="true" />, run: () => setReporting(message) }] : []),
    // What a request asks with stays as it was sent.
    ...(message.from.id === you.id && conversation?.status !== 'waiting' ? [
      { label: 'Edit', icon: <Pencil aria-hidden="true" />, run: () => { setReplyTo(null); setEditing({ id: message.id, text: message.text }); input.current?.focus(); } },
    ] satisfies RowMenuItem[] : []),
    ...(message.from.id === you.id || admin ? [
      { label: 'Delete', icon: <Trash2 aria-hidden="true" />, destructive: true, run: () => setAsked({ title: message.from.id === you.id ? 'Delete this message?' : `Delete this message from ${message.from.login}?`,
        body: deleting, confirm: 'Delete', action: { kind: 'delete', id: message.id } }) },
    ] satisfies RowMenuItem[] : []),
  ] });
  const open = onThread && ((message: string) => { setOpened(before => ({ ...before, [message]: newest ?? 0 })); onThread(message); });
  const actions: RowActs = { act, reply: message => { setEditing(null); setReplyTo(message); input.current?.focus(); }, open,
    jump: (id, number) => { if (conversation !== undefined) jumpToMessage(conversation.id, { id, number }, under); },
    react: (message, anchor) => setReacting(reacting === null ? { message, anchor } : null), menu: (message, anchor) => menu === null ? messageMenu(message, anchor) : setMenu(null) };
  const acts = useRef(actions);
  acts.current = actions;
  const whyKept = (message: LogRow['message'] | undefined) => conversation === undefined || message === undefined ? null : keptWords(state.people, conversation, message);
  const row = (each: LogRow) => each.line !== undefined ? <Fragment key={each.message.id}><Dividers row={each} /><ReviewRow line={each.line} you={you.login} /></Fragment> : <MessageRow key={each.message.id} row={each} you={you} between={conversation?.topic === undefined} now={now}
    quoted={each.message.replyTo === undefined ? undefined : byID.get(each.message.replyTo) ?? null}
    kept={whyKept(each.message)} quotedKept={whyKept(byID.get(each.message.replyTo ?? ''))}
    read={each.message.id === lastMine?.id && theirRead >= lastMine.number}
    open={menu !== null && menu.anchor.closest(`[id="${each.message.id}"]`) !== null || reacting?.message.id === each.message.id}
    picked={openThread === each.message.id} newReply={each.message.replies !== undefined && openThread !== each.message.id
      && each.message.replies.lastNumber > Math.max(readTo, opened[each.message.id] ?? 0) && each.message.replies.people[0]?.id !== you.id}
    canAct={conversation?.status === 'open'} acts={acts} />;
  const [root, ...replies] = rows;

  return <PeopleInChat.Provider value={named}>
    {under === undefined && conversation !== undefined && conversation.pins.length > 0 && <PinBar key={conversation.pins[0].message.id} pins={conversation.pins} whyKept={whyKept} onOpen={message => jumpToMessage(conversation.id, message)} />}
    <div className="chat-log" ref={log} onScroll={event => { markRead(); setAway(Math.abs(event.currentTarget.scrollTop) > event.currentTarget.clientHeight); }}>
      <MessageList aria-label={under === undefined ? `Messages ${conversation?.topic === undefined ? 'with' : 'in'} ${name}` : 'Replies in the thread'}>
        {under !== undefined && <>{row(root)}{under.replies !== undefined && <MessageDivider>{plural(under.replies.count, 'reply', 'replies')}</MessageDivider>}</>}
        <div ref={start} className="chat-log__start" role={loading ? 'status' : undefined}>
          {loading ? under === undefined ? 'Loading earlier messages…' : 'Loading replies…' : rows.length === (under === undefined ? 0 : 1) && (under === undefined || thread !== undefined) ? empty : null}</div>
        {under === undefined ? rows.map(row) : replies.map((each, index) => row(index === 0 ? { ...each, continued: false } : each))}
        {past !== null && <div ref={finish} />}
      </MessageList>
    </div>
    {under === undefined && (past !== null || away) && <div className="chat-latest"><Button type="button" variant="outline" size="sm" className="dark:bg-popover dark:hover:bg-accent" onClick={toLatest}>
      <ArrowDown size={16} aria-hidden="true" />Latest messages{unread > 0 && <span className="slate-convo-unread" aria-label={`${unread} unread`}>{badgeCount(unread)}</span>}</Button></div>}
    <div className="chat-foot">
      {error !== null && <p className="chat-error" role="alert">{error}</p>}
      {instead ?? <Composer variant="thin" inputRef={input} aria-label={placeholder} placeholder={placeholder}
        value={typed} onChange={event => { type(event.target.value); picker.follow(event.target); }} onBlur={picker.close} {...picker.inputProps} notice={picker.list}
        onKeyDown={event => { if (!picker.keyDown(event) && event.key === 'Escape' && (editing !== null || replyTo !== null)) { event.preventDefault(); setEditing(null); setReplyTo(null); } }}
        onSubmit={submit} submitEnabled={text !== '' && over <= 0} submitLabel={editing === null ? 'Send' : 'Save'} submitTitle={`${editing === null ? 'Send' : 'Save'} (Enter)`}
        header={editing === null && replyTo === null ? undefined : <div className="chat-quote chat-quote--composer">
          <span className="chat-two"><span>{editing === null ? `Reply to ${replyTo?.from.id === you.id ? 'yourself' : replyTo?.from.login}` : 'Edit message'}</span>
            <span className="chat-cut">{wordsOf(replyTo ?? byID.get(editing?.id ?? '') ?? { text: '' })}</span></span>
          <Button type="button" variant="ghost" size="icon-sm" aria-label="Cancel" title="Cancel (Esc)" onClick={() => { setEditing(null); setReplyTo(null); }}><X size={16} aria-hidden="true" /></Button>
        </div>}
        end={over > 0 ? <span className="chat-error chat-small" role="status">Too long by {plural(over, 'character')}</span>
          : end ?? <span className="chat-muted chat-small">{under !== undefined ? 'Enter to send' : people === undefined ? 'Enter to send · # links a pull request or issue' : 'Enter to send · @ names someone · # links a pull request or issue'}</span>} />}
    </div>
    <RowMenu menu={menu} onClose={() => setMenu(null)} />
    {reacting !== null && <ReactionMenu anchor={reacting.anchor} mine={reacting.message.reactions.find(each => each.people.some(someone => someone.id === you.id))?.emoji}
      onPick={(emoji, on) => void act({ kind: 'react', id: reacting.message.id, emoji, on })} onClose={() => setReacting(null)} />}
    <AskedDialog asked={asked} act={act} onClose={() => setAsked(null)} />
    {reporting !== null && <ReportDialog reported={{ person: reporting.from, message: reporting }} onClose={() => setReporting(null)} />}
  </PeopleInChat.Provider>;
}

/** What's pinned here, one at a time: a click goes to it and shows the one pinned before it. */
function PinBar({ pins, whyKept, onOpen }: { pins: ChatPin[]; whyKept: (message: ChatMessage) => string | null; onOpen: (message: ChatMessage) => void }) {
  const [next, setNext] = useState(0);
  const at = next % pins.length;
  const { message } = pins[at];
  return <button type="button" className="chat-pin" title="Go to this message" onClick={() => { onOpen(message); setNext(at + 1); }}>
    <Pin size={14} aria-hidden="true" /><span className="chat-muted">Pinned</span><span className="chat-cut">{whyKept(message) ?? wordsOf(message)}</span>
    {pins.length > 1 && <span className="chat-pin__at chat-muted chat-small">{at + 1} of {pins.length}</span>}
  </button>;
}

/** Asks before doing what can't be taken back with one click. */
export function AskedDialog({ asked, act, onClose }: { asked: Asked | null; act: (action: ChatAction) => Promise<boolean>; onClose: () => void }) {
  return asked !== null && <ConfirmDialog title={asked.title} confirmLabel={asked.confirm} destructive onCancel={onClose}
    onConfirm={() => { onClose(); void act(asked.action); }}>{asked.body}</ConfirmDialog>;
}

/** Where the New line goes: over what you hadn't read as you opened the chat, or what came while another app was in front. */
function useNewSince(conversation: string | undefined, read: number, unread: number, newest: number | undefined): number {
  const [since, setSince] = useState<{ conversation: string; number: number } | null>(null);
  if (conversation !== undefined && since?.conversation !== conversation) setSince({ conversation, number: unread > 0 ? read : Infinity });
  const last = useRef(newest);
  useLayoutEffect(() => { last.current = newest; }, [newest]);
  useEffect(() => {
    const away = () => setSince(now => now === null ? null : { ...now, number: last.current ?? 0 });
    // Nothing came meanwhile, so what comes now is read as it comes.
    const back = () => setSince(now => now === null || (last.current ?? 0) > now.number ? now : { ...now, number: Infinity });
    window.addEventListener('blur', away);
    window.addEventListener('focus', back);
    return () => {
      window.removeEventListener('blur', away);
      window.removeEventListener('focus', back);
    };
  }, []);
  return since?.number ?? Infinity;
}

const EVENT_ICONS = { joined: <UserPlus />, added: <UserPlus />, left: <UserMinus />, removed: <UserMinus />, renamed: <Pencil />, pinned: <Pin /> };

type RowProps = {
  row: LogRow;
  you: RemoteGitHubUser;
  /** In a chat of two, not a group's. */
  between: boolean;
  now: number;
  /** What it answers; null when that isn't held here. */
  quoted: LogRow['message'] | null | undefined;
  /** Why it's kept from you, and why what it answers is. */
  kept: string | null;
  quotedKept: string | null;
  read: boolean;
  open: boolean;
  /** Its thread is open beside it. */
  picked: boolean;
  /** Its thread has replies you haven't seen. */
  newReply: boolean;
  canAct: boolean;
  acts: RefObject<RowActs>;
};

/** What a row can do, looked up at the click: a row that isn't drawn again would go by how things stood when it was. */
type RowActs = {
  act: (action: ChatAction) => Promise<boolean>;
  reply: (message: LogRow['message']) => void;
  /** Opens its thread; left out where there are none. */
  open: ((message: string) => void) | undefined;
  /** Goes to a message it answers or pinned. */
  jump: (id: string, number: number) => void;
  react: (message: ChatMessage, anchor: HTMLElement) => void;
  menu: (message: ChatMessage, anchor: HTMLElement) => void;
};

const Dividers = ({ row }: { row: LogRow }) => <>
  {row.day !== undefined && <MessageDivider>{row.day}</MessageDivider>}
  {row.isNew && <MessageDivider tone="new">New</MessageDivider>}
</>;

function MessageRowView({ row, you, between, now, quoted, kept, quotedKept, read, open, picked, newReply, canAct, acts }: RowProps) {
  // What it was shown in spite of: once it's kept for another reason, such as a report, it's hidden again.
  const [shown, setShown] = useState<string | null>(null);
  const why = kept === shown ? null : kept;
  const { message, outgoing } = row;
  const sent = outgoing === undefined ? message as ChatMessage : null;
  const mine = message.from.id === you.id;
  const names = (people: RemoteGitHubUser[]) => people.map(each => each.id === you.id ? 'you' : each.login).join(', ');
  // One on its way has no number to go to yet.
  const goTo = quoted?.number === undefined ? undefined : () => acts.current.jump(quoted.id, quoted.number ?? 0);
  if (sent?.event !== undefined) return <><Dividers row={row} /><SystemMessage icon={EVENT_ICONS[sent.event]} time={clock(sent.sentAt)} dateTime={new Date(sent.sentAt).toISOString()}>
    {goTo === undefined ? eventText(sent, you, between) : <button type="button" className="chat-event" title="Go to this message" onClick={goTo}>{eventText(sent, you, between)}</button>}</SystemMessage></>;
  return <>
    <Dividers row={row} />
    <Message id={message.id} className={mine ? 'is-mine' : undefined} avatar={mine ? undefined : <UserAvatar login={message.from.login} size={32} />} author={mine ? <span className="sr-only">You</span> : message.from.login} time={row.continued ? clock(message.sentAt).replace(/ [AP]M$/, '') : clock(message.sentAt)} dateTime={new Date(message.sentAt).toISOString()}
      continued={row.continued} highlighted={picked} edited={message.editedAt !== undefined && message.deleted !== true} status={outgoing === undefined ? undefined : outgoing.unsent ? 'failed' : 'sending'}
      failure={outgoing !== undefined && <>
        <button type="button" className="slate-msg-link" onClick={() => {
          const { unsent: _unsent, sentAt: _sentAt, ...again } = outgoing;
          void acts.current.act({ kind: 'send', ...again });
        }}>Try again</button>
        <button type="button" className="slate-msg-link" onClick={() => void window.bridge.discardChatMessage(outgoing.id)}>Discard</button>
      </>}
      actionsOpen={open} actions={sent === null || sent.deleted || why !== null ? undefined : <MessageActions>
        {canAct && <><MessageAction icon={<SmilePlus aria-hidden="true" />} label="Add reaction" aria-haspopup="menu" onClick={event => acts.current.react(sent, event.currentTarget)} />
          <MessageAction icon={<Reply aria-hidden="true" />} label="Reply" onClick={() => acts.current.reply(message)} />
          {acts.current.open !== undefined && <MessageAction icon={<MessagesSquare aria-hidden="true" />} label="Reply in thread" onClick={() => acts.current.open?.(message.id)} />}</>}
        <MessageAction icon={<Ellipsis aria-hidden="true" />} label="More" aria-haspopup="menu" onClick={event => acts.current.menu(sent, event.currentTarget)} />
      </MessageActions>}
      reactions={sent === null || sent.reactions.length === 0 ? undefined : <Reactions>{sent.reactions.map(({ emoji, people }) => {
        const active = people.some(each => each.id === you.id);
        return <Reaction key={emoji} emoji={emoji} count={people.length} active={active} label={names(people)} disabled={!canAct}
          onClick={() => void acts.current.act({ kind: 'react', id: message.id, emoji, on: !active })} />;
      })}</Reactions>}
      thread={sent?.replies === undefined || acts.current.open === undefined ? undefined : <ThreadSummary count={sent.replies.count} lastReply={listTime(sent.replies.lastAt, now)} isNew={newReply}
        avatars={sent.replies.people.map(each => <Avatar key={each.id} login={each.login} size={20} />)} onClick={() => acts.current.open?.(message.id)} />}>
      {message.deleted === true ? <div className="chat-bubble is-gone">Message deleted</div> : why !== null ? <Kept why={why} className="chat-bubble is-gone" onShow={() => setShown(why)} /> : <><div className="chat-bubble">
        {quoted !== undefined && <button type="button" className="chat-quote" disabled={goTo === undefined} title={goTo && 'Go to this message'} onClick={goTo}><span>{quoted === null ? 'An earlier message' : quoted.from.login}</span>
          {quoted !== null && <span className="chat-cut">{quotedKept ?? wordsOf(quoted)}</span>}</button>}
        <MarkdownBody typed body={message.text} /></div><LinkCards text={message.text} /></>}
      {read && <span className="chat-read"><Check size={12} aria-hidden="true" />Read</span>}
    </Message>
    {sent !== null && <GitHubReplyLine message={sent} you={you.id} />}
  </>;
}

/** A long chat draws again on every keystroke; a row whose message, neighbors and state are the same doesn't. ponytail: a thread's "Last reply" day turns with its next change. */
const MessageRow = memo(MessageRowView, (one, next) => one.row.message === next.row.message && one.row.day === next.row.day && one.row.isNew === next.row.isNew
  && one.row.continued === next.row.continued && one.row.outgoing === next.row.outgoing && one.quoted === next.quoted && one.kept === next.kept && one.quotedKept === next.quotedKept && one.read === next.read && one.open === next.open
  && one.picked === next.picked && one.newReply === next.newReply && one.canAct === next.canAct && one.you.id === next.you.id);

/** GitHub's reactions in a row over the page; the one you chose takes it back. */
function ReactionMenu({ anchor, mine, onPick, onClose }: { anchor: HTMLElement; mine: string | undefined; onPick: (emoji: string, on: boolean) => void; onClose: () => void }) {
  const popup = usePopoverDismiss<HTMLDivElement>(event => { if (event.type !== 'pointerdown' || !anchor.contains(event.target as Node)) onClose(); }, false, true);
  useAnchoredPopover(popup, anchor, 'button');
  return <div ref={popup} className="tb-menu work-menu chat-reactions" role="menu" aria-label="Choose a reaction" popover="manual">
    {REACTION_CHOICES.map(([content, emoji, label]) => <button key={content} type="button" role="menuitemcheckbox" aria-checked={emoji === mine} aria-label={label} title={label}
      onClick={() => { onClose(); onPick(emoji, emoji !== mine); }}>{emoji}</button>)}
  </div>;
}
