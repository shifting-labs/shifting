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
import { Check, CircleCheck, FileText, ListChecks, LoaderCircle, MessageSquare, X } from 'lucide-react';
import type { JiraIssueDetail } from '@shifting/jira/contracts';
import { TimelineCommits, TimelineQuote } from '@shifting/ui/slate';
import { plural } from '@shifting/ui/displayText';
import Avatar from '../Avatar';
import { renderMarkdown } from '../agents/markdown';
import MarkdownBody from '../pulls/MarkdownBody';
import { useStoredPullRequest } from '../pulls/PullRequestStateIcon';
import type { AgendaTargetDto } from '../types';
import { Fold, FoldEnd, Folds } from './Folds';
import { AskLine } from './HomeCard';
import { useStoredBrief, type StoredThread } from './storedThreads';

const same = (one: string | null | undefined, other: string | undefined) => one != null && other !== undefined && one.toLowerCase() === other.toLowerCase();
const startedBy = (thread: StoredThread) => thread.payload.comments[0]?.actor ?? thread.actor;

/** The threads that ask the user for a change: someone else began them, and they are neither resolved nor outdated. */
export const changesAsked = (threads: readonly StoredThread[], viewer: string | undefined): StoredThread[] =>
  threads.filter(thread => thread.payload.resolved !== true && thread.payload.outdated !== true && !same(startedBy(thread), viewer));

/** What someone said on the code while its thread is not stored yet: the file and line, then their words in Markdown, a long comment clamped. */
export function CodeComment({ path, line, login, avatarUrl, text, repo, onAsk }: {
  path: string;
  line?: number | string | null;
  login: string;
  avatarUrl?: string | null;
  text: string;
  repo?: string;
  /** Asks about these words. */
  onAsk?: (line: string) => void;
}) {
  return (
    <div className="code-comment">
      <div className="code-comment__file">
        <FileText size={14} aria-hidden="true" /><code title={path}>{path}</code>{line != null && <span className="code-comment__line">line {line}</span>}
      </div>
      <div className="code-comment__say">
        <Avatar login={login} avatarUrl={avatarUrl ?? null} size={20} />
        <TimelineQuote lines={4} more="Show the whole comment" className="code-comment__words">{renderMarkdown(text, repo)}</TimelineQuote>
        {onAsk !== undefined && <AskLine label="Ask about this comment" onAsk={() => onAsk(`${login}: ${text}`)} />}
      </div>
    </div>
  );
}

/** "Your comment is", "All 3 of your comments are" or "2 of your 3 comments are". */
const ofMine = (count: number, of: number) => `${count < of ? `${count} of your ${of} comments` : of === 1 ? 'Your comment' : `All ${of} of your comments`} ${count === 1 ? 'is' : 'are'}`;

/**
 * What happened since the user's review: the commits pushed, then what became of their own comments, a line each. Zeros are left out.
 */
export function SinceReview({ commits, threads, viewer }: { commits: readonly { sha: string; message: string }[]; threads: readonly StoredThread[]; viewer: string | undefined }) {
  const mine = threads.filter(thread => same(startedBy(thread), viewer));
  const resolved = mine.filter(thread => thread.payload.resolved === true).length;
  const answered = mine.filter(thread => thread.payload.resolved !== true && !same(thread.payload.comments.at(-1)?.actor, viewer)).length;
  const waiting = mine.length - resolved - answered;
  if (commits.length === 0 && mine.length === 0) return null;
  return <>
    {commits.length > 0 && <TimelineCommits commits={commits.map(commit => ({ sha: commit.sha, message: commit.message.split('\n')[0] }))} />}
    {mine.length > 0 && <ul className="home-checklist">
      {resolved > 0 && <li><CircleCheck size={14} className="is-good" aria-hidden="true" />{ofMine(resolved, mine.length)} marked resolved</li>}
      {answered > 0 && <li><MessageSquare size={14} aria-hidden="true" />{ofMine(answered, mine.length)} answered but still open</li>}
      {waiting > 0 && <li><MessageSquare size={14} aria-hidden="true" />{ofMine(waiting, mine.length)} still waiting for an answer</li>}
    </ul>}
  </>;
}

const CHECKS = { PASSING: { icon: Check, words: 'Checks pass' }, FAILING: { icon: X, words: 'Checks fail' }, PENDING: { icon: LoaderCircle, words: 'Checks are running' } } as const;
const TASK = /^\s*[-*] \[([ xX])\] (.+)$/gm;
const DAY_MS = 86_400_000;

