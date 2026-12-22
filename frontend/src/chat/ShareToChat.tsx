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
import { MOST_TEXT, type RemoteGitHubUser } from '@shifting/remote/contracts';
import { Button, Textarea } from '@shifting/ui/slate';
import Avatar from '../Avatar';
import { errorMessage } from '../errorMessage';
import Toast from '../Toast';
import { useModalDialog } from '../useModalDialog';
import { useChat } from './chatStore';
import { chatList, chatRoute, cleaned, friendsWithout, other } from './model';
import '../css/chat.css';
import '../css/confirm-dialog.css';

/** Sends a link to someone you chat with. `share` is null when chat is off here; `asking` is the dialog and what it did, for the caller to draw. */
export function useShareToChat(): { share: ((href: string, what: string) => void) | null; asking: ReactNode } {
  const on = useChat(state => state.link === 'connected' && state.people !== null);
  const [link, setLink] = useState<{ href: string; what: string } | null>(null);
  const [sent, setSent] = useState<RemoteGitHubUser | null>(null);
  return {
    share: on ? (href, what) => { setSent(null); setLink({ href, what }); } : null,
    asking: <>
      {link !== null && <ShareToChat {...link} onSent={person => { setLink(null); setSent(person); }} onClose={() => setLink(null)} />}
      {sent !== null && <Toast text={`Sent to ${sent.login}`} actionLabel="Open chat" onUndo={() => { setSent(null); window.location.hash = chatRoute(sent); }} onDismiss={() => setSent(null)} />}
    </>,
  };
}

function ShareToChat({ href, what, onSent, onClose }: { href: string; what: string; onSent: (person: RemoteGitHubUser) => void; onClose: () => void }) {
  const state = useChat(all => all);
  const input = useRef<HTMLInputElement>(null);
  const dialog = useModalDialog(input);
  const [typed, setTyped] = useState('');
  const [picked, setPicked] = useState<number | null>(null);
  const [note, setNote] = useState('');
  const [error, setError] = useState<string | null>(null);
  const people = [...chatList(state, false, typed).filter(conversation => conversation.status === 'open').map(conversation => ({ conversation: conversation.id, github: other(conversation) })),
    ...friendsWithout(state, typed).map(({ github }) => ({ conversation: undefined, github }))];
  const to = people.find(each => each.github.id === picked);
  const words = cleaned(note);
  const send = () => {
    if (to === undefined) return;
    void window.bridge.chat({ kind: 'send', id: crypto.randomUUID(), ...(to.conversation === undefined ? { githubID: to.github.id } : { conversation: to.conversation }),
      text: words === '' ? href : `${words}\n\n${href}` }).then(() => onSent(to.github), failure => setError(errorMessage(failure)));
  };
  return <dialog ref={dialog} className="sh-confirm-dialog chat-share" aria-label="Share to chat" onCancel={event => { event.preventDefault(); event.stopPropagation(); onClose(); }} onKeyDown={event => event.stopPropagation()}>
    <h2 className="sh-confirm-dialog__title">Share to chat</h2>
    <p className="chat-muted chat-cut" title={what}>{what}</p>
    <input ref={input} type="search" className="sh-input" aria-label="Find a person" placeholder="Find a person" value={typed} onChange={event => setTyped(event.target.value)} />
    <div className="chat-share__people">{people.map(({ github }) => <button key={github.id} type="button" className="chat-pick" aria-pressed={github.id === picked} onClick={() => setPicked(github.id)}>
      <Avatar login={github.login} size={24} /><span className="chat-cut">{github.login}</span></button>)}
      {people.length === 0 && <p className="chat-muted">{typed === '' ? 'Add a friend in Chats first.' : 'Nobody you chat with has this name.'}</p>}</div>
    <Textarea rows={2} aria-label="Note" placeholder="Add a note" maxLength={MOST_TEXT - href.length - 2} value={note} onChange={event => setNote(event.target.value)} />
    {error !== null && <p className="chat-error" role="alert">{error}</p>}
    <div className="sh-confirm-dialog__actions">
      <Button type="button" variant="outline" size="sm" onClick={onClose}>Cancel</Button>
      <Button type="button" size="sm" disabled={to === undefined} onClick={send}>Send</Button>
    </div>
  </dialog>;
}
