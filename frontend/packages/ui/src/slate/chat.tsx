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

// Slate's chat pieces: MessageList, Message, MessageMore, Mention, Composer and SyncStatus, ported from the design system's bundle with
// the same class names and markup.
import type { ComponentProps, ReactNode } from 'react';
import { cn } from 'cn';
import { MessagesSquare, Radar, RefreshCw } from 'lucide-react';
import '../composer.css';
import './chat.css';

export function MessageList({ className, ...props }: ComponentProps<'div'>) {
  return <div role="log" data-slot="message-list" className={cn('slate-msgs', className)} {...props} />;
}

/**
 * One message: the avatar in its gutter, the author and time over the body. A `continued` message from the same author shows only its
 * time in the gutter on hover; a `highlighted` one, such as the one that names the reader, sits on a muted fill.
 */
export function Message({ avatar, author, time, dateTime, continued = false, highlighted = false, className, children, ...props }:
  Omit<ComponentProps<'article'>, 'children'> & { avatar?: ReactNode; author: ReactNode; time?: ReactNode; dateTime?: string; continued?: boolean;
    highlighted?: boolean; children?: ReactNode }) {
  return <article data-slot="message" data-continued={continued ? '' : undefined} data-highlighted={highlighted ? '' : undefined}
    className={cn('slate-msg', className)} {...props}>
    <div className="slate-msg-gutter">{continued ? time !== undefined && <time className="slate-msg-gutter-time" dateTime={dateTime}>{time}</time> : avatar}</div>
    <div className="slate-msg-main">
      {!continued && <div className="slate-msg-head">
        <span className="slate-msg-author">{author}</span>
        {time !== undefined && <time className="slate-msg-time" dateTime={dateTime}>{time}</time>}
      </div>}
      <div className="slate-msg-body">{children}</div>
    </div>
  </article>;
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
      <RefreshCw className={refreshing ? 'slate-spin' : undefined} aria-hidden="true" />
    </button>}
  </span>;
}
