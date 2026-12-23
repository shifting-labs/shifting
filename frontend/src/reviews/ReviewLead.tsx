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
import { useEffect, useMemo, useState, type ReactNode } from 'react';
import { Bell, BellRing, Check, CircleCheck, Clock, CornerDownRight, Eye, FileCode, FileDiff, GitCommitHorizontal, LoaderCircle, MessageSquareReply, type LucideIcon } from 'lucide-react';
import { Button, TimelineCommits } from '@shifting/ui/slate';
import { plural, shortSha } from '@shifting/ui/displayText';
import { parseUnifiedDiff } from '../diffParse';
import { PersonName } from '../home/HomeCard';
import { PrivateComments } from '../home/PrivateComments';
import { recordAttentionAction } from '../home/useAttentionVisit';
import { pullRequestAttentionKey } from '../home/attention';
import { findingLines } from '../pulls/agent-review/contracts';
import { findingPublication, openFindings, reviewRunning, reviewStatus } from '../pulls/agent-review/model';
import CodeExcerpt, { type ReviewCommentLine } from '../pulls/CodeExcerpt';
import { LineDelta } from '../pulls/PullRequestHeader';
import { usePullRequestBridge } from '../pulls/PullRequestWorkspace';
import { ReviewThread, updateReviewThreadResolution } from '../pulls/PullOverview';
import { PullSummary } from '../pulls/PullSummary';
import type { RunPage } from '../pulls/pullRun';
import type { DiffFileDto } from '../types';
import { useAsyncAction } from '../useAsyncAction';
import '../css/reviews.css';
import { askedOnPage, commentCounts, sinceRange, sinceReview, type Review, type SinceReview, type YourComment } from './model';

/** The most changed lines the page shows of what is new since the review; Changes has them all. */
const NEW_LINES = 40;
/** The reviewer's comments shown before the user asks for the rest, so the description stays in reach. */
const READY_SHOWN = 5;

/**
 * What a run shows first on a pull request, over its description: who asked and since when, then what there is to check. On a first look
 * that is what the change does and the comments the user's reviewer left for them; on a second, what became of the user's own comments
 * and only what is new since.
 */
export default function ReviewLead({ review, page, now, preparing, failed }: {
  review: Review;
  page: RunPage;
  now: number;
  /** The run just asked the reviewer to read it, which the review does not show yet. */
  preparing: boolean;
  /** Why the reviewer could not start on it. */
  failed: string | null;
}) {
  const { detail, viewer } = page;
  const since = useMemo(() => sinceReview(detail.recentActivity, viewer?.login), [detail.recentActivity, viewer?.login]);
  const commits = since !== null && since.commits.length > 0 ? since.commits.length : review.commits;
  return (
    <div className="rv-lead">
      {review.unasked === null
        ? <p className="rv-ask"><Eye size={16} aria-hidden="true" /><span>{review.author === null ? 'Someone' : <PersonName login={review.author} />} {askedOnPage({ ...review, commits }, now)}</span></p>
        : <Unasked review={{ ...review, commits }} />}
      {since === null && <PullSummary repo={detail.repo} number={detail.number} />}
      <Ready reading={review.reading || preparing} failed={failed} page={page} />
      {since !== null && since.comments.length > 0 && <Card title={since.comments.length === 1 ? 'Your comment' : `Your ${since.comments.length} comments`} aside={commentCounts(since.comments)}>
        {since.comments.map(comment => <YourCommentRow key={comment.start ?? comment.text} comment={comment} page={page} />)}
      </Card>}
      {since !== null && since.commits.length > 0 && <NewSince key={since.commits.map(commit => commit.sha).join()} since={since} page={page} lines={review.unasked === null ? NEW_LINES : 0} />}
    </div>
  );
}

function Card({ title, aside, children }: { title: string; aside?: ReactNode; children: ReactNode }) {
  return <section className="rv-card" aria-label={title}><header><h2>{title}</h2><span>{aside}</span></header>{children}</section>;
}

