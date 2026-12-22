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
import { useEffect } from 'react';
import { Link, ShieldCheck, UsersRound } from 'lucide-react';
import { plural, shortDate } from '@shifting/ui/displayText';
import { Button } from '@shifting/ui/slate';
import Avatar from '../Avatar';
import { useChat, useChatAct } from './chatStore';
import { BackToChats, ChatPane } from './DirectChat';
import { routeOf } from './model';

/** The group behind a link, before joining it. A link to a group you're in opens the group. */
export default function JoinGroup({ code }: { code: string }) {
  const state = useChat(all => all);
  const { act, error } = useChatAct();
  const ready = state.link === 'connected' && !state.catching;
  useEffect(() => { if (ready) void act({ kind: 'look', code }); }, [act, code, ready]);
  const looked = state.looked?.code === code ? state.looked : null;
  const invite = looked?.invite;
  const general = invite === undefined ? undefined : state.conversations[state.groups[invite.group]?.general ?? ''];
  const open = general && routeOf(general);
  // In place of the link's page, so Back doesn't lead through it into the group again.
  useEffect(() => { if (open !== undefined) window.location.replace(open); }, [open]);

  return <ChatPane label="Join a group">
    <div className="chat-join">
      <BackToChats />
      {error !== null && <p className="chat-error" role="alert">{error}</p>}
      {looked !== null && invite === undefined && <><h1>This link doesn’t work</h1><p className="chat-muted">It may have ended or been used up, or it’s for a group on another server. Ask whoever sent it for a new one.</p>
        <Button type="button" variant="outline" onClick={() => { window.location.hash = '#/chats'; }}>All chats</Button></>}
      {invite !== undefined && open === undefined && <>
        <span className="chat-muted chat-small">{invite.from.login} invites you to a group</span>
        <article className="chat-card">
          <div className="chat-person__who"><span className="chat-tile is-large"><UsersRound size={20} aria-hidden="true" /></span>
            <div className="chat-two"><h1 className="chat-person__name">{invite.name}</h1><span className="chat-muted">{plural(invite.people, 'person', 'people')}</span></div></div>
          {invite.friends.length > 0 && <div className="chat-facts"><span className="slate-thread-avatars" aria-hidden="true">{invite.friends.slice(0, 3).map(friend => <Avatar key={friend.id} login={friend.login} size={20} />)}</span>
            {invite.friends.length === 1 ? `Your friend ${invite.friends[0].login} is in it` : `${invite.friends[0].login} and ${plural(invite.friends.length - 1, 'other friend')} are in it`}</div>}
          <div className="chat-facts"><ShieldCheck size={14} aria-hidden="true" />{invite.admins.length === 1 ? 'Admin' : 'Admins'}: {invite.admins.map(each => each.login).join(', ')}</div>
          <div className="chat-facts"><Link size={14} aria-hidden="true" />Link works until {shortDate(invite.expiresAt)}</div>
          <div className="chat-request__actions">
            <Button type="button" onClick={() => void act({ kind: 'join', code })}>Join group</Button>
            <Button type="button" variant="ghost" onClick={() => { window.location.hash = '#/chats'; }}>Not now</Button>
          </div>
        </article>
      </>}
    </div>
  </ChatPane>;
}
