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
/** Wire shapes for the Agent review tab. Parsed once, so a malformed field never reaches a card. */

import type { DiffRow } from '../../diffParse';
import type { SuggestionBase } from '../MarkdownBody';
import { count, object, oneOf, optionalCount, optionalText, text, type WithOptional } from '../wireParse';

export type ReviewEvent = 'COMMENT' | 'APPROVE' | 'REQUEST_CHANGES';
export type ReviewSide = 'LEFT' | 'RIGHT';

type ReviewCoverageDto = NonNullable<ReturnType<typeof parseCoverage>>;

export type ReviewCandidateValidationDto = ReturnType<typeof parseCandidateValidation>;

/** The review's conclusion on one pull-request thread the user started, with the thread's place and opening words when it was judged. */
export type ReviewThreadVerdictDto = ReturnType<typeof parseThreadVerdict>;

export type ReviewCandidateDto = ReturnType<typeof parseCandidate>;

export type ReviewInvestigationDto = NonNullable<ReturnType<typeof parseInvestigation>>;

export type ReviewStepDto = {
  number: number;
  kind: 'INVESTIGATE' | 'COLLECT_EVIDENCE' | 'VALIDATE' | 'EXPLAIN';
  repair: boolean;
  investigation: ReviewInvestigationDto | null;
  validation: { investigationStep: number; candidates: ReviewCandidateValidationDto[]; coverage: ReviewCoverageDto;
    newCandidates: ReviewCandidateDto[]; selectedFindingIds: string[]; selectionExplanation: string;
    /** The parser always sets it; optional so a validation written out by hand, as tests do, needs none. */
    threadVerdicts?: ReviewThreadVerdictDto[] } | null;
};

export type ReviewRunDto = ReturnType<typeof parseRun>;
export type ReviewFindingDto = WithOptional<ReturnType<typeof parseFinding>, 'walkthrough' | 'addedLines' | 'rows' | 'resolvedByTaskId'>;

/** Where a finding sits in the diff, or null for a finding about the whole pull request. */
export type FindingLines = { path: string; side: ReviewSide; startLine: number; endLine: number; range: string };

export function findingLines(finding: ReviewFindingDto): FindingLines | null {
  const { path, side, startLine, endLine, range } = finding;
  return path === null || side === null || startLine === null || endLine === null || range === null
    ? null
    : { path, side, startLine, endLine, range };
}

/** The lines a suggestion in the finding's comment would replace; only the new side takes one. */
export function findingSuggestion(finding: ReviewFindingDto): SuggestionBase | undefined {
  const lines = findingLines(finding);
  return lines?.side === 'RIGHT' ? { startLine: lines.startLine, lines: finding.excerpt } : undefined;
}

export type ReviewMessageDto = WithOptional<ReturnType<typeof parseMessage>, 'runId' | 'messageEventId' | 'developerTaskId'>;

export type ReviewModelSelection = { laneId: string; model: string; effort: string | null; serviceTier: string | null };

type ReviewTaskDto = {
  id: string;
  workspaceId: string;
  state: string;
  version: number;
  laneId: string;
  laneLabel: string;
  model: string | null;
  effort?: string | null;
  serviceTier?: string | null;
  selectionLaneId?: string;
  mutationClaim: string | null;
  steering: boolean;
  nestedAgents: boolean;
};

export type ReviewDraftCodeLine = { lineNumber: number; prefix: ' ' | '+' | '-'; text: string };

export const REVIEW_DRAFT_CODE_MAX_LINES = 200;
export const REVIEW_DRAFT_CODE_MAX_CHARACTERS = 50_000;

export type ReviewDraftItemDto = WithOptional<ReturnType<typeof parseDraftItem>, 'replyToCommentId' | 'codeLines'>;
export type ReviewDraftDto = ReturnType<typeof parseReviewDraft>;
export type AgentReviewDto = WithOptional<ReturnType<typeof parseAgentReview>, 'sourceTaskId' | 'mergeVerdict'>;