/** A pull request that moved on without asking: what happened, and a way to hear about the next time, which follows its updates. */
function Unasked({ review }: { review: Review }) {
  const bridge = usePullRequestBridge();
  const { busy, error, run } = useAsyncAction();
  const [told, setTold] = useState(review.pr?.monitoredAt != null);
  const { author, commits, pr } = review;
  const who = author === null ? 'Its author' : <PersonName login={author} />;
  return (
    <div className="rv-banner">
      <span>{review.again
        ? <>{who} {commits === 0 ? 'changed it' : `pushed ${plural(commits, 'commit')}`} after your review, and did not ask you to look again.</>
        : <>{who} asked your team, not you.</>}</span>
      {error !== null && <span role="alert">{error}</span>}
      {review.again && pr !== null && (told ? <span className="rv-banner__told" role="status"><BellRing size={16} aria-hidden="true" />You will be told</span>
        : <Button variant="outline" size="sm" type="button" disabled={busy} title="Its next commits count as asking you, and you hear about its updates" onClick={() => void run(async () => {
          await bridge.setPrMonitored(pr.id, true);
          setTold(true);
          window.dispatchEvent(new CustomEvent('shifting:pr-monitor-changed'));
        })}><Bell size={16} aria-hidden="true" />Tell me next time</Button>)}
    </div>
  );
}

/** The comments the user's own reviewer has ready, which only they see, or where it stands. Nothing when it never read this one. */
function Ready({ reading, failed, page }: { reading: boolean; failed: string | null; page: RunPage }) {
  const { review, viewer, onReviewChange, onNavigate } = page;
  const open = review === null ? [] : openFindings(review).filter(finding => finding.state === 'OPEN' && findingPublication(review, finding).kind !== 'published');
  const busy = reading || review !== null && reviewRunning(review);
  const state = review === null || busy ? null : reviewStatus(review);
  return <>
    {review !== null && open.length > 0 && <PrivateComments review={review} findings={open} title={`${plural(open.length, 'comment')} ready to check`} limit={READY_SHOWN} viewer={viewer} onReview={onReviewChange}
      onNavigate={finding => {
        const lines = findingLines(finding);
        if (lines !== null) onNavigate({ path: lines.path, side: lines.side, startLine: lines.startLine, endLine: lines.endLine, findingId: finding.id, token: Date.now() });
      }} />}
    {busy ? <p className="rv-note" role="status"><LoaderCircle size={14} className="agt-spin" aria-hidden="true" />Your reviewer is still reading this one. You can start without it.</p>
      : failed !== null ? <p className="rv-note" role="alert">Your reviewer could not start. {failed}</p>
        : state?.status === 'failed' ? <p className="rv-note" role="alert">Your reviewer could not finish. {state.detail}</p>
          : state?.status === 'nofindings' && open.length === 0 && <p className="rv-note"><CircleCheck size={14} aria-hidden="true" />Your reviewer read it and found nothing to comment on.</p>}
  </>;
}

const STATES: Record<YourComment['state'], { icon: LucideIcon; tone?: 'good' }> = {
  fixed: { icon: CircleCheck, tone: 'good' }, resolved: { icon: CircleCheck, tone: 'good' }, changed: { icon: GitCommitHorizontal }, answered: { icon: CornerDownRight }, waiting: { icon: Clock },
};

/** What the author did about one of the user's comments. */
function outcome({ state, commit, answer }: YourComment): ReactNode {
  const named = commit !== null && <><code>{shortSha(commit.sha)}</code> {commit.message}</>;
  if (state === 'fixed') return named === false ? 'Its code changed, and it is resolved' : <>Fixed in {named}</>;
  if (state === 'changed') return named === false ? 'Its code changed since, and it is still open' : <>Its code changed in {named}</>;
  if (answer !== null) return `${answer.login}: ${answer.text}`;
  return state === 'resolved' ? 'Resolved' : 'No answer yet';
}

