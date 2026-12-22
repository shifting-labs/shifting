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
import { Link, SquarePen, UserPlus, UsersRound } from 'lucide-react';
import { Button, ChannelAvatar, ConversationItem } from '@shifting/ui/slate';
import Avatar from '../Avatar';
import { Segmented } from '../settings/primitives';
import { useChat } from './chatStore';
import { chatList, chatRoute, friendsWithout, inCommon, listTime, messageRequests, other, preview, REQUESTS_ROUTE, routeOf, type ListedChat, type ListFilter } from './model';

/** Your chats, newest first, with requests on top; New chat shows your friends in their place to pick one, or starts or joins a group. */
export default function ChatList({ target, onAdd, onNewGroup, onJoin }: { target: string | undefined; onAdd: () => void; onNewGroup: () => void; onJoin: () => void }) {
  const state = useChat(all => all);
  const [typed, setTyped] = useState('');
  const [show, setShow] = useState<ListFilter>('all');
  const [picking, setPicking] = useState(false);
  const search = useRef<HTMLInputElement>(null);
  const now = Date.now();
  const requests = [...(state.people?.incoming ?? []).map(request => request.person.github.login), ...messageRequests(state).map(conversation => other(conversation).login)];
  const chats = picking ? [] : chatList(state, show, typed);
  const friends = picking || typed.trim() !== '' && show !== 'groups' ? friendsWithout(picking ? { ...state, conversations: {} } : state, typed) : [];
  const done = () => { setPicking(false); setTyped(''); };
  const openGroup = target?.startsWith('topic/') ? state.conversations[target.slice('topic/'.length)]?.topic?.group : undefined;
  const chat = ({ conversation, name, group, latest, unread }: ListedChat) => {
    const last = latest.messages.at(-1);
    return <ConversationItem key={conversation.id} href={routeOf(conversation)} onClick={done} name={name} preview={preview(latest)} time={last === undefined ? undefined : listTime(last.sentAt, now)}
      avatar={group === undefined ? <Avatar login={name} size={36} /> : <ChannelAvatar><UsersRound aria-hidden="true" /></ChannelAvatar>}
      unread={unread} muted={conversation.muted} active={group === undefined ? target === String(other(conversation).id) : openGroup === group.id} />;
  };
  const start = (label: string, icon: ReactNode, open: () => void) => <button type="button" className="chat-requests-row" onClick={() => { done(); open(); }}><span className="chat-tile">{icon}</span>{label}</button>;
  return <nav className="chat-list" aria-label="Chats" data-beside={target === undefined ? undefined : ''}>
    <div className="chat-list__head">
      <h1>Chats</h1>
      {state.link === 'connecting' && <span className="chat-muted chat-small" role="status">Connecting…</span>}
      <span className="chat-list__tools">
        <Button type="button" variant="ghost" size="icon-sm" aria-label="Add a friend" title="Add a friend" onClick={onAdd}><UserPlus size={16} aria-hidden="true" /></Button>
        <Button type="button" variant="ghost" size="icon-sm" aria-label="New chat" title="New chat" aria-pressed={picking}
          onClick={() => { setPicking(!picking); setTyped(''); search.current?.focus(); }}><SquarePen size={16} aria-hidden="true" /></Button>
      </span>
    </div>
    <div className="chat-list__find">
      <input ref={search} type="search" className="sh-input" aria-label={picking ? 'Search friends' : 'Search chats'} placeholder={picking ? 'Who do you want to message?' : 'Search people, groups and topics'}
        value={typed} onChange={event => setTyped(event.target.value)} onKeyDown={event => { if (event.key === 'Escape') done(); }} />
      {!picking && <Segmented label="Show" value={show} options={[{ value: 'all', label: 'All' }, { value: 'unread', label: 'Unread' }, { value: 'people', label: 'People' }, { value: 'groups', label: 'Groups' }]} onChange={setShow} />}
    </div>
    <div className="chat-list__scroll">
      {requests.length > 0 && !picking && typed.trim() === '' && <a className="chat-requests-row" href={REQUESTS_ROUTE} aria-current={target === 'requests' ? 'page' : undefined}>
        <span className="chat-tile"><UserPlus size={16} aria-hidden="true" /></span>
        <span className="chat-two"><span>{state.people?.incoming.length === requests.length ? 'Friend requests' : 'Requests'}</span>
          <span className="chat-muted chat-small chat-cut">{requests.length > 2 ? `${requests.slice(0, 2).join(', ')} and ${requests.length - 2} more` : requests.join(' and ')}</span></span>
        <span className="slate-convo-unread" aria-label={`${requests.length} waiting`}>{requests.length}</span>
      </a>}
      {picking && typed.trim() === '' && <>{start('New group', <UsersRound size={16} aria-hidden="true" />, onNewGroup)}{start('Join a group with a link', <Link size={16} aria-hidden="true" />, onJoin)}</>}
      {chats.map(chat)}
      {friends.length > 0 && <>
        <div className="chat-list__label">Friends</div>
        {friends.map(friend => <ConversationItem key={friend.github.id} href={chatRoute(friend.github)} onClick={done} avatar={<Avatar login={friend.github.login} size={36} />}
          name={friend.github.login} preview={inCommon(friend.shared)} active={target === String(friend.github.id)} />)}
      </>}
      {chats.length === 0 && friends.length === 0 && state.people !== null && !state.catching && <p className="chat-list__none">
        {typed.trim() !== '' ? 'Nothing by that name.' : picking ? 'No friends here yet.' : show === 'unread' ? 'Nothing unread.' : show === 'groups' ? 'You’re in no group yet.' : 'No chats yet.'}
        {show === 'groups' && !picking ? <Button type="button" variant="outline" size="sm" onClick={onNewGroup}><UsersRound size={14} aria-hidden="true" />New group</Button>
          : show !== 'unread' && <Button type="button" variant="outline" size="sm" onClick={onAdd}><UserPlus size={14} aria-hidden="true" />Add a friend</Button>}
      </p>}
    </div>
  </nav>;
}
