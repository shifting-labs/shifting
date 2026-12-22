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
import { useEffect, useRef, useState } from 'react';
import { MessageSquare, X } from 'lucide-react';
import { MOST_NOTE, type ChatState, type RemoteGitHubUser, type RemoteServerStatus } from '@shifting/remote/contracts';
import { Button, Textarea } from '@shifting/ui/slate';
import Avatar from '../Avatar';
import { settingsRoute } from '../settings/routes';
import { useModalDialog } from '../useModalDialog';
import { useChat, useChatAct } from './chatStore';
import { chatRoute, cleaned, inCommon, typedLogin } from './model';
import { PersonCard } from './PersonCard';
import '../css/confirm-dialog.css';

/** Someone to ask; `shared` and `askable` are left out for a GitHub user who isn't on this server. */
type Pick = { github: RemoteGitHubUser; shared?: number; askable?: boolean };

/** Finds a person by their GitHub username, and asks to be friends. */
export default function AddFriend({ onClose }: { onClose: () => void }) {
  const state = useChat(all => all);
  const input = useRef<HTMLInputElement>(null);
  const dialog = useModalDialog(input);
  const { act, error } = useChatAct();
  const [typed, setTyped] = useState('');
  const [picked, setPicked] = useState<number | null>(null);
  const [outside, setOutside] = useState<{ login: string; user: RemoteGitHubUser | null } | null>(null);
  const [server, setServer] = useState<RemoteServerStatus | null>(null);
  useEffect(() => { void window.bridge.getRemoteServer().then(setServer).catch(() => undefined); }, []);

  const login = typedLogin(typed);
  const name = login?.toLowerCase() ?? '';
  useEffect(() => {
    if (login === null) return;
    const timer = window.setTimeout(() => void act({ kind: 'find', query: login }), 250);
    return () => window.clearTimeout(timer);
  }, [act, login]);
  const here: Pick[] = login === null ? [] : (state.found?.people ?? []).filter(match => match.github.login.toLowerCase().includes(name));
  // GitHub knows the rest: whoever the whole username names but this server doesn't.
  const elsewhere = login !== null && state.found?.query === login && !here.some(match => match.github.login.toLowerCase() === name) ? login : null;
  useEffect(() => {
    if (elsewhere === null) return;
    let current = true;
    void window.bridge.findGitHubUser(elsewhere).then(user => { if (current) setOutside({ login: elsewhere, user }); }, () => undefined);
    return () => { current = false; };
  }, [elsewhere]);
  const others: Pick[] = elsewhere !== null && outside?.login === elsewhere && outside.user !== null ? [{ github: outside.user }] : [];
  const people = [...here, ...others];
  const chosen = people.find(match => match.github.id === picked) ?? people[0];

  return <dialog ref={dialog} className="sh-confirm-dialog chat-add" aria-label="Add a friend" onCancel={event => { event.preventDefault(); onClose(); }}>
    <div className="chat-add__head">
      <h2>Add a friend</h2>
      <Button type="button" variant="ghost" size="icon-sm" aria-label="Close" title="Close" onClick={onClose}><X size={16} aria-hidden="true" /></Button>
    </div>
    <div className="chat-add__body">
      <div className="chat-add__find">
        <input ref={input} type="search" className="sh-input" aria-label="GitHub username or profile link" placeholder="GitHub username or profile link" spellCheck={false}
          autoCapitalize="off" autoCorrect="off" value={typed} onChange={event => setTyped(event.target.value)} />
        <div className="chat-add__people">{people.map(match => <button key={match.github.id} type="button" className="chat-pick" aria-pressed={match === chosen}
          onClick={() => setPicked(match.github.id)}>
          <Avatar login={match.github.login} size={32} />
          <span className="chat-two"><span className="chat-cut">{match.github.login}</span>
            <span className="chat-muted chat-small chat-cut">{match.shared === undefined ? 'Not on this server yet' : inCommon(match.shared)}</span></span>
        </button>)}</div>
        {login !== null && people.length === 0 && state.found?.query === login && outside?.login === login && <p className="chat-muted chat-small">Nobody on GitHub has this username.</p>}
      </div>
      <div className="chat-add__person">
        {chosen !== undefined && <PersonCard login={chosen.github.login} shared={chosen.shared} />}
        {error !== null && <p className="chat-error" role="alert">{error}</p>}
        {chosen !== undefined && <Standing key={chosen.github.id} pick={chosen} state={state} server={server} act={act} onClose={onClose} />}
      </div>
    </div>
  </dialog>;
}

/** Where you stand with the person picked, and the next step from there. */
function Standing({ pick, state, server, act, onClose }: { pick: Pick; state: ChatState; server: RemoteServerStatus | null; act: ReturnType<typeof useChatAct>['act']; onClose: () => void }) {
  const [note, setNote] = useState('');
  const { id, login } = pick.github;
  const open = (route: string) => { onClose(); window.location.hash = route; };
  const mine = state.people?.outgoing.find(request => request.person.github.id === id);
  const theirs = state.people?.incoming.find(request => request.person.github.id === id);
  if (server?.account?.github?.id === id) return <p className="chat-muted">This is you.</p>;
  if (pick.shared === undefined) return <>
    <p className="chat-muted">{login} isn’t on {server?.host ?? 'your server'} yet. {server?.admin === true ? 'Invite them, and you can message each other once they join.' : 'An admin of the server can invite them.'}</p>
    {server?.admin === true && <div className="chat-add__foot"><Button type="button" onClick={() => open(settingsRoute('remote-server'))}>Invite in Settings</Button></div>}
  </>;
  if (state.people?.friends.some(friend => friend.github.id === id)) return <>
    <p className="chat-muted">You’re friends.</p>
    <div className="chat-add__foot"><Button type="button" onClick={() => open(chatRoute(pick.github))}><MessageSquare size={16} aria-hidden="true" />Message</Button></div>
  </>;
  if (theirs !== undefined) return <>
    <p className="chat-muted">{login} asked to be friends.</p>
    {theirs.note !== undefined && <p className="chat-note">{theirs.note}</p>}
    <div className="chat-add__foot"><Button type="button" variant="outline" onClick={() => void act({ kind: 'answer', request: theirs.id, choice: 'decline' })}>Decline</Button>
      <Button type="button" onClick={() => void act({ kind: 'answer', request: theirs.id, choice: 'accept' })}>Accept</Button></div>
  </>;
  if (mine !== undefined) return <>
    <p className="chat-muted">Request sent. You can message each other once {login} accepts.</p>
    {mine.note !== undefined && <p className="chat-note">{mine.note}</p>}
    <div className="chat-add__foot"><Button type="button" variant="outline" onClick={() => void act({ kind: 'cancel', request: mine.id })}>Cancel request</Button></div>
  </>;
  if (pick.askable === false) return <p className="chat-muted">{login} takes requests only from people who share a repository with them.</p>;
  const words = cleaned(note);
  return <form className="chat-add__ask" onSubmit={event => { event.preventDefault(); void act({ kind: 'ask', githubID: id, ...(words === '' ? {} : { note: words }) }); }}>
    <label htmlFor="chat-ask-note">Note</label>
    <Textarea id="chat-ask-note" rows={3} maxLength={MOST_NOTE} value={note} onChange={event => setNote(event.target.value)} />
    <span className="chat-muted chat-small">{login} sees your GitHub profile and this note.</span>
    <div className="chat-add__foot"><Button type="button" variant="outline" onClick={onClose}>Cancel</Button><Button type="submit">Send request</Button></div>
  </form>;
}