/** One of the user's comments with what became of it. Its own thread opens under it, where a reply is written. */
function YourCommentRow({ comment, page }: { comment: YourComment; page: RunPage }) {
  const bridge = usePullRequestBridge();
  const { pr, viewer, onDetailUpdate } = page;
  const { busy, error, run } = useAsyncAction();
  const [open, setOpen] = useState<'thread' | 'reply' | null>(null);
  const { state, start, thread, text } = comment;
  const { icon: Icon, tone } = STATES[state];
  const settled = state === 'fixed' || state === 'resolved';
  const resolve = () => run(async () => {
    if (start === null) return;
    await bridge.setReviewThreadResolved(pr.repo, pr.number, start, true);
    recordAttentionAction(pullRequestAttentionKey(pr), 'update');
    onDetailUpdate(pr.repo, pr.number, current => updateReviewThreadResolution(current, thread.remoteId, start, true));
  });
  return (
    <div className="rv-yours">
      <Icon size={16} className={tone === undefined ? undefined : `is-${tone}`} aria-hidden="true" />
      <button type="button" className="rv-yours__words" aria-expanded={open !== null} title={open === null ? 'Show the thread' : 'Hide the thread'} onClick={() => setOpen(open === null ? 'thread' : null)}>
        <span>{text === '' ? 'Your comment' : text}</span><small>{outcome(comment)}</small>
      </button>
      {!settled && <span className="rv-yours__do">
        {state !== 'waiting' && start !== null && <Button variant="outline" size="sm" type="button" disabled={busy} onClick={() => void resolve()}><Check size={16} aria-hidden="true" />Resolve</Button>}
        <Button variant="ghost" size="sm" type="button" onClick={() => setOpen('reply')}><MessageSquareReply size={16} aria-hidden="true" />Reply</Button>
      </span>}
      {error !== null && <p className="rv-note" role="alert">{error}</p>}
      {open !== null && <div className="rv-yours__thread"><ReviewThread key={open} activity={thread} viewerLogin={viewer?.login} pr={pr} onDetailUpdate={onDetailUpdate} open reply={open === 'reply'} /></div>}
    </div>
  );
}

type NewRead = { files: DiffFileDto[]; first: string; last: string };

/** What was pushed since the user's review, on its own: the commits, how much they change, and the first of the changed lines. */
function NewSince({ since, page, lines }: { since: SinceReview; page: RunPage; /** How many changed lines show here. */ lines: number }) {
  const bridge = usePullRequestBridge();
  const { repo, number } = page.detail;
  const [read, setRead] = useState<NewRead | null>(null);
  useEffect(() => {
    let live = true;
    void (async () => {
      const range = sinceRange(since, await bridge.fetchPrDiffCommits(repo, number));
      if (range === null) return;
      const files = await bridge.refreshPrDiffFiles(repo, number, range.base, range.last);
      if (live) setRead({ files, first: range.first, last: range.last });
    })().catch(() => { /* The commits still say what is new; Changes tells why their lines cannot be read. */ });
    return () => { live = false; };
    // The caller keys this by its commits.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [bridge, repo, number]);
  const shown = useMemo(() => read === null ? [] : firstLines(read.files, lines), [read, lines]);
  const total = (key: 'additions' | 'deletions') => read?.files.reduce((sum, file) => sum + file[key], 0) ?? 0;
  return (
    <Card title="New since your review" aside={<>{plural(since.commits.length, 'commit')}{read !== null && <>, {plural(read.files.length, 'file')} <LineDelta additions={total('additions')} deletions={total('deletions')} /></>}</>}>
      <TimelineCommits commits={since.commits} />
      {shown.map(file => <div key={file.path} className="rv-new"><p><FileCode size={14} aria-hidden="true" /><code title={file.path}>{file.path}</code></p><CodeExcerpt path={file.path} lines={file.lines} /></div>)}
      {read !== null && <Button variant="ghost" size="sm" type="button" className="rv-new__all" onClick={() => page.onShowCommits(read.first, read.last)}><FileDiff size={16} aria-hidden="true" />Show in Changes</Button>}
    </Card>
  );
}

/** The changed files' first lines, `most` in all, as a comment's code is drawn. */
export function firstLines(files: readonly DiffFileDto[], most: number): { path: string; lines: ReviewCommentLine[] }[] {
  let left = most;
  return files.flatMap(file => {
    const rows = left <= 0 ? [] : parseUnifiedDiff(file.patch).flatMap(hunk => hunk.rows).slice(0, left);
    left -= rows.length;
    return rows.length === 0 ? [] : [{ path: file.filename, lines: rows.map(({ kind, oldLine, newLine, content }) => ({ lineNumber: newLine, oldLine, prefix: kind === 'add' ? '+' as const : kind === 'del' ? '-' as const : ' ' as const, text: content })) }];
  });
}
