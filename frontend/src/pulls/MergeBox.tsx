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
import { Button } from '@shifting/ui/slate';
import { Check, ChevronDown, CircleAlert, CircleCheck, CircleDashed, CircleSlash, CircleX, Clock3, ExternalLink, FileText, GitMerge,
  ListOrdered, LoaderCircle, RotateCw, X } from 'lucide-react';
import { useCallback, useEffect, useId, useRef, useState, type ReactNode } from 'react';
import { clock } from '@shifting/ui/displayText';
import { relativeTime } from '@shifting/ui/relativeTime';
import { pullRequestAttentionKey } from '../home/attention';
import { recordAttentionAction } from '../home/useAttentionVisit';
import { errorMessage } from '../errorMessage';
import type { LocalMergeDto, MergeResultDto, PullRequestDetailDto, PullRequestDto } from '../types';
import type { PullDetailUpdater } from './pullDetail';
import { usePullRequestBridge } from './PullRequestWorkspace';
import MergeQueueRemoval from './MergeQueueRemoval';
import { ConflictFixRow, type ConflictFixTarget } from './ConflictFix';
import { CheckCounts } from './PrChips';
import '../css/merge-box.css';
import { MAXIMUM_EXCERPT, pullRef, usePointTarget } from '../assistant/pointTargets';

type Activity = PullRequestDetailDto['recentActivity'][number];
type CheckRun = PullRequestDetailDto['checkRuns'][number];

export function isQueued(activity: Activity[]) {
  return activity.reduce((queued, item) => item.eventType === 'added_to_merge_queue'
    ? true
    : item.eventType === 'removed_from_merge_queue'
      ? false
      : queued, false);
}

export function isAutoMergeEnabled(activity: Activity[]) {
  return activity.reduce((enabled, item) => {
    if (['auto_merge_enabled', 'auto_rebase_enabled', 'auto_squash_enabled'].includes(item.eventType)) return true;
    if (['auto_merge_disabled', 'added_to_merge_queue', 'removed_from_merge_queue', 'closed', 'merged', 'convert_to_draft'].includes(item.eventType)) return false;
    return enabled;
  }, false);
}

export function hasMergeConflicts(detail: PullRequestDetailDto | null) {
  return ['dirty', 'conflicting', 'conflicts'].includes(detail?.mergeableState?.toLowerCase() ?? '');
}

export function unresolvedReviewCount(detail: PullRequestDetailDto) {
  return detail.recentActivity.filter(activity =>
    activity.eventType === 'review_thread' && !activity.payload.resolved).length;
}

export function mergeStatus(detail: PullRequestDetailDto) {
  const counts = detail.checkRuns.reduce((result, check) => {
    result[check.category] = (result[check.category] ?? 0) + 1;
    return result;
  }, {} as Record<string, number>);
  const pending = counts.pending ?? 0;
  const failing = counts.failing ?? 0;
  const successful = counts.successful ?? 0;
  const unresolved = unresolvedReviewCount(detail);
  const state: 'failed' | 'pending' | 'blocked' | 'ready' = failing > 0
    ? 'failed'
    : pending > 0
      ? 'pending'
      : unresolved > 0
        ? 'blocked'
        : 'ready';
  return { pending, failing, successful, unresolved, checksReported: detail.checkRuns.length > 0, state };
}

/** Whether a user can request the direct or queued merge, from the merge box or an Assistant card. */
export function mergeReady(detail: PullRequestDetailDto, mergeQueue: boolean | null | undefined): boolean {
  const { pending, failing, unresolved } = mergeStatus(detail);
  return !detail.draft && detail.state?.toLowerCase() === 'open' && detail.viewerCanWrite && failing === 0 && unresolved === 0
    && typeof mergeQueue === 'boolean' && (mergeQueue || pending === 0) && !!detail.headSha && !hasMergeConflicts(detail)
    && !isQueued(detail.recentActivity) && !isAutoMergeEnabled(detail.recentActivity);
}

export function checkJobId(check: CheckRun): number | null {
  return check.source === 'job' && Number.isSafeInteger(check.remoteId) && (check.remoteId ?? 0) > 0 ? check.remoteId : null;
}

