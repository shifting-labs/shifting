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
import { useEffect, useRef, useState, type ReactNode } from 'react';
import { Button } from '@shifting/ui/slate';
import { MessageCircleQuestion, Reply } from 'lucide-react';
import { CommentExcerpt } from '../pulls/CodeExcerpt';
import { threadDiff } from '../pulls/commentDiff';
import MarkdownBody, { markdownBlocks } from '../pulls/MarkdownBody';
import { CardHeader } from '../pulls/PullOverview';
import { useStoredPullRequest } from '../pulls/PullRequestStateIcon';
import { AccountPullRequestScope, WorkspacePullRequestScope } from '../pulls/PullRequestWorkspace';
import type { AgendaTargetDto, DiffFileDto } from '../types';
import { Fold, FoldEnd, Folds } from './Folds';
import { AskLine } from './HomeCard';
import { routeOf, useStoredBrief } from './RefChips';
import { threadStart, useStoredComments, type StoredThread } from './storedThreads';
import { DeskSlot } from './CommentDesk';
import { setFold, useFold } from './foldState';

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

/**
 * A pull request's long parts on its card, each a fold that opens in place: its description, its comments, the user's private
 * conversations about it, and its changed files. All of it is what a detail read stored; nothing here reaches the host.
 */
export function PullFolds({ item, target, threads, talk, onAsk, desk = null, onDesk }: {
  item: string;
  target: AgendaTargetDto;
  /** The review threads the card already read. */
  threads: readonly StoredThread[];
  talk: Talk | null;
  onAsk?: (line: string) => void;
  /** The thread whose desk is open, by its first comment; its desk shows right under it. */
  desk?: number | null;
  /** Opens a thread's desk, to reply in it or to ask an agent about it privately. */
  onDesk?: (thread: StoredThread, how: 'reply' | 'ask') => void;
}) {
  const { repo, number } = target;
  if (target.kind !== 'PULL' || repo === null || number === null) return null;
  const where = { repo, number, workspaceId: target.workspaceId ?? undefined, accountId: target.accountId ?? undefined };
  return <StoredFolds item={item} where={where} target={target} threads={threads} talk={talk} onAsk={onAsk} desk={desk} onDesk={onDesk} />;
}

type Desk = { desk: number | null; onDesk?: (thread: StoredThread, how: 'reply' | 'ask') => void };

