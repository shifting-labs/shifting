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

// Slate's chat pieces: ConversationItem, ChannelAvatar, MessageList, MessageDivider, Message, its actions, reactions and ThreadSummary,
// SystemMessage, MessageMore, Mention, Composer and SyncStatus, ported from the design system's bundle with the same class names and markup.
import type { ComponentProps, ReactNode } from 'react';
import { cn } from 'cn';
import { BellOff, ChevronRight, CircleAlert, Clock, MessagesSquare, Radar, RefreshCw } from 'lucide-react';
import { badgeCount } from '../displayText';
import '../composer.css';
import './chat.css';

/** One conversation in a list: who it's with, its last words and when, and how many wait. */
export function ConversationItem({ avatar, name, preview, time, unread = 0, active = false, muted = false, className, ...props }: Omit<ComponentProps<'a'>, 'children'> & {
  avatar: ReactNode; name: ReactNode; preview?: ReactNode; time?: ReactNode; unread?: number; active?: boolean; muted?: boolean }) {
  return <a data-slot="conversation-item" aria-current={active ? 'page' : undefined} data-unread={unread > 0 ? '' : undefined} className={cn('slate-convo', className)} {...props}>
    <span className="slate-convo-avatar">{avatar}</span>
    <span className="slate-convo-main">
      <span className="slate-convo-top">
        <span className="slate-convo-name">{name}</span>
        {muted && <BellOff className="slate-convo-muted" role="img" aria-label="Muted" />}
        {time !== undefined && <span className="slate-convo-time">{time}</span>}
      </span>
      <span className="slate-convo-bottom">
        <span className="slate-convo-preview">{preview}</span>
        {unread > 0 && <span className="slate-convo-unread" aria-label={`${unread} unread`}>{badgeCount(unread)}</span>}
      </span>
    </span>
  </a>;
}

/** What a group shows in a person's picture's place. */
export function ChannelAvatar({ className, ...props }: ComponentProps<'span'>) {
  return <span data-slot="channel-avatar" className={cn('slate-chavatar', className)} {...props} />;
}

export function MessageList({ className, ...props }: ComponentProps<'div'>) {
  return <div role="log" data-slot="message-list" className={cn('slate-msgs', className)} {...props} />;
}

/** A line across the messages: the day the next ones came, or where the new ones start. */
export function MessageDivider({ tone = 'day', className, children }: { tone?: 'day' | 'new'; className?: string; children: ReactNode }) {
  return <div role="separator" data-slot="message-divider" data-tone={tone} className={cn('slate-msg-divider', className)}><span>{children}</span></div>;
}

/**
 * One message: the avatar in its gutter, the author and time over the body. A `continued` message from the same author shows only its
 * time in the gutter on hover; a `highlighted` one, such as the one that names the reader, sits on a muted fill. `status` says one of
 * the reader's own is still on its way or didn't go; `actions` show over its corner while it's pointed at, or stay with `actionsOpen`.
 */
export function Message({ avatar, author, time, dateTime, edited = false, continued = false, highlighted = false, status, failure, actions, actionsOpen = false, reactions, thread,
  className, children, ...props }: Omit<ComponentProps<'article'>, 'children'> & { avatar?: ReactNode; author: ReactNode; time?: ReactNode; dateTime?: string;
    edited?: boolean; continued?: boolean; highlighted?: boolean; status?: 'sending' | 'failed'; /** After "Not sent.", what to do about it. */ failure?: ReactNode;
    actions?: ReactNode; actionsOpen?: boolean; reactions?: ReactNode; /** Its thread, under its reactions. */ thread?: ReactNode; children?: ReactNode }) {
  return <article data-slot="message" data-continued={continued ? '' : undefined} data-highlighted={highlighted ? '' : undefined} data-status={status}
    data-actions-open={actionsOpen ? '' : undefined}
    className={cn('slate-msg', className)} {...props}>
    <div className="slate-msg-gutter">{continued ? time !== undefined && <time className="slate-msg-gutter-time" dateTime={dateTime}>{time}</time> : avatar}</div>
    <div className="slate-msg-main">
      {!continued && <div className="slate-msg-head">
        <span className="slate-msg-author">{author}</span>
        {time !== undefined && <time className="slate-msg-time" dateTime={dateTime}>{time}</time>}
        {edited && <span className="slate-msg-edited">(edited)</span>}
      </div>}
      <div className="slate-msg-body">{children}</div>
      {continued && edited && <span className="slate-msg-edited">(edited)</span>}
      {status === 'sending' && <div className="slate-msg-status"><Clock aria-hidden="true" />Sending…</div>}
      {status === 'failed' && <div className="slate-msg-status" data-tone="destructive"><CircleAlert aria-hidden="true" />Not sent.{failure}</div>}
      {reactions !== undefined && <div className="slate-msg-extra">{reactions}</div>}
      {thread !== undefined && <div className="slate-msg-extra">{thread}</div>}
    </div>
    {actions !== undefined && <div className="slate-msg-actions">{actions}</div>}
  </article>;
}

export function MessageActions({ className, ...props }: ComponentProps<'div'>) {
  return <div role="toolbar" aria-label="Message actions" data-slot="message-actions" className={cn('slate-msg-toolbar', className)} {...props} />;
}

export function MessageAction({ icon, label, className, ...props }: Omit<ComponentProps<'button'>, 'children'> & { icon: ReactNode; label: string }) {
  return <button type="button" aria-label={label} title={label} className={cn('slate-msg-action', className)} {...props}>{icon}</button>;
}

export function Reactions({ className, ...props }: ComponentProps<'div'>) {
  return <div role="group" aria-label="Reactions" data-slot="reactions" className={cn('slate-reactions', className)} {...props} />;
}

