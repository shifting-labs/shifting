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
import { CircleAlert, Pencil } from 'lucide-react';
import { Button, DiffStat, Timeline, TimelineMore, TimelineQuote } from '@shifting/ui/slate';
import { plural } from '@shifting/ui/displayText';
import { relativeTime } from '@shifting/ui/relativeTime';
import { CHECKS_FIX_PROMPT } from '../agents/taskFix';
import { errorMessage } from '../errorMessage';
import { useConflictFix, useTaskFix, type ConflictFixTarget } from '../pulls/ConflictFix';
import { DetailNone, DetailSection, DetailTool } from '../pulls/DetailSection';
import { ConflictFileList, hasMergeConflicts, PullChecks, useConflictFiles } from '../pulls/MergeBox';
import { remotePullRequest } from '../pulls/model';
import { LinkedIssues } from '../pulls/PullDetails';
import { usePullPeople } from '../pulls/PullMetadata';
import { displayState, SETTABLE, STATUSES, usePullStatus, usePullTitle } from '../pulls/PullRequestHeader';
import { useHostingPresentation } from '../pulls/PullRequestWorkspace';
import { usePullDescription } from '../pulls/usePullDescription';
import { mergePullRequestDetailStatus } from '../pulls/usePullRequestDetail';
import type { PullDetailUpdater } from '../pulls/pullDetail';
import StatusMenu from '../StatusMenu';
import type { PullRequestDetailDto, PullRequestDto, PullRequestTaskLink } from '../types';
import { Fold, Folds } from './Folds';
import { pullEvents } from './pullTimeline';
import { PullEventItem, PullParts } from './PullActivity';
import { Files, Scoped } from './pullFiles';
import { openTarget } from './TodayList';
import { pullRouteOf, pullTarget, type RowStep } from './workSteps';
import { repoName, type WorkPr } from './work';
import '../css/pulls.css';
import '../css/home-cards.css';
import '../css/decision-timeline.css';

/** A step as its button, with what it waits for beside it. */
export function StepButton({ step: { label, title, disabled, busy, says, run } }: { step: RowStep }) {
  return <>
    {says !== null && <span className="mw-quiet">{says}</span>}
    <Button variant="outline" size="sm" type="button" title={title} disabled={disabled} aria-busy={busy || undefined} onClick={run}>{label}</Button>
  </>;
}

/** Whether the list has heard of something the stored details have not. */
const behind = (detail: PullRequestDetailDto, row: PullRequestDto | null): boolean => row !== null
  && (Date.parse(row.updatedAt) > Date.parse(detail.updatedAt ?? '') || row.ciStatus !== detail.ciStatus || (row.mergeableState === 'dirty') !== hasMergeConflicts(detail));

