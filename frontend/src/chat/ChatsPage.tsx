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
import { useCallback, useEffect, useState } from 'react';
import { MessageSquare } from 'lucide-react';
import type { RemoteServerStatus } from '@shifting/remote/contracts';
import { Button } from '@shifting/ui/slate';
import { FromChat } from '../pulls/MarkdownBody';
import { usePoll } from '../resources/live';
import { settingsRoute } from '../settings/routes';
import { useHash } from '../useHash';
import AddFriend from './AddFriend';
import { JoinWithLink, NewGroup } from './ChatDialogs';
import ChatList from './ChatList';
import { useChat } from './chatStore';
import DirectChat, { ChatPane } from './DirectChat';
import GroupChat from './GroupChat';
import JoinGroup from './JoinGroup';
import { CHAT_ROUTE, routeOf } from './model';
import Reports from './Reports';
import Requests from './Requests';
import TurnOnChat from './TurnOnChat';
import '../css/chat.css';

/** Your chats at `#/chats`: the list, and beside it the chat, the requests, the reports, a group a link leads to, or nothing picked yet. */
export default function ChatsPage() {
  const link = useChat(state => state.link);
  const unnamed = useChat(state => state.link === 'connected' && state.people === null);
  const target = CHAT_ROUTE.exec(useHash())?.[1];
  const [asking, setAsking] = useState<'friend' | 'group' | 'link' | null>(null);
  const close = useCallback(() => setAsking(null), []);
  if (link === 'unknown') return null;
  if (link === 'off') return <TurnOnChat />;
  if (link === 'unsupported') return <p className="chat-none">Your server is too old for chat. Its admin updates it to the latest version.</p>;
  if (link === 'suspended') return <Suspended />;
  if (unnamed) return <Unnamed />;
  return <FromChat.Provider value><div className="chat-page">
    <ChatList target={target} onAdd={() => setAsking('friend')} onNewGroup={() => setAsking('group')} onJoin={() => setAsking('link')} />
    {target === undefined ? <ChatPane label="Chat"><p className="chat-none"><MessageSquare size={20} aria-hidden="true" />Pick a chat</p></ChatPane>
      : target === 'requests' ? <Requests /> : target === 'reports' ? <Reports /> : target.startsWith('topic/') ? <GroupChat topicID={target.slice('topic/'.length)} />
        : target.startsWith('join/') ? <JoinGroup code={target.slice('join/'.length)} /> : <DirectChat key={target} githubID={Number(target)} />}
    {asking === 'friend' && <AddFriend onClose={close} />}
    {asking === 'group' && <NewGroup onClose={close} />}
    {asking === 'link' && <JoinWithLink onClose={close} />}
  </div></FromChat.Provider>;
}

/** An admin keeps this account off the server: whom to write to, and another try once they let it back in. */
function Suspended() {
  const contact = useChat(state => state.people?.contact);
  return <div className="chat-none">
    <p>An admin suspended your account.{contact !== undefined && ` If that’s a mistake, write to ${contact}.`}</p>
    <Button type="button" variant="outline" onClick={() => void window.bridge.retryRemoteServer().catch(() => undefined)}>Try again</Button>
  </div>;
}

/** Connected, but the server doesn't know who this person is on GitHub, so nobody could find them. */
function Unnamed() {
  const [status, setStatus] = useState<RemoteServerStatus | null>(null);
  usePoll(() => window.bridge.getRemoteServer(), 5_000, setStatus);
  if (status?.account === undefined || status.account.github !== undefined) return null;
  if (status.account.connectsGitHub === true) return <TurnOnChat />;
  return <div className="chat-none">
    <p>Chat needs your GitHub username. {status.account.admin ? 'Add it beside your email in Settings → Remote server.' : `Ask an admin of ${status.host} to add it.`}</p>
    {status.account.admin && <Button type="button" onClick={() => { window.location.hash = settingsRoute('remote-server'); }}>Open Remote server</Button>}
  </div>;
}

/** A clicked notification opens its chat, and a group's link, sent as `join/` and its code, that group's page, from wherever the window is. */
export function useOpenChat(): void {
  const conversations = useChat(state => state.conversations);
  const [asked, setAsked] = useState<string | null>(null);
  useEffect(() => window.bridge.onOpenChat?.(setAsked), []);
  const found = asked === null ? undefined : conversations[asked];
  const route = asked?.startsWith('join/') ? `#/chats/${asked}` : found && routeOf(found);
  useEffect(() => {
    if (route === undefined) return;
    window.location.hash = route;
    setAsked(null);
  }, [route]);
}
