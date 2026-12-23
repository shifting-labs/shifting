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
import { useMemo, useRef, useState } from 'react';
import { Link, MessageSquare } from 'lucide-react';
import { hiddenBy, type ChatConversation } from '@shifting/remote/contracts';
import { Button } from '@shifting/ui/slate';
import { openGitHubReference, openWebLink } from '../githubReference';
import { checkTotals } from '../pulls/MergeBox';
import { CheckCounts } from '../pulls/PrChips';
import { PullRequestStateIcon } from '../pulls/PullRequestStateIcon';
import { useChat } from './chatStore';
import { IssueIcon, linkedComment, pullState, stateWord } from './LinkCards';
import { chatLinks, type ChatLink } from './links';
import { usePreview, usePreviews } from './previews';

/** A group longer than this folds. */
const SHOWN = 5;

/** Everything the messages held here link, but the ones kept from you, the last mentioned first; nothing when they link nothing. */
export default function InThisChat({ conversation }: { conversation: ChatConversation }) {
  const people = useChat(state => state.people);
  const links = useMemo(() => {
    const newest = new Map<string, ChatLink>();
    for (const message of [...conversation.messages].reverse()) {
      if (!message.deleted && hiddenBy(people, conversation, message) === null) for (const link of chatLinks(message.text)) if (!newest.has(link.key)) newest.set(link.key, link);
    }
    return [...newest.values()];
  }, [conversation, people]);
  // An address can say issue for a pull request, so an item moves to its own group once it's read.
  const previewOf = usePreviews();
  if (links.length === 0) return null;
  const items = (kind: 'pull' | 'issue') => links.filter(link => link.kind === 'item' && (previewOf(link.reference)?.kind ?? link.reference.kind) === kind);
  return <aside className="chat-side chat-links" aria-label="In this chat">
    <Group title="Pull requests" links={items('pull')} />
    <Group title="Issues" links={items('issue')} />
    <Group title="Review comments" links={links.filter(link => link.kind === 'comment')} />
    <Group title="Links" links={links.filter(link => link.kind === 'page')} />
  </aside>;
}

function Group({ title, links }: { title: string; links: ChatLink[] }) {
  const [all, setAll] = useState(false);
  return links.length > 0 && <section className="chat-links__group">
    <h2>{title}</h2>
    {(all ? links : links.slice(0, SHOWN)).map(link => link.kind === 'page'
      ? <button key={link.key} type="button" className="chat-pick" title={link.href} onClick={() => void openWebLink(link.href)}>
        <Link size={16} aria-hidden="true" /><Words title={link.title} under={link.where} /></button>
      : <ItemRow key={link.key} link={link} />)}
    {links.length > SHOWN && <Button type="button" variant="ghost" size="sm" aria-expanded={all} onClick={() => setAll(!all)}>{all ? 'Show fewer' : `Show all ${links.length}`}</Button>}
  </section>;
}

function ItemRow({ link }: { link: Exclude<ChatLink, { kind: 'page' }> }) {
  const row = useRef<HTMLButtonElement>(null);
  const { reference } = link;
  const preview = usePreview(reference, row, link.kind === 'comment');
  const name = `${reference.owner}/${reference.repo}#${reference.number}`;
  const detail = preview?.kind === 'pull' ? preview.detail : null;
  const found = link.kind === 'comment' && detail !== null ? linkedComment(detail, link.comment) : null;
  const line = found === null ? null : found.payload.line ?? found.payload.originalLine;
  return <button ref={row} type="button" className="chat-pick" onClick={() => void (preview == null ? openWebLink(link.href) : openGitHubReference(reference, preview))}>
    {link.kind === 'comment' ? <MessageSquare size={16} aria-hidden="true" />
      : (preview?.kind ?? reference.kind) === 'pull' ? <PullRequestStateIcon size={16} pullRequest={detail === null ? null : { state: detail.mergedAt !== null ? 'merged' : pullState(detail), draft: detail.draft }} />
        : <IssueIcon state={preview?.kind === 'issue' ? preview.issue.state : ''} />}
    {found !== null ? <Words title={`${found.payload.path?.split('/').at(-1) ?? 'File'}${line === null ? '' : `:${line}`}`}
      under={`${found.comment.actor ?? 'GitHub'} on #${reference.number} · ${found.payload.resolved ? 'Resolved' : 'Unresolved'}`} />
      : link.kind === 'comment' ? <Words title={`Comment on #${reference.number}`} under={`${reference.owner}/${reference.repo}`} />
        : preview == null ? <Words title={name} />
          : <Words title={(preview.kind === 'pull' ? preview.detail.title : preview.issue.title) ?? name} under={`${name} · ${stateWord(preview)}`} />}
    {link.kind === 'item' && detail !== null && <CheckCounts checks={checkTotals(detail.checkRuns)} failedFirst />}
  </button>;
}

function Words({ title, under }: { title: string; under?: string }) {
  return <span className="chat-two"><span className="chat-cut" title={title}>{title}</span>{under !== undefined && <span className="chat-muted chat-small chat-cut">{under}</span>}</span>;
}
