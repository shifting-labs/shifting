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
  ListOrdered, LoaderCircle, RotateCw } from 'lucide-react';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import { useCallback, useEffect, useId, useRef, useState, type ReactNode } from 'react';
import { clock } from '@shifting/ui/displayText';
import { relativeTime } from '@shifting/ui/relativeTime';
import { pullRequestAttentionKey } from '../home/attention';
import { recordAttentionAction } from '../home/useAttentionVisit';
import { errorMessage } from '../errorMessage';
import { HostMark } from '../RepoAvatar';
import type { LocalMergeDto, MergeResultDto, PullRequestDetailDto, PullRequestDto } from '../types';
import type { MergeVerdictDto } from './agent-review/contracts';
import MergeVerdict from './agent-review/MergeVerdict';
import { DetailNone, DetailSection, DetailTool, Verdict } from './DetailSection';
import { displayActor } from './model';
import type { PullDetailUpdater } from './pullDetail';
import { useProviderName, usePullRequestBridge } from './PullRequestWorkspace';
import MergeQueueRemoval from './MergeQueueRemoval';
import { ConflictFixRow, type ConflictFixTarget } from './ConflictFix';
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
 * The header's button for merging: what it waits on, the conflict files and the merge action, which follows the state, are behind it. It
 * stays mounted while closed, so a merge Shifting waits for is still followed. Null once there is nothing to merge.
 */