/** Whether the review says to merge: what blocks it first, then what needs a look, then the reviewer's own sentence. */
export type MergeVerdictDto = ReturnType<typeof parseMergeVerdict>;

function flag(value: unknown): boolean {
  return value === true;
}

function list(value: unknown): unknown[] {
  return Array.isArray(value) ? value : [];
}

function strings(value: unknown): string[] {
  return list(value).filter((item): item is string => typeof item === 'string');
}

function parseMergeVerdict(value: unknown) {
  const verdict = object(value, 'merge verdict');
  return {
    verdict: oneOf(verdict.verdict, ['NOT_YET', 'NEEDS_YOUR_LOOK', 'READY'] as const, 'merge verdict'),
    reasons: strings(verdict.reasons),
    judgment: optionalText(verdict.judgment),
  };
}

function parseCoverage(value: unknown) {
  if (value === null || value === undefined) return null;
  const coverage = object(value, 'coverage');
  return {
    complete: flag(coverage.complete),
    omissions: strings(coverage.omissions),
    warnings: strings(coverage.warnings),
    recordedAt: text(coverage.recordedAt, 'coverage time'),
  };
}

function parseCandidateValidation(value: unknown, retained = false) {
  const validation = object(value, 'candidate validation');
  const findingId = optionalText(validation.findingId);
  const request = validation.request === null || validation.request === undefined ? null : object(validation.request, 'evidence request');
  return {
    candidate: count(validation.candidate, 'candidate number'),
    outcome: retained && (validation.outcome === null || validation.outcome === undefined) ? 'UNRESOLVED'
      : oneOf(validation.outcome, ['SUPPORTED', 'REJECTED', 'NEEDS_EVIDENCE', 'UNRESOLVED'] as const, 'validation outcome'),
    conclusion: text(validation.conclusion, 'validation conclusion'),
    evidenceRefs: strings(validation.evidenceRefs),
    counterevidence: optionalText(validation.counterevidence) ?? '',
    findingId,
    findingRevision: optionalCount(validation.findingRevision),
    request: request === null ? null : {
      question: text(request.question, 'evidence question'),
      check: text(request.check, 'requested check'),
      resolvesWhen: text(request.resolvesWhen, 'evidence resolution criteria'),
    },
    aside: parseAside(validation.aside, validation.reason),
  };
}

/** A point that holds but was not posted: the comment it would be, its lines when it has some, and why it was set aside. */
function parseAside(value: unknown, reason: unknown) {
  if (value === null || value === undefined) return null;
  const aside = object(value, 'set-aside point');
  const anchor = aside.anchor === null || aside.anchor === undefined ? null : object(aside.anchor, 'set-aside lines');
  return {
    reason: reason === null || reason === undefined ? null
      : oneOf(reason, ['SMALL_COST', 'STYLE', 'TESTED', 'NOT_REACHABLE', 'INTENDED'] as const, 'rejection reason'),
    path: anchor === null ? null : text(anchor.path, 'set-aside path'),
    startLine: anchor === null ? null : count(anchor.startLine, 'set-aside line'),
    comment: text(aside.comment, 'set-aside comment'),
    why: text(aside.why, 'set-aside explanation'),
  };
}

function parseCandidate(value: unknown) {
  const candidate = object(value, 'review candidate');
  return {
    number: count(candidate.number, 'candidate number'),
    perspective: oneOf(candidate.perspective, ['BEHAVIOR', 'INTERACTIONS', 'DESIGN'] as const, 'review perspective'),
    responsibility: text(candidate.responsibility, 'candidate responsibility'),
    hypothesis: text(candidate.hypothesis, 'candidate hypothesis'),
    evidenceRefs: strings(candidate.evidenceRefs),
    nextCheck: text(candidate.nextCheck, 'candidate next check'),
    carriedFindingId: optionalText(candidate.carriedFindingId),
    originStep: count(candidate.originStep, 'candidate origin step'),
    originTurnId: text(candidate.originTurnId, 'candidate origin turn'),
    attributedSource: optionalText(candidate.attributedSource),
  };
}

