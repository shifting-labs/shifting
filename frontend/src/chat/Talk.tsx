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
import { memo, useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { Check, Copy, Ellipsis, MessagesSquare, Pencil, Reply, SmilePlus, Trash2, UserMinus, UserPlus, X } from 'lucide-react';
import { MOST_TEXT, NEWEST, type ChatAction, type ChatConversation, type ChatMessage, type RemoteGitHubUser } from '@shifting/remote/contracts';
import { clock, plural } from '@shifting/ui/displayText';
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
import LinkCards from './LinkCards';
import { cleaned, eventText, listTime, logRows, type LogRow } from './model';
import { useItemPicker } from './useItemPicker';

/** Words not sent yet, by who or what they're for, kept on this Mac. */
const drafts = keptMap('shifting.chat-drafts', 50, (value): value is string => typeof value === 'string');
/** This near the newest message counts as reading it. */
const NEAR = 80;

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
  // The threads opened here, and the last message there was as each was: what's up to there isn't new any more.
  const [opened, setOpened] = useState<Record<string, number>>({});
  const { act, error } = useChatAct();
  const log = useRef<HTMLDivElement>(null);
  const input = useRef<HTMLTextAreaElement>(null);

  const thread = under === undefined ? undefined : conversation?.threads[under.id];
  const held = under === undefined ? conversation : thread;
  const me = conversation?.members[0];
  const unread = under === undefined ? conversation?.unread ?? 0 : 0;
  // A topic is read to its last message, in a thread or not: the message it's under says when a thread has a new reply.
  const newest = conversation?.topic?.last ?? conversation?.messages.at(-1)?.number;
  const readTo = useNewSince(conversation?.id, me?.read ?? 0, unread, newest);

  // Seen once it's on screen in front of you; a request stays unread, so its sender isn't told until you accept.
  const conversationID = conversation?.status === 'request' ? undefined : conversation?.id;
  const markRead = useCallback(() => {
    if (conversationID === undefined || newest === undefined || unread === 0 || !document.hasFocus() || Math.abs(log.current?.scrollTop ?? 0) > NEAR) return;
    void window.bridge.chat({ kind: 'read', conversation: conversationID, number: newest }).catch(() => undefined);
  }, [conversationID, newest, unread]);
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

  // Older messages load as the start of what's held comes near.
  const start = useRef<HTMLDivElement>(null);
  const first = held?.messages[0]?.number;
  const older = ready && held !== undefined && !held.whole && !held.loading && first !== undefined && first > 1 ? { id: conversation.id, before: first } : null;
  const olderID = older?.id;
  const before = older?.before;
  const underID = under?.id;
  useEffect(() => {
    if (start.current === null || olderID === undefined || before === undefined) return;
    const watch = new IntersectionObserver(entries => {
      if (entries.some(entry => entry.isIntersecting)) void window.bridge.chat({ kind: 'older', conversation: olderID, thread: underID, before }).catch(() => undefined);
    }, { root: log.current, rootMargin: '400px 0px 0px 0px' });
    watch.observe(start.current);
    return () => watch.disconnect();
  }, [olderID, underID, before]);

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
  const rows = logRows([...under === undefined ? [] : [under], ...held?.messages ?? []], outbox, you, readTo, now);
  const byID = new Map(rows.map(row => [row.message.id, row.message]));
  const direct = conversation?.topic === undefined ? conversation : undefined;
  const theirRead = direct?.members[1]?.read ?? 0;
  const lastMine = direct?.messages.findLast(message => message.from.id === you.id);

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
    if (log.current !== null) log.current.scrollTop = 0;
  };

  const messageMenu = (message: ChatMessage, anchor: HTMLElement) => setMenu({ label: 'Message', anchor, items: [
    { label: 'Copy text', icon: <Copy aria-hidden="true" />, run: () => void navigator.clipboard.writeText(message.text) },
    ...(message.from.id === you.id ? [
      { label: 'Edit', icon: <Pencil aria-hidden="true" />, run: () => { setReplyTo(null); setEditing({ id: message.id, text: message.text }); input.current?.focus(); } },
    ] satisfies RowMenuItem[] : []),
    ...(message.from.id === you.id || admin ? [
      { label: 'Delete', icon: <Trash2 aria-hidden="true" />, destructive: true, run: () => setAsked({ title: message.from.id === you.id ? 'Delete this message?' : `Delete this message from ${message.from.login}?`,
        body: deleting, confirm: 'Delete', action: { kind: 'delete', id: message.id } }) },
    ] satisfies RowMenuItem[] : []),
  ] });
  const open = onThread && ((message: string) => { setOpened(before => ({ ...before, [message]: newest ?? 0 })); onThread(message); });
  const row = (each: LogRow) => <MessageRow key={each.message.id} row={each} you={you} now={now}
    quoted={each.message.replyTo === undefined ? undefined : byID.get(each.message.replyTo) ?? null}
    read={each.message.id === lastMine?.id && theirRead >= lastMine.number}
    open={menu !== null && menu.anchor.closest(`[id="${each.message.id}"]`) !== null || reacting?.message.id === each.message.id}
    picked={openThread === each.message.id} newReply={each.message.replies !== undefined && openThread !== each.message.id
      && each.message.replies.lastNumber > Math.max(readTo, opened[each.message.id] ?? 0) && each.message.replies.people[0]?.id !== you.id}
    canAct={conversation?.status === 'open'} onAct={act} onReply={message => { setEditing(null); setReplyTo(message); input.current?.focus(); }} onThread={open}
    onReact={(message, anchor) => setReacting(reacting === null ? { message, anchor } : null)} onMenu={(message, anchor) => menu === null ? messageMenu(message, anchor) : setMenu(null)} />;
  const [root, ...replies] = rows;

  return <PeopleInChat.Provider value={named}>
    <div className="chat-log" ref={log} onScroll={markRead}>
      <MessageList aria-label={under === undefined ? `Messages ${conversation?.topic === undefined ? 'with' : 'in'} ${name}` : 'Replies in the thread'}>
        {under !== undefined && <>{row(root)}{under.replies !== undefined && <MessageDivider>{plural(under.replies.count, 'reply', 'replies')}</MessageDivider>}</>}
        <div ref={start} className="chat-log__start" role={held?.loading ? 'status' : undefined}>
          {held?.loading ? under === undefined ? 'Loading earlier messages…' : 'Loading replies…' : rows.length === (under === undefined ? 0 : 1) && (under === undefined || thread !== undefined) ? empty : null}</div>
        {under === undefined ? rows.map(row) : replies.map((each, index) => row(index === 0 ? { ...each, continued: false } : each))}
      </MessageList>
    </div>
    <div className="chat-foot">
      {error !== null && <p className="chat-error" role="alert">{error}</p>}
      {instead ?? <Composer variant="thin" inputRef={input} aria-label={placeholder} placeholder={placeholder}
        value={typed} onChange={event => { type(event.target.value); picker.follow(event.target); }} onBlur={picker.close} {...picker.inputProps} notice={picker.list}
        onKeyDown={event => { if (!picker.keyDown(event) && event.key === 'Escape' && (editing !== null || replyTo !== null)) { event.preventDefault(); setEditing(null); setReplyTo(null); } }}
        onSubmit={submit} submitEnabled={text !== '' && over <= 0} submitLabel={editing === null ? 'Send' : 'Save'} submitTitle={`${editing === null ? 'Send' : 'Save'} (Enter)`}
        header={editing === null && replyTo === null ? undefined : <div className="chat-quote chat-quote--composer">
          <span className="chat-two"><span>{editing === null ? `Reply to ${replyTo?.from.id === you.id ? 'yourself' : replyTo?.from.login}` : 'Edit message'}</span>
            <span className="chat-cut">{editing === null ? replyTo?.text : byID.get(editing.id)?.text}</span></span>
          <Button type="button" variant="ghost" size="icon-sm" aria-label="Cancel" title="Cancel (Esc)" onClick={() => { setEditing(null); setReplyTo(null); }}><X size={16} aria-hidden="true" /></Button>
        </div>}
        end={over > 0 ? <span className="chat-error chat-small" role="status">Too long by {plural(over, 'character')}</span>
          : end ?? <span className="chat-muted chat-small">{under !== undefined ? 'Enter to send' : people === undefined ? 'Enter to send · # links a pull request or issue' : 'Enter to send · @ names someone · # links a pull request or issue'}</span>} />}
    </div>
    <RowMenu menu={menu} onClose={() => setMenu(null)} />
    {reacting !== null && <ReactionMenu anchor={reacting.anchor} mine={reacting.message.reactions.find(each => each.people.some(someone => someone.id === you.id))?.emoji}
      onPick={(emoji, on) => void act({ kind: 'react', id: reacting.message.id, emoji, on })} onClose={() => setReacting(null)} />}
    <AskedDialog asked={asked} act={act} onClose={() => setAsked(null)} />
  </PeopleInChat.Provider>;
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

