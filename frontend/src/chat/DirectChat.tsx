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
import { Ban, Bell, BellOff, ChevronLeft, Ellipsis, ExternalLink, EyeOff, Flag, Pin, PinOff, Search, UserMinus } from 'lucide-react';
import type { ChatAction, RemoteGitHubUser } from '@shifting/remote/contracts';
import { Button } from '@shifting/ui/slate';
import Avatar from '../Avatar';
import { RowMenu, type OpenRowMenu, type RowMenuItem } from '../WorkRowMenu';
import { PinsPanel, SearchPanel } from './Beside';
import { useChat, useChatAct } from './chatStore';
import InThisChat from './InThisChat';
import { canReport, conversationWith, inCommon, person } from './model';
import { openProfile, useProfile } from './PersonCard';
import { ReportDialog } from './Report';
import { useFindHere } from './search';
import { AskedDialog, Talk, type Asked } from './Talk';

/** One conversation with a person: who they are, and what you both wrote. */
export default function DirectChat({ githubID }: { githubID: number }) {
  const state = useChat(all => all);
  const conversation = conversationWith(state, githubID);
  const who = person(state, githubID);
  const profile = useProfile(who?.github.login);
  const [menu, setMenu] = useState<OpenRowMenu | null>(null);
  const [asked, setAsked] = useState<Asked | null>(null);
  const [reporting, setReporting] = useState(false);
  const [side, setSide] = useState<'search' | 'pins' | null>(null);
  const { act, error } = useChatAct();
  useFindHere(() => { if (conversation !== undefined) setSide('search'); });

  if (who === null) return <ChatPane label="Chat">{!state.catching && state.people !== null && <p className="chat-none">This person isn’t on your server.</p>}</ChatPane>;
  const { login } = who.github;
  const friend = state.people?.friends.some(each => each.github.id === githubID) === true;
  const blocked = state.people?.blocked.some(each => each.github.id === githubID) === true;
  const chatItems: RowMenuItem[] = [
    ...(conversation === undefined ? [] : [...keepItems(conversation, act), hideItem(conversation.id, act, true), 'separator'] satisfies RowMenuItem[]),
    ...(canReport(state.people, who.github) ? [{ label: 'Report', icon: <Flag aria-hidden="true" />, run: () => setReporting(true) }] : []),
    ...(friend ? [{ label: 'Remove friend', icon: <UserMinus aria-hidden="true" />, destructive: true, run: () => setAsked({ title: `Remove ${login} as a friend?`,
      body: 'Your messages stay. They aren’t told.', confirm: 'Remove friend', action: { kind: 'unfriend', githubID } }) }] satisfies RowMenuItem[] : []),
    blocked ? { label: 'Unblock', icon: <Ban aria-hidden="true" />, run: () => void act({ kind: 'unblock', githubID }) }
      : { label: 'Block', icon: <Ban aria-hidden="true" />, destructive: true, run: () => setAsked(blocking(who.github)) },
  ];

  return <><ChatPane label={`Chat with ${login}`}>
    <header className="chat-head">
      <BackToChats />
      <Avatar login={login} size={36} />
      <div className="chat-two"><h2>{login}</h2><span className="chat-muted chat-small chat-cut">
        {[profile?.name ?? null, who.shared === undefined ? null : inCommon(who.shared)].filter(part => part !== null).join(' · ')}</span></div>
      <BesideButtons side={side} onSide={setSide} disabled={conversation === undefined} />
      <Button type="button" variant="ghost" size="icon-sm" aria-label="Open GitHub profile" title="Open GitHub profile" onClick={() => openProfile(login)}><ExternalLink size={16} aria-hidden="true" /></Button>
      <Button type="button" variant="ghost" size="icon-sm" aria-label="More" title="More" aria-haspopup="menu"
        onClick={event => setMenu(menu === null ? { label: 'Chat', items: chatItems, anchor: event.currentTarget } : null)}><Ellipsis size={16} aria-hidden="true" /></Button>
    </header>
    {error !== null && <p className="chat-error chat-head__error" role="alert">{error}</p>}
    <Talk name={login} conversation={conversation} githubID={githubID} empty={`No messages with ${login} yet.`} deleting={`It goes for ${login} too.`}
      instead={blocked ? <div className="chat-note chat-note--row">You blocked {login}.<Button type="button" variant="outline" size="sm" onClick={() => void act({ kind: 'unblock', githubID })}>Unblock</Button></div>
        : conversation?.status === 'request' ? <div className="chat-note chat-note--row"><span>{login} isn’t a friend. They don’t know you’ve seen this until you accept.</span><RequestButtons id={conversation.id} act={act} /></div>
          : conversation?.status === 'waiting' ? <p className="chat-note">You can write more once {login} accepts your message.</p> : undefined} />
    <RowMenu menu={menu} onClose={() => setMenu(null)} />
    <AskedDialog asked={asked} act={act} onClose={() => setAsked(null)} />
    {reporting && <ReportDialog reported={{ person: who.github }} onClose={() => setReporting(false)} />}
  </ChatPane>
  {side === 'search' && conversation !== undefined ? <SearchPanel within={conversation.id} onClose={() => setSide(null)} />
    : side === 'pins' ? <PinsPanel conversation={conversation} onClose={() => setSide(null)} /> : conversation !== undefined && <InThisChat conversation={conversation} />}</>;
}

