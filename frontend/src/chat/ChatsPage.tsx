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
import { useEffect, useState } from 'react';
import { MessageSquare } from 'lucide-react';
import type { RemoteServerStatus } from '@shifting/remote/contracts';
import { Button } from '@shifting/ui/slate';
import { usePoll } from '../resources/live';
import { settingsRoute } from '../settings/routes';
import { useHash } from '../useHash';
import AddFriend from './AddFriend';
import ChatList from './ChatList';
import { useChat } from './chatStore';
import DirectChat, { ChatPane } from './DirectChat';
import { CHAT_ROUTE, chatRoute, other } from './model';
import Requests from './Requests';
import TurnOnChat from './TurnOnChat';
import '../css/chat.css';

/** Your chats at `#/chats`: the list, and beside it the chat, the requests, or nothing picked yet. */
export default function ChatsPage() {
  const link = useChat(state => state.link);
  const unnamed = useChat(state => state.link === 'connected' && state.people === null);
  const target = CHAT_ROUTE.exec(useHash())?.[1];
  const [adding, setAdding] = useState(false);
  if (link === 'unknown') return null;
  if (link === 'off') return <TurnOnChat />;
  if (link === 'unsupported') return <p className="chat-none">Your server is too old for chat. Its admin updates it to the latest version.</p>;
  if (unnamed) return <Unnamed />;
  return <div className="chat-page">
    <ChatList target={target} onAdd={() => setAdding(true)} />
    {target === undefined ? <ChatPane label="Chat"><p className="chat-none"><MessageSquare size={20} aria-hidden="true" />Pick a chat</p></ChatPane>
      : target === 'requests' ? <Requests /> : <DirectChat key={target} githubID={Number(target)} />}
    {adding && <AddFriend onClose={() => setAdding(false)} />}
  </div>;
}

/** Connected, but the server doesn't know who this person is on GitHub, so nobody could find them. */
function Unnamed() {
  const [status, setStatus] = useState<RemoteServerStatus | null>(null);
  usePoll(() => window.bridge.getRemoteServer(), 5_000, setStatus);
  if (status?.account === undefined || status.account.github !== undefined) return null;
  return <div className="chat-none">
    <p>Chat needs your GitHub username. {status.account.admin ? 'Add it beside your email in Settings → Remote server.' : `Ask an admin of ${status.host} to add it.`}</p>
    {status.account.admin && <Button type="button" onClick={() => { window.location.hash = settingsRoute('remote-server'); }}>Open Remote server</Button>}
  </div>;
}

/** A clicked notification opens its chat, from wherever the window is. */
export function useOpenChat(): void {
  const conversations = useChat(state => state.conversations);
  const [asked, setAsked] = useState<string | null>(null);
  useEffect(() => window.bridge.onOpenChat?.(setAsked), []);
  const found = asked === null ? undefined : conversations[asked];
  useEffect(() => {
    if (found === undefined) return;
    window.location.hash = chatRoute(other(found));
    setAsked(null);
  }, [found]);
}