type Action =
  | { kind: 'merged' } | { kind: 'queued'; at: string | null } | { kind: 'auto' } | { kind: 'draft' }
  | { kind: 'local'; entry: LocalMergeDto }
  | { kind: 'blocked'; reason: string } | { kind: 'comments'; count: number }
  | { kind: 'loading' } | { kind: 'unavailable' } | { kind: 'when-ready'; queue: boolean } | { kind: 'merge' };

/** The one action the box offers for where the pull request stands; null draws no action row. */
export function mergeAction(detail: PullRequestDetailDto, mergeQueue: boolean | null | undefined, local?: LocalMergeDto | null): Action | null {
  const state = detail.state?.toLowerCase();
  if (state === 'merged') return { kind: 'merged' };
  if (state !== 'open') return null;
  if (isQueued(detail.recentActivity)) {
    return { kind: 'queued', at: detail.recentActivity.filter(item => item.eventType === 'added_to_merge_queue').at(-1)?.timestamp ?? null };
  }
  if (isAutoMergeEnabled(detail.recentActivity)) return { kind: 'auto' };
  if (local && local.state !== 'STOPPED') return { kind: 'local', entry: local };
  if (detail.draft) return { kind: 'draft' };
  if (!detail.viewerCanWrite) return null;
  const { pending, failing, unresolved } = mergeStatus(detail);
  if (hasMergeConflicts(detail)) return { kind: 'blocked', reason: 'Resolve conflicts first' };
  if (failing > 0) return { kind: 'blocked', reason: `${failing} check${failing === 1 ? '' : 's'} failing` };
  if (unresolved > 0) return { kind: 'comments', count: unresolved };
  if (mergeQueue === undefined) return { kind: 'loading' };
  if (mergeQueue === null) return { kind: 'unavailable' };
  return mergeQueue || pending > 0 ? { kind: 'when-ready', queue: mergeQueue } : { kind: 'merge' };
}

const CHECK_ORDER = ['failing', 'pending', 'successful', 'skipped', 'neutral', 'cancelled'];

/**
 * Checks, conflicts and the merge action in one box at the end of the PR's activity: the check rows fold to counts, conflict files
 * show open, and the action follows the state with at most one primary button.
 */
