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
import { Flag, Link, SquarePen, UserPlus, UsersRound } from 'lucide-react';
import { Button, ChannelAvatar, ConversationItem } from '@shifting/ui/slate';
import type { ChatHit } from '@shifting/remote/contracts';
import Avatar from '../Avatar';
import { Segmented } from '../settings/primitives';
import { RowMenu, type OpenRowMenu } from '../WorkRowMenu';
import { useChat, useChatAct } from './chatStore';
import { hideItem, keepItems } from './DirectChat';
import { jumpToHit } from './jump';
import { chatList, chatRoute, friendsWithout, inCommon, keptWords, listTime, messageRequests, other, placeOf, preview, REPORTS_ROUTE, REQUESTS_ROUTE, routeOf, type ListedChat, type ListFilter } from './model';
import { topicAbout } from './links';
import { excerpt, FindField, Marked, rowKeys, useSearch } from './search';
import { useNear } from './useNear';

/**
 * Your chats, the ones you pinned first and each part newest first, with requests on top. Words typed find chats by name and messages by
 * what they say. New chat shows your friends in their place to pick one, or starts or joins a group.
 */
export default function ChatList({ target, onAdd, onNewGroup, onJoin }: { target: string | undefined; onAdd: () => void; onNewGroup: () => void; onJoin: () => void }) {
  const state = useChat(all => all);
  const [typed, setTyped] = useState('');
  const [show, setShow] = useState<ListFilter>('all');
  const [picking, setPicking] = useState(false);
  const [picked, setPicked] = useState<string | null>(null);
  const [menu, setMenu] = useState<OpenRowMenu | null>(null);
  const { act, error } = useChatAct();
  const search = useRef<HTMLInputElement>(null);
  const list = useRef<HTMLDivElement>(null);
  const end = useRef<HTMLDivElement>(null);
  const finding = !picking && typed.trim() !== '';
  const found = useSearch(finding ? typed : '');
  useNear(end, list, found.more, found.next);
  const now = Date.now();
  const requests = [...(state.people?.incoming ?? []).map(request => request.person.github.login), ...messageRequests(state).map(conversation => other(conversation).login)];
  const { reports } = state.people ?? {};
  const chats = picking ? [] : chatList(state, finding ? 'all' : show, typed);
  const pinned = finding ? [] : chats.filter(({ conversation }) => conversation.pinned);
  const friends = picking || finding ? friendsWithout(picking ? { ...state, conversations: {} } : state, typed) : [];
  const done = () => { setPicking(false); setTyped(''); setPicked(null); };
  const openGroup = target?.startsWith('topic/') ? state.conversations[target.slice('topic/'.length)]?.topic?.group : undefined;
  const chat = ({ conversation, name, group, latest, unread, named }: ListedChat) => {
    const last = latest.messages.at(-1);
    const topic = named?.topic?.name ?? '';
    const active = group === undefined ? target === String(other(conversation).id) : openGroup === group.id;
    return <ConversationItem key={conversation.id} href={routeOf(named ?? conversation)} onClick={done} name={finding ? <Marked text={name} query={typed} /> : name}
      onContextMenu={event => { event.preventDefault(); setMenu({ label: name, anchor: event.currentTarget, items: [...keepItems(group ?? conversation, act), ...group === undefined ? [hideItem(conversation.id, act, active)] : []] }); }}
      preview={named === undefined ? preview(state.people, latest) : <Marked text={topicAbout(topic)?.short ?? topic} query={typed} />} time={last === undefined ? undefined : listTime(last.sentAt, now)}
      avatar={group === undefined ? <Avatar login={name} size={36} /> : <ChannelAvatar><UsersRound aria-hidden="true" /></ChannelAvatar>}
      unread={unread} muted={conversation.muted} active={active && !(finding && picked !== null)} />;
  };
  // A message found, as a row that opens its chat there; the search stays, to look at the next one.
  const hit = (each: ChatHit) => {
    const where = state.conversations[each.conversation];
    const { id, from, sentAt } = each.message;
    if (where === undefined) return null;
    const who = from.id === where.members[0]?.github.id ? 'You: ' : where.topic === undefined ? '' : `${from.login}: `;
    return <ConversationItem key={id} href={routeOf(where)} onClick={() => { setPicked(id); jumpToHit(each, found.query); }} name={placeOf(state, where)} time={listTime(sentAt, now)}
      preview={keptWords(state.people, where, each.message) ?? <>{who}<Marked text={excerpt(each.message, found.query, 20)} query={found.query} /></>} avatar={<Avatar login={where.topic === undefined ? other(where).login : from.login} size={36} />} active={picked === id} />;
  };
  const start = (label: string, icon: ReactNode, open: () => void) => <button type="button" className="chat-requests-row" onClick={() => { done(); open(); }}><span className="chat-tile">{icon}</span>{label}</button>;
  // What waits for you apart from the chats, and from whom.
  const waits = (route: string, icon: ReactNode, name: string, names: string[]) => {
    const people = [...new Set(names)];
    return <a className="chat-requests-row" href={route} aria-current={route.endsWith(`/${target}`) ? 'page' : undefined}>
      <span className="chat-tile">{icon}</span>
      <span className="chat-two"><span>{name}</span>
        <span className="chat-muted chat-small chat-cut">{people.length > 2 ? `${people.slice(0, 2).join(', ')} and ${people.length - 2} more` : people.length === 0 ? 'Nothing waiting' : people.join(' and ')}</span></span>
      {names.length > 0 && <span className="slate-convo-unread" aria-label={`${names.length} waiting`}>{names.length}</span>}
    </a>;
  };
  return <nav className="chat-list" aria-label="Chats" data-beside={target === undefined ? undefined : ''} onKeyDown={event => rowKeys(event, '.chat-list__scroll :is(a, button)')}>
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
      <FindField input={search} label={picking ? 'Search friends' : 'Search chats'} placeholder={picking ? 'Who do you want to message?' : 'Search chats, people and messages'} value={typed}
        onChange={next => { setTyped(next); setPicked(null); }} onEscape={done} />
      {!picking && !finding && <Segmented label="Show" value={show} options={[{ value: 'all', label: 'All' }, { value: 'unread', label: 'Unread' }, { value: 'people', label: 'People' }, { value: 'groups', label: 'Groups' }]} onChange={setShow} />}
    </div>
    <div className="chat-list__scroll" ref={list}>
      {error !== null && <p className="chat-error chat-list__none" role="alert">{error}</p>}
      {requests.length > 0 && !picking && typed.trim() === ''
        && waits(REQUESTS_ROUTE, <UserPlus size={16} aria-hidden="true" />, state.people?.incoming.length === requests.length ? 'Friend requests' : 'Requests', requests)}
      {/* With none waiting an admin still finds here whom to let back in. */}
      {reports !== undefined && reports.waiting.length + reports.done.length > 0 && !picking && typed.trim() === ''
        && waits(REPORTS_ROUTE, <Flag size={16} aria-hidden="true" />, 'Reports', reports.waiting.map(report => report.about.login))}
      {picking && typed.trim() === '' && <>{start('New group', <UsersRound size={16} aria-hidden="true" />, onNewGroup)}{start('Join a group with a link', <Link size={16} aria-hidden="true" />, onJoin)}</>}
      {pinned.length > 0 && <><div className="chat-list__label">Pinned</div>{pinned.map(chat)}</>}
      {(pinned.length > 0 || finding) && chats.length > pinned.length && <div className="chat-list__label">{finding ? 'Chats' : 'Recent'}</div>}
      {chats.filter(each => !pinned.includes(each)).map(chat)}
      {friends.length > 0 && <>
        <div className="chat-list__label">Friends</div>
        {friends.map(friend => <ConversationItem key={friend.github.id} href={chatRoute(friend.github)} onClick={done} avatar={<Avatar login={friend.github.login} size={36} />}
          name={friend.github.login} preview={inCommon(friend.shared)} active={target === String(friend.github.id)} />)}
      </>}
      {found.hits.length > 0 && <><div className="chat-list__label">Messages</div>{found.hits.map(hit)}</>}
      {found.trouble !== null && <p className="chat-list__none" role="alert">{found.trouble}</p>}
      <div ref={end} />
      {chats.length === 0 && friends.length === 0 && found.hits.length === 0 && !found.waiting && found.trouble === null && state.people !== null && !state.catching && <p className="chat-list__none">
        {finding ? 'No chat or message has these words.' : typed.trim() !== '' ? 'Nobody by that name.' : picking ? 'No friends here yet.' : show === 'unread' ? 'Nothing unread.' : show === 'groups' ? 'You’re in no group yet.' : 'No chats yet.'}
        {show === 'groups' && !picking ? <Button type="button" variant="outline" size="sm" onClick={onNewGroup}><UsersRound size={14} aria-hidden="true" />New group</Button>
          : show !== 'unread' && <Button type="button" variant="outline" size="sm" onClick={onAdd}><UserPlus size={14} aria-hidden="true" />Add a friend</Button>}
      </p>}
    </div>
    <RowMenu menu={menu} onClose={() => setMenu(null)} />
  </nav>;
}
