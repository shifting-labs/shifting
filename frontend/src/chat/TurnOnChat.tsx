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
import { useState } from 'react';
import { MessageSquare, UserPlus } from 'lucide-react';
import { RemoteHostProvider, RemoteServerContents, useRemoteServer, type RemoteHost } from '@shifting/remote/renderer';
import type { ChatWho } from '@shifting/remote/contracts';
import { Button } from '@shifting/ui/slate';
import { errorMessage } from '../errorMessage';
import { useUserProfile } from '../settings/ProfilePage';
import { remoteHost } from '../settings/RemoteServerPage';
import { settingsRoute } from '../settings/routes';
import { turnOnChat } from './chatStore';
import { PersonCard } from './PersonCard';
import { hasNoChat, ServerRow } from './ServerRow';
import '../css/settings-window.css';

export const WHO: { value: ChatWho; label: string; sub: string }[] = [
  { value: 'friends', label: 'Friends only', sub: 'Everyone else has to send a friend request first.' },
  { value: 'shared', label: 'Friends, and people who share a repository with you', sub: 'Others send a friend request first.' },
  { value: 'anyone', label: 'Anyone on this server', sub: 'Messages from people who aren’t friends wait in Requests.' },
];

/** An invite link clicked elsewhere opens Settings → Remote server, which reads it; this page never takes it first. */
function chatHost(): RemoteHost {
  const host = remoteHost();
  return { ...host, bridge: { ...host.bridge, takeRemoteInvite: () => Promise.resolve(null), onRemoteInvite: () => () => undefined } };
}

/** Before chat is on: the server it runs on, who may write to you, and what others see. */
export default function TurnOnChat() {
  // Made once: the page reads the server again whenever its host changes.
  const [host] = useState(chatHost);
  return <RemoteHostProvider host={host}><TurnOn /></RemoteHostProvider>;
}

function TurnOn() {
  const { status, now, name, busy, retrying, act, error, signInServer } = useRemoteServer();
  const signedIn = useUserProfile();
  const [who, setWho] = useState<ChatWho | null>(null);
  const [turning, setTurning] = useState(false);
  const [failure, setFailure] = useState<string | null>(null);
  const connected = status?.state === 'connected';
  const joined = connected && !hasNoChat(status);
  const login = status?.account?.github?.login ?? signedIn?.login;
  return <div className="chat-on">
    <div className="chat-on__steps">
      <div><h1>Turn on chat</h1><p className="chat-muted">Message the people you work with on GitHub. They find you by your GitHub username.</p></div>
      <div className="chat-group">
        <h2>Server</h2>
        {!joined && (connected || signInServer === null) && <p className="chat-muted">Chat runs on your team’s or company’s own server. You join with an invite from its admin.</p>}
        {(failure ?? error) !== null && <p className="chat-error" role="alert">{failure ?? error}</p>}
        {status === undefined ? null
          : connected ? <ServerRow status={status}>{!joined && <Button type="button" variant="outline" size="sm"
            onClick={() => { window.location.hash = settingsRoute('remote-server'); }}>Remote server</Button>}</ServerRow>
          : <div className="remote-page"><RemoteServerContents status={status} now={now} macName={name} busy={busy} retrying={retrying} act={act}
            signInServer={signInServer} /></div>}
      </div>
      {joined && <>
        <fieldset className="chat-group">
          <legend>Who can message you</legend>
          {WHO.map(({ value, label, sub }) => <label key={value} className="chat-choice">
            <input type="radio" name="chat-who" value={value} checked={(who ?? 'shared') === value} onChange={() => setWho(value)} />
            <span className="chat-two"><span>{label}</span><span className="chat-muted">{sub}</span></span>
          </label>)}
        </fieldset>
        <div className="chat-group">
          <p className="chat-note">Your Mac tells the server which public GitHub repositories you follow here, so people see what you share. It never names private ones. The server keeps your messages, and whoever runs it can read them. Nothing is posted to GitHub.</p>
          <p className="chat-muted chat-small">By turning on chat you agree: no insults, threats, hate, sexual content or spam.</p>
          <div className="chat-request__actions">
            <Button type="button" disabled={turning} onClick={() => {
              setTurning(true);
              setFailure(null);
              void turnOnChat(who).catch(reason => setFailure(errorMessage(reason))).finally(() => setTurning(false));
            }}>Turn on chat</Button>
            <Button type="button" variant="ghost" onClick={() => window.history.back()}>Not now</Button>
          </div>
        </div>
      </>}
    </div>
    {login !== undefined && <aside className="chat-on__card" aria-label="What people see">
      <h2 className="chat-muted">What people see</h2>
      <div className="chat-card"><PersonCard login={login}>
        <div className="chat-request__actions" inert><Button type="button" variant="outline" size="sm"><UserPlus size={14} aria-hidden="true" />Add friend</Button>
          <Button type="button" variant="outline" size="sm"><MessageSquare size={14} aria-hidden="true" />Message</Button></div>
      </PersonCard></div>
      <p className="chat-muted chat-small">Your name, picture and bio come from GitHub. Change who can find you later in Settings → Chat.</p>
    </aside>}
  </div>;
}