export default function MergeBox({ pr, detail, onRefresh, onDetailUpdate, conflictFix }: {
  pr: PullRequestDto;
  detail: PullRequestDetailDto;
  onRefresh: () => Promise<void>;
  onDetailUpdate: PullDetailUpdater;
  /** Where a request to fix the conflicts goes; without it the box offers none. */
  conflictFix?: ConflictFixTarget;
}) {
  const bridge = usePullRequestBridge();
  const [checksOpen, setChecksOpen] = useState(false);
  const [mergeQueue, setMergeQueue] = useState<boolean | null | undefined>(undefined);
  const [local, setLocal] = useState<LocalMergeDto | null>();
  const [localUnavailable, setLocalUnavailable] = useState(false);
  const [modeAttempt, setModeAttempt] = useState(0);
  const [confirming, setConfirming] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [rerunRequested, setRerunRequested] = useState(false);
  // GitHub's timeline can lag the write, so the button keeps its sent state until the refresh shows the PR queued.
  const [scheduling, setScheduling] = useState<'sending' | 'queued' | 'auto' | null>(null);
  const inFlight = useRef(false);
  const refreshAfterMerge = useRef(onRefresh);
  const state = detail.state?.toLowerCase();
  const live = state === 'open';
  const conflicts = live && hasMergeConflicts(detail);
  const queued = isQueued(detail.recentActivity);
  const autoMerge = !queued && isAutoMergeEnabled(detail.recentActivity);
  const checkLocal = live && !queued && !autoMerge;
  const following = local != null && local.state !== 'STOPPED';
  const needsMode = checkLocal && !detail.draft && detail.viewerCanWrite && !conflicts && !following;
  const mode = !needsMode || localUnavailable ? null : local === undefined ? undefined : mergeQueue;
  const action = mergeAction(detail, mode, local);
  const lastRemoval = live && !queued && !autoMerge ? detail.recentActivity.filter(item => item.eventType === 'removed_from_merge_queue').at(-1) : undefined;
  const failingJobs = detail.checkRuns.some(check => check.category === 'failing' && checkJobId(check) !== null);
  const canRerun = live && detail.viewerCanWrite && failingJobs;

  useEffect(() => { refreshAfterMerge.current = onRefresh; }, [onRefresh]);

  // Shifting's queue is local to this session. Reopening the PR must also find it once checks pass.
  useEffect(() => {
    if (!checkLocal) { setLocal(undefined); return; }
    if (busy) return;
    let cancelled = false;
    let timer: number;
    const read = async () => {
      try {
        const entry = await bridge.fetchLocalMerge(detail.id);
        if (cancelled) return;
        setLocalUnavailable(false);
        setLocal(entry);
        if (!following) return;
        if (!entry || entry.state === 'STOPPED') {
          void refreshAfterMerge.current().catch(failure => setError(errorMessage(failure)));
          return;
        }
      }
      catch {
        if (cancelled) return;
        setLocalUnavailable(true);
        if (!following) return;
      }
      timer = window.setTimeout(read, 5_000);
    };
    if (following) timer = window.setTimeout(read, 5_000);
    else void read();
    return () => { cancelled = true; window.clearTimeout(timer); };
  }, [bridge, busy, checkLocal, detail.id, detail.headSha, following, modeAttempt]);

  useEffect(() => {
    setMergeQueue(undefined);
    if (!needsMode || !detail.baseRef) return;
    let cancelled = false;
    const baseRef = detail.baseRef;
    // A bridge that throws instead of rejecting reads as unavailable settings, not a broken page.
    void Promise.resolve().then(() => bridge.fetchMergeMode(detail.repo, baseRef))
      .then(mode => { if (!cancelled) setMergeQueue(mode.mergeQueue); })
      .catch(() => { if (!cancelled) setMergeQueue(null); });
    return () => { cancelled = true; };
  }, [bridge, needsMode, detail.repo, detail.number, detail.baseRef, modeAttempt]);
  useEffect(() => { setConfirming(false); setError(null); setScheduling(null); }, [detail.number, detail.headSha]);
  useEffect(() => { if (queued || autoMerge) setScheduling(null); }, [queued, autoMerge]);
  useEffect(() => { if (detail.ciStatus !== 'FAILING') setRerunRequested(false); }, [detail.ciStatus]);

  const act = useCallback(async (work: () => Promise<void | MergeResultDto>) => {
    if (inFlight.current) return;
    inFlight.current = true;
    setBusy(true);
    setError(null);
    try {
      const result = await work();
      recordAttentionAction(pullRequestAttentionKey(detail), 'update');
      setConfirming(false);
      // A local wait makes no remote change. Leave Cancel available without waiting for a GitHub refresh.
      if (!result?.localQueued) await onRefresh();
    }
    catch (failure) { setError(errorMessage(failure)); }
    finally { inFlight.current = false; setBusy(false); }
  }, [detail, onRefresh]);
  const merge = (strategy: 'when-ready' | 'default') => act(async () => {
    if (!detail.headSha) throw new Error('Refresh the pull request before merging.');
    if (strategy === 'when-ready') setScheduling('sending');
    try {
      const result = await bridge.mergePr(detail.id, detail.repo, detail.number, strategy, detail.headSha);
      setLocal(result.localQueued ? { headSha: detail.headSha, state: 'WAITING', message: result.message } : null);
      setScheduling(result.queued ? 'queued' : result.autoMergeEnabled ? 'auto' : null);
      return result;
    }
    catch (failure) { setScheduling(null); throw failure; }
  });
  const cancelLocal = (entry: LocalMergeDto) => act(async () => {
    await bridge.cancelLocalMerge(detail.id, entry.headSha);
    setLocal(null);
  });
  const remove = () => act(() => bridge.removePrFromMergeQueue(detail.repo, detail.number, autoMerge));
  const markReady = () => act(async () => {
    await bridge.markPrReadyForReview(detail.repo, detail.number);
    onDetailUpdate(detail.repo, detail.number, current => ({ ...current, draft: false }));
  });
  const rerun = () => act(async () => {
    await bridge.rerunFailedPrChecks(pr.repo, pr.number);
    setRerunRequested(true);
  });

  const counts = checkTotals(detail.checkRuns);
  const { pending, failing } = mergeStatus(detail);
  const ordered = [...detail.checkRuns].sort((left, right) => CHECK_ORDER.indexOf(left.category) - CHECK_ORDER.indexOf(right.category));
  const base = detail.baseRef ?? 'the base branch';
  return <section className="merge-box" aria-label="Checks and merge">
    <div className="merge-box__checks-head">
      <button type="button" className="merge-box__row" aria-expanded={checksOpen} disabled={detail.checkRuns.length === 0}
        title={detail.checkRuns.length === 0 ? 'No checks reported' : undefined} onClick={() => setChecksOpen(value => !value)}>
        {failing > 0 ? <CircleX className="merge-box__mark is-failed" aria-hidden="true" />
          : pending > 0 ? <PendingRing className="merge-box__mark" running={detail.checkRuns.some(isRunning)} />
            : detail.checkRuns.length > 0 ? <CircleCheck className="merge-box__mark is-passed" aria-hidden="true" />
              : <CircleSlash className="merge-box__mark" aria-hidden="true" />}
        <span className="merge-box__label">Checks</span>
        {detail.checkRuns.length === 0 ? <span className="merge-box__quiet">None reported</span> : <CheckCounts checks={counts} failedFirst />}
        {detail.checkRuns.length > 0 && <ChevronDown className="merge-box__chevron" aria-hidden="true" />}
      </button>
      {canRerun && <Button variant="outline" size="sm" type="button" className="sh-btn merge-box__rerun" disabled={busy || rerunRequested}
        title={rerunRequested ? 'Rerun requested' : 'Rerun the failed checks on GitHub'} onClick={() => { void rerun(); }}>
        {rerunRequested ? <Check aria-hidden="true" /> : <RotateCw aria-hidden="true" />}{rerunRequested ? 'Rerun requested' : 'Rerun failed'}
      </Button>}
    </div>
    {detail.checkRuns.length > 0 && <div className="merge-box__checks" hidden={!checksOpen}>
      {ordered.map((check, index) => <CheckRow key={`${pr.repo}:${pr.number}:${pr.headPushedAt}:${check.source}:${check.remoteId ?? index}:${check.detailsUrl}:${check.startedAt}:${check.completedAt}:${check.category}`} pr={pr} check={check} />)}
    </div>}
    {live && (conflicts
      ? <ConflictFiles key={`${detail.repo}#${detail.number}:${detail.baseRef}:${detail.updatedAt}`} repo={detail.repo} number={detail.number} base={base}
        fix={conflictFix} />
      : <div className="merge-box__row is-static" title={`No conflicts with ${base}`}>
        <CircleCheck className="merge-box__mark is-passed" aria-hidden="true" /><span className="merge-box__label">No conflicts</span>
      </div>)}
    {lastRemoval !== undefined && <div className="merge-box__removed">
      <ListOrdered className="merge-box__mark is-pending" aria-hidden="true" />
      <div>
        <span>Removed from queue</span>
        <span className="merge-box__quiet">{removalReason(lastRemoval)}{lastRemoval.timestamp === null ? '' : ` · ${clock(lastRemoval.timestamp)}`}</span>
        <MergeQueueRemoval activity={lastRemoval} repo={detail.repo} number={detail.number} />
      </div>
    </div>}
    {action !== null && <div className="merge-box__action" onKeyDown={event => {
      if (confirming && event.key === 'Escape') { event.preventDefault(); event.stopPropagation(); setConfirming(false); }
    }}>
      {action.kind === 'merged' && <><GitMerge className="merge-box__mark is-merged" aria-hidden="true" /><span className="merge-box__grow">Merged into {base}</span></>}
      {action.kind === 'queued' && <>
        <ListOrdered className="merge-box__mark is-link" aria-hidden="true" />
        <span className="merge-box__grow" title={action.at === null ? undefined : `Joined the merge queue at ${clock(action.at)}`}>
          Queued{action.at === null ? '' : ` · ${clock(action.at)}`}</span>
        {detail.viewerCanWrite && <Button variant="outline" size="sm" type="button" className="sh-btn" disabled={busy} title="Remove from the merge queue" onClick={() => { void remove(); }}>Remove</Button>}
      </>}
      {action.kind === 'auto' && <>
        <Clock3 className="merge-box__mark is-link" aria-hidden="true" />
        <span className="merge-box__grow" title="Auto-merge is on. GitHub merges when the required checks pass.">Merges when checks pass</span>
        {detail.viewerCanWrite && <Button variant="outline" size="sm" type="button" className="sh-btn" disabled={busy} title="Turn off auto-merge" onClick={() => { void remove(); }}>Cancel</Button>}
      </>}
      {action.kind === 'local' && <>
        <Clock3 className="merge-box__mark is-link" aria-hidden="true" />
        <div className="merge-box__local" role="status">
          <span>Queued in Shifting{action.entry.headSha !== detail.headSha && ` for ${action.entry.headSha.slice(0, 8)}`}</span>
          <span className="merge-box__quiet">{localUnavailable ? 'Checking queue status…' : action.entry.message}</span>
        </div>
        <Button variant="outline" size="sm" type="button" className="sh-btn" disabled={busy || action.entry.state === 'SENDING'}
          title="Cancel the merge in Shifting" onClick={() => { void cancelLocal(action.entry); }}>Cancel</Button>
      </>}
      {action.kind === 'draft' && <>
        {(detail.viewerCanWrite || pr.origin === 'AUTHORED') && <Button variant="outline" size="sm" type="button" className="sh-btn" disabled={busy}
          title="Mark this draft ready for review on GitHub" onClick={() => { void markReady(); }}>Ready for review</Button>}
        <span className="merge-box__grow merge-box__quiet">Drafts can't merge</span>
      </>}
      {action.kind === 'blocked' && <>
        <Button variant="outline" size="sm" type="button" className="sh-btn" disabled title={action.reason}>{mergeQueueLabel(mergeQueue)}</Button>
        <span className="merge-box__grow merge-box__note">{action.reason}</span>
      </>}
      {action.kind === 'comments' && <>
        <Button variant="outline" size="sm" type="button" className="sh-btn" disabled title="Resolve the review comments first">{mergeQueueLabel(mergeQueue)}</Button>
        <span className="merge-box__grow merge-box__note">{action.count} unresolved comment{action.count === 1 ? '' : 's'}</span>
      </>}
      {action.kind === 'loading' && <><span className="sh-spinner is-spinning"><LoaderCircle className="merge-box__mark agt-spin" aria-hidden="true" /></span><span className="merge-box__grow merge-box__quiet">Checking merge settings…</span></>}
      {action.kind === 'unavailable' && <>
        <span className="merge-box__grow merge-box__quiet" title="GitHub didn't return this repository's merge settings">Merge settings unavailable</span>
        <button type="button" className="merge-box__icon" title="Try again" aria-label="Try again" onClick={() => setModeAttempt(value => value + 1)}><RotateCw aria-hidden="true" /></button>
      </>}
      {action.kind === 'when-ready' && <Button variant="outline" size="sm" type="button" className="sh-btn" disabled={busy || scheduling !== null}
        title="Use GitHub auto-merge if available. Otherwise Shifting waits for checks to pass before queuing or rebasing and merging this commit."
        onClick={() => { void merge('when-ready'); }}>
        {scheduling === 'sending' ? <><span className="sh-spinner is-spinning"><LoaderCircle size={12} aria-hidden="true" /></span>{action.queue ? 'Enqueuing…' : 'Turning on auto-merge…'}</>
          : scheduling ? <><Check aria-hidden="true" />{scheduling === 'queued' ? 'Queued' : 'Auto-merge on'}</>
            : 'Merge when ready'}
      </Button>}
      {action.kind === 'merge' && (confirming ? <>
        <div className="merge-box__confirm">Merge #{detail.number} into {base}?</div>
        <Button size="sm" type="button" className="sh-btn is-primary" disabled={busy} onClick={() => { void merge('default'); }}>Merge</Button>
        {/* Focus starts on Cancel, so a second Enter never merges by accident. */}
        <Button variant="outline" size="sm" type="button" className="sh-btn" autoFocus disabled={busy} onClick={() => setConfirming(false)}>Cancel</Button>
      </> : <Button variant="outline" size="sm" type="button" className="sh-btn" disabled={busy} title={`Merge #${detail.number} into ${base}`} onClick={() => setConfirming(true)}>Merge</Button>)}
      {checkLocal && local?.state === 'STOPPED' && local.headSha === detail.headSha && <div role="status" className="merge-box__error">{local.message}</div>}
      {error !== null && <div role="alert" className="merge-box__error">{error}</div>}
    </div>}
  </section>;
}

