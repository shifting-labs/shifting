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
import { useEffect, useMemo, useRef, useState } from 'react';
import { Ellipsis, EyeOff, Hash, LogOut, MessageSquare, PanelRight, Pencil, Plus, UsersRound, X } from 'lucide-react';
import type { ChatConversation, ChatGroup, ChatMessage } from '@shifting/remote/contracts';
import { badgeCount, plural } from '@shifting/ui/displayText';
import { Button, ChannelAvatar } from '@shifting/ui/slate';
import type { GitHubReference } from '../githubReference';
import { PullRequestStateIcon } from '../pulls/PullRequestStateIcon';
import { RenameField, RowMenu, type OpenRowMenu, type RowMenuItem } from '../WorkRowMenu';
import { PinsPanel, SearchPanel } from './Beside';
import { NewTopic } from './ChatDialogs';
import { useChat, useChatAct } from './chatStore';
import { BackToChats, BesideButtons, ChatPane, keepItems } from './DirectChat';
import { replyOnGitHub, threadStart } from './githubReplies';
import GroupDetails from './GroupDetails';
import InThisChat from './InThisChat';
import { IssueIcon, linkedComment, pullState } from './LinkCards';
import { linksOf, topicAbout } from './links';
import { calls, cleaned, routeOf, topicsOf } from './model';
import { usePreview, usePreviews } from './previews';
import { useFindHere } from './search';
import { AskedDialog, Talk, type Asked } from './Talk';

/** One topic of a group, under the strip of all its topics; beside it a thread, or who is in the group. */
export default function GroupChat({ topicID }: { topicID: string }) {
  const state = useChat(all => all);
  const topic = state.conversations[topicID];
  const group = state.groups[topic?.topic?.group ?? ''];
  // A thread opened from what a search found goes back to it.
  const [side, setSide] = useState<'details' | 'search' | 'pins' | { topic: string; thread: ChatMessage; from: 'search' | null } | null>(null);
  const [menu, setMenu] = useState<OpenRowMenu | null>(null);
  const [asked, setAsked] = useState<Asked | null>(null);
  const [starting, setStarting] = useState(false);
  const [renaming, setRenaming] = useState<{ id: string; name: string; label: string; anchor: HTMLElement } | null>(null);
  const title = useRef<HTMLHeadingElement>(null);
  const { act, error } = useChatAct();
  useFindHere(() => setSide('search'));
  const people = useMemo(() => group?.people.map(each => each.github), [group?.people]);

  if (topic?.topic === undefined || group === undefined) {
    return <ChatPane label="Group">{!state.catching && state.people !== null && <div className="chat-none"><p>You aren’t in this group, or you hid this topic.</p><a href="#/chats">All chats</a></div>}</ChatPane>;
  }
  const you = topic.members[0].github.id;
  const admin = group.people.some(each => each.github.id === you && each.admin);
  const general = topic.id === group.general;
  const { name } = topic.topic;
  const opened = side === null || typeof side === 'string' ? null : side;
  const find = (id: string) => topic.messages.find(message => message.id === id) ?? topic.past?.messages.find(message => message.id === id);
  // Another topic's stays out of this one; a message no longer held, after a long time away, stands as it was.
  const under = opened === null || opened.topic !== topic.id ? null : find(opened.thread.id) ?? opened.thread;

  const rename = (id: string, now: string, label: string) => { if (title.current !== null) setRenaming({ id, name: now, label, anchor: title.current }); };
  const items: RowMenuItem[] = [
    ...(general ? [] : [
      ...(admin ? [{ label: 'Rename topic', icon: <Pencil aria-hidden="true" />, run: () => rename(topic.id, name, 'Topic name') }] : []),
      { label: 'Hide topic until the next message', icon: <EyeOff aria-hidden="true" />, run: () => {
        void act({ kind: 'hide', conversation: topic.id }).then(went => { if (went) window.location.hash = `#/chats/topic/${group.general}`; });
      } }, 'separator'] satisfies RowMenuItem[]),
    ...keepItems(group, act, ' group'),
    ...(admin ? [{ label: 'Rename group', icon: <Pencil aria-hidden="true" />, run: () => rename(group.id, group.name, 'Group name') }] : []),
    { label: 'Leave group', icon: <LogOut aria-hidden="true" />, destructive: true, run: () => setAsked({ title: `Leave ${group.name}?`, confirm: 'Leave group', action: { kind: 'removePerson', group: group.id, githubID: you },
      body: group.people.length === 1 ? 'You’re the last one in it, so the group and its messages go too.' : 'Your messages stay. To come back you need a link, or an admin who adds you.' }) },
  ];

  return <><ChatPane label={group.name}>
    <header className="chat-head">
      <BackToChats />
      <ChannelAvatar className="chat-group-icon"><UsersRound aria-hidden="true" /></ChannelAvatar>
      <div className="chat-two"><h2 ref={title}>{group.name}</h2><span className="chat-muted chat-small chat-cut">{plural(group.people.length, 'person', 'people')}{group.muted && ' · Muted'}</span></div>
      <BesideButtons side={side} onSide={setSide} />
      <Button type="button" variant="ghost" size="icon-sm" aria-label="Group details" title="Group details" aria-pressed={side === 'details'} onClick={() => setSide(side === 'details' ? null : 'details')}><PanelRight size={16} aria-hidden="true" /></Button>
      <Button type="button" variant="ghost" size="icon-sm" aria-label="More" title="More" aria-haspopup="menu"
        onClick={event => setMenu(menu === null ? { label: 'Group', items, anchor: event.currentTarget } : null)}><Ellipsis size={16} aria-hidden="true" /></Button>
    </header>
    <nav className="chat-topics" aria-label="Topics">
      <div className="chat-topics__all">{topicsOf(state, group).map(each => <TopicTab key={each.id} topic={each} active={each.id === topic.id} />)}</div>
      <Button type="button" variant="ghost" size="icon-sm" aria-label="New topic" title="New topic: a pull request, an issue or a subject" onClick={() => setStarting(true)}><Plus size={16} aria-hidden="true" /></Button>
    </nav>
    {error !== null && <p className="chat-error chat-head__error" role="alert">{error}</p>}
    <Talk key={topic.id} name={topicAbout(name)?.short ?? name} conversation={topic} people={people} admin={admin} deleting="It goes for everyone in the group." openThread={under?.id}
      empty={general ? 'No messages yet.' : 'No messages about this yet.'} placeholder={`Message ${general ? group.name : topicAbout(name)?.short ?? name}`}
      onThread={id => { const thread = find(id); if (thread !== undefined) setSide({ topic: topic.id, thread, from: side === 'search' ? side : opened?.from ?? null }); }} />
    <RowMenu menu={menu} onClose={() => setMenu(null)} />
    <AskedDialog asked={asked} act={act} onClose={() => setAsked(null)} />
    {renaming !== null && <RenameField title={renaming.name} label={renaming.label} anchor={renaming.anchor} onClose={() => setRenaming(null)}
      onRename={next => { const words = cleaned(next); if (words !== '') void act({ kind: 'rename', id: renaming.id, name: words }); }} />}
    {starting && <NewTopic group={group} onClose={() => setStarting(false)} />}
  </ChatPane>
  {under !== null ? <Thread key={under.id} under={under} topic={topic} group={group} people={people} admin={admin} onClose={() => setSide(opened?.from ?? null)} />
    : side === 'search' ? <SearchPanel within={group.id} onClose={() => setSide(null)} />
      : side === 'pins' ? <PinsPanel key={topic.id} conversation={topic} onClose={() => setSide(null)} />
        : side === 'details' ? <GroupDetails group={group} you={you} admin={admin} onClose={() => setSide(null)} />
          : <InThisChat conversation={topic} />}</>;
}

