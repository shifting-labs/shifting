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
import { useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { Button } from '@shifting/ui/slate';
import MarkdownBody, { markdownBlocks } from '../pulls/MarkdownBody';
import { CardHeader, groupTimelineActivities, HomeCardActions, TimelineItem, useViewer } from '../pulls/PullOverview';
import type { PullDetailUpdater } from '../pulls/pullDetail';
import { useStoredPullRequest } from '../pulls/PullRequestStateIcon';
import { AccountPullRequestScope, WorkspacePullRequestScope } from '../pulls/PullRequestWorkspace';
import type { AgendaTargetDto, DiffFileDto, PullRequestDetailDto, PullRequestDto } from '../types';
import { Fold, FoldEnd, Folds } from './Folds';
import { AskLine } from './HomeCard';
import { routeOf, useStoredBrief } from './RefChips';
import { saysSomething, useStoredComments, type StoredThread } from './storedThreads';
import { DeskSlot } from './CommentDesk';
import { useFold } from './foldState';

/** How many of a pull request's newest comments show before the rest fold. */
const SHOWN_COMMENTS = 4;
/** How many changed files show before the rest fold. */
const SHOWN_FILES = 3;

type Where = { repo: string; number: number; workspaceId?: string; accountId?: number };

/** The scope a pull request's Markdown reads its host from. */
function Scoped({ where, children }: { where: Where; children: ReactNode }) {
  return where.workspaceId !== undefined ? <WorkspacePullRequestScope workspaceId={where.workspaceId}>{children}</WorkspacePullRequestScope>
    : <AccountPullRequestScope accountId={where.accountId}>{children}</AccountPullRequestScope>;
}

/** The talk a card keeps with agents about its item, as the Conversations fold shows it. */
export type Talk = { count: number; last: string | null; messages: ReactNode; open: () => void };

const whereOf = (target: AgendaTargetDto): Where | null => target.kind !== 'PULL' || target.repo === null || target.number === null ? null
  : { repo: target.repo, number: target.number, workspaceId: target.workspaceId ?? undefined, accountId: target.accountId ?? undefined };

/**
 * A pull request's long parts on its card, each a fold that opens in place: its description, its comments when the card has its threads,
 * the user's private conversations about it, and its changed files. All of it is what a detail read stored; nothing here reaches the host.
 */
export function PullFolds({ item, target, threads, talk, onAsk }: {
  item: string;
  target: AgendaTargetDto;
  /** The review threads the card already read; without them the card has no Comments fold. */
  threads?: readonly StoredThread[];
  talk: Talk | null;
  onAsk?: (line: string) => void;
}) {
  const where = whereOf(target);
  if (where === null) return null;
  return <StoredFolds item={item} where={where} target={target} threads={threads} talk={talk} onAsk={onAsk} />;
}

function StoredFolds({ item, where, target, threads, talk, onAsk }: {
  item: string;
  where: Where;
  target: AgendaTargetDto;
  threads?: readonly StoredThread[];
  talk: Talk | null;
  onAsk?: (line: string) => void;
}) {
  const pull = useStoredPullRequest(where.repo, where.number, where.workspaceId, where.accountId);
  const brief = useStoredBrief(where.repo, where.number, where.workspaceId, where.accountId, pull?.updatedAt);
  const comments = useStoredComments(target, threads !== undefined, pull?.updatedAt);
  const said = comments.filter(saysSomething).length;
  const body = brief?.body.trim() ?? '';
  const onCode = threads?.filter(thread => thread.payload.resolved !== true && thread.payload.outdated !== true).length ?? 0;
  const files = brief?.changedFiles ?? null;
  const lines = pull !== null && pull.additions + pull.deletions > 0 ? pull : null;
  if (body === '' && (threads?.length ?? 0) + said === 0 && (talk?.count ?? 0) === 0 && (files ?? 0) === 0) return null;
  return (
    <Folds>
      {body !== '' && (
        <Fold item={item} name="description" label="Description" hint={describe(body)}>
          {() => <Description item={item} where={where} body={body} author={pull?.author ?? null} avatarUrl={pull?.authorAvatarUrl ?? null} createdAt={pull?.createdAt ?? null} />}
        </Fold>
      )}
      {threads !== undefined && (
        <Fold item={item} name="comments" label="Comments" count={threads.length + said} hint={onCode > 0 ? `${onCode} on code` : undefined}>
          {() => <Scoped where={where}><Comments item={item} where={where} pull={pull} threads={threads} comments={comments} onAsk={onAsk} /></Scoped>}
        </Fold>
      )}
      {talk !== null && (
        <Fold item={item} name="talk" label="Conversations" count={talk.count} hint={talk.last ?? undefined}>
          {() => <div className="home-fold__talk">
            {talk.messages}
            <Button variant="ghost" size="sm" type="button" className="upfront-button home-fold__more" onClick={talk.open}>Continue</Button>
          </div>}
        </Fold>
      )}
      {files !== null && files > 0 && (
        <Fold item={item} name="files" label="Files" count={files}
          hint={lines === null ? undefined : <><span className="is-add">+{lines.additions}</span> <span className="is-del">−{lines.deletions}</span></>}>
          {() => <Files item={item} where={where} />}
        </Fold>
      )}
    </Folds>
  );
}

/** How long a description is, and what besides words it holds. */
export function describe(body: string): string {
  const blocks = markdownBlocks(body);
  const words = body.replace(/```[\s\S]*?```/g, ' ').split(/\s+/).filter(word => /\w/.test(word)).length;
  const tables = blocks.filter(block => block.kind === 'table').length;
  const images = (body.match(/!\[[^\]]*\]\(|<img\b/gi) ?? []).length;
  return [`${words} ${words === 1 ? 'word' : 'words'}`, ...tables > 0 ? [`${tables} ${tables === 1 ? 'table' : 'tables'}`] : [],
    ...images > 0 ? [`${images} ${images === 1 ? 'image' : 'images'}`] : []].join(' · ');
}

/** The description as its own page draws it; a long one leads with its sections, and folds from its end too. */
function Description({ item, where, body, author, avatarUrl, createdAt }: {
  item: string;
  where: Where;
  body: string;
  author: string | null;
  avatarUrl: string | null;
  createdAt: string | null;
}) {
  const box = useRef<HTMLDivElement>(null);
  const sections = markdownBlocks(body).filter(block => block.kind === 'heading' && block.level <= 3);
  // Each section's heading is found where it was drawn, so the description keeps the one Markdown renderer.
  const jump = (index: number) => box.current?.querySelectorAll('.markdown-body :is(h1, h2, h3)')[index]?.scrollIntoView({ block: 'start', behavior: 'smooth' });
  return (
    <div ref={box} className="home-fold__description">
      {sections.length >= 3 && (
        <nav className="home-fold__sections" aria-label="In this description">
          {sections.map((section, index) => (
            <button key={`${index}:${section.kind === 'heading' ? section.text : ''}`} type="button" onClick={() => jump(index)}>
              {section.kind === 'heading' ? section.text.replace(/[*_`]/g, '') : ''}
            </button>
          ))}
        </nav>
      )}
      <article className="pr-card pr-description">
        <CardHeader actor={author ?? 'Unknown author'} avatarUrl={avatarUrl} timestamp={createdAt} />
        <Scoped where={where}><MarkdownBody body={body} repository={where.repo} /></Scoped>
      </article>
      <FoldEnd item={item} name="description" label="Fold description" />
    </div>
  );
}

const atOf = (value: string | null | undefined): number => {
  const at = value == null ? NaN : Date.parse(value);
  return Number.isFinite(at) ? at : 0;
};

/** When something last happened in a group: a thread's newest reply counts, not only when it started. */
const latest = (group: readonly StoredThread[]): number =>
  Math.max(...group.map(each => atOf(each.eventType === 'review_thread' ? each.payload.comments.at(-1)?.timestamp ?? each.timestamp : each.timestamp)));

/**
 * The PR page patches its whole detail after a write; a card holds only the stored threads, so a write patches those until they are read
 * again.
 */
function usePatchedThreads(threads: readonly StoredThread[]): [readonly StoredThread[], PullDetailUpdater] {
  const [patched, setPatched] = useState<{ from: readonly StoredThread[]; threads: StoredThread[] } | null>(null);
  const update: PullDetailUpdater = (_repo, _number, change) => setPatched(current => {
    const recentActivity = current?.from === threads ? current.threads : [...threads];
    // ponytail: the thread updaters read and write only a detail's activity, so the rest of it is never kept here.
    const next = change({ recentActivity } as PullRequestDetailDto).recentActivity;
    return { from: threads, threads: next.filter(each => each.eventType === 'review_thread') };
  });
  return [patched?.from === threads ? patched.threads : threads, update];
}

/**
 * Newest first, grouped and drawn as the pull request's page draws them: a review with the threads it started, a thread, a comment.
 * Resolved and outdated threads fold apart.
 */
function Comments({ item, where, pull, threads: stored, comments, onAsk }: {
  item: string;
  where: Where;
  pull: PullRequestDto | null;
  threads: readonly StoredThread[];
  comments: readonly StoredThread[];
  onAsk?: (line: string) => void;
}) {
  const [threads, onDetailUpdate] = usePatchedThreads(stored);
  const viewer = useViewer(true);
  const resolved = threads.filter(thread => thread.payload.resolved === true);
  const outdated = threads.filter(thread => thread.payload.resolved !== true && thread.payload.outdated === true);
  const current = groupTimelineActivities([...comments, ...threads.filter(thread => thread.payload.resolved !== true && thread.payload.outdated !== true)])
    .toSorted((one, other) => latest(other) - latest(one));
  if (pull === null) return null;
  const actions = { ask: onAsk && ((comment: StoredThread) => <AskLine label="Ask about this comment" onAsk={() => onAsk(`${comment.actor}: ${comment.body ?? ''}`)} />) };
  const draw = (group: StoredThread[]) => (
    <div key={`${group[0].eventType}:${group[0].remoteId}`} className="home-comments__group">
      <TimelineItem activities={group} pr={pull} viewerLogin={viewer?.login} headRef={pull.headRef} workspaceId={where.workspaceId} onDetailUpdate={onDetailUpdate} />
    </div>
  );
  return (
    <HomeCardActions.Provider value={actions}>
      <div className="home-comments">
        {current.slice(0, SHOWN_COMMENTS).map(draw)}
        {current.length > SHOWN_COMMENTS && (
          <Fold item={item} name="comments:earlier" label={`${current.length - SHOWN_COMMENTS} earlier ${current.length - SHOWN_COMMENTS === 1 ? 'comment' : 'comments'}`}>
            {() => current.slice(SHOWN_COMMENTS).map(draw)}
          </Fold>
        )}
        {resolved.length > 0 && (
          <Fold item={item} name="comments:resolved" label="Resolved" count={resolved.length}>
            {() => resolved.map(thread => draw([thread]))}
          </Fold>
        )}
        {outdated.length > 0 && (
          <Fold item={item} name="comments:outdated" label="Outdated" count={outdated.length} hint="on lines that changed since">
            {() => outdated.map(thread => draw([thread]))}
          </Fold>
        )}
      </div>
    </HomeCardActions.Provider>
  );
}

/**
 * The review thread whose desk is open, as the pull request's page draws it, with everything written in it and the desk at its end, where
 * Reply and Ask privately open it again.
 */
export function DeskThread({ target, thread, onDesk }: { target: AgendaTargetDto; thread: StoredThread; onDesk: (how: 'reply' | 'ask') => void }) {
  const where = whereOf(target);
  return where === null ? null : <StoredDeskThread where={where} thread={thread} onDesk={onDesk} />;
}

function StoredDeskThread({ where, thread, onDesk }: { where: Where; thread: StoredThread; onDesk: (how: 'reply' | 'ask') => void }) {
  const pull = useStoredPullRequest(where.repo, where.number, where.workspaceId, where.accountId);
  const [threads, onDetailUpdate] = usePatchedThreads(useMemo(() => [thread], [thread]));
  const viewer = useViewer(true);
  if (pull === null) return null;
  return (
    <HomeCardActions.Provider value={{ desk: () => ({ onOpen: onDesk, slot: <DeskSlot /> }) }}>
      <Scoped where={where}>
        <div className="home-comments">
          <TimelineItem activities={[...threads]} pr={pull} viewerLogin={viewer?.login} headRef={pull.headRef} workspaceId={where.workspaceId} onDetailUpdate={onDetailUpdate} />
        </div>
      </Scoped>
    </HomeCardActions.Provider>
  );
}

/** The changed files as the last diff read stored them, read only once the fold opens. */
function Files({ item, where }: { item: string; where: Where }) {
  const [files, setFiles] = useState<DiffFileDto[] | null>();
  const [all, setAll] = useFold(item, 'files:all');
  useEffect(() => {
    let current = true;
    Promise.resolve().then(() => window.bridge.fetchPrDiffFiles(where.repo, where.number, undefined, undefined, routeOf(where.workspaceId, where.accountId)))
      .then(found => { if (current) setFiles(found); }, () => { if (current) setFiles(null); });
    return () => { current = false; };
  }, [where.repo, where.number, where.workspaceId, where.accountId]);
  if (files === undefined) return <p className="home-fold__note">Reading the files…</p>;
  if (files === null || files.length === 0) return <p className="home-fold__note">Open the pull request once to read its files.</p>;
  const shown = all ? files : files.slice(0, SHOWN_FILES);
  return (
    <ul className="home-files">
      {shown.map(file => (
        <li key={file.filename} title={file.filename}>
          <code>{file.filename}</code>
          {file.additions > 0 && <span className="is-add">+{file.additions}</span>}
          {file.deletions > 0 && <span className="is-del">−{file.deletions}</span>}
        </li>
      ))}
      {files.length > SHOWN_FILES && (
        <li><Button variant="ghost" size="sm" type="button" className="upfront-button home-fold__more" onClick={() => setAll(!all)}>
          {all ? 'Fewer files' : `${files.length - SHOWN_FILES} more ${files.length - SHOWN_FILES === 1 ? 'file' : 'files'}`}
        </Button></li>
      )}
    </ul>
  );
}
