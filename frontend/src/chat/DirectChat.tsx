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
import { memo, useCallback, useEffect, useLayoutEffect, useRef, useState, type ReactNode } from 'react';
import { Ban, Bell, BellOff, Check, ChevronLeft, Copy, Ellipsis, ExternalLink, EyeOff, Pencil, Reply, SmilePlus, Trash2, UserMinus, X } from 'lucide-react';
import { MOST_TEXT, type ChatAction, type ChatMessage, type RemoteGitHubUser } from '@shifting/remote/contracts';
import { clock, plural } from '@shifting/ui/displayText';
import { Button, Message, MessageAction, MessageActions, MessageDivider, MessageList, Reaction, Reactions } from '@shifting/ui/slate';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import Avatar from '../Avatar';
import { ConfirmDialog } from '../ConfirmDialog';
import Composer from '../Composer';
import { keptMap } from '../home/keptMap';
import MarkdownBody from '../pulls/MarkdownBody';
import { REACTION_CHOICES } from '../pulls/PullReactions';
import UserAvatar from '../UserAvatar';
import { RowMenu, useAnchoredPopover, type OpenRowMenu, type RowMenuItem } from '../WorkRowMenu';
import { useChat, useChatAct } from './chatStore';
import InThisChat from './InThisChat';
import LinkCards from './LinkCards';
import { cleaned, conversationWith, inCommon, logRows, person, type LogRow } from './model';
import { openProfile, useProfile } from './PersonCard';
import { useItemPicker } from './useItemPicker';

/** Words not sent yet, by who they're for, kept on this Mac. */
const drafts = keptMap('shifting.chat-drafts', 50, (value): value is string => typeof value === 'string');
const NO_MESSAGES: ChatMessage[] = [];
/** This near the newest message counts as reading it. */
const NEAR = 80;

export type Asked = { title: string; body: string; confirm: string; action: ChatAction };