function StoredFolds({ item, where, target, threads, talk, onAsk, desk, onDesk }: {
  item: string;
  where: Where;
  target: AgendaTargetDto;
  threads: readonly StoredThread[];
  talk: Talk | null;
  onAsk?: (line: string) => void;
} & Desk) {
  const pull = useStoredPullRequest(where.repo, where.number, where.workspaceId, where.accountId);
  const brief = useStoredBrief(where.repo, where.number, where.workspaceId, where.accountId, pull?.updatedAt);
  const comments = useStoredComments(target, pull?.updatedAt);
  const body = brief?.body.trim() ?? '';
  const onCode = threads.filter(thread => thread.payload.resolved !== true && thread.payload.outdated !== true).length;
  const files = brief?.changedFiles ?? null;
  const lines = pull !== null && pull.additions + pull.deletions > 0 ? pull : null;
  if (body === '' && threads.length + comments.length === 0 && (talk?.count ?? 0) === 0 && (files ?? 0) === 0) return null;
  return (
    <Folds>
      {body !== '' && (
        <Fold item={item} name="description" label="Description" hint={describe(body)}>
          {() => <Description item={item} where={where} body={body} author={pull?.author ?? null} avatarUrl={pull?.authorAvatarUrl ?? null} createdAt={pull?.createdAt ?? null} />}
        </Fold>
      )}
      <Fold item={item} name="comments" label="Comments" count={threads.length + comments.length}
        hint={onCode > 0 ? `${onCode} on code` : undefined}>
        {() => <Comments item={item} where={where} threads={threads} comments={comments} onAsk={onAsk} desk={desk} onDesk={onDesk} />}
      </Fold>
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

type Said = { kind: 'thread'; at: number; thread: StoredThread } | { kind: 'comment'; at: number; comment: StoredThread };

const atOf = (value: string | null | undefined): number => {
  const at = value == null ? NaN : Date.parse(value);
  return Number.isFinite(at) ? at : 0;
};

/** Newest first: review threads with their code and the comments on the pull request itself; resolved and outdated ones fold apart. */
function Comments({ item, where, threads, comments, onAsk, desk, onDesk }: {
  item: string;
  where: Where;
  threads: readonly StoredThread[];
  comments: readonly StoredThread[];
  onAsk?: (line: string) => void;
} & Desk) {
  const resolved = threads.filter(thread => thread.payload.resolved === true);
  const outdated = threads.filter(thread => thread.payload.resolved !== true && thread.payload.outdated === true);
  const current: Said[] = [
    ...threads.filter(thread => thread.payload.resolved !== true && thread.payload.outdated !== true)
      .map(thread => ({ kind: 'thread' as const, at: atOf(thread.payload.comments.at(-1)?.timestamp ?? thread.timestamp), thread })),
    ...comments.map(comment => ({ kind: 'comment' as const, at: atOf(comment.timestamp), comment })),
  ].sort((one, other) => other.at - one.at);
  // The thread with an open desk shows wherever it is: its group opens too.
  useEffect(() => {
    if (desk === null) return;
    const opened = (thread: StoredThread) => threadStart(thread) === desk;
    if (resolved.some(opened)) setFold(item, 'comments:resolved', true);
    else if (outdated.some(opened)) setFold(item, 'comments:outdated', true);
    else if (current.slice(SHOWN_COMMENTS).some(each => each.kind === 'thread' && opened(each.thread))) setFold(item, 'comments:earlier', true);
  }, [desk, item, resolved, outdated, current]);
  const thread = (each: StoredThread) => <Thread key={`t:${each.remoteId}`} item={item} where={where} thread={each} desk={desk} onDesk={onDesk} />;
  const said = (each: Said) => each.kind === 'thread' ? thread(each.thread)
    : <Comment key={`c:${each.comment.remoteId}`} where={where} comment={each.comment} onAsk={onAsk} />;
  return (
    <Scoped where={where}>
      <div className="home-comments">
        {current.slice(0, SHOWN_COMMENTS).map(said)}
        {current.length > SHOWN_COMMENTS && (
          <Fold item={item} name="comments:earlier" label={`${current.length - SHOWN_COMMENTS} earlier ${current.length - SHOWN_COMMENTS === 1 ? 'comment' : 'comments'}`}>
            {() => current.slice(SHOWN_COMMENTS).map(said)}
          </Fold>
        )}
        {resolved.length > 0 && (
          <Fold item={item} name="comments:resolved" label="Resolved" count={resolved.length}>
            {() => resolved.map(thread)}
          </Fold>
        )}
        {outdated.length > 0 && (
          <Fold item={item} name="comments:outdated" label="Outdated" count={outdated.length} hint="on lines that changed since">
            {() => outdated.map(thread)}
          </Fold>
        )}
      </div>
    </Scoped>
  );
}

/**
 * A review thread: where it is, the code it is on, its first comment, and its replies folded under it. Reply and Ask privately open its
 * desk at its end, with its replies open above.
 */
function Thread({ item, where, thread, desk, onDesk }: { item: string; where: Where; thread: StoredThread } & Desk) {
  const [first, ...replies] = thread.payload.comments;
  const diff = threadDiff(thread.payload);
  const path = thread.payload.path;
  const line = thread.payload.line ?? thread.payload.originalLine;
  const place = diff !== null ? diff.range : line != null ? `Line ${line}` : 'The whole file';
  const who = first?.actor ?? thread.actor ?? 'Unknown';
  const text = first?.body ?? thread.body ?? '';
  const names = [...new Set(replies.map(reply => reply.actor).filter((name): name is string => name !== null))];
  const repliesFold = `replies:${thread.remoteId ?? first?.remoteId}`;
  const desked = desk !== null && desk === threadStart(thread);
  // The desk answers the whole thread, so its replies show above it.
  useEffect(() => {
    if (desked && replies.length > 0) setFold(item, repliesFold, true);
  }, [desked, item, repliesFold, replies.length]);
  return (
    <article className="home-comment" aria-label={`${who} on ${path ?? 'the pull request'}`}>
      <CardHeader actor={who} avatarUrl={first?.actorAvatarUrl} timestamp={first?.timestamp ?? thread.timestamp}
        badge={onDesk === undefined ? undefined : <span className="home-comment__actions">
          <Button variant="ghost" size="sm" type="button" className="upfront-button" onClick={() => onDesk(thread, 'reply')}><Reply size={14} aria-hidden="true" />Reply</Button>
          <Button variant="ghost" size="sm" type="button" className="upfront-button" onClick={() => onDesk(thread, 'ask')}>
            <MessageCircleQuestion size={14} aria-hidden="true" />Ask privately</Button>
        </span>} />
      {path !== null && <div className="home-comment__where" title={path}>{path}<span> · {place}</span></div>}
      {diff !== null && diff.rows.length > 0 && <CommentExcerpt diff={diff} />}
      {text.trim() !== '' && <MarkdownBody body={text} repository={where.repo} className="home-comment__body" />}
      {replies.length > 0 && (
        <Fold item={item} name={repliesFold}
          label={`${replies.length} ${replies.length === 1 ? 'reply' : 'replies'}`} hint={names.join(', ')}>
          {() => <div className="home-comment__replies">
            {replies.map(reply => (
              <div key={reply.remoteId ?? reply.timestamp ?? ''} className="home-comment__reply">
                <CardHeader actor={reply.actor ?? 'Unknown'} avatarUrl={reply.actorAvatarUrl} avatarSize={20} timestamp={reply.timestamp} />
                {reply.body != null && reply.body.trim() !== '' && <MarkdownBody body={reply.body} repository={where.repo} className="home-comment__body" />}
              </div>
            ))}
          </div>}
        </Fold>
      )}
      {desked && <DeskSlot />}
    </article>
  );
}

/** A comment on the pull request itself, or a review that says something. */
function Comment({ where, comment, onAsk }: { where: Where; comment: StoredThread; onAsk?: (line: string) => void }) {
  const who = comment.actor ?? 'Unknown';
  const text = comment.body ?? '';
  return (
    <article className="home-comment" aria-label={who}>
      <CardHeader actor={who} timestamp={comment.timestamp} badge={<>
        {comment.eventType === 'reviewed' && <span className="home-comment__tag">Review</span>}
        {onAsk !== undefined && <AskLine label="Ask about this comment" onAsk={() => onAsk(`${who}: ${text}`)} />}
      </>} />
      <MarkdownBody body={text} repository={where.repo} className="home-comment__body" />
    </article>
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