const EVENT_ICONS = { joined: <UserPlus />, added: <UserPlus />, left: <UserMinus />, removed: <UserMinus />, renamed: <Pencil /> };

type RowProps = {
  row: LogRow;
  you: RemoteGitHubUser;
  now: number;
  /** What it answers; null when that isn't held here. */
  quoted: LogRow['message'] | null | undefined;
  read: boolean;
  open: boolean;
  /** Its thread is open beside it. */
  picked: boolean;
  /** Its thread has replies you haven't seen. */
  newReply: boolean;
  canAct: boolean;
  onAct: (action: ChatAction) => Promise<boolean>;
  onReply: (message: LogRow['message']) => void;
  /** Opens its thread; left out where there are none. */
  onThread: ((message: string) => void) | undefined;
  onReact: (message: ChatMessage, anchor: HTMLElement) => void;
  onMenu: (message: ChatMessage, anchor: HTMLElement) => void;
};

function MessageRowView({ row, you, now, quoted, read, open, picked, newReply, canAct, onAct, onReply, onThread, onReact, onMenu }: RowProps) {
  const { message, outgoing } = row;
  const sent = outgoing === undefined ? message as ChatMessage : null;
  const names = (people: RemoteGitHubUser[]) => people.map(each => each.id === you.id ? 'you' : each.login).join(', ');
  const dividers = <>
    {row.day !== undefined && <MessageDivider>{row.day}</MessageDivider>}
    {row.isNew && <MessageDivider tone="new">New</MessageDivider>}
  </>;
  if (sent?.event !== undefined) return <>{dividers}<SystemMessage icon={EVENT_ICONS[sent.event]} time={clock(sent.sentAt)} dateTime={new Date(sent.sentAt).toISOString()}>{eventText(sent, you.id)}</SystemMessage></>;
  return <>
    {dividers}
    <Message id={message.id} avatar={message.from.id === 0 ? undefined : <UserAvatar login={message.from.login} size={32} />} author={message.from.login} time={row.continued ? clock(message.sentAt).replace(/ [AP]M$/, '') : clock(message.sentAt)} dateTime={new Date(message.sentAt).toISOString()}
      continued={row.continued} highlighted={picked} edited={message.editedAt !== undefined && message.deleted !== true} status={outgoing === undefined ? undefined : outgoing.unsent ? 'failed' : 'sending'}
      failure={outgoing !== undefined && <>
        <button type="button" className="slate-msg-link" onClick={() => {
          const { unsent: _unsent, sentAt: _sentAt, ...again } = outgoing;
          void onAct({ kind: 'send', ...again });
        }}>Try again</button>
        <button type="button" className="slate-msg-link" onClick={() => void window.bridge.discardChatMessage(outgoing.id)}>Discard</button>
      </>}
      actionsOpen={open} actions={sent === null || sent.deleted ? undefined : <MessageActions>
        {canAct && <><MessageAction icon={<SmilePlus aria-hidden="true" />} label="Add reaction" aria-haspopup="menu" onClick={event => onReact(sent, event.currentTarget)} />
          <MessageAction icon={<Reply aria-hidden="true" />} label="Reply" onClick={() => onReply(message)} />
          {onThread !== undefined && <MessageAction icon={<MessagesSquare aria-hidden="true" />} label="Reply in thread" onClick={() => onThread(message.id)} />}</>}
        <MessageAction icon={<Ellipsis aria-hidden="true" />} label="More" aria-haspopup="menu" onClick={event => onMenu(sent, event.currentTarget)} />
      </MessageActions>}
      reactions={sent === null || sent.reactions.length === 0 ? undefined : <Reactions>{sent.reactions.map(({ emoji, people }) => {
        const active = people.some(each => each.id === you.id);
        return <Reaction key={emoji} emoji={emoji} count={people.length} active={active} label={names(people)} disabled={!canAct}
          onClick={() => void onAct({ kind: 'react', id: message.id, emoji, on: !active })} />;
      })}</Reactions>}
      thread={sent?.replies === undefined || onThread === undefined ? undefined : <ThreadSummary count={sent.replies.count} lastReply={listTime(sent.replies.lastAt, now)} isNew={newReply}
        avatars={sent.replies.people.map(each => <Avatar key={each.id} login={each.login} size={20} />)} onClick={() => onThread(message.id)} />}>
      {quoted !== undefined && <div className="chat-quote"><span>{quoted === null ? 'An earlier message' : quoted.from.login}</span>
        {quoted !== null && <span className="chat-cut">{quoted.deleted === true ? 'Message deleted' : quoted.text}</span>}</div>}
      {message.deleted === true ? <p className="chat-muted">Message deleted</p> : <><MarkdownBody typed body={message.text} /><LinkCards text={message.text} /></>}
      {read && <span className="chat-read"><Check size={12} aria-hidden="true" />Read</span>}
    </Message>
    {sent !== null && <GitHubReplyLine message={sent} you={you.id} />}
  </>;
}

/** A long chat draws again on every keystroke; a row whose message, neighbors and state are the same doesn't. ponytail: a thread's "Last reply" day turns with its next change. */
const MessageRow = memo(MessageRowView, (one, next) => one.row.message === next.row.message && one.row.day === next.row.day && one.row.isNew === next.row.isNew
  && one.row.continued === next.row.continued && one.row.outgoing === next.row.outgoing && one.quoted === next.quoted && one.read === next.read && one.open === next.open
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
