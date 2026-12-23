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
import { Button, TimelineQuote } from '@shifting/ui/slate';
import { useMemo, useState, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { Bell, BellOff, Check, ChevronDown, ChevronRight, ChevronUp, CircleCheck, CircleX, EyeOff, FileSearch, FlaskConical, GitCommitHorizontal, GitMerge, GitPullRequest, GitPullRequestArrow, GitPullRequestClosed, GitPullRequestDraft, ListChecks, ListTodo, LoaderCircle, MessageCircleQuestion, MessageSquare, MessageSquareReply, PackageCheck, RotateCw, ShieldCheck, ShieldX, Terminal, TriangleAlert, Wrench, X, type LucideIcon } from 'lucide-react';
import { renderMarkdown } from '../agents/markdown';
import { AnswerField, Delivered, FailedChecks, MergeFacts, RepoName, type DecisionAsk } from '../home/HomeCard';
import { ItemFacts } from '../home/RefChips';
import { requestTaskFix } from '../agents/taskFix';
import { RULE_RESULT_NOTICE, noticeLabel, toldFinish, type AppNotice } from '../notices/contracts';
import { PullRequestWorkspaceProvider, routedPullRequestBridge } from '../pulls/PullRequestWorkspace';
import { ReviewDialog } from '../pulls/PullsScreen';
import { PendingReviewCards } from '../pulls/PullChanges';
import { remotePullRequest } from '../pulls/model';
import { usePendingReviewComments } from '../pulls/usePendingReviewComments';
import type { AgentReviewDto, ReviewFindingDto } from '../pulls/agent-review/contracts';
import { findingInResults, findingPublication, findingReviewText, latestRun, pendingDraftCount, reviewWithDraft } from '../pulls/agent-review/model';
import ReviewComposer from '../pulls/agent-review/ReviewComposer';
import { recordReviewAttentionAction, useFindingActions } from '../pulls/agent-review/useFindingActions';
import { findingFixPrompt } from '../pulls/local-review/conversation';
import { ago, relativeTime } from '@shifting/ui/relativeTime';
import { plural, shortDate, shortSha } from '@shifting/ui/displayText';
import type { RuleHistory } from '../cards/RuleSource';
import { laneLabel } from '../settings/model';
import type { AgendaTargetDto, AgentRuleRunDto, AssistantReportDto, PullRequestDetailDto, WorkspaceDto } from '../types';
import { errorMessage } from '../errorMessage';
import { useAsyncAction } from '../useAsyncAction';
import {
  ActionBar, Age, CardRow, Chip, ContextDrawer, EvidenceLine, NoticeSubject, OFFERED, Options, ReceiptRow, ReplyBox, ReportEvidence, Settled, StatePill, clearCard, heading, pullOf, sendToTask,
  settleCard, taskSource, laneWord, heldWords, useAgentName, TaskFacts,
  useTaskCommits,
  type AgentRequest, type CardAction, type Strip,
} from './Cards';
import { localDay, type WaitingCard } from './model';
import { approvePull, mergePull } from './pullActions';
import { ResultDiscussion, askable } from './ResultDiscussion';
import {
  askSuggestions, checkCounts, findingPlace, firstSentence, headMoved, openFindings, recommend, SEVERITIES, sentences, severityCounts, shortCommand, taskEnded, waitsOnUser, walkthroughSections,
  type ActionId, type DigestCommand, type DigestFinding, type DigestPull, type DigestReview, type Lane, type ResultDigest,
} from './results';
import { settledToday, useSettled } from './settled';
import { useHoldScope, useKept } from '../home/hold';
import { withAlso } from '../home/PullCovers';
import { PrivateComments, useFullReview } from '../home/PrivateComments';
import { useAsk } from '../home/askInCard';

/** Where a card's links go: an item's detail, the notice's own task or review page, or a web page in the app's browser. */
export type CardHost = {
  show: (target: AgendaTargetDto) => void;
  openNotice: (id: string) => void;
  openUrl: (url: string) => void;
};

const STRIPS: Record<Lane, Strip> = { decide: 'decide', next: 'next', fyi: 'fyi', done: 'fyi' };

/** What a result waiting in Decision asks of the user, as its badge names it. */
const CALLS: Partial<Record<ActionId, string>> = { approve: 'Approve', merge: 'Merge', 'post-findings': 'Review', 'fix-findings': 'Review', 'open-review': 'Review',
  'mark-ready': 'Mark ready', 'fix-ci': 'Fix CI', push: 'Push', close: 'Close' };

/** A result's badge: the call it waits on in Decision, else a plain Result. */
function ResultPill({ lane, recommended }: { lane: Lane; recommended: ActionId | null }) {
  const call = waitsOnUser(lane) && recommended !== null ? CALLS[recommended] : undefined;
  return call === undefined ? <StatePill text="Result" tone="success" /> : <StatePill text={call} />;
}
const sha = (value: string | null): string => value === null ? 'unknown' : shortSha(value);

/** A card's facts on Home: its pull request's, as stored, else its repository. */
function NoticeFacts({ notice, author }: { notice: AppNotice; author?: string }) {
  const { viewer } = useAsk();
  const target = pullTarget(notice);
  return target?.repo != null && target.number !== null ? <ItemFacts target={target} text={`${target.repo}#${target.number}`} author={author} viewer={viewer?.login} />
    : <RepoName repo={notice.repository} />;
}
const sentence = (text: string): string => /[.!?…]$/.test(text) ? text : `${text}.`;

const pullTarget = (notice: AppNotice): AgendaTargetDto | null => {
  const pull = pullOf(notice);
  return pull === null ? null : { kind: 'PULL', repo: pull.repo, number: pull.number, workspaceId: notice.workspaceId, id: null, connectionId: null, cloudId: null };
};

/** A pull request's name as a card's source and receipts say it. */
const pullName = (notice: AppNotice, pull: DigestPull | null): string => {
  const number = pull?.number ?? pullOf(notice)?.number;
  const title = pull?.title ?? notice.pullRequestTitle ?? '';
  return number === undefined ? notice.title : `PR #${number}${title === '' ? '' : ` ${title}`}`;
};

/** The rule that started the work and what it allowed, so a card the rule raised says so. */
function RuleReceipt({ notice }: { notice: AppNotice }) {
  const run = notice.ruleRun;
  if (run?.authorization == null) return null;
  return <ReportEvidence report={{ ruleActions: [{ ruleId: run.authorization.ruleId, ruleName: run.authorization.ruleName, ruleVersion: run.authorization.ruleVersion,
    outcome: run.outcome ?? 'UNKNOWN', detail: `${run.subject} · ${run.title}` }] }} />;
}

/**
 * A result's card, with its digest's facts, in Decision while it waits on the user's click and in Results once it needs nothing; it collapses to its
 * receipt once acted on, and `children`, such as the Assistant's reading of it, open its body.
 */
export function ResultCard({ notice, lane, digest, host, children }: { notice: AppNotice; lane: Lane; digest?: ResultDigest; host: CardHost; children?: ReactNode }) {
  const props = { notice, lane, digest, host, children };
  const submittedAt = digest?.review?.submittedAt;
  const card = notice.id.startsWith(RULE_RESULT_NOTICE) ? <RuleResultCard {...props} />
    : notice.ruleRun != null && notice.taskId.startsWith('rule:') ? <RuleActionCard {...props} />
      : notice.kind === 'FAILURE' ? <FailureCard {...props} />
        : notice.kind === 'NEXT_WORK' ? <NextWorkCard {...props} />
          : notice.reviewId !== null ? lane === 'done' && submittedAt != null
            ? <ReceiptRow receipt={{ noticeId: notice.id, icon: CircleCheck, lead: 'Review submitted', rest: pullName(notice, digest?.pull ?? null),
              at: Date.parse(submittedAt), link: { label: 'Open review', open: () => host.openNotice(notice.id) } }} />
            : <ReviewResultCard {...props} />
            : <TaskResultCard {...props} />;
  return <Settled notice={notice}>{card}</Settled>;
}


/** What a merge needs, from the digest's own counts. */
function mergeFacts(pull: DigestPull): { value?: string; name: string }[] {
  const checks = checkCounts(pull.checks);
  return [
    ...pull.approvers.length === 0 ? [] : [{ value: String(pull.approvers.length), name: pull.approvers.length === 1 ? 'approval' : 'approvals' }],
    ...checks.total === 0 || checks.passed < checks.total ? [] : [{ value: `${checks.passed}/${checks.total}`, name: 'checks' }],
    ...pull.mergeable === true ? [{ name: 'No conflicts' }] : [],
  ];
}

type CardProps = { notice: AppNotice; lane: Lane; digest?: ResultDigest; host: CardHost; children?: ReactNode };

/** The receipt's link to where an action happened: the pull request on its host, or the app's page for it. */
const viewOn = (digest: ResultDigest | undefined, host: CardHost, label?: string) => digest?.pull == null ? undefined
  : { label: label ?? `View on ${digest.host}`, external: true, open: () => host.openUrl(digest.pull?.url ?? '') };

const SEVERITY_TITLES: Record<string, string> = { critical: 'Critical', high: 'High', medium: 'Medium', low: 'Low' };

function SeverityPill({ severity }: { severity: string | null }) {
  if (severity === null) return null;
  return <span className={`assistant-severity is-${severity}`}><span className="assistant-sev-dot" />{SEVERITY_TITLES[severity] ?? severity}</span>;
}

/** Files read out of files changed; warning-toned with what was skipped in the tooltip when coverage is incomplete. */
function FilesChip({ review }: { review: DigestReview }) {
  const { filesRead, filesChanged, complete } = review;
  if (filesChanged === 0) return null;
  const partial = !complete || filesRead > 0 && filesRead < filesChanged;
  const skipped = [...review.omissions, ...review.warnings].join(' ');
  if (filesRead === 0 && !partial) return <Chip icon={<Check size={12} aria-hidden="true" />} tone="success" title={`${filesChanged} changed files`}>{plural(filesChanged, 'file')}</Chip>;
  return partial
    ? <Chip icon={<TriangleAlert size={12} aria-hidden="true" />} tone="warn" title={skipped === '' ? `Read ${filesRead} of the ${filesChanged} changed files` : skipped}>{filesRead}/{filesChanged} files</Chip>
    : <Chip icon={<Check size={12} aria-hidden="true" />} tone="success" title={`Read ${filesRead} of the ${filesChanged} changed files`}>{filesRead}/{filesChanged} files</Chip>;
}

const passed = (command: DigestCommand): boolean => command.exitCode === 0;
const exitText = (command: DigestCommand): string => `${command.command} · exit ${command.exitCode ?? 'unknown'}`;

/** One chip per command the reviewer ran, ✓ or ✗ by exit code; more than three fold into one chip with each in its tooltip. */
function CommandChips({ commands }: { commands: DigestCommand[] }) {
  if (commands.length === 0) return null;
  const mark = (ok: boolean) => ok ? <Check size={12} aria-hidden="true" /> : <X size={12} aria-hidden="true" />;
  if (commands.length > 3) {
    const failed = commands.filter(command => !passed(command)).length;
    return <Chip icon={mark(failed === 0)} tone={failed === 0 ? 'success' : 'danger'} title={commands.map(exitText).join('\n')}>
      {failed === 0 ? plural(commands.length, 'command') : `${failed} of ${commands.length} commands failed`}
    </Chip>;
  }
  return <>{commands.map(command => <Chip key={command.command} mono icon={mark(passed(command))} tone={passed(command) ? 'success' : 'danger'}
    title={exitText(command)}>{shortCommand(command.command)}</Chip>)}</>;
}

/** The pull request's checks for its current head, as counts: failing first, then running, then all passing. */
function ChecksChip({ pull, label = false }: { pull: DigestPull; label?: boolean }) {
  const checks = checkCounts(pull.checks);
  if (checks.total === 0) return null;
  if (checks.failed > 0) {
    return <>
      <Chip icon={<X size={12} aria-hidden="true" />} tone="danger" title={`${checks.failed} of ${checks.total} checks failed`}><span className="assistant-bad">{checks.failed} failing</span></Chip>
      {checks.passed > 0 && <Chip icon={<Check size={12} aria-hidden="true" />} tone="success" title={`${checks.passed} of ${checks.total} checks passed`}>{checks.passed}/{checks.total}</Chip>}
    </>;
  }
  if (checks.running > 0) {
    return <Chip icon={<LoaderCircle size={12} aria-hidden="true" />} tone="accent" title={`${checks.total - checks.running} of ${checks.total} checks finished, all passing so far`}>
      {checks.total - checks.running}/{checks.total} running
    </Chip>;
  }
  return <Chip icon={<Check size={12} aria-hidden="true" />} tone="success" title={label ? 'CI on the PR head' : `All ${checks.total} checks passed`}>
    {label ? `checks ${checks.passed}/${checks.total}` : `${checks.passed}/${checks.total}`}
  </Chip>;
}

function ApprovalsChip({ pull }: { pull: DigestPull }) {
  if (pull.approvers.length === 0) return null;
  return <Chip icon={<Check size={12} aria-hidden="true" />} tone="success" title={`Approved by ${pull.approvers.map(login => `@${login}`).join(', ')}`}>
    {plural(pull.approvers.length, 'approval')}
  </Chip>;
}

function LinesChip({ pull }: { pull: DigestPull }) {
  if (pull.additions === 0 && pull.deletions === 0) return null;
  return <span className="assistant-lines" title={`${plural(pull.files, 'file')} · ${pull.additions} added · ${pull.deletions} deleted`}>
    <span className="is-added">+{pull.additions}</span><span className="is-deleted">−{pull.deletions}</span>
  </span>;
}

/** What the review read, ran and found, as chips; on the user's own pull request also its checks and approvals. */
function ReviewChips({ review, pull, listed = false }: {
  review: DigestReview;
  pull: DigestPull | null;
  /** Its findings show under it with their severity, so only what was read and run does. */
  listed?: boolean;
}) {
  const open = openFindings(review);
  const rated = severityCounts(open);
  // Nits and findings about the whole pull request carry no severity; they still count, so the chips add up to the headline.
  const other = open.length - rated.reduce((sum, entry) => sum + entry.count, 0);
  return <>
    {!listed && rated.map(({ severity, count }) => <Chip key={severity} icon={<span className={`assistant-sev-dot is-${severity}`} />}
      title={`${count} open ${severity}-severity ${count === 1 ? 'finding' : 'findings'}`}>{count} {severity}</Chip>)}
    {!listed && other > 0 && <Chip icon={<span className="assistant-sev-dot is-none" />} title={`${other} open ${other === 1 ? 'finding' : 'findings'} with no severity, such as nits`}>
      {rated.length === 0 ? plural(other, 'finding') : `${other} other`}
    </Chip>}
    <FilesChip review={review} />
    <CommandChips commands={review.commands} />
    {pull?.mine === true && <><ChecksChip pull={pull} label /><ApprovalsChip pull={pull} /></>}
  </>;
}

/** The review's verdict in one sentence. */
function reviewVerdict(review: DigestReview, yours: boolean, merge: boolean): string {
  if (headMoved(review)) return 'New commits came after this review, so what it found may no longer apply.';
  const open = openFindings(review);
  if (open.length > 0) return `${plural(open.length, 'finding')}${yours ? ' on your PR' : ''}. ${sentence(open[0].title)}`;
  // Findings posted, dismissed or fixed since are no longer open, which is not the same as none found.
  if (review.handled > 0) return `${plural(review.handled, 'finding')} handled, none left open.${merge ? ' Your PR is ready to merge.' : ''}`;
  const read = review.complete ? review.filesChanged : review.filesRead;
  const found = read === 0 ? 'No problems found.' : review.complete ? `No problems found in ${plural(read, 'file')}.` : `No problems found in the ${plural(read, 'file')} it read.`;
  return merge ? `${found} Your PR is ready to merge.` : found;
}

/** Keep the digest's evidence while the review's live findings drive the card. */
function currentReviewResult(digest: DigestReview, review: AgentReviewDto): DigestReview {
  const run = latestRun(review);
  const source = run?.state === 'ACCEPTED' ? run.worktreeTreeSha ?? run.headSha : digest.reviewedHead;
  const citedCommands = new Map(digest.findings.map(finding => [finding.id, finding]));
  // A review stopped since then keeps its findings in Changes, but they are no part of a finished result.
  const stopped = new Set(review.runs.filter(each => each.state === 'STOPPED').map(each => each.id));
  const findings = review.findings.filter(finding => finding.state === 'OPEN' && finding.validatedHeadSha === source && !stopped.has(finding.runId) && findingInResults(review, finding))
    .map((finding): DigestFinding => {
      const cited = citedCommands.get(finding.id);
      return { ...finding, severity: finding.severity?.toLowerCase() ?? null, line: finding.startLine, ran: cited?.revision === finding.revision ? cited.ran : null };
    });
  const rank = (finding: DigestFinding) => {
    const index = SEVERITIES.findIndex(severity => severity === finding.severity);
    return index < 0 ? SEVERITIES.length : index;
  };
  return { ...digest, reviewedHead: run?.state === 'ACCEPTED' ? run.headSha : digest.reviewedHead, currentHead: review.observedHeadSha ?? digest.currentHead,
    findings: findings.toSorted((left, right) => rank(left) - rank(right)),
    handled: review.findings.filter(finding => finding.state === 'RESOLVED' && finding.validatedHeadSha === source).length };
}

/** Sends every open finding to the task that wrote the pull request, one request each, as the review's own Request fix does. */
async function fixFindings(reviewId: string, findings: DigestFinding[]): Promise<string> {
  const review = await window.bridge.getAgentReview(reviewId);
  const taskId = review.sourceTaskId;
  if (taskId == null) throw new Error('No development task is associated with this review');
  const keys = new Map<string, string>();
  for (const wanted of findings) {
    const finding = review.findings.find(each => each.id === wanted.id);
    if (finding === undefined) continue;
    const message = findingFixPrompt(review, finding, FIX_WORDS);
    await requestTaskFix(window.bridge, keys, `${finding.id}:${finding.revision}:${message}`, taskId, review.workspaceId, message);
  }
  recordReviewAttentionAction(review, 'prompt');
  return taskId;
}

const FIX_WORDS = 'Fix this finding.';

/** What a finished task's one step does for the user, as its card on Home says it after the ask. */
const NEXT_STEPS: Partial<Record<ActionId, string>> = { 'mark-ready': 'Mark it ready, so reviewers see it.', merge: 'Merge it; it has what a merge needs.',
  'fix-ci': 'Its failing checks need a fix.', push: 'Push its branch; its commits are not pushed yet.', close: 'Close its pull request; it is still open.' };

/**
 * What a finished review asks on Home: how many comments it left, and how many are of the most severe kind when that is high or worse.
 */
export function commentsAsk(findings: DigestFinding[], number: number | undefined): string {
  const [top] = severityCounts(findings);
  const count = top?.count ?? 0;
  const severe = top === undefined || (top.severity !== 'critical' && top.severity !== 'high') ? ''
    : `; ${count === findings.length ? count === 1 ? 'it is' : 'all are' : count === 1 ? 'one is' : `${count} are`} ${top.severity}`;
  return `Reviewer left ${plural(findings.length, 'comment')}${number === undefined ? '' : ` on #${number}`}${severe}.`;
}

/** The note the user adds on Home's card, after the words the review's draft already holds. */
export const withNote = (body: string, note: string): string => body.trim() === '' ? note : `${body.trimEnd()}\n\n${note}`;

/**
 * A private review's result: the verdict, what the reviewer read and ran, and the most severe finding with its walkthrough folded away;
 * then the one click the state allows, such as Approve, Merge, Post the comments, or Fix them on the user's own pull request. On Home it
 * is a request: the review is the event its activity ends in, holding its private comments, and a note the user adds goes out as the
 * submitted review's words.
 */
function ReviewResultCard({ notice, lane, digest, host, children }: CardProps) {
  const [asking, setAsking] = useState<string[] | null>(null);
  const [reviewSheet, setReviewSheet] = useState<{ detail: PullRequestDetailDto; workspace: WorkspaceDto; workspaceId: string } | null>(null);
  const summary = digest?.review ?? null;
  const pull = digest?.pull ?? null;
  const scope = useHoldScope();
  const { viewer } = useAsk();
  const [note, setNote] = useKept(notice.id, 'note', '');
  const [full, setFull] = useFullReview(summary !== null && !headMoved(summary) && openFindings(summary).length > 0 ? notice.reviewId : null);
  const liveFindings = scope !== null;
  const review = useMemo(() => summary === null || full === null || !liveFindings ? summary : currentReviewResult(summary, full),
    [summary, full, liveFindings]);
  const recommended = recommend(notice, digest === undefined ? undefined : { ...digest, review });
  const workspaceId = full?.workspaceId ?? notice.workspaceId;
  const pullRef = full?.number == null ? pullOf(notice) : { repo: full.repo, number: full.number };
  const canOpenDraft = pullRef !== null && (pull === null || pull.state === 'open');
  const { draft: savedDraft, onChange: changePendingComments } = usePendingReviewComments(canOpenDraft ? pullRef : null, workspaceId);
  const shownReview = useMemo(() => reviewWithDraft(full, savedDraft), [full, savedDraft]);
  const draft = shownReview?.draft ?? savedDraft;
  const pending = pendingDraftCount(draft);
  const hasDraft = draft !== null && (pending > 0 || draft.body.trim() !== '' || draft.reviewPublication !== null
    || draft.items.some(item => item.publication?.state === 'RESERVED' || item.publication?.state === 'UNCERTAIN'));
  const manualComments = canOpenDraft && draft !== null && <PendingReviewCards items={draft.items} repository={draft.repo}
    number={draft.number} route={workspaceId} viewer={viewer} onChange={changePendingComments} />;
  const reviewDraft: CardAction = { id: 'draft', label: pending > 0 ? `Submit review (${pending})` : 'Submit review', icon: MessageSquare,
    run: async () => {
      if (pullRef === null) return;
      const bridge = routedPullRequestBridge(window.bridge, workspaceId);
      // The note goes into the draft's words, which the review sheet opens with; only its Submit posts them.
      const words = note.trim();
      if (words !== '') {
        const saved = await bridge.getReviewDraft(pullRef.repo, pullRef.number);
        await bridge.saveReviewDraft(pullRef.repo, pullRef.number, saved.version, withNote(saved.body, words), saved.event);
        setNote('');
      }
      const [detail, workspace] = await Promise.all([bridge.fetchPullRequestDetailByRef(pullRef.repo, pullRef.number), bridge.getWorkspace(workspaceId)]);
      setReviewSheet({ detail, workspace, workspaceId });
    } };
  const target = pullTarget(notice);
  // Only a result whose private discussion can open takes questions, from the card or from a finding.
  const askAbout = notice.report !== null && askable(notice.report) ? notice.report : null;
  const openReview: CardAction = { id: 'open-review', label: 'Open review', run: async () => host.openNotice(notice.id) };
  const openPull: CardAction = { id: 'open-pr', label: 'Open PR', run: async () => { if (target !== null) host.show(target); else host.openNotice(notice.id); } };
  const sheet = reviewSheet !== null && createPortal(
    <div className="assistant-review-overlay">
      <PullRequestWorkspaceProvider workspaceId={reviewSheet.workspaceId} server={reviewSheet.workspace.hostingServer} capabilities={reviewSheet.workspace.capabilities}>
        <ReviewDialog detail={reviewSheet.detail} pr={remotePullRequest(reviewSheet.detail, pull?.mine ? reviewSheet.detail.author ?? undefined : undefined)}
          review={shownReview?.workspaceId === reviewSheet.workspaceId && shownReview.number === reviewSheet.detail.number
            && shownReview.repo.toLowerCase() === reviewSheet.detail.repo.toLowerCase() ? shownReview : null}
          onReviewChange={setFull} onReviewSubmitted={() => {}} onClose={() => setReviewSheet(null)} />
      </PullRequestWorkspaceProvider>
    </div>, document.body);
  const number = pull?.number ?? pullOf(notice)?.number;
  const name = pullName(notice, pull);
  // On Home: what the review is about, as a pull request's card says it.
  const about = (ask: DecisionAsk, event: Pick<AgentRequest['event'], 'action' | 'body'>, needs?: string): AgentRequest => ({ mark: FileSearch, kind: 'Review',
    yours: pull?.mine === true, title: pull?.title ?? notice.pullRequestTitle ?? notice.title, open: { label: 'Open review', run: () => host.openNotice(notice.id) },
    facts: <NoticeFacts notice={notice} author={pull?.author} />, ask, needs, event: { icon: FileSearch, actor: 'Reviewer', at: notice.occurredAt, ...event } });
  // The note goes with Submit review wherever the card offers it.
  const noteField = (offered: (CardAction | null)[]) => liveFindings && offered.some(action => action?.id === 'draft')
    && <AnswerField value={note} label="Add a note to your review (optional)" placeholder="Add a note to your review (optional)" maxLength={4000}
      disabled={scope?.acting !== undefined} onChange={setNote} />;
  if (review === null) {
    const primary = hasDraft && canOpenDraft ? reviewDraft : null;
    return <CardRow strip={STRIPS[lane]} verdict={sentence(notice.message)} source={reviewSource(notice, pull, null)} agent={notice.laneId}
      request={about({ icon: FileSearch, tone: 'muted', text: sentence(notice.message) }, { action: 'finished a review', body: <><RuleReceipt notice={notice} />{manualComments}</> })}
      subject={<NoticeSubject notice={notice} />} state={<StatePill text="Result" tone="success" />} side={<Age at={notice.occurredAt} />}
      actions={<ActionBar primary={primary} secondary={[openReview]} more={target === null ? [] : [openPull]} onClear={() => clearCard(notice)} />}>
      {children}{!liveFindings && <><RuleReceipt notice={notice} />{manualComments}</>}{noteField([primary])}{sheet}
    </CardRow>;
  }
  const moved = headMoved(review);
  const open = openFindings(review);
  const own = review.fixTask !== null;
  const fix: CardAction = { id: 'fix', label: `Fix ${plural(open.length, liveFindings ? 'comment' : 'finding')}`, icon: Wrench, run: async () => {
    if (notice.reviewId === null) return;
    const taskId = await fixFindings(notice.reviewId, open);
    settleCard({ noticeId: notice.id, icon: Wrench, lead: `Fix requested · ${open.map(finding => finding.label).join(', ')}`, rest: `${name} · now in Running`,
      link: { label: 'Open task', open: () => host.show({ kind: 'TASK', id: taskId, workspaceId: notice.workspaceId, repo: null, number: null, connectionId: null, cloudId: null }) } });
  } };
  const primary = ((): CardAction | null => {
    switch (recommended) {
      case 'approve': return hasDraft ? reviewDraft
        : { id: 'approve', label: `Approve PR #${number}`, icon: CircleCheck, run: async () => {
          const pullRef = pullOf(notice);
          if (pullRef === null) return;
          const sent = await approvePull(pullRef.repo, pullRef.number, review.reviewedHead, notice.workspaceId);
          if (!sent) { if (target !== null) host.show(target); return; }
          settleCard({ noticeId: notice.id, icon: CircleCheck, tone: 'success', lead: 'Approved', rest: `${name} · at ${sha(review.reviewedHead)}`, link: viewOn(digest, host) });
        } };
      case 'merge': return mergeAction(notice, pull, name, digest, host);
      case 'post-findings': return reviewDraft;
      case 'fix-findings': return fix;
      case 'open-review': return openReview;
      case 're-review': return { id: 're-review', label: `Re-review PR #${number}`, icon: RotateCw, run: async () => {
        if (notice.reviewId === null) return;
        await window.bridge.updateAgentReview(notice.reviewId);
        settleCard({ noticeId: notice.id, icon: RotateCw, lead: 'Re-review started', rest: name, link: { label: 'Open review', open: () => host.openNotice(notice.id) } });
      } };
      default: return null;
    }
  })();
  const secondary = [open.length > 0 && !moved ? openReview : openPull, ...(hasDraft && canOpenDraft ? [reviewDraft] : [])]
    .filter(action => action.id !== primary?.id);
  // On Home the other ways forward follow the main one, Open review ends the row, and the pull request opens from ⋯.
  const ghosts = [...own && open.length > 0 && !moved ? [fix] : [], ...hasDraft && canOpenDraft ? [reviewDraft] : []].filter(action => action.id !== primary?.id);
  const away = primary?.id === 'open-review' ? openPull : openReview;
  const was = severityCounts(review.findings).map(({ severity, count }) => `${count} ${severity}`).join(' ');
  const outdated = <>
    <Chip icon={<TriangleAlert size={12} aria-hidden="true" />} tone="warn" title={`Reviewed ${sha(review.reviewedHead)} · now ${sha(review.currentHead)}`}>New commits</Chip>
    {was !== '' && <span className="assistant-dim">Was {was}</span>}
  </>;
  const comments = !moved && open.length > 0 && notice.reviewId !== null && (liveFindings && shownReview !== null
    ? <PrivateComments review={shownReview} findings={open} onReview={setFull} limit={SHOWN_COMMENTS} />
    : <Findings notice={notice} review={shownReview} onReview={setFull} findings={open} own={own} host={host}
      onAsk={askAbout === null ? undefined : suggestions => setAsking(suggestions)} />);
  const request = about(moved ? { icon: RotateCw, tone: 'needs', text: reviewVerdict(review, false, false) }
    : open.length > 0 ? { icon: FileSearch, tone: 'needs', text: commentsAsk(open, number) }
      : { icon: CircleCheck, tone: recommended === null ? 'muted' : 'good', text: reviewVerdict(review, own || pull?.mine === true, recommended === 'merge') },
  { action: moved ? 'reviewed an earlier commit' : open.length > 0 && scope?.small === undefined ? `reviewed it, ${plural(open.length, 'comment')} only you can see` : 'finished a review',
    body: <>
      {moved ? <div className="assistant-evidence">{outdated}</div> : open.length === 0 && <div className="assistant-evidence"><ReviewChips review={review} pull={pull} /></div>}
      {comments}{manualComments}<RuleReceipt notice={notice} />
    </> },
  moved || open.length === 0 ? undefined : `Submit ${open.length === 1 ? 'it' : 'them'} as your review${own ? `, or have ${open.length === 1 ? 'it' : 'them'} fixed first` : ''}.`);
  return (
    <CardRow strip={STRIPS[lane]} request={request}
      verdict={reviewVerdict(review, own || pull?.mine === true, recommended === 'merge')}
      source={reviewSource(notice, pull, review)} agent={notice.laneId} subject={<NoticeSubject notice={notice} />}
      state={moved ? <StatePill text="Out of date" /> : <ResultPill lane={lane} recommended={recommended} />} side={<Age at={notice.occurredAt} />}
      evidence={moved ? outdated : <ReviewChips review={review} pull={pull} listed={liveFindings && shownReview !== null && open.length > 0} />}
      actions={<ActionBar primary={primary} secondary={liveFindings ? [...ghosts, away] : secondary} more={target === null || away === openPull ? [] : [openPull]} asking={asking !== null}
        onClear={() => clearCard(notice)}
        onAsk={askAbout === null || liveFindings ? undefined : () => setAsking(current => current === null ? askSuggestions(digest) : null)} />}>
      {children}
      {!liveFindings && <><RuleReceipt notice={notice} />{comments}{manualComments}</>}
      {noteField([primary, ...ghosts])}
      {sheet}
      {asking !== null && askAbout !== null && <ResultDiscussion report={askAbout} suggestions={asking} scope="Ask about this review"
        placeholder={open.length > 0 ? `Ask about ${open.map(finding => finding.label).join(', ')} or the diff` : 'Ask about this review or the diff'} onClose={() => setAsking(null)} />}
    </CardRow>
  );
}

/** As many of a finished review's comments as its card on Home shows before the user asks for the rest. */
const SHOWN_COMMENTS = 2;

function reviewSource(notice: AppNotice, pull: DigestPull | null, review: DigestReview | null): string {
  const whose = review?.fixTask != null ? 'your task' : pull?.mine === true ? 'your PR' : pull !== null ? `@${pull.author}` : null;
  return [pullName(notice, pull), notice.repository, whose, laneWord(notice.laneId) === null ? 'Review' : `${laneLabel(notice.laneId)} review`]
    .filter(part => part !== null).join(' · ');
}

function mergeAction(notice: AppNotice, pull: DigestPull | null, name: string, digest: ResultDigest | undefined, host: CardHost): CardAction | null {
  const pullRef = pullOf(notice);
  if (pull === null || pullRef === null) return null;
  const into = pull.base ?? 'its base branch';
  return { id: 'merge', label: `Merge PR #${pull.number}`, icon: GitMerge, confirm: `Merge PR #${pull.number} into ${into}? This can’t be undone.`, run: async () => {
    await mergePull(pullRef.repo, pullRef.number, pull.head, notice.workspaceId);
    settleCard({ noticeId: notice.id, icon: GitMerge, tone: 'purple', lead: 'Merged', rest: `${name} into ${into}`, link: viewOn(digest, host) });
  } };
}

/** The open findings once the review is read in full: the most severe as a box, the rest one line each until opened. */
function Findings({ notice, review, onReview, findings, own, host, onAsk }: {
  notice: AppNotice; review: AgentReviewDto | null; onReview: (review: AgentReviewDto) => void;
  findings: DigestFinding[]; own: boolean; host: CardHost; onAsk?: (suggestions: string[]) => void;
}) {
  const body = { notice, findings, own, host, onAsk };
  return review === null ? <FindingList {...body} review={null} actions={null} /> : <ActingFindings {...body} review={review} onReview={onReview} />;
}

/** Without `onAsk`, the review cannot be asked about, so its findings offer no Ask. */
type FindingListProps = { notice: AppNotice; findings: DigestFinding[]; own: boolean; host: CardHost; onAsk?: (suggestions: string[]) => void };

/** The review page's own finding actions, so the Assistant cannot drift from them. */
function ActingFindings({ review, onReview, ...props }: FindingListProps & { review: AgentReviewDto; onReview: (review: AgentReviewDto) => void }) {
  const { actions, error } = useFindingActions({ review, onReviewChange: onReview, onNavigate: () => props.host.openNotice(props.notice.id) });
  return <>
    <FindingList {...props} review={review} actions={actions} />
    {error !== null && <div className="assistant-card__fail" role="alert">{error}</div>}
  </>;
}

type Handled = { lead: string; undo?: () => Promise<void> };

function FindingList({ notice, findings, own, host, onAsk, review, actions }: FindingListProps & {
  review: AgentReviewDto | null; actions: ReturnType<typeof useFindingActions>['actions'] | null;
}) {
  const [opened, setOpened] = useState<string | null>(findings[0]?.id ?? null);
  const [all, setAll] = useState(false);
  const [handled, setHandled] = useState<ReadonlyMap<string, Handled>>(new Map());
  const full = (id: string): ReviewFindingDto | undefined => review?.findings.find(finding => finding.id === id);
  const handle = (id: string, value: Handled | null) => setHandled(current => {
    const next = new Map(current);
    if (value === null) next.delete(id);
    else next.set(id, value);
    return next;
  });
  const act = (finding: DigestFinding): FindingAct[] => {
    const dto = full(finding.id);
    if (review === null || actions === null || dto === undefined) return [];
    const publication = findingPublication(review, dto);
    const ask = onAsk === undefined ? [] : [{ id: 'ask', label: 'Ask', icon: MessageCircleQuestion, run: async () => onAsk([finding.severity === null ? `Why does ${finding.label} matter?`
      : `Why is ${finding.label} ${finding.severity}?`, `How would I fix ${finding.label}?`]) }];
    const dismiss = { id: 'dismiss', label: 'Dismiss', icon: EyeOff, run: async () => {
      await actions.onResolve(dto, 'Dismissed from the Assistant', false);
      handle(finding.id, { lead: `Resolved ${finding.label} privately`, undo: async () => {
        if (notice.reviewId === null) return;
        const current = (await window.bridge.getAgentReview(notice.reviewId)).findings.find(each => each.id === finding.id);
        if (current !== undefined) await actions.onReopen(current);
        handle(finding.id, null);
      } });
    } };
    const main: FindingAct[] = own && actions.onRequestFix !== undefined
      ? [{ id: 'fix', label: 'Request fix', icon: Wrench, run: async () => { await actions.onRequestFix?.(dto, FIX_WORDS); handle(finding.id, { lead: `Fix requested · ${finding.label}` }); } }]
      : dto.path !== null && publication.kind === 'publishable' ? [{ id: 'post', label: 'Post as comment', icon: MessageSquare, edit: findingReviewText(dto), run: async (text: string) => {
        await actions.onPostNow(dto, text);
        handle(finding.id, { lead: `Posted ${finding.label}` });
      } }] : [];
    if (publication.kind === 'publishable') main.push({ id: 'add', label: 'Add to my review', icon: MessageSquare, run: async () => actions.onAddToReview(dto) });
    else if (publication.kind === 'draft' || publication.kind === 'inReviewText') {
      main.push({ id: 'remove', label: 'In my review', icon: Check, run: async () => actions.onRemoveFromReview(dto) });
    }
    return [...main, ...ask, dismiss];
  };
  // Three at most until asked, the most severe first; the one the user opened stays in view.
  const shown = all ? findings : findings.filter((finding, index) => index < SHOWN_FINDINGS || finding.id === opened);
  const hidden = findings.length - shown.length;
  return <div className="assistant-findings">
    {shown.map(finding => {
      const done = handled.get(finding.id);
      if (done !== undefined) {
        return <div key={finding.id} className="assistant-finding-done">
          <CircleCheck size={14} aria-hidden="true" /><span>{done.lead}</span>
          {done.undo !== undefined && <button type="button" className="assistant-text-button" onClick={() => void done.undo?.()}>Undo</button>}
        </div>;
      }
      return finding.id === opened
        ? <FindingBox key={finding.id} finding={finding} full={full(finding.id)} acts={act(finding)} onOpenAt={() => host.openNotice(notice.id)} repository={notice.repository}
          workspaceId={notice.workspaceId} />
        : <button key={finding.id} type="button" className="assistant-finding-row" onClick={() => setOpened(finding.id)}>
          <ChevronRight size={12} aria-hidden="true" /><SeverityPill severity={finding.severity} /><span className="assistant-mono is-dim">{finding.label}</span>
          <span className="assistant-finding-row__title" title={finding.title}>{finding.title}</span>
          {findingPlace(finding) !== null && <span className="assistant-mono assistant-finding-row__place" title={findingPlace(finding)?.full}>{findingPlace(finding)?.short}</span>}
        </button>;
    })}
    {(hidden > 0 || all && findings.length > SHOWN_FINDINGS) && <button type="button" className="assistant-more" aria-expanded={all} onClick={() => setAll(value => !value)}>
      {all ? <ChevronUp size={14} aria-hidden="true" /> : <ChevronDown size={14} aria-hidden="true" />}
      {all ? 'Show fewer findings' : `Show ${plural(hidden, 'more finding')}`}
    </button>}
  </div>;
}

/** As many findings as a card shows before the user asks for the rest. */
const SHOWN_FINDINGS = 3;

/** With `edit`, the act first opens a box holding that text, and runs with what the user leaves there. */
type FindingAct = { id: string; label: string; icon: LucideIcon; edit?: string; run: (text: string) => Promise<void> };

/** One finding: severity, id, title and where it is, its explanation, the walkthrough folded away, and what to do with it. */
function FindingBox({ finding, full, acts, onOpenAt, repository, workspaceId }: {
  finding: DigestFinding; full: ReviewFindingDto | undefined; acts: FindingAct[]; onOpenAt: () => void; repository: string; workspaceId: string;
}) {
  const [walkthrough, setWalkthrough] = useState(false);
  const { busy, error, setError, run: perform } = useAsyncAction();
  const [editing, setEditing] = useState<{ act: FindingAct; text: string } | null>(null);
  const run = (act: FindingAct) => {
    if (act.edit !== undefined) { setError(null); setEditing({ act, text: act.edit }); return; }
    void perform(() => act.run(''));
  };
  // The box stays open with the user's words when sending fails.
  const send = async (act: FindingAct, text: string) => {
    setError(null);
    try { await act.run(text.trim()); setEditing(null); }
    catch (cause) { setError(errorMessage(cause)); }
  };
  const where = findingPlace(finding);
  // Two sentences at most; the whole explanation stays in the review, and in the tooltip.
  const said = sentences(finding.body, 2);
  return <div className="assistant-finding">
    <div className="assistant-finding__head">
      <SeverityPill severity={finding.severity} />
      <span className="assistant-mono is-dim">{finding.label}</span>
      <span className="assistant-finding__title">{finding.title}</span>
      {where !== null && <button type="button" className="assistant-path" title={`Open ${where.full}`} onClick={onOpenAt}>{where.short}</button>}
    </div>
    <div className="assistant-finding__body" title={said === finding.body.replace(/\s+/g, ' ').trim() ? undefined : finding.body}>{renderMarkdown(said, repository)}</div>
    {full?.walkthrough != null && full.walkthrough !== '' && <>
      <button type="button" className="assistant-fold-toggle" aria-expanded={walkthrough} onClick={() => setWalkthrough(value => !value)}>
        {walkthrough ? <ChevronDown size={12} aria-hidden="true" /> : <ChevronRight size={12} aria-hidden="true" />}Walkthrough
      </button>
      {walkthrough && <>
        <Walkthrough markdown={full.walkthrough} repository={repository} />
        <div className="assistant-ran" title={finding.ran === null ? 'The finding cites no command the reviewer ran' : `The finding cites a command the reviewer ran: ${finding.ran}`}>
          <FlaskConical size={12} aria-hidden="true" />{finding.ran === null ? 'Traced from source' : 'Ran it'}
        </div>
      </>}
    </>}
    {editing !== null
      ? <ReviewComposer repository={repository} workspaceId={workspaceId} value={editing.text} autoFocus primaryLabel="Post now"
        placeholder="Comment text (edits here never change the finding)" ariaLabel="Outgoing comment text"
        outgoing={where === null ? 'Posts a comment on the pull request' : `Posts a review comment on ${where.short}`}
        onChange={text => setEditing({ ...editing, text })} onSubmit={() => send(editing.act, editing.text)} onCancel={() => setEditing(null)} />
      : acts.length > 0 && <div className="assistant-finding__actions">
        {acts.map(act => <Button variant="outline" size="sm" key={act.id} type="button" className="assistant-button is-small" disabled={busy} onClick={() => run(act)}><act.icon size={12} aria-hidden="true" />{act.label}</Button>)}
      </div>}
    {error !== null && <div className="assistant-card__fail" role="alert">{error}</div>}
  </div>;
}

/**
 * A development task's result: the agent's own outcome, shortened, with the whole report on expand; its pull request as chips; then the
 * one click the state recommends, such as Mark ready, Merge, Let Shifting fix CI or push it.
 */
function TaskResultCard({ notice, lane, digest, host, children }: CardProps) {
  const scope = useHoldScope();
  const home = scope !== null;
  const small = scope?.small !== undefined;
  const [next, setNext] = useKept(notice.id, 'next', '');
  const quote = scope?.ask?.quote;
  const send = (text: string, key: string) => sendToTask(notice.taskId, withAlso(text, scope?.merged?.also), key);
  const [replying, setReplying] = useState(false);
  const pull = digest?.pull ?? null;
  const recommended = recommend(notice, digest);
  const commits = useTaskCommits(notice, recommended === 'push');
  const picking = useAsyncAction();
  // The Assistant's read says what the turn delivered; without it, the agent's own report, or the notice's words, stand in.
  const read = notice.report?.assessment ?? null;
  const report = digest?.report ?? (notice.message === '' ? null : notice.message);
  const verdict = read !== null ? firstSentence(read) : report === null ? 'The task finished.' : firstSentence(report);
  const name = pullName(notice, pull);
  const target = pullTarget(notice);
  const openTask: CardAction = { id: 'open-task', label: 'Open task', run: async () => host.openNotice(notice.id) };
  const openPull: CardAction = { id: 'open-pr', label: 'Open PR', run: async () => { if (target !== null) host.show(target); } };
  const openChecks: CardAction = { ...openPull, id: 'open-checks', label: 'Open checks' };
  const continueWork: CardAction = { id: 'continue', label: 'Continue this work', icon: MessageSquareReply, run: async () => setReplying(value => !value) };
  const words = (text: string, lead: string) => async () => {
    await send(text, crypto.randomUUID());
    settleCard({ noticeId: notice.id, icon: lead === 'Fixing CI' ? Wrench : MessageSquareReply, lead, rest: `${notice.title} · now in Running`, link: { label: 'Open task', open: () => host.openNotice(notice.id) } });
  };
  const failing = pull === null ? [] : pull.checks.filter(check => check.state === 'failing' || check.state === 'cancelled');
  const primary = ((): CardAction | null => {
    switch (recommended) {
      case 'mark-ready': return { id: 'ready', label: `Mark PR #${pull?.number} ready`, icon: GitPullRequestArrow, run: async () => {
        const pullRef = pullOf(notice);
        if (pullRef === null) return;
        await window.bridge.markPrReadyForReview(pullRef.repo, pullRef.number, notice.workspaceId);
        settleCard({ noticeId: notice.id, icon: GitPullRequestArrow, lead: 'Marked ready', rest: name, link: { label: 'Open PR', open: () => { if (target !== null) host.show(target); } } });
      } };
      case 'merge': return mergeAction(notice, pull, name, digest, host);
      case 'fix-ci': return { id: 'fix-ci', label: 'Let Shifting fix CI', icon: Wrench, run: words(
        `Checks are failing on PR #${pull?.number}: ${failing.map(check => check.url === null ? check.name : `${check.name} (${check.url})`).join(', ')}. Read their logs and fix them.`,
        'Fixing CI') };
      case 'push':
      case 'close': {
        const offer = OFFERED[recommended === 'push' ? 'PUSH' : 'CLOSE'];
        return { id: recommended, label: offer.label, icon: offer.icon, run: async () => {
          await send(offer.words, crypto.randomUUID());
          settleCard({ noticeId: notice.id, icon: offer.icon, lead: recommended === 'push' ? `Asked to push ${notice.branch ?? 'its branch'}` : 'Asked to close the pull request',
            rest: notice.title, link: { label: 'Open task', open: () => host.openNotice(notice.id) } });
        } };
      }
      default: return null;
    }
  })();
  // An ended task takes no new turn, so its result opens the task instead of continuing it.
  const ended = taskEnded(notice);
  const secondary = recommended === 'merge' ? [openPull, ended ? openTask : continueWork] : recommended === 'fix-ci' ? [openChecks, continueWork] : ended ? [openTask]
    : [continueWork, openTask];
  // On Home a result with no step of its own goes on with the work, or opens its pull request once the task ended; Open task ends the row.
  // A small card has the box for more work in it, and the words in it are what its button sends.
  const more: CardAction | null = next.trim() === '' ? null : { id: 'send', label: 'Send', icon: MessageSquareReply, run: words(next.trim(), 'Sent your words') };
  const main = small ? more ?? primary : primary ?? (!ended ? continueWork : pull !== null ? openPull : null);
  // One the user only asked to hear of asks nothing, so reading it is enough.
  const told = home && !small && toldFinish(notice);
  const gotIt: CardAction = { id: 'read', label: 'Got it', icon: Check, run: async () => clearCard(notice) };
  const stopTelling: CardAction = { id: 'stop-telling', label: 'Stop telling me', icon: BellOff, run: async () => {
    await window.bridge.tellTask(notice.taskId, false);
    clearCard(notice);
  } };
  const facts = pull !== null ? <>
    <Chip icon={pull.draft ? <GitPullRequestDraft size={12} aria-hidden="true" /> : <GitPullRequest size={12} aria-hidden="true" />} title={pull.draft ? 'Draft pull request' : 'Ready for review'}>
      {pull.draft ? 'Draft' : 'Ready'}
    </Chip>
    <ChecksChip pull={pull} />
    <ApprovalsChip pull={pull} />
    <LinesChip pull={pull} />
  </> : recommended === 'push' ? <Chip icon={<GitCommitHorizontal size={12} aria-hidden="true" />} title={`Committed on ${notice.branch ?? 'its branch'}, not pushed yet`}>
    {commits !== null && commits > 0 ? `${plural(commits, 'commit')} not pushed` : 'Not pushed'}
  </Chip> : undefined;
  const delivered = <Delivered changed={facts} checked={notice.report?.checked ?? []} notChecked={notice.report?.notChecked ?? []} onAsk={quote} />;
  const who = useAgentName(notice);
  const Mark = recommended === 'fix-ci' ? CircleX : recommended === 'merge' ? GitMerge : small ? CircleCheck : told ? Bell : PackageCheck;
  const request: AgentRequest = { mark: ListChecks, kind: 'Task', title: notice.title, open: { label: 'Open task', run: () => host.openNotice(notice.id) },
    facts: <TaskFacts notice={notice} who={who} when={`finished ${ago(notice.occurredAt)}`} />,
    ask: recommended === 'fix-ci' && pull !== null ? { icon: CircleX, tone: 'bad', text: `${plural(failing.length, 'check')} failed on #${pull.number}.` }
      : { icon: Mark, tone: recommended === null && !small ? 'muted' : 'good', text: verdict },
    needs: recommended !== null ? NEXT_STEPS[recommended] : told ? notice.deliveryReason : undefined,
    event: { icon: Mark, actor: who, action: 'finished', at: notice.occurredAt, body: <>
      <FailedChecks checks={failing.map(check => check.name)} onAsk={quote} onLog={check => {
        const url = failing.find(each => each.name === check)?.url ?? null;
        if (url !== null) host.openUrl(url);
        else if (target !== null) host.show(target);
      }} />
      {recommended === 'merge' && pull !== null && <MergeFacts facts={mergeFacts(pull)} />}
      {!small && delivered}
      {report !== null && report.trim() !== verdict && small && <ContextDrawer label="Its answer" text={report} headline={verdict} repository={notice.repository} />}
      {report !== null && report.trim() !== verdict && !small && <TimelineQuote more="Show the whole message">{renderMarkdown(report, notice.repository)}</TimelineQuote>}
      <RuleReceipt notice={notice} />
    </> } };
  return (
    <CardRow strip={STRIPS[lane]} verdict={verdict} request={request}
      source={taskSource(notice, pull === null ? notice.branch === undefined ? null : `branch ${notice.branch}` : `PR #${pull.number}`)} agent={notice.laneId}
      subject={<NoticeSubject notice={notice} />} state={<ResultPill lane={lane} recommended={recommended} />} side={<Age at={notice.occurredAt} />}
      evidence={facts}
      actions={told && recommended === null ? <ActionBar primary={gotIt} secondary={[stopTelling, openTask]} more={pull === null ? [] : [openPull]} />
        : home
        ? <ActionBar primary={main} secondary={[...!ended && !small && main !== continueWork ? [continueWork] : [], openTask]}
          more={[...pull === null || main?.id === 'open-pr' ? [] : [recommended === 'fix-ci' ? openChecks : openPull], ...told ? [stopTelling] : []]} onClear={() => clearCard(notice)} />
        : <ActionBar primary={primary} secondary={secondary} onClear={() => clearCard(notice)} />}>
      {!home && report !== null && report.trim() !== verdict && <ContextDrawer label="Report" text={report} headline={verdict} repository={notice.repository} />}
      {children}
      {!home && <RuleReceipt notice={notice} />}
      <Options options={notice.report?.options ?? []} label="Next steps" busy={picking.busy}
        onPick={(option, index) => void picking.run(async () => {
          await send(option, `${notice.id}:next:${index}`);
          settleCard({ noticeId: notice.id, icon: MessageSquareReply, lead: `Sent “${firstSentence(option, 60)}”`, rest: notice.title,
            link: { label: 'Open task', open: () => host.openNotice(notice.id) } });
        })} />
      {picking.error !== null && <p className="assistant-card__fail" role="alert">{picking.error}</p>}
      {!home && failing.length > 0 && <div className="assistant-checks">
        {failing.map(check => <button key={check.name} type="button" className="assistant-check" title="Open this check"
          onClick={() => check.url === null ? target !== null && host.show(target) : host.openUrl(check.url)}><X size={12} aria-hidden="true" />{check.name}</button>)}
      </div>}
      {small && !ended && <AnswerField value={next} label={`What should ${who} do next?`} placeholder="Ask for the next change" maxLength={4000} onChange={setNext}
        onEnter={() => { if (more !== null) scope.hold(heldWords(more), more.run); }} />}
      {replying && <ReplyBox onCancel={() => setReplying(false)}
        onSend={async (text, key) => {
          const { queued } = await send(text, key);
          settleCard({ noticeId: notice.id, icon: MessageSquareReply, lead: queued ? 'Queued your words' : 'Sent your words', rest: notice.title,
            link: { label: 'Open task', open: () => host.openNotice(notice.id) } });
        }} />}
    </CardRow>
  );
}

/** Failed work: what failed, in the failure's own words, and the way forward; a failed task takes no new turns, so it has no Retry. */
function FailureCard({ notice, lane, host, children }: CardProps) {
  const scope = useHoldScope();
  const review = notice.reviewId !== null;
  const ended = taskEnded(notice);
  const rule = notice.taskId.startsWith('rule:');
  const target = pullTarget(notice);
  const verdict = review ? 'The review didn’t finish.' : rule ? sentence(notice.message) : ended ? 'The task failed and has ended.' : 'The last turn failed. The task is still open.';
  const openTask: CardAction = { id: 'open', label: review ? 'Open review' : 'Open task', run: async () => host.openNotice(notice.id) };
  const primary: CardAction | null = rule ? null : review ? { id: 're-review', label: `Re-review PR #${pullOf(notice)?.number ?? ''}`.trim(), icon: RotateCw, run: async () => {
    if (notice.reviewId === null) return;
    await window.bridge.resumeAgentReview(notice.reviewId);
    settleCard({ noticeId: notice.id, icon: RotateCw, lead: 'Re-review started', rest: pullName(notice, null), link: { label: 'Open review', open: () => host.openNotice(notice.id) } });
  } } : ended ? openTask : { id: 'retry', label: 'Retry', icon: RotateCw, run: async () => {
    await sendToTask(notice.taskId, withAlso('Try again.', scope?.merged?.also), crypto.randomUUID());
    settleCard({ noticeId: notice.id, icon: RotateCw, lead: 'Retried', rest: `${notice.title} · now in Running`, link: { label: 'Open task', open: () => host.openNotice(notice.id) } });
  } };
  const secondary = rule ? [{ id: 'open-pr', label: 'Open PR', run: async () => { if (target !== null) host.show(target); } }] : primary?.id === 'open' ? [] : [openTask];
  const home = scope !== null;
  // A small card's first line already says who stopped.
  const small = scope?.small !== undefined;
  const name = useAgentName(notice);
  const who = review ? 'Reviewer' : name;
  // The Assistant's read says why it stopped; without one, how it stopped does.
  const why = firstSentence(notice.report?.assessment ?? '') || (review ? 'the review didn’t finish.' : ended ? 'the task failed and has ended.' : 'the last turn failed.');
  const error = !rule && notice.message !== '' && <div className="request-alert" role="alert"><CircleX size={16} aria-hidden="true" /><span>{notice.message}</span></div>;
  const request: AgentRequest = { mark: review ? FileSearch : ListChecks, kind: review ? 'Review' : 'Task', title: review ? notice.pullRequestTitle ?? notice.title : notice.title,
    open: { label: review ? 'Open review' : 'Open task', run: () => host.openNotice(notice.id) },
    facts: <TaskFacts notice={notice} who={who} when={`stopped ${ago(notice.occurredAt)}`} />,
    ask: { icon: TriangleAlert, tone: 'bad', text: rule ? verdict : small ? sentence(why.charAt(0).toUpperCase() + why.slice(1)) : `${who} stopped${scope?.merged?.fixing == null ? '' : ` while working on ${scope.merged.fixing}`}: ${/^[A-Z][a-z]/.test(why) ? why.charAt(0).toLowerCase() + why.slice(1) : why}` },
    needs: rule ? undefined : review ? 'Start a re-review, or open the review.' : ended ? 'Open the task to see why; it takes no new turns.' : 'Retry it, or open the task to see why.',
    event: { icon: TriangleAlert, actor: rule ? undefined : who, action: rule ? 'Your rule stopped' : 'stopped', at: notice.occurredAt, body: <>{error}<RuleReceipt notice={notice} /></> } };
  return (
    <CardRow strip={lane === 'next' ? 'failed' : STRIPS[lane]} verdict={verdict} request={request}
      source={review ? reviewSource(notice, null, null) : taskSource(notice)} agent={notice.laneId} subject={<NoticeSubject notice={notice} />}
      state={<StatePill text="Failed" tone="danger" />} side={<Age at={notice.occurredAt} />}
      actions={<ActionBar primary={primary} secondary={secondary} onClear={() => clearCard(notice)} />}>
      {children}
      {!home && !rule && notice.message !== '' && <EvidenceLine icon={Terminal}>{notice.message}</EvidenceLine>}
      {!home && <RuleReceipt notice={notice} />}
    </CardRow>
  );
}

const OUTCOMES: Record<string, string> = {
  STARTING: 'Starting the work', STARTED: 'Started the work', WAITING: 'Waits for its checks or an approval', QUEUED: 'In the merge queue', MERGED: 'Merged it',
  RESULT_READY: 'Finished; the result is ready', FAILED: 'Failed', CANCELLED: 'Stopped before it acted', UNKNOWN: 'May have acted before Shifting stopped; check the pull request',
};

/** What a rule did with one run, from its record: what happened, at which level, its work, and what the user did with it. */
export function ruleRunHistory(run: AgentRuleRunDto, name: string): RuleHistory {
  const level = run.authorization !== null ? 'Act' : run.suggestion ? 'Suggest' : 'Watch';
  // A watched run's reason says why a rule that starts work only watched, so it is the run's why rather than something it did.
  const did = run.skipped !== null && level !== 'Watch' ? `Skipped: ${run.skipped}` : run.outcome === null ? null : OUTCOMES[run.outcome] ?? run.outcome.toLowerCase();
  // An action the user authorized has nothing of theirs to judge; a suggestion and a watched run do.
  const answer = level === 'Act' ? null : run.verdict === 'AGREED' ? 'You agreed' : run.verdict === 'EDITED' ? 'You changed it first'
    : run.verdict === 'DISAGREED' ? run.suggestion ? 'You did not take it' : 'You did not, in time' : 'Waiting for you';
  return { rule: name, level, steps: [
    { label: 'What happened', text: `${run.subject} · ${run.title} · ${shortDate(run.occurredAt)}` },
    { label: 'Why', text: level === 'Act' ? 'You activated it, so it acts without asking'
      : level === 'Suggest' ? 'It prepares the work for you to check' : run.skipped ?? 'It only records what it would have done' },
    ...did === null ? [] : [{ label: 'What it did' as const, text: did }],
    ...answer === null ? [] : [{ label: 'Your answer' as const, text: answer }],
  ] };
}

/** A rule's finished work, asked about in place of its task's result: Open and Dismiss both count toward the rule's record. */
function RuleResultCard({ notice, lane, digest, host, children }: CardProps) {
  // The rule's id holds no colon; the run's key, which follows it, can.
  const rest = notice.id.slice(RULE_RESULT_NOTICE.length);
  const rule = rest.slice(0, rest.indexOf(':'));
  const key = rest.slice(rest.indexOf(':') + 1);
  const name = notice.message.split(' · ')[0];
  const review = digest?.review ?? null;
  const pull = digest?.pull ?? null;
  const verdict = review === null ? sentence(notice.message) : reviewVerdict(review, false, false);
  const home = useHoldScope() !== null;
  const Mark = review === null ? PackageCheck : FileSearch;
  return (
    <CardRow strip={STRIPS[lane]} verdict={verdict}
      request={{ mark: Mark, kind: review === null ? 'Task' : 'Review', title: pull?.title ?? notice.pullRequestTitle ?? notice.title,
        open: { label: 'Open', run: () => host.openNotice(notice.id) }, facts: <NoticeFacts notice={notice} author={pull?.author} />,
        ask: { icon: Mark, tone: 'needs', text: verdict },
        event: { icon: Mark, action: `Your rule ${name} finished its work`, at: notice.occurredAt,
          body: review !== null && <div className="assistant-evidence"><ReviewChips review={review} pull={null} /></div> } }}
      source={[pullName(notice, pull), notice.repository, ...notice.ruleRun == null ? [`rule ${name}`] : []].join(' · ')}
      rule={notice.ruleRun == null ? undefined : ruleRunHistory(notice.ruleRun, name)} subject={<NoticeSubject notice={notice} />} state={<StatePill text={noticeLabel(notice)} />}
      side={<Age at={notice.occurredAt} />}
      evidence={review === null || home ? undefined : <ReviewChips review={review} pull={null} />}
      actions={<ActionBar secondary={[{ id: 'open', label: 'Open', run: async () => host.openNotice(notice.id) },
        { id: 'dismiss', label: 'Dismiss', run: async () => { await window.bridge.dismissAgentRuleRun(rule, key); await window.bridge.removeAppNotice(notice.id); } }]} />}>
      {children}
    </CardRow>
  );
}

/** A rule's own action on a pull request, such as waiting in the merge queue or failing, with what the rule allowed. */
function RuleActionCard({ notice, lane, host, children }: CardProps) {
  const run = notice.ruleRun;
  const target = pullTarget(notice);
  const failed = notice.kind === 'FAILURE';
  const home = useHoldScope() !== null;
  const Mark = failed ? CircleX : run?.outcome === 'QUEUED' ? GitMerge : PackageCheck;
  return (
    <CardRow strip={failed ? 'failed' : STRIPS[lane]} verdict={sentence(notice.message)}
      request={{ mark: GitPullRequest, kind: 'Pull request', title: heading(notice), facts: <NoticeFacts notice={notice} />,
        ask: { icon: Mark, tone: failed ? 'bad' : run?.outcome === 'QUEUED' ? 'muted' : 'good', text: sentence(notice.message) },
        event: { icon: Mark, action: `${run?.authorization?.ruleName ?? 'Your rule'} acted on it`, at: notice.occurredAt, body: <RuleReceipt notice={notice} /> } }}
      source={[heading(notice), notice.repository].join(' · ')}
      rule={run == null ? undefined : ruleRunHistory(run, run.authorization?.ruleName ?? 'Rule')}
      subject={<NoticeSubject notice={notice} />} side={<Age at={notice.occurredAt} />}
      state={failed ? <StatePill text="Failed" tone="danger" /> : run?.outcome === 'QUEUED' ? <StatePill text="Queued" tone="accent" spinning /> : <StatePill text="Result" tone="success" />}
      actions={<ActionBar secondary={[{ id: 'open-pr', label: 'Open PR', run: async () => { if (target !== null) host.show(target); else host.openNotice(notice.id); } }]}
        onClear={() => clearCard(notice)} />}>
      {children}
      {!home && <RuleReceipt notice={notice} />}
    </CardRow>
  );
}

/** The Epic's next work once a pull request of it merged: nothing to do yet but start it. */
function NextWorkCard({ notice, lane, host, children }: CardProps) {
  const home = useHoldScope() !== null;
  return (
    <CardRow strip={STRIPS[lane]} verdict={home ? notice.title : `Next in Epic: ${sentence(notice.title)}`} source={notice.repository}
      request={{ mark: ListTodo, kind: 'Work item', title: notice.title, open: { label: 'Open work', run: () => host.openNotice(notice.id) },
        facts: <NoticeFacts notice={notice} />, ask: { icon: ListTodo, tone: 'muted', text: 'Next in its Epic.' },
        event: { icon: GitMerge, action: notice.message === '' ? 'A pull request of its Epic merged' : notice.message, at: notice.occurredAt } }}
      state={<StatePill text="Next" tone="accent" />} side={<Age at={notice.occurredAt} />}
      actions={<ActionBar secondary={[{ id: 'open', label: 'Open work', run: async () => host.openNotice(notice.id) }]} onClear={() => clearCard(notice)} />}>
      {children}
      {!home && notice.message !== '' && <EvidenceLine icon={GitMerge}>{notice.message}</EvidenceLine>}
    </CardRow>
  );
}

/** The reviewer's walkthrough: each part it marked, such as Input, a step or the Fix, in a card of its own that folds away. */
function Walkthrough({ markdown, repository }: { markdown: string; repository: string }) {
  const [folded, setFolded] = useState<ReadonlySet<number>>(new Set());
  const sections = walkthroughSections(markdown);
  if (sections.length === 0) return <div className="assistant-walkthrough">{renderMarkdown(markdown, repository)}</div>;
  const toggle = (index: number) => setFolded(current => {
    const next = new Set(current);
    if (!next.delete(index)) next.add(index);
    return next;
  });
  return <div className="assistant-walk">
    {sections.map((section, index) => {
      const open = !folded.has(index);
      return <section key={index} className={`assistant-walk__card${open ? '' : ' is-folded'}`}>
        <button type="button" className="assistant-walk__head" aria-expanded={open} onClick={() => toggle(index)}>
          {open ? <ChevronDown size={12} aria-hidden="true" /> : <ChevronRight size={12} aria-hidden="true" />}
          <span className="assistant-walk__title">{section.title}</span>
          {section.detail !== null && <span className="assistant-walk__detail" title={section.detail}>{section.detail}</span>}
        </button>
        {open && section.body !== '' && <div className="assistant-walkthrough assistant-walk__body">{renderMarkdown(section.body, repository)}</div>}
      </section>;
    })}
  </div>;
}

type DoneRow = { key: string; icon: LucideIcon; tone: 'success' | 'purple' | 'danger' | 'muted'; title: string; what: string; at: number; open: () => void };

/** Merged, closed or acted-on work folds into one row, “Done today · N”, that lists one line each with no buttons. */
export function DoneDigest({ cards, host }: { cards: WaitingCard[]; host: CardHost }) {
  const [open, setOpen] = useState(false);
  useSettled();
  const today = localDay(Date.now());
  const done = cards.flatMap(card => {
    if (card.group !== 'finished' || card.lane !== 'done') return [];
    const submittedAt = card.digest?.review?.submittedAt;
    const at = submittedAt == null ? card.at : Date.parse(submittedAt);
    return localDay(at) === today ? [{ card, at, submitted: submittedAt != null }] : [];
  });
  const rows: DoneRow[] = [
    ...done.map(({ card, at, submitted }): DoneRow => {
      const pull = card.digest?.pull ?? null;
      const merged = pull?.state === 'merged' || card.notice.ruleRun?.outcome === 'MERGED';
      const target = pullTarget(card.notice);
      if (submitted) {
        return { key: card.key, icon: CircleCheck, tone: 'success', title: pullName(card.notice, pull), what: 'Review submitted', at,
          open: () => host.openNotice(card.notice.id) };
      }
      // A finish the Assistant found nothing in for the user is done too, as its task.
      if (!merged && pull?.state !== 'closed') {
        return { key: card.key, icon: CircleCheck, tone: 'muted', title: card.notice.title, what: 'Finished', at, open: () => host.openNotice(card.notice.id) };
      }
      return { key: card.key, icon: merged ? GitMerge : GitPullRequestClosed, tone: merged ? 'purple' : 'danger', title: pullName(card.notice, pull),
        what: merged ? 'Merged' : 'Closed', at, open: () => { if (target !== null) host.show(target); else host.openNotice(card.notice.id); } };
    }),
    ...settledToday().map((receipt): DoneRow => ({ key: `receipt:${receipt.noticeId}`, icon: receipt.icon, tone: receipt.tone ?? 'success', title: receipt.rest, what: receipt.lead,
      at: receipt.at, open: receipt.link?.open ?? (() => {}) })),
  ].sort((left, right) => right.at - left.at);
  if (rows.length === 0) return null;
  return <div className={`assistant-done${open ? ' is-open' : ''}`}>
    <button type="button" className="assistant-done__head" aria-expanded={open} onClick={() => setOpen(value => !value)}>
      <CircleCheck size={16} className="assistant-done__icon" aria-hidden="true" /><span>Done today · {rows.length}</span><span className="assistant-spacer" />
      {open ? <ChevronDown size={14} aria-hidden="true" /> : <ChevronRight size={14} aria-hidden="true" />}
    </button>
    {open && <div className="assistant-done__rows">
      {rows.map(row => <button key={row.key} type="button" className="assistant-done__row" onClick={row.open}>
        <row.icon size={14} className={`is-${row.tone}`} aria-hidden="true" /><span className="assistant-done__title">{row.title}</span>
        <span className="assistant-done__what">{row.what}</span><span className="assistant-done__at">{relativeTime(row.at, { suffix: false })}</span>
      </button>)}
    </div>}
  </div>;
}

/**
 * A conversation's report after its notice is gone: the line it reported and, for a decision, how it was answered. The work opens from
 * here, the task's latest report takes words and the step its result offered, and the result can still be asked about.
 */
export function DurableReportCard({ report, text, onOpen, onReply, onOffer }: {
  report: AssistantReportDto;
  text: string;
  onOpen: () => void;
  /** Words to the report's task, which only its latest report takes. */
  onReply?: (text: string, key: string) => Promise<void>;
  /** Sends the task the words for the step its result offered to do. */
  onOffer?: (words: string) => Promise<void>;
}) {
  const [replying, setReplying] = useState(false);
  const [asking, setAsking] = useState(false);
  const [offered, setOffered] = useState(false);
  const reply = replying && onReply !== undefined && <ReplyBox onCancel={() => setReplying(false)}
    onSend={async (words, key) => { await onReply(words, key); setReplying(false); }} />;
  const outcomes: Record<string, string> = { ANSWERED: 'Answered', ALLOWED: 'Allowed', DENIED: 'Denied', EXPIRED: 'Expired', CANCELLED: 'Cancelled' };
  const Receipt = report.outcome === 'DENIED' || report.outcome === 'EXPIRED' || report.outcome === 'CANCELLED' ? ShieldX : ShieldCheck;
  if (report.outcome !== null && report.outcome in outcomes) {
    return <div className="assistant-report-resolved">
      <ReceiptRow receipt={{ noticeId: report.noticeId, icon: Receipt, lead: outcomes[report.outcome] ?? report.outcome, rest: text, at: 0, link: { label: 'Open work', open: onOpen } }}
        extra={onReply !== undefined && <Button variant="outline" size="sm" type="button" className="assistant-button" aria-expanded={replying} onClick={() => setReplying(value => !value)}>
          <MessageSquareReply size={12} aria-hidden="true" />Continue this work
        </Button>}>
        {reply}
      </ReceiptRow>
      <ReportEvidence report={report} />
    </div>;
  }
  const done = report.state === 'COMPLETED';
  const offer = offered ? null : report.offer ?? null;
  const primary: CardAction | null = offer === null || onOffer === undefined ? null : { id: offer.toLowerCase(), label: OFFERED[offer].label, icon: OFFERED[offer].icon,
    run: async () => { await onOffer(OFFERED[offer].words); setOffered(true); } };
  const openWork: CardAction = { id: 'open', label: 'Open work', run: async () => onOpen() };
  const continueWork: CardAction = { id: 'continue', label: 'Continue this work', icon: MessageSquareReply, run: async () => setReplying(value => !value) };
  return <CardRow state={done ? <StatePill text="Done" tone="success" /> : <StatePill text="Result" tone="accent" />} verdict={text} source={report.target.repo ?? ''}
    actions={<ActionBar primary={primary} secondary={onReply === undefined ? [openWork] : [continueWork, openWork]} asking={asking}
      onAsk={askable(report) ? () => setAsking(value => !value) : undefined} />}>
    {report.assessment !== null && <div className="assistant-card__assessment">{report.assessment}</div>}
    <ReportEvidence report={report} />
    {reply}
    {asking && <ResultDiscussion report={report} suggestions={[]} scope="Ask about this result" placeholder="What would you like to understand?" onClose={() => setAsking(false)} />}
  </CardRow>;
}