function parseInvestigation(value: unknown) {
  if (value === null || value === undefined) return null;
  const investigation = object(value, 'review investigation');
  return {
    changeMap: text(investigation.changeMap, 'change map'),
    reviewedFiles: strings(investigation.reviewedFiles),
    contextEvidenceRefs: strings(investigation.contextEvidenceRefs),
    candidates: list(investigation.candidates).map(parseCandidate),
    perspectives: list(investigation.perspectives).map(value => {
      const assessment = object(value, 'perspective assessment');
      return {
        perspective: oneOf(assessment.perspective, ['BEHAVIOR', 'INTERACTIONS', 'DESIGN'] as const, 'review perspective'),
        question: text(assessment.question, 'perspective question'),
        responsibilities: strings(assessment.responsibilities),
        paths: strings(assessment.paths),
        evidenceRefs: strings(assessment.evidenceRefs),
        status: oneOf(assessment.status, ['CHECKED', 'NOT_APPLICABLE', 'BLOCKED'] as const, 'perspective status'),
        explanation: text(assessment.explanation, 'perspective explanation'),
      };
    }),
    validations: list(investigation.validations).map(item => parseCandidateValidation(item, true)),
    answers: list(investigation.answers).map(item => {
      const answer = object(item, 'evidence answer');
      return { candidate: count(answer.candidate, 'candidate number'), attempted: text(answer.attempted, 'evidence check attempted'),
        evidenceRefs: strings(answer.evidenceRefs), limitation: optionalText(answer.limitation) };
    }),
  };
}

function parseThreadVerdict(value: unknown) {
  const verdict = object(value, 'thread verdict');
  return {
    threadId: text(verdict.threadId, 'thread id'),
    verdict: oneOf(verdict.verdict, ['ADDRESSED', 'PARTLY_ADDRESSED', 'NOT_ADDRESSED', 'AWAITING_REPLY'] as const, 'thread verdict'),
    explanation: text(verdict.explanation, 'thread verdict explanation'),
    evidenceRefs: strings(verdict.evidenceRefs),
    path: optionalText(verdict.path) ?? '',
    line: optionalCount(verdict.line),
    opening: optionalText(verdict.opening) ?? '',
    resolved: flag(verdict.resolved),
  };
}

function parseStep(value: unknown): ReviewStepDto {
  const step = object(value, 'review step');
  const validation = step.validation === null || step.validation === undefined ? null : object(step.validation, 'review validation');
  const coverage = validation === null ? null : parseCoverage(validation.coverage);
  if (validation !== null && coverage === null) throw new Error('Malformed validation coverage from the review service');
  return {
    number: count(step.number, 'review step number'),
    kind: oneOf(step.kind, ['INVESTIGATE', 'COLLECT_EVIDENCE', 'VALIDATE', 'EXPLAIN'] as const, 'review step kind'),
    repair: flag(step.repair),
    investigation: parseInvestigation(step.investigation),
    validation: validation === null || coverage === null ? null : {
      investigationStep: count(validation.investigationStep, 'validated investigation step'),
      candidates: list(validation.candidates).map(item => parseCandidateValidation(item)),
      coverage,
      newCandidates: list(validation.newCandidates).map(parseCandidate),
      selectedFindingIds: strings(validation.selectedFindingIds),
      selectionExplanation: text(validation.selectionExplanation, 'selection explanation'),
      threadVerdicts: list(validation.threadVerdicts).map(parseThreadVerdict),
    },
  };
}

function parseEvidence(value: unknown) {
  const evidence = object(value, 'evidence');
  return {
    ref: text(evidence.ref, 'evidence reference'),
    source: text(evidence.source, 'evidence source'),
    provenance: text(evidence.provenance, 'evidence provenance'),
    excerpt: text(evidence.excerpt, 'evidence excerpt'),
    explanation: text(evidence.explanation, 'evidence explanation'),
  };
}