function mergeQueueLabel(mergeQueue: boolean | null | undefined): string {
  return mergeQueue === false ? 'Merge' : 'Merge when ready';
}

export function checkTotals(checks: CheckRun[]) {
  return checks.reduce((totals, check) => {
    if (check.category === 'successful') totals.passed++;
    else if (check.category === 'failing') totals.failed++;
    else if (check.category === 'pending') totals.pending++;
    else totals.skipped++;
    return totals;
  }, { passed: 0, failed: 0, pending: 0, skipped: 0 });
}

function removalReason(activity: Activity): string {
  const reason = activity.payload.mergeQueueRemoval?.reason;
  return reason === 'failed_checks' ? 'Checks failed on the queue branch'
    : reason === 'merge_conflict' ? 'Conflicted with the target branch or another queued change'
      : reason ? `GitHub reason: ${reason.replaceAll('_', ' ')}` : 'Reason unavailable';
}

/** Files that conflict with the base, listed open as the design asks; GitHub has no conflict location to jump to. */
function ConflictFiles({ repo, number, base, fix }: { repo: string; number: number; base: string; fix?: ConflictFixTarget }) {
  const bridge = usePullRequestBridge();
  const [files, setFiles] = useState<string[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [open, setOpen] = useState(true);
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    let cancelled = false;
    setFiles(null);
    setError(null);
    void Promise.resolve().then(() => bridge.fetchPrConflicts(repo, number))
      .then(value => { if (!cancelled) setFiles(value.files); })
      .catch(failure => { if (!cancelled) setError(errorMessage(failure)); });
    return () => { cancelled = true; };
  }, [bridge, repo, number, attempt]);
  return <div className="merge-box__conflicts">
    <button type="button" className="merge-box__row" aria-expanded={open} title={files === null ? undefined : `${files.length} files conflict with ${base}`}
      onClick={() => setOpen(value => !value)}>
      <CircleAlert className="merge-box__mark is-failed" aria-hidden="true" /><span className="merge-box__label">Conflicts</span>
      <span className="merge-box__quiet">{files === null ? error === null ? 'Checking…' : '' : `${files.length} file${files.length === 1 ? '' : 's'}`}</span>
      <ChevronDown className="merge-box__chevron" aria-hidden="true" />
    </button>
    {open && <div className="merge-box__files">
      {error !== null && <div className="merge-box__file-error"><span>{error}</span><button type="button" className="sh-quiet" onClick={() => setAttempt(value => value + 1)}>Retry</button></div>}
      {files?.map(path => {
        const cut = path.lastIndexOf('/');
        return <div key={path} className="merge-box__file" title={path}>
          <span className="merge-box__file-name">{path.slice(cut + 1)}</span>
          <span className="merge-box__file-dir"><bdi>{path.slice(0, cut + 1)}</bdi></span>
        </div>;
      })}
    </div>}
    {fix !== undefined && <ConflictFixRow target={fix} repo={repo} number={number} base={base} files={files} />}
  </div>;
}