/** Opens what's beside a chat, or closes it again. */
export function BesideButtons({ side, onSide, disabled = false }: { side: unknown; onSide: (side: 'search' | 'pins' | null) => void; disabled?: boolean }) {
  return <>
    <Button type="button" variant="ghost" size="icon-sm" aria-label="Search in this chat" title="Search in this chat (⌘F)" aria-pressed={side === 'search'} disabled={disabled}
      onClick={() => onSide(side === 'search' ? null : 'search')}><Search size={16} aria-hidden="true" /></Button>
    <Button type="button" variant="ghost" size="icon-sm" aria-label="Pinned messages" title="Pinned messages" aria-pressed={side === 'pins'} disabled={disabled}
      onClick={() => onSide(side === 'pins' ? null : 'pins')}><Pin size={16} aria-hidden="true" /></Button>
  </>;
}

/** What you set of a chat or a whole group for yourself: at the top of your list, and quiet. `what` names it where its menu has more. */
export function keepItems({ id, pinned, muted }: { id: string; pinned: boolean; muted: boolean }, act: (action: ChatAction) => Promise<boolean>, what = ''): RowMenuItem[] {
  return [
    { label: `${pinned ? 'Unpin' : 'Pin'}${what}`, icon: pinned ? <PinOff aria-hidden="true" /> : <Pin aria-hidden="true" />, run: () => void act({ kind: 'pinChat', conversation: id, pinned: !pinned }) },
    { label: `${muted ? 'Unmute' : 'Mute'}${what}`, icon: muted ? <Bell aria-hidden="true" /> : <BellOff aria-hidden="true" />, run: () => void act({ kind: 'mute', conversation: id, muted: !muted }) },
  ];
}

export const hideItem = (id: string, act: (action: ChatAction) => Promise<boolean>, open: boolean): RowMenuItem => ({ label: 'Hide until the next message', icon: <EyeOff aria-hidden="true" />,
  run: () => void act({ kind: 'hide', conversation: id }).then(() => { if (open) window.location.hash = '#/chats'; }) });

export const blocking = ({ id, login }: RemoteGitHubUser): Asked => ({ title: `Block ${login}?`, confirm: 'Block', action: { kind: 'block', githubID: id },
  body: 'What they send no longer reaches you, and they can’t find you. They aren’t told.' });

/** The way back to the list, where the window shows one at a time. */
export function BackToChats() {
  return <a className="chat-back" href="#/chats" aria-label="All chats" title="All chats"><ChevronLeft size={20} aria-hidden="true" /></a>;
}

export function ChatPane({ label, children }: { label: string; children: ReactNode }) {
  return <section className="chat-pane" aria-label={label}>{children}</section>;
}

export function RequestButtons({ id, act }: { id: string; act: (action: ChatAction) => Promise<boolean> }) {
  return <>
    <Button type="button" size="sm" onClick={() => void act({ kind: 'accept', conversation: id })}>Accept</Button>
    <Button type="button" variant="outline" size="sm" onClick={() => void act({ kind: 'hide', conversation: id })}>Delete</Button>
  </>;
}