function parseRun(value: unknown) {
  const run = object(value, 'review run');
  return {
    id: text(run.id, 'run id'),
    ordinal: count(run.ordinal, 'run ordinal'),
    /** COMMITS covers only the commits selected when starting the review. */
    scope: oneOf(run.scope, ['FULL', 'INCREMENTAL', 'COMMITS'] as const, 'run scope'),
    baseRef: text(run.baseRef, 'base branch'),
    baseSha: text(run.baseSha, 'base sha'),
    mergeBaseSha: text(run.mergeBaseSha, 'merge base sha'),
    headSha: text(run.headSha, 'head sha'),
    worktreeTreeSha: optionalText(run.worktreeTreeSha),
    priorHeadSha: optionalText(run.priorHeadSha),
    commits: list(run.commits).map(item => {
      const commit = object(item, 'commit');
      return { sha: text(commit.sha, 'commit sha'), message: text(commit.message, 'commit message'), author: text(commit.author, 'commit author') };
    }),
    changedFiles: count(run.changedFiles, 'changed files'),
    turnIds: strings(run.turnIds),
    state: oneOf(run.state, ['RUNNING', 'ACCEPTED', 'INCOMPLETE', 'STOPPED', 'FAILED'] as const, 'run state'),
    coverage: parseCoverage(run.coverage),
    investigation: parseInvestigation(run.investigation),
    steps: list(run.steps).map(parseStep),
    evidence: list(run.evidence).map(parseEvidence),
    outcome: optionalText(run.outcome),
    createdAt: text(run.createdAt, 'run time'),
    endedAt: optionalText(run.endedAt),
  };
}

function parseFinding(value: unknown) {
  const finding = object(value, 'finding');
  return {
    id: text(finding.id, 'finding id'),
    label: text(finding.label, 'finding label'),
    runId: text(finding.runId, 'finding run'),
    origin: oneOf(finding.origin, ['AUTOMATIC', 'DISCUSSION'] as const, 'finding origin'),
    title: text(finding.title, 'finding title'),
    body: text(finding.body, 'finding body'),
    /** Private example tracing the code to the wrong result and the fix. It stays with the reviewer. */
    walkthrough: optionalText(finding.walkthrough),
    severity: optionalText(finding.severity),
    /** Whole-PR findings, such as a commit-message issue, have no diff location. */
    ...(optionalText(finding.path) === null
      ? { path: null, side: null, startLine: null, endLine: null, range: null }
      : {
          path: text(finding.path, 'finding path'),
          side: oneOf(finding.side, ['LEFT', 'RIGHT'] as const, 'finding side'),
          startLine: count(finding.startLine, 'finding start line'),
          endLine: count(finding.endLine, 'finding end line'),
          range: text(finding.range, 'finding range'),
        }),
    excerpt: strings(finding.excerpt),
    /** Right-side excerpt lines added by this change. */
    addedLines: list(finding.addedLines).filter((item): item is number => typeof item === 'number'),
    rows: finding.rows == null ? [] : list(finding.rows).map<DiffRow>(value => {
      const row = object(value, 'finding row');
      return {
        kind: oneOf(row.kind, ['context', 'add', 'del'] as const, 'finding row kind'),
        oldLine: optionalCount(row.oldLine, 'finding row old line'),
        newLine: optionalCount(row.newLine, 'finding row new line'),
        content: text(row.content, 'finding row content'),
      };
    }),
    evidence: list(finding.evidence).map(parseEvidence),
    revision: count(finding.revision, 'finding revision'),
    state: oneOf(finding.state, ['OPEN', 'RESOLVED', 'WITHDRAWN'] as const, 'finding state'),
    stateReason: optionalText(finding.stateReason),
    /** Set when a development task resolved the finding after fixing it. */
    resolvedByTaskId: optionalText(finding.resolvedByTaskId),
    outdated: flag(finding.outdated),
    validatedHeadSha: text(finding.validatedHeadSha, 'finding head'),
    version: count(finding.version, 'finding version'),
    updatedAt: text(finding.updatedAt, 'finding time'),
    /** Cited repository memories as the reviewer received them. */
    memories: finding.memories == null ? [] : list(finding.memories).map(value => {
      const memory = object(value, 'finding memory');
      return { id: text(memory.id, 'finding memory id'), line: text(memory.line, 'finding memory line') };
    }),
  };
}

