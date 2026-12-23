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
import { useState, type ReactNode } from 'react';
import { Ban, Ellipsis, ExternalLink, Flag } from 'lucide-react';
import type { ChatRequest } from '@shifting/remote/contracts';
import { ago } from '@shifting/ui/relativeTime';
import { Button } from '@shifting/ui/slate';
import Avatar from '../Avatar';
import { RowMenu, type OpenRowMenu, type RowMenuItem } from '../WorkRowMenu';
import { useChat, useChatAct } from './chatStore';
import { BackToChats, blocking, RequestButtons } from './DirectChat';
import { canReport, chatRoute, inCommon, keptWords, messageRequests, other, person } from './model';
import { openProfile, PersonCard } from './PersonCard';
import { Kept, ReportDialog, type Reported } from './Report';
import { AskedDialog, type Asked } from './Talk';

/** Who asks to be your friend, who writes without being one, and whom you asked; the person picked shows beside them. */
export default function Requests() {
  const state = useChat(all => all);
  const { act, error } = useChatAct();
  const [picked, setPicked] = useState<number | null>(null);
  const [asked, setAsked] = useState<Asked | null>(null);
  const [menu, setMenu] = useState<OpenRowMenu | null>(null);
  const [reported, setReported] = useState<Reported | null>(null);
  const { incoming = [], outgoing = [] } = state.people ?? {};
  const messages = messageRequests(state);
  const everyone = [...incoming.map(request => request.person.github), ...messages.map(other), ...outgoing.map(request => request.person.github)];
  const chosen = everyone.find(each => each.id === picked) ?? everyone[0];

  const box = (key: string, github: ChatRequest['person']['github'], facts: string[], words: ReactNode, actions: ReactNode) => <article key={key} className="chat-request" data-picked={github.id === chosen?.id ? '' : undefined}>
    <button type="button" className="chat-request__who" aria-pressed={github.id === chosen?.id} onClick={() => setPicked(github.id)}>
      <Avatar login={github.login} size={32} />
      <span className="chat-two"><span>{github.login}</span><span className="chat-muted chat-small">{facts.join(' · ')}</span></span>
    </button>
    {words}
    <div className="chat-request__actions">{actions}</div>
  </article>;
  const more = (about: Reported) => <Button type="button" variant="ghost" size="icon-sm" aria-label={`More about ${about.person.login}`} title="More" aria-haspopup="menu"
    onClick={event => setMenu(menu !== null ? null : { label: about.person.login, anchor: event.currentTarget, items: [
      ...(canReport(state.people, about.person, about.message?.id) ? [{ label: 'Report', icon: <Flag aria-hidden="true" />, run: () => setReported(about) }, 'separator'] satisfies RowMenuItem[] : []),
      { label: 'Block', icon: <Ban aria-hidden="true" />, destructive: true, run: () => setAsked(blocking(about.person)) }] })}><Ellipsis size={16} aria-hidden="true" /></Button>;

  return <>
    <section className="chat-requests" aria-label="Requests">
      <div className="chat-title"><BackToChats /><h1>Requests</h1></div>
      {error !== null && <p className="chat-error" role="alert">{error}</p>}
      {everyone.length === 0 && <p className="chat-muted">Nobody’s waiting.</p>}
      {incoming.length > 0 && <div className="chat-group">
        <h2>Friend requests <span className="chat-muted">{incoming.length}</span></h2>
        {incoming.map(({ id, person: { github, shared }, note, askedAt, offensive }) => box(id, github, [inCommon(shared), ago(askedAt)],
          note !== undefined && <Covered why={keptWords(state.people, { members: [] }, { id, from: github, text: note, sentAt: askedAt, offensive })}><p className="chat-note">{note}</p></Covered>, <>
            <Button type="button" size="sm" onClick={() => void act({ kind: 'answer', request: id, choice: 'accept' })}>Accept</Button>
            <Button type="button" variant="outline" size="sm" onClick={() => void act({ kind: 'answer', request: id, choice: 'decline' })}>Decline</Button>
            {more({ person: github })}</>))}
      </div>}
      {messages.length > 0 && <div className="chat-group">
        <div className="chat-two"><h2>Message requests <span className="chat-muted">{messages.length}</span></h2>
          <span className="chat-muted chat-small">From people who aren’t your friends. They don’t know you’ve seen it until you accept.</span></div>
        {messages.map(conversation => {
          const last = conversation.messages.at(-1);
          // The whole of it reads in the chat.
          return box(conversation.id, other(conversation), last === undefined ? [] : [ago(last.sentAt)],
            last !== undefined && <Covered why={keptWords(state.people, conversation, last)}><a className="chat-note" href={chatRoute(other(conversation))}><span>{last.deleted ? 'Message deleted' : last.text}</span></a></Covered>,
            <><RequestButtons id={conversation.id} act={act} />{more({ person: other(conversation), ...(last === undefined || last.deleted ? {} : { message: last }) })}</>);
        })}
      </div>}
      {outgoing.length > 0 && <div className="chat-group">
        <h2>Sent <span className="chat-muted">{outgoing.length}</span></h2>
        {outgoing.map(request => box(request.id, request.person.github, [inCommon(request.person.shared), ago(request.askedAt)],
          request.note !== undefined && <p className="chat-note">{request.note}</p>,
          <Button type="button" variant="outline" size="sm" onClick={() => void act({ kind: 'cancel', request: request.id })}>Cancel request</Button>))}
      </div>}
    </section>
    {chosen !== undefined && <aside className="chat-side" aria-label={chosen.login}>
      <PersonCard login={chosen.login} shared={person(state, chosen.id)?.shared}>
        <Button type="button" variant="outline" size="sm" onClick={() => openProfile(chosen.login)}><ExternalLink size={14} aria-hidden="true" />Open GitHub profile</Button>
      </PersonCard>
    </aside>}
    <RowMenu menu={menu} onClose={() => setMenu(null)} />
    <AskedDialog asked={asked} act={act} onClose={() => setAsked(null)} />
    {reported !== null && <ReportDialog reported={reported} onClose={() => setReported(null)} />}
  </>;
}

/** Someone's words, once you ask to see them if they're kept from you, and again when that's for another reason. */
function Covered({ why, children }: { why: string | null; children: ReactNode }) {
  const [shown, setShown] = useState<string | null>(null);
  return why === null || why === shown ? children : <Kept why={why} className="chat-note" onShow={() => setShown(why)} />;
}