function TopicTab({ topic, active }: { topic: ChatConversation; active: boolean }) {
  const tab = useRef<HTMLAnchorElement>(null);
  useEffect(() => { if (active) tab.current?.scrollIntoView({ block: 'nearest', inline: 'nearest' }); }, [active]);
  const name = topic.topic?.name ?? '';
  const about = topicAbout(name);
  const waits = calls(topic);
  return <a ref={tab} className="chat-topic" href={routeOf(topic)} aria-current={active ? 'page' : undefined} title={name}>
    {about === null ? <Hash size={14} aria-hidden="true" /> : <TopicIcon reference={about.reference} />}
    <span className="chat-cut">{about?.short ?? name}</span>
    {waits > 0 && <span className="slate-convo-unread" aria-label={`${waits} unread`}>{badgeCount(waits)}</span>}
  </a>;
}

/** The state of what a topic is about, read while its tab is in view. */
function TopicIcon({ reference }: { reference: GitHubReference }) {
  const place = useRef<HTMLSpanElement>(null);
  const preview = usePreview(reference, place);
  return <span ref={place} className="chat-topic__icon">{preview?.kind === 'issue' ? <IssueIcon size={14} state={preview.issue.state} />
    : <PullRequestStateIcon size={14} pullRequest={preview == null ? null : { state: preview.detail.mergedAt !== null ? 'merged' : pullState(preview.detail), draft: preview.detail.draft }} />}</span>;
}

/** The replies under one message, which stay out of the topic. Under a review comment they can go to GitHub too. */
function Thread({ under, topic, group, people, admin, onClose }: { under: ChatMessage; topic: ChatConversation; group: ChatGroup; people: ChatMessage['from'][] | undefined; admin: boolean; onClose: () => void }) {
  const [also, setAlso] = useState<string | null>(null);
  const previewOf = usePreviews();
  const comments = linksOf(under).filter(link => link.kind === 'comment');
  const link = comments.length === 1 ? comments[0] : undefined;
  const preview = link && previewOf(link.reference);
  // Only a comment you can read is one you can answer; its card in the thread reads it.
  const start = link !== undefined && preview?.kind === 'pull' ? threadStart(linkedComment(preview.detail, link.comment)?.payload) : null;
  const pull = link && `${link.reference.owner}/${link.reference.repo}#${link.reference.number}`;
  const target = `${pull} ${start}`;
  // You ticked it for that one alone, and whoever wrote the message can still change what it links.
  if (also !== null && also !== target) setAlso(null);
  const name = topic.topic?.name ?? '';
  return <aside className="chat-side chat-beside chat-thread" aria-label="Thread">
    <header className="chat-beside__head">
      <MessageSquare size={16} aria-hidden="true" />
      <div className="chat-two"><h2>Thread</h2><span className="chat-muted chat-small chat-cut">{group.name} · {topicAbout(name)?.short ?? name}</span></div>
      <Button type="button" variant="ghost" size="icon-sm" aria-label="Close thread" title="Close thread" onClick={onClose}><X size={16} aria-hidden="true" /></Button>
    </header>
    <Talk name={name} conversation={topic} under={under} people={people} admin={admin} deleting="It goes for everyone in the group." empty="No replies yet." placeholder="Reply in thread"
      end={link === undefined || start === null ? undefined : <label className="chat-also" title="Posts the same words to this review thread on GitHub, as you">
        <input type="checkbox" checked={also !== null} onChange={event => setAlso(event.target.checked ? target : null)} />Also reply on GitHub, on {pull}</label>}
      onSent={also !== null && link !== undefined && start !== null ? (id, text) => void replyOnGitHub(id, text, link.reference, start) : undefined} />
  </aside>;
}
