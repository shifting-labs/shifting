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
import { useEffect, useRef, useState, type ReactNode } from 'react';
import { X } from 'lucide-react';
import type { ChatConversation, ChatHit, ChatMessage } from '@shifting/remote/contracts';
import { Button } from '@shifting/ui/slate';
import Avatar from '../Avatar';
import { useChat } from './chatStore';
import { jumpToHit, jumpToMessage } from './jump';
import { dayAndTime, keptWords, routeOf, topicShort, wordsOf } from './model';
import { excerpt, FindField, Marked, rowKeys, useSearch } from './search';
import { useNear } from './useNear';

/** With no room for both, the panel is over its chat, so it goes once a message is picked in it. */
const coversChat = (): boolean => document.querySelector('.chat-pane')?.checkVisibility() === false;

/** Finds a message in a chat, or in all of a group's topics, beside it. */
export function SearchPanel({ within, onClose }: { within: string; onClose: () => void }) {
  const state = useChat(all => all);
  // What was looked for here last is there again, to go on with or type over.
  const [typed, setTyped] = useState(() => state.searched.within?.in === within ? state.searched.within.query : '');
  const [picked, setPicked] = useState<string | null>(null);
  const found = useSearch(typed, within);
  const input = useRef<HTMLInputElement>(null);
  const list = useRef<HTMLDivElement>(null);
  const end = useRef<HTMLDivElement>(null);
  useNear(end, list, found.more, found.next);
  useEffect(() => { input.current?.select(); }, []);
  const pick = (hit: ChatHit, where: ChatConversation) => {
    setPicked(hit.message.id);
    jumpToHit(hit, found.query);
    window.location.hash = routeOf(where);
    if (coversChat()) onClose();
  };
  return <aside className="chat-side chat-beside" aria-label="Search in this chat" onKeyDown={event => rowKeys(event, '.chat-hit')}>
    <header className="chat-beside__head">
      <FindField input={input} label="Search in this chat" placeholder="Search in this chat" value={typed} onChange={setTyped} onEscape={onClose} />
      <CloseButton label="Close search" onClose={onClose} />
    </header>
    <div className="chat-hits" ref={list}>
      {found.trouble !== null && <p className="chat-hits__none" role="alert">{found.trouble}</p>}
      {found.hits.map(hit => {
        const where = state.conversations[hit.conversation];
        return where !== undefined && <Hit key={hit.message.id} message={hit.message} active={picked === hit.message.id} onClick={() => pick(hit, where)}
          under={where.topic && `In ${topicShort(where.topic.name)}`}>{keptWords(state.people, where, hit.message) ?? <Marked text={excerpt(hit.message, found.query, 60)} query={found.query} />}</Hit>;
      })}
      {found.query !== '' && !found.waiting && found.trouble === null && found.hits.length === 0 && <p className="chat-hits__none">No message has these words.</p>}
      <div ref={end} />
    </div>
  </aside>;
}

/** Everything pinned in a chat or a topic, the last pinned first. */
export function PinsPanel({ conversation, onClose }: { conversation: ChatConversation | undefined; onClose: () => void }) {
  const [picked, setPicked] = useState<string | null>(null);
  const people = useChat(state => state.people);
  const pins = conversation?.pins ?? [];
  const you = conversation?.members[0]?.github.id;
  return <aside className="chat-side chat-beside" aria-label="Pinned messages">
    <header className="chat-beside__head"><div className="chat-two"><h2>Pinned messages</h2></div><CloseButton label="Close pinned messages" onClose={onClose} /></header>
    <div className="chat-hits">
      {pins.map(({ message, by }) => <Hit key={message.id} message={message} active={picked === message.id} under={`Pinned by ${by.id === you ? 'you' : by.login}`} onClick={() => {
        setPicked(message.id);
        jumpToMessage(conversation?.id ?? '', message);
        if (coversChat()) onClose();
      }}>{(conversation && keptWords(people, conversation, message)) ?? wordsOf(message)}</Hit>)}
      {pins.length === 0 && <p className="chat-hits__none">Nothing is pinned here. To pin a message for everyone in this chat, point at it and open its menu.</p>}
    </div>
  </aside>;
}

function CloseButton({ label, onClose }: { label: string; onClose: () => void }) {
  return <Button type="button" variant="ghost" size="icon-sm" aria-label={label} title={label} onClick={onClose}><X size={16} aria-hidden="true" /></Button>;
}

/** A message out of its place: who said it when, its first lines, and one more thing about it. */
function Hit({ message, active, under, onClick, children }: { message: ChatMessage; active: boolean; under?: string; onClick: () => void; children: ReactNode }) {
  return <button type="button" className="chat-hit" aria-current={active || undefined} onClick={onClick}>
    <Avatar login={message.from.login} size={24} />
    <span className="chat-two">
      <span className="chat-hit__head"><span className="chat-cut">{message.from.login}</span><time className="chat-muted chat-small" dateTime={new Date(message.sentAt).toISOString()}>{dayAndTime(message.sentAt, Date.now())}</time></span>
      <span className="chat-hit__words">{children}</span>
      {under !== undefined && <span className="chat-muted chat-small chat-cut">{under}</span>}
    </span>
  </button>;
}