function parseMessage(value: unknown) {
  const message = object(value, 'discussion message');
  return {
    id: text(message.id, 'message id'),
    runId: optionalText(message.runId) ?? undefined,
    findingId: optionalText(message.findingId),
    author: oneOf(message.author, ['USER', 'AGENT'] as const, 'message author'),
    body: text(message.body, 'message body'),
    targetRevision: count(message.targetRevision, 'message revision'),
    turnId: optionalText(message.turnId),
    queuedInputId: optionalText(message.queuedInputId),
    messageEventId: optionalText(message.messageEventId),
    createdAt: text(message.createdAt, 'message time'),
    /** Set for a finding reply written by a development task. */
    developerTaskId: optionalText(message.developerTaskId),
    ...message.developerAnswering === true ? { developerAnswering: true } : {},
  };
}

function parseDraftItem(item: unknown) {
  const draftItem = object(item, 'pending comment');
  return {
    id: text(draftItem.id, 'comment id'),
    replyToCommentId: optionalCount(draftItem.replyToCommentId),
    source: oneOf(draftItem.source, ['MANUAL', 'AGENT_FINDING'] as const, 'comment source'),
    findingId: optionalText(draftItem.findingId),
    findingRevision: optionalCount(draftItem.findingRevision),
    commitId: optionalText(draftItem.commitId),
    path: text(draftItem.path, 'comment path'),
    side: oneOf(draftItem.side, ['LEFT', 'RIGHT'] as const, 'comment side'),
    line: count(draftItem.line, 'comment line'),
    startLine: optionalCount(draftItem.startLine),
    codeLines: draftItem.codeLines == null ? undefined : list(draftItem.codeLines).map<ReviewDraftCodeLine>(value => {
      const line = object(value, 'pending comment code line');
      return { lineNumber: count(line.lineNumber, 'code line number'), prefix: oneOf(line.prefix, [' ', '+', '-'], 'code line prefix'), text: text(line.text, 'code line text') };
    }),
    body: text(draftItem.body, 'comment body'),
    included: flag(draftItem.included),
    published: flag(draftItem.published),
    publication: parsePublication(draftItem.publication),
  };
}

export function parseReviewDraft(value: unknown) {
  const draft = object(value, 'pending review');
  return {
    id: text(draft.id, 'draft id'),
    repo: text(draft.repo, 'repository'),
    number: count(draft.number, 'pull request number'),
    body: text(draft.body, 'review body'),
    event: oneOf(draft.event, ['COMMENT', 'APPROVE', 'REQUEST_CHANGES'] as const, 'review event'),
    /** The submitted text and event stay frozen while the send outcome is unknown. */
    reviewPublication: parsePublication(draft.reviewPublication),
    items: list(draft.items).map<ReviewDraftItemDto>(parseDraftItem),
    /** Whole-PR findings already included in a submitted review. */
    postedSummaryFindingIds: list(draft.postedSummaryFindingIds).map(id => text(id, 'finding id')),
    version: count(draft.version, 'review version'),
    updatedAt: text(draft.updatedAt, 'review time'),
  };
}

function parsePublication(value: unknown) {
  if (value === null || value === undefined) return null;
  const publication = object(value, 'publication');
  return {
    state: oneOf(publication.state, ['RESERVED', 'PUBLISHED', 'UNCERTAIN'] as const, 'publication state'),
    remoteReviewId: optionalCount(publication.remoteReviewId),
    remoteCommentId: optionalCount(publication.remoteCommentId),
    url: optionalText(publication.url),
    at: text(publication.at, 'publication time'),
  };
}

export function parseAgentReviews(value: unknown): AgentReviewDto[] {
  if (!Array.isArray(value)) throw new Error('Invalid review list');
  return value.map(parseAgentReview);
}

function replayMarker(value: unknown) {
  const replay = object(value, 'review replay');
  return { id: text(replay.id, 'replay id'), number: count(replay.number, 'replay number'), memory: flag(replay.memory) };
}