/** The pull request's details as they are stored, read again from the host once when the list is ahead of them. Looking here is not reading it, so it stays unviewed. */
function useDetail(pr: WorkPr) {
  const [detail, setDetail] = useState<PullRequestDetailDto | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [again, setAgain] = useState(0);
  // A read that left before a change here would take the change back, so it is dropped.
  const changes = useRef(0);
  const { repo, number, workspaceId, accountId } = pr;
  const version = pr.row?.updatedAt;
  useEffect(() => {
    let current = true;
    const before = changes.current;
    const show = (found: PullRequestDetailDto) => { if (current && changes.current === before) setDetail(found); };
    setError(null);
    void (async () => {
      const route = pullRouteOf(pr);
      let stored: PullRequestDetailDto;
      try { stored = await window.bridge.fetchPullRequestDetailByRef(repo, number, route, true); }
      catch (cause) { if (current) setError(errorMessage(cause)); return; }
      show(stored);
      if (!current || !behind(stored, pr.row)) return;
      try {
        const read = await window.bridge.refreshPullRequestDetailByRef(repo, number, undefined, undefined, route);
        show(read.full ? read.detail : mergePullRequestDetailStatus(stored, read.status));
      }
      catch { /* What is stored stays, and the whole page says why the host cannot be read. */ }
    })();
    return () => { current = false; };
    // The pull request is rebuilt with every read of the list; these name it.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [repo, number, workspaceId, accountId, version, again]);
  const change = (next: (now: PullRequestDetailDto) => PullRequestDetailDto) => {
    changes.current++;
    setDetail(now => now === null ? now : next(now));
    window.dispatchEvent(new Event('shifting:pr-attention-updated'));
  };
  return {
    detail, error,
    retry: () => setAgain(value => value + 1),
    replace: (next: PullRequestDetailDto) => change(() => next),
    update: ((_repo, _number, next) => change(next)) satisfies PullDetailUpdater,
    refresh: async () => {
      const fresh = await window.bridge.refreshAllPullRequestDetailByRef(repo, number, pullRouteOf(pr));
      change(() => fresh);
    },
  };
}

type Props = {
  pr: WorkPr;
  /** The row's own title when the pull request names it: then this shows all of it, not only where it stands and what stops it. */
  title: string | null;
  viewer: string | null;
  /** The row's step while the pull request is stuck, for when nothing here shows why. */
  step: RowStep | null;
  /** The agent's fix as Home offers it, or null when it goes straight to the pull request's task. */
  fix: RowStep | null;
  /** What runs on it now. */
  running: ReactNode;
  /** What an agent asks about it. */
  agentAsks: ReactNode;
  /** What people asked, with the box that answers. */
  asked: (detail: PullRequestDetailDto, onSent: (detail: PullRequestDetailDto) => void) => ReactNode;
  /** What else the work is made of, without the issues its description closes. */
  links: (body: string | null) => ReactNode;
};

/** A pull request beside the list: what stops it with its fix, what was asked, and the parts of its page that read and change it. */
export default function WorkPull(props: Props) {
  const { workspaceId, accountId } = props.pr;
  return <Scoped where={{ workspaceId: workspaceId ?? undefined, accountId: accountId ?? undefined }}><Pull {...props} /></Scoped>;
}

function Pull(props: Props) {
  const { pr, title, viewer, step, running, agentAsks } = props;
  const { detail, error, retry, ...changes } = useDetail(pr);
  const loaded = detail === null ? null : { ...props, ...changes, detail, ...standing(pr, detail, viewer) };
  // An agent's question keeps its place while the rest loads, so words being typed there stay.
  return <>
    {loaded !== null ? <Head {...loaded} /> : title !== null && <h2>{title}</h2>}
    {running}
    {step !== null && loaded?.conflicts !== true && loaded?.failing !== true && <div className="mw-panel__step"><StepButton step={step} /></div>}
    {loaded === null && (error === null ? <p className="mw-quiet" role="status">Loading…</p>
      : <p className="mw-error" role="alert">{error} <Button variant="outline" size="sm" type="button" onClick={retry}>Try again</Button></p>)}
    {agentAsks}
    {loaded !== null && <Parts {...loaded} />}
  </>;
}

/** Where a pull request stands, whose it is, and what stops it. */
function standing(pr: WorkPr, detail: PullRequestDetailDto, viewer: string | null) {
  const pull = pr.row ?? remotePullRequest(detail, viewer ?? undefined);
  const authored = pull.origin === 'AUTHORED' || viewer !== null && detail.author?.toLowerCase() === viewer.toLowerCase();
  const state = displayState(pull, detail);
  const live = state !== 'Merged' && state !== 'Closed';
  return {
    pull, authored, state, live,
    canChange: detail.viewerCanWrite || authored,
    conflicts: live && (hasMergeConflicts(detail) || pr.row?.mergeableState === 'dirty' && behind(detail, pr.row)),
    failing: live && detail.checkRuns.some(run => run.category === 'failing' || run.category === 'cancelled'),
  };
}

type LoadedProps = Props & { detail: PullRequestDetailDto } & Pick<ReturnType<typeof useDetail>, 'replace' | 'update' | 'refresh'> & ReturnType<typeof standing>;

/** What it is called and where it stands, both changed where they show. */
function Head({ pr, title, pull, detail, state, canChange, update, refresh }: LoadedProps) {
  const status = usePullStatus(detail, update, refresh);
  const heading = usePullTitle(pull, detail, update);
  const whole = title !== null;
  return <>
    {whole && (heading.editing ? heading.node : <div className="mw-title"><h2>{detail.title ?? title}</h2>
      {heading.choice !== null && <DetailTool label="Edit title" icon={Pencil} onClick={() => heading.choice?.run()} />}</div>)}
    <div className="mw-facts">
      {!whole && <button type="button" className="mw-link" onClick={() => openTarget(pullTarget(pr))}>{repoName(pr.repo)} #{pr.number}</button>}
      <StatusMenu current={STATUSES[state]} choices={whole && canChange && state !== 'Merged' ? SETTABLE : []} busy={status.busy} onPick={status.set} />{status.toast}
      <span>{state === 'Merged' ? `Merged ${relativeTime(detail.mergedAt ?? detail.updatedAt, { style: 'long' })}` : `Opened ${relativeTime(detail.createdAt, { style: 'long' })}`}</span>
      <DiffStat additions={detail.additions} deletions={detail.deletions} bar={false} />
      {detail.changedFiles > 0 && <span>{plural(detail.changedFiles, 'file')}</span>}
    </div>
  </>;
}

function Parts({ pr, title, viewer, fix, asked, links, pull, detail, authored, canChange, live, conflicts, failing, replace, update, refresh }: LoadedProps) {
  const whole = title !== null;
  const { repo, number } = pr;
  const where = { workspaceId: pr.workspaceId ?? undefined, accountId: pr.accountId ?? undefined };
  const target = useFixTarget(pr, authored, fix === null && (conflicts || failing));
  const people = usePullPeople({ detail, contributorsWorkspaceId: where.workspaceId, onDetailUpdate: update, says: reviewer => reviewSays(reviewer, detail.recentActivity) });
  const checks = detail.checkRuns.length > 0 && <Checks pull={pull} detail={detail} fixes={failing && !conflicts} fix={fix} target={target} onRefresh={refresh} />;
  const item = `pr:${repo}#${number}`;
  return <>
    {live && asked(detail, replace)}
    {conflicts && <Conflicts key={`${detail.baseRef}:${detail.headSha}`} pr={pr} base={detail.baseRef ?? 'its base branch'} fix={fix} target={target} />}
    <div className="pull-details is-inline">
      {failing && checks}
      {whole && <About pull={pull} detail={detail} onDetailUpdate={update} />}
      {(whole || detail.reviewers.length > 0) && people.reviewers}
      {!failing && checks}
      {whole && <>
        <LinkedIssues title="Linked" detail={detail} url={detail.htmlUrl ?? pull.htmlUrl} task={null} workspaceId={where.workspaceId} canEdit={canChange} onDetailUpdate={update}>{links(detail.body)}</LinkedIssues>
        {people.labels}
        <DetailSection title="Assignees">{people.assignees}</DetailSection>
      </>}
      {people.error}
    </div>
    {whole && <Folds>
      <Fold item={item} name="files" label="Files" count={detail.changedFiles}>{() => <Files item={item} where={{ repo, number, ...where }} />}</Fold>
      <Fold item={item} name="activity" label="Activity">{() => <Activity pr={pr} pull={pull} detail={detail} viewer={viewer} onUpdate={update} />}</Fold>
    </Folds>}
  </>;
}

/** Where a fix that Home does not offer goes: the pull request's own task, or a new one. Null until that is known. */
function useFixTarget({ repo, number, workspaceId }: WorkPr, authored: boolean, needed: boolean): ConflictFixTarget | null {
  const [developerTask, setDeveloperTask] = useState<PullRequestTaskLink | null | undefined>();
  useEffect(() => {
    if (!needed || workspaceId === null) return;
    let current = true;
    void Promise.resolve().then(() => window.bridge.findPullRequestTask(workspaceId, repo, number))
      .then(found => { if (current) setDeveloperTask(found); }, () => { /* Without it a request could start a second task, so none is offered. */ });
    return () => { current = false; };
  }, [needed, workspaceId, repo, number]);
  return !needed || workspaceId === null || developerTask === undefined ? null : { workspaceId, developerTask, authored };
}

type FixProps = { fix: RowStep | null; target: ConflictFixTarget | null };

/** The files that conflict, and the button that has an agent resolve them. */
function Conflicts({ pr, base, fix, target }: { pr: WorkPr; base: string } & FixProps) {
  const conflicts = useConflictFiles(pr.repo, pr.number);
  const { files, error } = conflicts;
  const request = useConflictFix(fix === null ? target : null, pr.repo, pr.number, base, files);
  // The clone knows better than the host's last word on it.
  if (files?.length === 0) return null;
  return <section className="mw-stuck" aria-label="Conflicts">
    <div className="mw-stuck__head"><span className="mw-mark is-red"><CircleAlert size={16} aria-hidden="true" /></span><span>Conflicts with {base}</span>
      {fix === null ? request.button : <StepButton step={fix} />}</div>
    {files === null && error === null ? <p className="mw-stuck__note" role="status">Checking which files…</p> : <ConflictFileList {...conflicts} />}
    {request.said && <p className="mw-stuck__note">{request.said}</p>}
    {request.choice}
    {request.error}
  </section>;
}

function Checks({ pull, detail, fixes, fix, target, onRefresh }: { pull: PullRequestDto; detail: PullRequestDetailDto; fixes: boolean; onRefresh: () => Promise<void> } & FixProps) {
  const request = useTaskFix({ target: fixes && fix === null ? target : null, repo: pull.repo, number: pull.number, label: 'Fix', message: () => CHECKS_FIX_PROMPT, keyPrefix: 'checks-fix:' });
  return <PullChecks brief pr={pull} detail={detail} onRefresh={onRefresh} tools={fixes && (fix === null ? request.button : <StepButton step={fix} />)}>
    {request.said && <p className="mw-quiet">{request.said}</p>}
    {request.choice}
    {request.error}
  </PullChecks>;
}

const ABOUT_LINES = 4;

/** What it is about in its first lines, with the rest behind a link. */
export function AboutText({ children }: { children: ReactNode }) {
  return <TimelineQuote className="mw-about" lines={ABOUT_LINES} boxed={false} more="Show all">{children}</TimelineQuote>;
}

function About({ pull, detail, onDetailUpdate }: { pull: PullRequestDto; detail: PullRequestDetailDto; onDetailUpdate: PullDetailUpdater }) {
  const { body, text, editor, edit, error } = usePullDescription(pull, detail, onDetailUpdate);
  return <DetailSection title="About" tools={edit !== undefined && !editor && <DetailTool label="Edit description" icon={Pencil} onClick={edit} />}>
    {editor || (body.trim() === '' ? <DetailNone>No description</DetailNone>
      : <AboutText>{text}</AboutText>)}
    {error}
  </DetailSection>;
}

const REVIEWS: Record<string, string> = { APPROVED: 'Approved', CHANGES_REQUESTED: 'Asked for changes', COMMENTED: 'Commented', DISMISSED: 'Review dismissed' };

/** What a reviewer said, or for how long they have not. */
function reviewSays({ login, state }: PullRequestDetailDto['reviewers'][number], activity: PullRequestDetailDto['recentActivity']): string {
  const said = REVIEWS[state.toUpperCase()];
  if (said !== undefined) return said;
  const asked = activity.findLast(each => each.eventType === 'review_requested' && each.payload.requestedReviewer?.toLowerCase() === login.toLowerCase())?.timestamp ?? null;
  const days = asked === null ? 0 : Math.floor((Date.now() - Date.parse(asked)) / 86_400_000);
  return days === 0 ? 'No answer yet' : `No answer for ${plural(days, 'day')}`;
}

/** How many events show before the earlier ones are asked for. */
export const EVENTS_SHOWN = 8;

/** What happened on it, as its page draws it; its opening and its description are above. */
function Activity({ pr, pull, detail, viewer, onUpdate }: { pr: WorkPr; pull: PullRequestDto; detail: PullRequestDetailDto; viewer: string | null; onUpdate: PullDetailUpdater }) {
  const { server } = useHostingPresentation();
  const [limit, setLimit] = useState(EVENTS_SHOWN);
  const events = pullEvents({ pull: null, activity: detail.recentActivity });
  const shown = events.slice(-limit);
  if (events.length === 0) return <p className="home-fold__note">Nothing happened yet.</p>;
  return <PullParts target={pullTarget(pr)} viewer={viewer}>
    <Timeline className="decision-timeline" aria-label="Activity, oldest first">
      {events.length > shown.length && <TimelineMore count={events.length - shown.length} onClick={() => setLimit(size => size + 24)} />}
      {shown.map(event => <PullEventItem key={event.id} event={event} pull={pull} viewer={viewer ?? undefined} webBaseUrl={server?.webBaseUrl} onUpdate={onUpdate} />)}
    </Timeline>
  </PullParts>;
}