/** One emoji under a message, how many chose it, and whether the reader did; `label` names them. */
export function Reaction({ emoji, count, active, label, className, ...props }: Omit<ComponentProps<'button'>, 'children'> & { emoji: string; count: number; active: boolean; label: string }) {
  return <button type="button" data-slot="reaction" className={cn('slate-reaction', className)} aria-pressed={active}
    aria-label={`${emoji}, ${count} ${count === 1 ? 'reaction' : 'reactions'}`} title={label} {...props}>
    <span className="slate-reaction-emoji" aria-hidden="true">{emoji}</span><span className="slate-reaction-count" aria-hidden="true">{count}</span>
  </button>;
}

/** A message's thread: who's in it, how many replies it holds and when the last one came. `isNew` marks one with replies the reader hasn't seen. */
export function ThreadSummary({ count, lastReply, avatars, isNew = false, className, ...props }: Omit<ComponentProps<'button'>, 'children'> & {
  count: number; lastReply: ReactNode; avatars: ReactNode; isNew?: boolean }) {
  return <button type="button" data-slot="thread-summary" data-new={isNew ? '' : undefined} className={cn('slate-thread', className)} {...props}>
    <span className="slate-thread-avatars" aria-hidden="true">{avatars}</span>
    <span className="slate-thread-count">{count} {count === 1 ? 'reply' : 'replies'}</span>
    <span className="slate-thread-last">{isNew ? 'New' : 'Last'} reply {lastReply}</span>
    <ChevronRight className="slate-thread-chevron" aria-hidden="true" />
  </button>;
}

/** A line about the conversation instead of from someone in it, such as who joined. */
export function SystemMessage({ icon, time, dateTime, className, children }: { icon: ReactNode; time?: ReactNode; dateTime?: string; className?: string; children: ReactNode }) {
  return <div data-slot="system-message" className={cn('slate-sysmsg', className)}>
    <span className="slate-sysmsg-icon" aria-hidden="true">{icon}</span>
    <p className="slate-sysmsg-text">{children}</p>
    {time !== undefined && <time className="slate-sysmsg-time" dateTime={dateTime}>{time}</time>}
  </div>;
}

/** Replies the list hides, as a link that shows them: "Show 2 earlier replies" unless `children` says otherwise. */
export function MessageMore({ count, className, children, ...props }: Omit<ComponentProps<'button'>, 'children'> & { count?: number; children?: ReactNode }) {
  return <div data-slot="message-more" className={cn('slate-msg-more', className)}>
    <button type="button" className="slate-msg-link" {...props}>
      <MessagesSquare aria-hidden="true" />{children ?? `Show ${count} earlier ${count === 1 ? 'reply' : 'replies'}`}
    </button>
  </div>;
}

/** A person, or a `channel`, named in a message; `self` is the reader, drawn inverted. */
export function Mention({ self = false, channel = false, className, children }: { self?: boolean; channel?: boolean; className?: string; children: ReactNode }) {
  return <span data-slot="mention" data-self={self ? '' : undefined} className={cn('slate-mention', className)}>{channel ? '#' : '@'}{children}</span>;
}

/**
 * The thin composer's line for a message: where the words go over it (`destination`), then the field, which grows with them. Its host draws
 * Send and the rest of the buttons under it. Enter sends; Shift+Enter starts a new line; Enter that ends an input method's composition does
 * neither. `children` are drawn in the box under the words, such as a mention list.
 */
export function Composer({ value, onChange, onSend, destination, sendDisabled = false, className, children, onKeyDown, disabled,
  ...input }: Omit<ComponentProps<'textarea'>, 'value' | 'onChange' | 'children'> & {
  value: string;
  onChange: (value: string) => void;
  onSend: (value: string) => void;
  destination?: ReactNode;
  /** Holds the send back while the field has words, such as while the last words are still being answered. */
  sendDisabled?: boolean;
  children?: ReactNode;
}) {
  return <div data-slot="composer" className={cn('agt-compose is-thin', className)}>
    {destination !== undefined && destination !== null && destination !== false && <div className="agt-compose__to">{destination}</div>}
    <div className="agt-compose__box">
      <textarea rows={1} value={value} disabled={disabled} className="agt-compose__input" {...input}
        onChange={event => onChange(event.target.value)}
        onKeyDown={event => {
          onKeyDown?.(event);
          if (event.defaultPrevented || event.key !== 'Enter' || event.shiftKey || event.nativeEvent.isComposing || event.keyCode === 229) return;
          event.preventDefault();
          if (!disabled && !sendDisabled && value.trim() !== '') onSend(value);
        }} />
      {children}
    </div>
  </div>;
}

/** Where mirrored messages stand, since they are not live: whether they are watched, when they were last read, and a refresh. */
export function SyncStatus({ monitoring = false, synced, source, onRefresh, refreshing = false, className }:
  { monitoring?: boolean; synced: ReactNode; source?: ReactNode; onRefresh?: () => void; refreshing?: boolean; className?: string }) {
  return <span data-slot="sync-status" className={cn('slate-sync', className)}>
    {monitoring && <span className="slate-sync-item"><Radar aria-hidden="true" />Monitoring</span>}
    <span className="slate-sync-item">Synced {source !== undefined && <>from {source} </>}{synced}</span>
    {onRefresh !== undefined && <button type="button" className="slate-msg-action" aria-label="Refresh now" title="Refresh now" disabled={refreshing} onClick={onRefresh}>
      {refreshing ? <span className="slate-spin"><RefreshCw aria-hidden="true" /></span> : <RefreshCw aria-hidden="true" />}
    </button>}
  </span>;
}