function parseReviewTask(task: Record<string, unknown>): ReviewTaskDto {
  return {
    id: text(task.id, 'task id'),
    workspaceId: text(task.workspaceId, 'task workspace'),
    state: text(task.state, 'task state'),
    version: count(task.version, 'task version'),
    laneId: text(task.laneId, 'provider lane'),
    laneLabel: text(task.laneLabel, 'provider name'),
    model: optionalText(task.model),
    effort: optionalText(task.effort),
    serviceTier: optionalText(task.serviceTier),
    selectionLaneId: text(task.selectionLaneId ?? task.laneId, 'selected provider'),
    mutationClaim: optionalText(task.mutationClaim),
    steering: flag(task.steering),
    nestedAgents: flag(task.nestedAgents),
  };
}

export function parseAgentReview(value: unknown) {
  const review = object(value, 'review');
  const task = object(review.task, 'review task');
  const sync = review.worktreeSync == null ? null : object(review.worktreeSync, 'worktree sync');
  const activeTurn = review.activeTurn === null || review.activeTurn === undefined ? null : object(review.activeTurn, 'review turn');
  const pullRequest = review.pullRequest === null || review.pullRequest === undefined ? null : object(review.pullRequest, 'review pull request');
  return {
    id: text(review.id, 'review id'),
    workspaceId: text(review.workspaceId, 'workspace'),
    repo: text(review.repo, 'repository'),
    number: optionalCount(review.number),
    sourceTaskId: optionalText(review.sourceTaskId),
    /** One side of a replay of a merged pull request, with or without memory. */
    ...(review.replay == null ? {} : { replay: replayMarker(review.replay) }),
    state: oneOf(review.state, ['OPEN', 'CLOSED'] as const, 'review state'),
    followUpPaused: flag(review.followUpPaused),
    observedHeadSha: optionalText(review.observedHeadSha),
    worktreeSync: sync === null ? null : {
      state: oneOf(sync.state, ['CURRENT', 'PENDING', 'BLOCKED', 'UNAVAILABLE'] as const, 'worktree sync state'),
      headSha: optionalText(sync.headSha),
      targetHeadSha: optionalText(sync.targetHeadSha),
      dirty: flag(sync.dirty),
      reason: optionalText(sync.reason),
    },
    latestCompletedRunId: optionalText(review.latestCompletedRunId),
    version: count(review.version, 'review version'),
    createdAt: text(review.createdAt, 'review time'),
    closedAt: optionalText(review.closedAt),
    runs: list(review.runs).map(parseRun),
    findings: list(review.findings).map<ReviewFindingDto>(parseFinding),
    messages: list(review.messages).map<ReviewMessageDto>(parseMessage),
    task: parseReviewTask(task),
    activeTurn: activeTurn === null ? null : {
      id: text(activeTurn.id, 'turn id'),
      state: text(activeTurn.state, 'turn state'),
      startedAt: optionalText(activeTurn.startedAt),
      cancellationRequestedAt: optionalText(activeTurn.cancellationRequestedAt),
    },
    queuedInputIds: strings(review.queuedInputIds),
    /** Why the queue is waiting for the user to resume it. */
    queuePause: optionalText(review.queuePause),
    pendingApprovals: count(review.pendingApprovals, 'pending approvals'),
    shiftingTurnIds: strings(review.shiftingTurnIds),
    draft: review.draft === null || review.draft === undefined ? null : parseReviewDraft(review.draft),
    /** Null until a findings run has finished. */
    mergeVerdict: review.mergeVerdict == null ? null : parseMergeVerdict(review.mergeVerdict),
    /** The stored PR title and state, once available. */
    pullRequest: pullRequest === null ? null : {
      htmlUrl: text(pullRequest.htmlUrl, 'pull request URL'),
      title: text(pullRequest.title, 'pull request title'),
      state: text(pullRequest.state, 'pull request state'),
      draft: flag(pullRequest.draft),
    },
  };
}
