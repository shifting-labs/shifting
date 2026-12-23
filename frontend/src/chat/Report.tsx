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
import { useId, useState } from 'react';
import { MOST_NOTE, type ChatReason, type RemoteGitHubUser } from '@shifting/remote/contracts';
import { Choice, ChoiceGroup, Textarea } from '@shifting/ui/slate';
import Toast from '../Toast';
import { ChatDialog } from './ChatDialogs';
import { useChat, useChatAct } from './chatStore';
import { cleaned, wordsOf } from './model';

export const REASONS: Record<ChatReason, string> = { spam: 'Spam or a scam', insult: 'Insults, threats or hate', sexual: 'Sexual content', other: 'Something else' };

/** Who is reported, and for which message; without one it's the person, with their friend request's note if they sent you one. */
export type Reported = { person: RemoteGitHubUser; message?: { id: string; text: string } };

/** Tells the server's admins about a message or a person, and blocks who it's about too unless you say no. */
export function ReportDialog({ reported: { person, message }, onClose }: { reported: Reported; onClose: () => void }) {
  const people = useChat(state => state.people);
  const { act, error } = useChatAct();
  const [reason, setReason] = useState<ChatReason>();
  const [typed, setTyped] = useState('');
  const [block, setBlock] = useState(true);
  const [sent, setSent] = useState(false);
  const id = useId();
  const asked = people?.incoming.find(request => request.person.github.id === person.id)?.note;
  const words = message?.text ?? asked;
  const blocked = people?.blocked.some(each => each.github.id === person.id) === true;
  const note = cleaned(typed);
  // A message's own place says so; nothing on the page shows that a person was.
  if (sent) return <Toast text={`You reported ${person.login}. An admin will look at it.`} onDismiss={onClose} />;
  return <ChatDialog title={message === undefined ? `Report ${person.login}` : 'Report this message'} confirm="Send report" error={error} onClose={onClose} onConfirm={reason === undefined ? null
    : () => void act({ kind: 'report', ...(message === undefined ? { githubID: person.id } : { message: message.id }), reason, ...(note === '' ? {} : { note }), block: block && !blocked })
      .then(went => { if (went && message === undefined) setSent(true); else if (went) onClose(); })}>
    {words !== undefined && <div className="chat-report__words"><span>{person.login}</span><span>{wordsOf({ text: words })}</span></div>}
    <div className="chat-report__part">
      <span>{message === undefined ? 'What’s wrong?' : 'What’s wrong with it?'}</span>
      <ChoiceGroup aria-label="What’s wrong" value={reason} onValueChange={value => setReason(value as ChatReason)}>
        {Object.entries(REASONS).map(([value, title]) => <Choice key={value} value={value} title={title} />)}
      </ChoiceGroup>
    </div>
    <div className="chat-report__part">
      <label htmlFor={id}>Anything to add?</label>
      <Textarea id={id} rows={2} maxLength={MOST_NOTE} placeholder="In your own words" value={typed} onChange={event => setTyped(event.target.value)} />
    </div>
    {!blocked && <label className="chat-report__block"><input type="checkbox" checked={block} onChange={event => setBlock(event.target.checked)} />
      <span className="chat-two"><span>Block {person.login} too</span><span className="chat-muted">Hides everything they write.</span></span></label>}
    <p className="chat-muted chat-small">{message !== undefined ? 'Sent only to server admins, with the 5 messages before it.' : asked !== undefined ? 'Sent only to server admins, with their request.' : 'Sent only to server admins.'}</p>
  </ChatDialog>;
}

/** In a message's place while it's kept from you: why, and the way to read it anyway. */
export function Kept({ why, className, onShow }: { why: string; className: string; onShow: () => void }) {
  return <div className={className}>{why} <button type="button" className="slate-msg-link" onClick={onShow}>Show</button></div>;
}