/** A draft's checks, its description's checklist and how long it has been a draft, as icons and counts, then what is left on the list. */
export function DraftFacts({ target, now }: { target: AgendaTargetDto; now: number }) {
  const { repo, number } = target;
  const pull = useStoredPullRequest(repo ?? '', number ?? 0, target.workspaceId ?? undefined, target.accountId ?? undefined);
  const brief = useStoredBrief(repo ?? '', number ?? 0, target.workspaceId ?? undefined, target.accountId ?? undefined, pull?.updatedAt);
  if (repo === null || number === null || pull === null) return null;
  const tasks = [...(brief?.body ?? '').matchAll(TASK)].map(([, mark, text]) => ({ done: mark !== ' ', text: text.trim() }));
  const left = tasks.find(task => !task.done);
  const checks = pull.ciStatus != null && pull.ciStatus !== 'NONE' ? CHECKS[pull.ciStatus] : null;
  const days = pull.createdAt === null ? 0 : Math.floor((now - Date.parse(pull.createdAt)) / DAY_MS);
  const CheckIcon = checks?.icon;
  if (checks === null && tasks.length === 0 && days < 1) return null;
  return <>
    <div className="home-facts" role="list" aria-label="The draft at a glance">
      {checks !== null && CheckIcon !== undefined && <span role="listitem" className={pull.ciStatus === 'PASSING' ? 'is-add' : pull.ciStatus === 'FAILING' ? 'is-del' : ''}
        title={checks.words}><CheckIcon size={16} aria-hidden="true" /><span className="home-facts__words">{checks.words}</span></span>}
      {tasks.length > 0 && <span role="listitem" title={`${tasks.filter(task => task.done).length} of ${tasks.length} checklist items done`}>
        <ListChecks size={16} aria-hidden="true" />Checklist {tasks.filter(task => task.done).length}/{tasks.length}</span>}
      {days >= 1 && <span role="listitem" className="home-facts__words">{plural(days, 'day')} in draft</span>}
    </div>
    {left !== undefined && <p className="home-why">Left on your checklist: “{left.text}”.</p>}
  </>;
}

/**
 * A Jira ticket's own words on its card, from the copy Shifting keeps: when it is due and what it blocks, then its description and linked
 * tickets as folds. It never asks Jira; a ticket never read shows nothing here.
 */
export function TicketFolds({ item, target }: { item: string; target: AgendaTargetDto }) {
  const { connectionId, cloudId, id } = target;
  const [detail, setDetail] = useState<JiraIssueDetail | null>(null);
  useEffect(() => {
    if (connectionId === null || cloudId === null || id === null) return;
    let current = true;
    Promise.resolve().then(() => window.bridge.getJiraIssue({ connectionId, cloudId, issueId: id }, false))
      .then(found => { if (current) setDetail(found); }, () => { /* A ticket not kept here shows only its title. */ });
    return () => { current = false; };
  }, [connectionId, cloudId, id]);
  if (detail === null) return null;
  const { issue, links } = detail;
  const blocks = links.filter(link => link.relation.toLowerCase() === 'blocks').map(link => link.issue.key);
  const due = issue.dueDate === null ? null : new Date(`${issue.dueDate}T00:00`).toLocaleDateString(undefined, { weekday: 'short', month: 'short', day: 'numeric' });
  const facts = [due === null ? '' : `Due ${due}.`, blocks.length === 0 ? '' : `It blocks ${blocks.join(', ')}.`].filter(Boolean);
  return <>
    {facts.length > 0 && <p className="home-why">{facts.join(' ')}</p>}
    <Folds>
      {issue.body.trim() !== '' && (
        <Fold item={item} name="description" label="Description">
          {() => <div className="home-fold__description"><MarkdownBody body={issue.body} /><FoldEnd item={item} name="description" label="Fold description" /></div>}
        </Fold>
      )}
      <Fold item={item} name="linked" label="Linked" count={links.length} hint={links.slice(0, 2).map(link => link.issue.key).join(', ')}>
        {() => <ul className="home-linked">{links.map(link => (
          <li key={link.id}><span className="home-linked__relation">{link.relation}</span><code>{link.issue.key}</code><span>{link.issue.title}</span></li>
        ))}</ul>}
      </Fold>
    </Folds>
  </>;
}