/** One conversation with a person: who they are, what you both wrote, and the box for the next words. */
export default function DirectChat({ githubID }: { githubID: number }) {
  const state = useChat(all => all);
  const conversation = conversationWith(state, githubID);
  const who = person(state, githubID);
  const profile = useProfile(who?.github.login);
  const now = Date.now();
  const [draft, setDraft] = useState(() => drafts.get(String(githubID)) ?? '');
  const [replyTo, setReplyTo] = useState<LogRow['message'] | null>(null);
  const [editing, setEditing] = useState<{ id: string; text: string } | null>(null);
  const [menu, setMenu] = useState<OpenRowMenu | null>(null);
  const [reacting, setReacting] = useState<{ message: ChatMessage; anchor: HTMLElement } | null>(null);
  const [asked, setAsked] = useState<Asked | null>(null);
  const { act, error } = useChatAct();
  const log = useRef<HTMLDivElement>(null);
  const input = useRef<HTMLTextAreaElement>(null);

  const me = conversation?.members[0];
  const last = conversation?.messages.at(-1);
  const unread = conversation?.unread ?? 0;
  const readTo = useNewSince(conversation?.id, me?.read ?? 0, unread, last?.number);

  // Seen once it's on screen in front of you; a request stays unread, so its sender isn't told until you accept.
  const conversationID = conversation?.status === 'request' ? undefined : conversation?.id;
  const newest = last?.number;
  const markRead = useCallback(() => {
    if (conversationID === undefined || newest === undefined || unread === 0 || !document.hasFocus() || Math.abs(log.current?.scrollTop ?? 0) > NEAR) return;
    void window.bridge.chat({ kind: 'read', conversation: conversationID, number: newest }).catch(() => undefined);
  }, [conversationID, newest, unread]);
  useEffect(() => {
    markRead();
    window.addEventListener('focus', markRead);
    return () => window.removeEventListener('focus', markRead);
  }, [markRead]);

  // Older messages load as the start of what's held comes near.
  const start = useRef<HTMLDivElement>(null);
  const first = conversation?.messages[0]?.number;
  const older = conversation !== undefined && !conversation.whole && !conversation.loading && !state.catching && state.link === 'connected' && first !== undefined
    && first > 1 ? { id: conversation.id, before: first } : null;
  const olderID = older?.id;
  const before = older?.before;
  useEffect(() => {
    if (start.current === null || olderID === undefined || before === undefined) return;
    const watch = new IntersectionObserver(entries => {
      if (entries.some(entry => entry.isIntersecting)) void window.bridge.chat({ kind: 'older', conversation: olderID, before }).catch(() => undefined);
    }, { root: log.current, rootMargin: '400px 0px 0px 0px' });
    watch.observe(start.current);
    return () => watch.disconnect();
  }, [olderID, before]);

  useEffect(() => { input.current?.focus(); }, []);

  const keep = (text: string) => {
    setDraft(text);
    if (text === '') drafts.delete(String(githubID));
    else drafts.set(String(githubID), text);
  };
  const typed = editing?.text ?? draft;
  const type = (text: string) => editing === null ? keep(text) : setEditing({ ...editing, text });
  const picker = useItemPicker(typed, type, input);

  if (who === null) return <ChatPane label="Chat">{!state.catching && state.people !== null && <p className="chat-none">This person isn’t on your server.</p>}</ChatPane>;
  const { login } = who.github;
  // Your first message ever has no conversation yet to say who you are.
  const you: RemoteGitHubUser = (me ?? Object.values(state.conversations)[0]?.members[0])?.github ?? { id: 0, login: 'You' };
  const outbox = state.outbox.filter(waiting => waiting.githubID === githubID || waiting.conversation === conversation?.id && waiting.conversation !== undefined);
  const rows = logRows(conversation?.messages ?? [], outbox, you, readTo, now);
  const byID = new Map(rows.map(row => [row.message.id, row.message]));
  const theirRead = conversation?.members[1]?.read ?? 0;
  const lastMine = conversation?.messages.findLast(message => message.from.id === you.id);
  const friend = state.people?.friends.some(each => each.github.id === githubID) === true;
  const blocked = state.people?.blocked.some(each => each.github.id === githubID) === true;

  const text = cleaned(typed);
  const over = text.length - MOST_TEXT;
  const submit = () => {
    if (editing !== null) {
      if (text !== byID.get(editing.id)?.text) void act({ kind: 'edit', id: editing.id, text });
      setEditing(null);
      return;
    }
    void act({ kind: 'send', id: crypto.randomUUID(), ...(conversation === undefined ? { githubID } : { conversation: conversation.id }), text,
      ...(replyTo === null ? {} : { replyTo: replyTo.id }) });
    keep('');
    setReplyTo(null);
    // Your own words are where you look next.
    if (log.current !== null) log.current.scrollTop = 0;
  };

  const chatItems: RowMenuItem[] = [
    ...(conversation === undefined ? [] : [conversation.muted
      ? { label: 'Unmute', icon: <Bell aria-hidden="true" />, run: () => void act({ kind: 'mute', conversation: conversation.id, muted: false }) }
      : { label: 'Mute', icon: <BellOff aria-hidden="true" />, run: () => void act({ kind: 'mute', conversation: conversation.id, muted: true }) },
    { label: 'Hide until the next message', icon: <EyeOff aria-hidden="true" />, run: () => {
      void act({ kind: 'hide', conversation: conversation.id }).then(() => { window.location.hash = '#/chats'; });
    } }, 'separator'] satisfies RowMenuItem[]),
    ...(friend ? [{ label: 'Remove friend', icon: <UserMinus aria-hidden="true" />, destructive: true, run: () => setAsked({ title: `Remove ${login} as a friend?`,
      body: 'Your messages stay. They aren’t told.', confirm: 'Remove friend', action: { kind: 'unfriend', githubID } }) }] satisfies RowMenuItem[] : []),
    blocked ? { label: 'Unblock', icon: <Ban aria-hidden="true" />, run: () => void act({ kind: 'unblock', githubID }) }
      : { label: 'Block', icon: <Ban aria-hidden="true" />, destructive: true, run: () => setAsked(blocking(who.github)) },
  ];
  const messageMenu = (message: ChatMessage, anchor: HTMLElement) => setMenu({ label: 'Message', anchor, items: [
    { label: 'Copy text', icon: <Copy aria-hidden="true" />, run: () => void navigator.clipboard.writeText(message.text) },
    ...(message.from.id === you.id ? [
      { label: 'Edit', icon: <Pencil aria-hidden="true" />, run: () => { setReplyTo(null); setEditing({ id: message.id, text: message.text }); input.current?.focus(); } },
      { label: 'Delete', icon: <Trash2 aria-hidden="true" />, destructive: true, run: () => setAsked({ title: 'Delete this message?', body: `It goes for ${login} too.`, confirm: 'Delete',
        action: { kind: 'delete', id: message.id } }) },
    ] satisfies RowMenuItem[] : []),
  ] });

  return <><ChatPane label={`Chat with ${login}`}>
    <header className="chat-head">
      <BackToChats />
      <Avatar login={login} size={36} />
      <div className="chat-two"><h2>{login}</h2><span className="chat-muted chat-small chat-cut">
        {[profile?.name ?? null, who.shared === undefined ? null : inCommon(who.shared)].filter(part => part !== null).join(' · ')}</span></div>
      <Button type="button" variant="ghost" size="icon-sm" aria-label="Open GitHub profile" title="Open GitHub profile" onClick={() => openProfile(login)}><ExternalLink size={16} aria-hidden="true" /></Button>
      <Button type="button" variant="ghost" size="icon-sm" aria-label="More" title="More" aria-haspopup="menu"
        onClick={event => setMenu(menu === null ? { label: 'Chat', items: chatItems, anchor: event.currentTarget } : null)}><Ellipsis size={16} aria-hidden="true" /></Button>
    </header>
    <div className="chat-log" ref={log} onScroll={markRead}>
      <MessageList aria-label={`Messages with ${login}`}>
        <div ref={start} className="chat-log__start" role={conversation?.loading ? 'status' : undefined}>
          {conversation?.loading ? 'Loading earlier messages…' : rows.length === 0 ? `No messages with ${login} yet.` : null}</div>
        {rows.map(row => <MessageRow key={row.message.id} row={row} you={you} quoted={row.message.replyTo === undefined ? undefined : byID.get(row.message.replyTo) ?? null}
          read={row.message.id === lastMine?.id && theirRead >= lastMine.number} open={menu !== null && menu.anchor.closest(`[id="${row.message.id}"]`) !== null || reacting?.message.id === row.message.id}
          canAct={conversation?.status === 'open'} onAct={act} onReply={message => { setEditing(null); setReplyTo(message); input.current?.focus(); }}
          onReact={(message, anchor) => setReacting(reacting === null ? { message, anchor } : null)} onMenu={(message, anchor) => menu === null ? messageMenu(message, anchor) : setMenu(null)} />)}
      </MessageList>
    </div>
    <div className="chat-foot">
      {error !== null && <p className="chat-error" role="alert">{error}</p>}
      {blocked ? <div className="chat-note chat-note--row">You blocked {login}.<Button type="button" variant="outline" size="sm" onClick={() => void act({ kind: 'unblock', githubID })}>Unblock</Button></div>
        : conversation?.status === 'request' ? <div className="chat-note chat-note--row"><span>{login} isn’t a friend. They don’t know you’ve seen this until you accept.</span><RequestButtons id={conversation.id} act={act} /></div>
        : conversation?.status === 'waiting' ? <p className="chat-note">You can write more once {login} accepts your message.</p>
        : <Composer variant="thin" inputRef={input} aria-label={`Message ${login}`} placeholder={`Message ${login}`}
          value={typed} onChange={event => { type(event.target.value); picker.follow(event.target); }} onBlur={picker.close} {...picker.inputProps} notice={picker.list}
          onKeyDown={event => { if (!picker.keyDown(event) && event.key === 'Escape' && (editing !== null || replyTo !== null)) { event.preventDefault(); setEditing(null); setReplyTo(null); } }}
          onSubmit={submit} submitEnabled={text !== '' && over <= 0} submitLabel={editing === null ? 'Send' : 'Save'} submitTitle={`${editing === null ? 'Send' : 'Save'} (Enter)`}
          header={editing === null && replyTo === null ? undefined : <div className="chat-quote chat-quote--composer">
            <span className="chat-two"><span>{editing === null ? `Reply to ${replyTo?.from.id === you.id ? 'yourself' : replyTo?.from.login}` : 'Edit message'}</span>
              <span className="chat-cut">{editing === null ? replyTo?.text : byID.get(editing.id)?.text}</span></span>
            <Button type="button" variant="ghost" size="icon-sm" aria-label="Cancel" title="Cancel (Esc)" onClick={() => { setEditing(null); setReplyTo(null); }}><X size={16} aria-hidden="true" /></Button>
          </div>}
          end={over > 0 ? <span className="chat-error chat-small" role="status">Too long by {plural(over, 'character')}</span>
            : <span className="chat-muted chat-small">Enter to send · # links a pull request or issue</span>} />}
    </div>
    <RowMenu menu={menu} onClose={() => setMenu(null)} />
    {reacting !== null && <ReactionMenu anchor={reacting.anchor} mine={reacting.message.reactions.find(each => each.people.some(someone => someone.id === you.id))?.emoji}
      onPick={(emoji, on) => void act({ kind: 'react', id: reacting.message.id, emoji, on })} onClose={() => setReacting(null)} />}
    <AskedDialog asked={asked} act={act} onClose={() => setAsked(null)} />
  </ChatPane>
  <InThisChat messages={conversation?.messages ?? NO_MESSAGES} /></>;
}

export const blocking = ({ id, login }: RemoteGitHubUser): Asked => ({ title: `Block ${login}?`, confirm: 'Block', action: { kind: 'block', githubID: id },
  body: 'What they send no longer reaches you, and they can’t find you. They aren’t told.' });

/** Asks before doing what can't be taken back with one click. */
export function AskedDialog({ asked, act, onClose }: { asked: Asked | null; act: (action: ChatAction) => Promise<void>; onClose: () => void }) {
  return asked !== null && <ConfirmDialog title={asked.title} confirmLabel={asked.confirm} destructive onCancel={onClose}
    onConfirm={() => { onClose(); void act(asked.action); }}>{asked.body}</ConfirmDialog>;
}

/** The way back to the list, where the window shows one at a time. */
export function BackToChats() {
  return <a className="chat-back" href="#/chats" aria-label="All chats" title="All chats"><ChevronLeft size={20} aria-hidden="true" /></a>;
}

export function ChatPane({ label, children }: { label: string; children: ReactNode }) {
  return <section className="chat-pane" aria-label={label}>{children}</section>;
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

export function RequestButtons({ id, act }: { id: string; act: (action: ChatAction) => Promise<void> }) {
  return <>
    <Button type="button" size="sm" onClick={() => void act({ kind: 'accept', conversation: id })}>Accept</Button>
    <Button type="button" variant="outline" size="sm" onClick={() => void act({ kind: 'hide', conversation: id })}>Delete</Button>
  </>;
}

type RowProps = {
  row: LogRow;
  you: RemoteGitHubUser;
  /** What it answers; null when that isn't held here. */
  quoted: LogRow['message'] | null | undefined;
  read: boolean;
  open: boolean;
  canAct: boolean;
  onAct: (action: ChatAction) => Promise<void>;
  onReply: (message: LogRow['message']) => void;
  onReact: (message: ChatMessage, anchor: HTMLElement) => void;
  onMenu: (message: ChatMessage, anchor: HTMLElement) => void;
};

function MessageRowView({ row, you, quoted, read, open, canAct, onAct, onReply, onReact, onMenu }: RowProps) {
  const { message, outgoing } = row;
  const sent = outgoing === undefined ? message as ChatMessage : null;
  const names = (people: RemoteGitHubUser[]) => people.map(each => each.id === you.id ? 'you' : each.login).join(', ');
  return <>
    {row.day !== undefined && <MessageDivider>{row.day}</MessageDivider>}
    {row.isNew && <MessageDivider tone="new">New</MessageDivider>}
    <Message id={message.id} avatar={message.from.id === 0 ? undefined : <UserAvatar login={message.from.login} size={32} />} author={message.from.login} time={row.continued ? clock(message.sentAt).replace(/ [AP]M$/, '') : clock(message.sentAt)} dateTime={new Date(message.sentAt).toISOString()}
      continued={row.continued} edited={message.editedAt !== undefined && message.deleted !== true} status={outgoing === undefined ? undefined : outgoing.unsent ? 'failed' : 'sending'}
      failure={outgoing !== undefined && <>
        <button type="button" className="slate-msg-link" onClick={() => {
          const { unsent: _unsent, sentAt: _sentAt, ...again } = outgoing;
          void onAct({ kind: 'send', ...again });
        }}>Try again</button>
        <button type="button" className="slate-msg-link" onClick={() => void window.bridge.discardChatMessage(outgoing.id)}>Discard</button>
      </>}
      actionsOpen={open} actions={sent === null || sent.deleted ? undefined : <MessageActions>
        {canAct && <><MessageAction icon={<SmilePlus aria-hidden="true" />} label="Add reaction" aria-haspopup="menu" onClick={event => onReact(sent, event.currentTarget)} />
          <MessageAction icon={<Reply aria-hidden="true" />} label="Reply" onClick={() => onReply(message)} /></>}
        <MessageAction icon={<Ellipsis aria-hidden="true" />} label="More" aria-haspopup="menu" onClick={event => onMenu(sent, event.currentTarget)} />
      </MessageActions>}
      reactions={sent === null || sent.reactions.length === 0 ? undefined : <Reactions>{sent.reactions.map(({ emoji, people }) => {
        const active = people.some(each => each.id === you.id);
        return <Reaction key={emoji} emoji={emoji} count={people.length} active={active} label={names(people)} disabled={!canAct}
          onClick={() => void onAct({ kind: 'react', id: message.id, emoji, on: !active })} />;
      })}</Reactions>}>
      {quoted !== undefined && <div className="chat-quote"><span>{quoted === null ? 'An earlier message' : quoted.from.login}</span>
        {quoted !== null && <span className="chat-cut">{quoted.deleted === true ? 'Message deleted' : quoted.text}</span>}</div>}
      {message.deleted === true ? <p className="chat-muted">Message deleted</p> : <><MarkdownBody typed body={message.text} /><LinkCards text={message.text} /></>}
      {read && <span className="chat-read"><Check size={12} aria-hidden="true" />Read</span>}
    </Message>
  </>;
}

/** A long chat draws again on every keystroke; a row whose message, neighbors and state are the same doesn't. */
const MessageRow = memo(MessageRowView, (one, next) => one.row.message === next.row.message && one.row.day === next.row.day && one.row.isNew === next.row.isNew
  && one.row.continued === next.row.continued && one.row.outgoing === next.row.outgoing && one.quoted === next.quoted && one.read === next.read && one.open === next.open
  && one.canAct === next.canAct && one.you.id === next.you.id);

/** GitHub's reactions in a row over the page; the one you chose takes it back. */
function ReactionMenu({ anchor, mine, onPick, onClose }: { anchor: HTMLElement; mine: string | undefined; onPick: (emoji: string, on: boolean) => void; onClose: () => void }) {
  const popup = usePopoverDismiss<HTMLDivElement>(event => { if (event.type !== 'pointerdown' || !anchor.contains(event.target as Node)) onClose(); }, false, true);
  useAnchoredPopover(popup, anchor, 'button');
  return <div ref={popup} className="tb-menu work-menu chat-reactions" role="menu" aria-label="Choose a reaction" popover="manual">
    {REACTION_CHOICES.map(([content, emoji, label]) => <button key={content} type="button" role="menuitemcheckbox" aria-checked={emoji === mine} aria-label={label} title={label}
      onClick={() => { onClose(); onPick(emoji, emoji !== mine); }}>{emoji}</button>)}
  </div>;
}