const CI_LOG_KEYWORDS = /(\b(?:errors?|exceptions?|failed|failures?|fatal|panic|traceback|assertion|assert|mismatch|\w*(?:Exception|Error))\b|\b(?:Caused by|Suppressed|timed out|segmentation fault|cannot find symbol)\b:?)/gi;

function CiLogText({ text }: { text: string }) {
  return text.split(CI_LOG_KEYWORDS).map((part, index) => index % 2 === 0 ? part : <mark key={index}>{part}</mark>);
}

const WORDS: Record<string, string> = { failing: 'Failed', skipped: 'Skipped', cancelled: 'Cancelled', neutral: 'Neutral' };

function CheckRow({ pr, check }: { pr: PullRequestDto; check: CheckRun }) {
  const bridge = usePullRequestBridge();
  const [expanded, setExpanded] = useState(false);
  const [loading, setLoading] = useState(false);
  const [log, setLog] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const logId = useId();
  const jobId = checkJobId(check);
  const browserUrl = check.detailsUrl && /^https?:\/\//i.test(check.detailsUrl) ? check.detailsUrl : null;
  const running = isRunning(check);
  const word = check.category === 'pending' ? running ? 'Running' : 'Queued' : WORDS[check.category];
  const time = check.completedAt && check.startedAt ? duration(check.startedAt, check.completedAt)
    // GitHub stamps started_at when a run is created, so only in_progress has really started.
    : running && check.startedAt ? `started ${relativeTime(check.startedAt)}` : null;
  const name = check.name ?? 'Check';
  const logLabel = loading ? 'Loading…' : error ? 'Retry log' : expanded ? 'Hide log' : 'Show log';
  const toggleLog = async () => {
    if (expanded && error === null) { setExpanded(false); return; }
    setExpanded(true);
    if ((log !== null && error === null) || jobId === null) return;
    setLoading(true);
    setError(null);
    try {
      const result = await bridge.getPrCheckLog(pr.repo, pr.number, jobId);
      setLog(previous => result.unavailableReason === null ? result.text : result.text || previous);
      setError(result.unavailableReason);
    }
    catch (failure) { setError(errorMessage(failure)); }
    finally { setLoading(false); }
  };
  const openBrowser = async () => {
    if (browserUrl === null) return;
    try { await bridge.openInAppBrowser(browserUrl); }
    catch (failure) { setError(errorMessage(failure)); setExpanded(true); }
  };
  // The bar can point at a failing check, with the end of its log once it is shown.
  const row = useRef<HTMLDivElement>(null);
  usePointTarget(row, check.category !== 'failing' ? null : { kind: 'check', ref: pullRef(pr.repo, pr.number), label: `${name} · failing`,
    excerpt: log === null ? undefined : log.slice(-MAXIMUM_EXCERPT) });
  return <div ref={row} className={`merge-check is-${check.category}${expanded ? ' is-open' : ''}`}>
    <div className="merge-check__row" title={[name, word ?? 'Passed', time].filter(Boolean).join(' · ')}>
      <CheckIcon category={check.category} running={running} />
      <span className="merge-check__name">{name}</span>
      {word !== undefined && !running && <span className="merge-check__word">{word}</span>}
      {time !== null && <span className="merge-check__time">{time}</span>}
      <span className="merge-check__actions">
        <button type="button" aria-expanded={expanded} aria-controls={logId} disabled={loading || jobId === null}
          title={jobId === null ? 'Inline logs are available for jobs' : logLabel} aria-label={logLabel}
          onClick={() => { void toggleLog(); }}>
          {loading ? <span className="sh-spinner is-spinning"><LoaderCircle className="agt-spin" aria-hidden="true" /></span> : error ? <RotateCw aria-hidden="true" /> : <FileText aria-hidden="true" />}
        </button>
        <button type="button" disabled={browserUrl === null} title="Open in browser" aria-label="Open in browser" onClick={() => { void openBrowser(); }}>
          <ExternalLink aria-hidden="true" />
        </button>
      </span>
    </div>
    {expanded && <div className="merge-check__log" id={logId}>
      {loading && <div role="status">Loading log…</div>}
      {error && <div role="alert">{error}</div>}
      {log !== null && <>
        <p>{error ? 'Failure annotations. Open in browser for job details.' : 'Diagnostic excerpt. Open in browser for the complete log.'}</p>
        <pre tabIndex={0} aria-label={`${name} log`}><CiLogText text={log || 'This job returned an empty log.'} /></pre>
      </>}
    </div>}
  </div>;
}

