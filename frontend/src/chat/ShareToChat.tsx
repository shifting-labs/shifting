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
import { useRef, useState, type ReactNode } from 'react';
import { UsersRound } from 'lucide-react';
import { MOST_TEXT } from '@shifting/remote/contracts';
import { Textarea } from '@shifting/ui/slate';
import Avatar from '../Avatar';
import Toast from '../Toast';
import { ChatDialog } from './ChatDialogs';
import { useChat, useChatAct } from './chatStore';
import { chatList, chatRoute, cleaned, friendsWithout, routeOf } from './model';
import '../css/chat.css';

/** Sends a link to someone you chat with, or a group. `share` is null when chat is off here; `asking` is the dialog and what it did, for the caller to draw. */
export function useShareToChat(): { share: ((href: string, what: string) => void) | null; asking: ReactNode } {
  const on = useChat(state => state.link === 'connected' && state.people !== null);
  const [link, setLink] = useState<{ href: string; what: string } | null>(null);
  const [sent, setSent] = useState<Target | null>(null);
  return {
    share: on ? (href, what) => { setSent(null); setLink({ href, what }); } : null,
    asking: <>
      {link !== null && <ShareToChat {...link} onSent={to => { setLink(null); setSent(to); }} onClose={() => setLink(null)} />}
      {sent !== null && <Toast text={`Sent to ${sent.name}`} actionLabel="Open chat" onUndo={() => { setSent(null); window.location.hash = sent.route; }} onDismiss={() => setSent(null)} />}
    </>,
  };
}

/** Someone or a group to send it to; `conversation` is left out for a friend you have no chat with yet. */
type Target = { key: string; name: string; group: boolean; route: string; conversation?: string; githubID?: number };

function ShareToChat({ href, what, onSent, onClose }: { href: string; what: string; onSent: (to: Target) => void; onClose: () => void }) {
  const state = useChat(all => all);
  const input = useRef<HTMLInputElement>(null);
  const [typed, setTyped] = useState('');
  const [picked, setPicked] = useState<string | null>(null);
  const [note, setNote] = useState('');
  const { act, error } = useChatAct();
  const targets: Target[] = [...chatList(state, 'all', typed).filter(chat => chat.conversation.status === 'open').map(({ conversation, name, group }) =>
    ({ key: conversation.id, name, group: group !== undefined, route: routeOf(conversation), conversation: conversation.id })),
  ...friendsWithout(state, typed).map(({ github }) => ({ key: String(github.id), name: github.login, group: false, route: chatRoute(github), githubID: github.id }))];
  const to = targets.find(each => each.key === picked);
  const words = cleaned(note);
  return <ChatDialog title="Share to chat" input={input} confirm="Send" error={error} onClose={onClose} onConfirm={to === undefined ? null : () => {
    void act({ kind: 'send', id: crypto.randomUUID(), conversation: to.conversation, githubID: to.githubID, text: words === '' ? href : `${words}\n\n${href}` }).then(went => { if (went) onSent(to); });
  }}>
    <p className="chat-muted chat-cut" title={what}>{what}</p>
    <input ref={input} type="search" className="sh-input" aria-label="Find a person or a group" placeholder="Find a person or a group" value={typed} onChange={event => setTyped(event.target.value)} />
    <div className="chat-share__people">{targets.map(each => <button key={each.key} type="button" className="chat-pick" aria-pressed={each.key === picked} onClick={() => setPicked(each.key)}>
      {each.group ? <UsersRound size={24} aria-hidden="true" /> : <Avatar login={each.name} size={24} />}<span className="chat-cut">{each.name}</span></button>)}
      {targets.length === 0 && <p className="chat-muted">{typed === '' ? 'Add a friend in Chats first.' : 'No chat has this name.'}</p>}</div>
    <Textarea rows={2} aria-label="Note" placeholder="Add a note" maxLength={MOST_TEXT - href.length - 2} value={note} onChange={event => setNote(event.target.value)} />
  </ChatDialog>;
}