export default function MergeButton({ pr, detail, onRefresh, onDetailUpdate, conflictFix, mergeVerdict }: {
  pr: PullRequestDto;
  detail: PullRequestDetailDto;
  onRefresh: () => Promise<void>;
  onDetailUpdate: PullDetailUpdater;
  /** Where a request to fix the conflicts goes; without it none is offered. */
  conflictFix?: ConflictFixTarget;
  /** What the agent review says about merging. */
  mergeVerdict?: MergeVerdictDto | null;
}) {
  const bridge = usePullRequestBridge();
  const [open, setOpen] = useState(false);
  const close = useCallback(() => setOpen(false), []);
  const popover = usePopoverDismiss<HTMLElement>(close, true, open);
  const [mergeQueue, setMergeQueue] = useState<boolean | null | undefined>(undefined);
  const [local, setLocal] = useState<LocalMergeDto | null>();
  const [localUnavailable, setLocalUnavailable] = useState(false);
  const [modeAttempt, setModeAttempt] = useState(0);
  const [confirming, setConfirming] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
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
  if (action === null || action.kind === 'merged') return null;

  const canMark = detail.viewerCanWrite || pr.origin === 'AUTHORED';
  if (action.kind === 'draft' && !canMark) return null;
  const { pending, failing, checksReported } = mergeStatus(detail);
  const reviewers = (wanted: string) => detail.reviewers.filter(reviewer => reviewer.state.toUpperCase() === wanted).map(reviewer => displayActor(reviewer.login)).join(', ');
  const [approved, refused] = [reviewers('APPROVED'), reviewers('CHANGES_REQUESTED')];
  const base = detail.baseRef ?? 'the base branch';
  const stuck = action.kind === 'blocked';
  const toggle = { type: 'button' as const, size: 'sm' as const, variant: 'outline' as const, 'aria-haspopup': 'dialog' as const, 'aria-expanded': open, onClick: () => setOpen(value => !value) };
  return <span className="merge-button">
    {action.kind === 'draft' ? <>
      <Button variant="outline" size="sm" type="button" disabled={busy} title="Mark this draft ready for review on GitHub" onClick={() => { void markReady(); }}>Ready for review</Button>
      <Button {...toggle} size="icon-sm" aria-label="What merging waits on" title="What merging waits on"><ChevronDown aria-hidden="true" /></Button>
    </> : <Button {...toggle} className={stuck ? 'is-stuck' : undefined} title={stuck ? action.reason : undefined}>
      {stuck ? <CircleAlert aria-hidden="true" /> : action.kind === 'queued' || action.kind === 'local' ? <ListOrdered aria-hidden="true" /> : action.kind === 'auto' ? <Clock3 aria-hidden="true" /> : <GitMerge aria-hidden="true" />}
      {action.kind === 'queued' || action.kind === 'local' ? 'Queued' : action.kind === 'auto' ? 'Auto-merge on' : 'Merge'}<ChevronDown aria-hidden="true" />
    </Button>}
  <section ref={popover} className="merge-box" role="dialog" aria-label="Merge" hidden={!open}>
    <div className="merge-box__row is-static">
      {failing > 0 ? <CircleX className="merge-box__mark is-failed" aria-hidden="true" /> : pending > 0 ? <PendingRing className="merge-box__mark" running={detail.checkRuns.some(isRunning)} />
        : checksReported ? <CircleCheck className="merge-box__mark is-passed" aria-hidden="true" /> : <CircleSlash className="merge-box__mark" aria-hidden="true" />}
      <span>{!checksReported ? 'No checks reported' : failing > 0 ? `${failing} of ${detail.checkRuns.length} checks failed` : pending > 0 ? `${pending} of ${detail.checkRuns.length} checks still running`
        : `${detail.checkRuns.length} check${detail.checkRuns.length === 1 ? '' : 's'} passed`}</span>
    </div>
    <div className="merge-box__row is-static">
      {refused ? <CircleX className="merge-box__mark is-failed" aria-hidden="true" /> : approved ? <CircleCheck className="merge-box__mark is-passed" aria-hidden="true" /> : <CircleDashed className="merge-box__mark" aria-hidden="true" />}
      <span>{refused ? `${refused} asked for changes` : approved ? `Approved by ${approved}` : 'Not approved yet'}</span>
    </div>
    {conflicts
      ? <ConflictFiles key={`${detail.repo}#${detail.number}:${detail.baseRef}:${detail.updatedAt}`} repo={detail.repo} number={detail.number} base={base}
        fix={conflictFix} />
      : <div className="merge-box__row is-static">
        <CircleCheck className="merge-box__mark is-passed" aria-hidden="true" /><span>No conflicts with {base}</span>
      </div>}
    {lastRemoval !== undefined && <div className="merge-box__removed">
      <ListOrdered className="merge-box__mark is-pending" aria-hidden="true" />
      <div>
        <span>Removed from queue</span>
        <span className="merge-box__quiet">{removalReason(lastRemoval)}{lastRemoval.timestamp === null ? '' : ` · ${clock(lastRemoval.timestamp)}`}</span>
        <MergeQueueRemoval activity={lastRemoval} repo={detail.repo} number={detail.number} />
      </div>
    </div>}
    {mergeVerdict != null && <MergeVerdict verdict={mergeVerdict} />}
    <div className="merge-box__action" onKeyDown={event => {
      if (confirming && event.key === 'Escape') { event.preventDefault(); event.stopPropagation(); setConfirming(false); }
    }}>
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
      {action.kind === 'draft' && <span className="merge-box__grow merge-box__quiet">Drafts can't merge</span>}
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
      {action.kind === 'when-ready' && <Button size="sm" type="button" className="merge-box__go" disabled={busy || scheduling !== null}
        title="Use GitHub auto-merge if available. Otherwise Shifting waits for checks to pass before queuing or rebasing and merging this commit."
        onClick={() => { void merge('when-ready'); }}>
        {scheduling === 'sending' ? <><span className="sh-spinner is-spinning"><LoaderCircle size={12} aria-hidden="true" /></span>{action.queue ? 'Enqueuing…' : 'Turning on auto-merge…'}</>
          : scheduling ? <><Check aria-hidden="true" />{scheduling === 'queued' ? 'Queued' : 'Auto-merge on'}</>
            : 'Merge when ready'}
      </Button>}
      {action.kind === 'merge' && (confirming ? <>
        <div className="merge-box__confirm">Merge #{detail.number} into {base}?</div>
        <Button size="sm" type="button" disabled={busy} onClick={() => { void merge('default'); }}>Merge</Button>
        {/* Focus starts on Cancel, so a second Enter never merges by accident. */}
        <Button variant="outline" size="sm" type="button" className="sh-btn" autoFocus disabled={busy} onClick={() => setConfirming(false)}>Cancel</Button>
      </> : <Button size="sm" type="button" className="merge-box__go" disabled={busy} title={`Merge #${detail.number} into ${base}`} onClick={() => setConfirming(true)}><GitMerge aria-hidden="true" />Merge</Button>)}
      {checkLocal && local?.state === 'STOPPED' && local.headSha === detail.headSha && <div role="status" className="merge-box__error">{local.message}</div>}
      {error !== null && <div role="alert" className="merge-box__error">{error}</div>}
    </div>
  </section></span>;
}

/** How many checks show before the rest are asked for. */
const CHECKS_SHOWN = 5;

/** The checks beside a pull request: failed and running ones first, each with its log, and a way to run the failed ones again. */
export function PullChecks({ pr, detail, onRefresh, brief = false, tools, children }: {
  pr: PullRequestDto;
  detail: PullRequestDetailDto;
  onRefresh: () => Promise<void>;
  /** Lists only the checks that failed, stopped or still run, with the others counted in one line that opens them. */
  brief?: boolean;
  /** What else can be done about them, after the way to run them again. */
  tools?: ReactNode;
  children?: ReactNode;
}) {
  const bridge = usePullRequestBridge();
  const [all, setAll] = useState(false);
  const [rerun, setRerun] = useState<'sending' | 'requested' | null>(null);
  const [error, setError] = useState<string | null>(null);
  const checks = detail.checkRuns;
  // A rerun gives its jobs new ids, so it is offered again once the failed jobs it was asked for are gone.
  const failedJobs = checks.flatMap(check => check.category === 'failing' ? checkJobId(check) ?? [] : []).join();
  useEffect(() => { setRerun(null); }, [failedJobs]);
  useEffect(() => { setError(null); }, [detail.number, detail.headSha]);
  if (checks.length === 0) return <DetailSection title="Checks"><DetailNone>None reported</DetailNone></DetailSection>;
  const { passed, failed, pending, skipped } = checkTotals(checks);
  const canRerun = detail.state?.toLowerCase() === 'open' && detail.viewerCanWrite && failedJobs !== '';
  const runAgain = async () => {
    setRerun('sending');
    setError(null);
    try {
      await bridge.rerunFailedPrChecks(pr.repo, pr.number);
      recordAttentionAction(pullRequestAttentionKey(detail), 'update');
      setRerun('requested');
      await onRefresh();
    }
    catch (failure) { setRerun(null); setError(errorMessage(failure)); }
  };
  const ordered = [...checks].sort((left, right) => CHECK_ORDER.indexOf(left.category) - CHECK_ORDER.indexOf(right.category));
  const quiet = brief ? checks.filter(check => ['successful', 'skipped', 'neutral'].includes(check.category)) : [];
  const shown = all ? ordered : ordered.filter(check => !quiet.includes(check)).slice(0, CHECKS_SHOWN);
  const more = checks.length - shown.length;
  // One line says it all once nothing else is left to say.
  const settled = checks.length === quiet.length;
  return <DetailSection title="Checks" count={settled ? undefined : `${passed + skipped}/${checks.length}`}
    tools={(canRerun || tools) && <>{canRerun && <DetailTool label={rerun === 'requested' ? 'Rerun requested' : 'Run the failed checks again'} icon={rerun === 'requested' ? Check : RotateCw}
      disabled={rerun !== null} onClick={() => { void runAgain(); }} />}{tools}</>}>
    {!settled && <div className="pull-details__track" aria-hidden="true">
      {failed > 0 && <i className="is-failed" style={{ flex: failed }} />}{pending > 0 && <i className="is-pending" style={{ flex: pending }} />}{passed + skipped > 0 && <i style={{ flex: passed + skipped }} />}
    </div>}
    {shown.map((check, index) => <CheckRow key={`${pr.repo}:${pr.number}:${pr.headPushedAt}:${check.source}:${check.remoteId ?? index}:${check.detailsUrl}:${check.startedAt}:${check.completedAt}:${check.category}`} pr={pr} check={check} />)}
    {!all && quiet.length > 0 && more === quiet.length ? <button type="button" className="pull-details__row" aria-expanded={false} onClick={() => setAll(true)}>
      {passed > 0 ? <Verdict passed label="Passed" /> : <CircleSlash className="merge-check__icon is-skipped" aria-hidden="true" />}
      <span className="pull-details__name">{[passed > 0 && `${passed} passed`, quiet.length > passed && `${quiet.length - passed} skipped`].filter(Boolean).join(', ')}</span></button>
      : (all ? brief || checks.length > CHECKS_SHOWN : more > 0) && <button type="button" className="pull-details__more" aria-expanded={all} onClick={() => setAll(value => !value)}>{all ? 'Show fewer' : `${more} more`}</button>}
    {children}
    {error !== null && <div role="alert" className="pull-details__error">{error}</div>}
  </DetailSection>;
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

/** Files that conflict with the base, read from the repository's local clone; null while they load or when they could not be read. */
export function useConflictFiles(repo: string, number: number): { files: string[] | null; error: string | null; retry: () => void } {
  const bridge = usePullRequestBridge();
  const [files, setFiles] = useState<string[] | null>(null);
  const [error, setError] = useState<string | null>(null);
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
  return { files, error, retry: useCallback(() => setAttempt(value => value + 1), []) };
}

/** The files by name, each with its folder; GitHub has no conflict location to jump to. */
export function ConflictFileList({ files, error, retry }: ReturnType<typeof useConflictFiles>) {
  return <div className="merge-box__files">
    {error !== null && <div className="merge-box__file-error"><span>{error}</span><button type="button" className="sh-quiet" onClick={retry}>Retry</button></div>}
    {files?.map(path => {
      const cut = path.lastIndexOf('/');
      return <div key={path} className="merge-box__file" title={path}>
        <span className="merge-box__file-name">{path.slice(cut + 1)}</span>
        <span className="merge-box__file-dir"><bdi>{path.slice(0, cut + 1)}</bdi></span>
      </div>;
    })}
  </div>;
}

/** The conflicts as a row of the merge box, listed open as the design asks. */
function ConflictFiles({ repo, number, base, fix }: { repo: string; number: number; base: string; fix?: ConflictFixTarget }) {
  const conflicts = useConflictFiles(repo, number);
  const { files, error } = conflicts;
  const [open, setOpen] = useState(true);
  return <div className="merge-box__conflicts">
    <button type="button" className="merge-box__row" aria-expanded={open} title={files === null ? undefined : `${files.length} files conflict with ${base}`}
      onClick={() => setOpen(value => !value)}>
      <CircleAlert className="merge-box__mark is-failed" aria-hidden="true" /><span className="merge-box__label">Conflicts</span>
      <span className="merge-box__quiet">{files === null ? error === null ? 'Checking…' : '' : `${files.length} file${files.length === 1 ? '' : 's'}`}</span>
      <ChevronDown className="merge-box__chevron" aria-hidden="true" />
    </button>
    {open && <ConflictFileList {...conflicts} />}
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
  const provider = useProviderName();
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
      <HostMark gitlab={provider === 'GitLab'} size={18} />
      <span className="merge-check__name">{name}</span>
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
  if (category === 'failing') return <Verdict passed={false} label="Failed" />;
  if (category === 'pending') return <PendingRing className="merge-check__icon" running={running} />;
  if (category === 'successful') return <Verdict passed label="Passed" />;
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