function CheckIcon({ category, running }: { category: string; running: boolean }): ReactNode {
  if (category === 'failing') return <X className="merge-check__icon is-failed" aria-hidden="true" />;
  if (category === 'pending') return <PendingRing className="merge-check__icon" running={running} />;
  if (category === 'successful') return <Check className="merge-check__icon is-passed" aria-hidden="true" />;
  return <CircleSlash className="merge-check__icon is-skipped" aria-hidden="true" />;
}

function isRunning(check: CheckRun): boolean {
  return check.category === 'pending' && check.status === 'in_progress';
}

/** The ring turns while a check runs and stays still while it is queued, so the row needs no "Running" word. */
function PendingRing({ className, running }: { className: string; running: boolean }): ReactNode {
  const ring = <CircleDashed className={`${className} is-pending`} aria-hidden="true" />;
  return running ? <span className="sh-spinner is-spinning merge-box__turn">{ring}</span> : ring;
}

function duration(start: string, end: string): string | null {
  const seconds = Math.round((Date.parse(end) - Date.parse(start)) / 1000);
  if (!Number.isFinite(seconds) || seconds < 0) return null;
  return seconds < 60 ? `${seconds}s` : `${Math.floor(seconds / 60)}m ${String(seconds % 60).padStart(2, '0')}s`;
}
