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
import { useCallback, useEffect, useState } from 'react';
import { Check, ChevronDown, FileSearch, Hourglass, Lightbulb, LoaderCircle, Lock, PenLine, SquareTerminal, type LucideIcon } from 'lucide-react';
import { plural } from '@shifting/ui/displayText';
import { followAgentReview } from '../agents/agentConversations';
import { projectTranscript, type TranscriptTurn } from '../agents/transcript';
import { zoomReference } from '../githubReference';
import { pollVisible } from '../ide/pollVisible';
import { useNow } from '../useNow';
import { requestPullChanges } from '../pulls/changesRequest';
import { findingLines, type AgentReviewDto, type ReviewFindingDto, type ReviewMessageDto } from '../pulls/agent-review/contracts';
import { findingPublication, mergeReviewFindings, messagesFor, openFindings } from '../pulls/agent-review/model';
import ReviewFindingCard from '../pulls/agent-review/ReviewFindingCard';
import { useFindingActions } from '../pulls/agent-review/useFindingActions';
import { REVIEWER, useAsk, type ThreadMessage } from './askInCard';
import { useFold } from './foldState';
import { PrivateTalk } from './PrivateTalk';
import { openQuestion, replyStep, stepWords, type ReplyStep } from './replyStep';

/** Follow the review's saved finding and discussion changes while the card shows them. */
export function useFullReview(reviewId: string | null): [AgentReviewDto | null, (review: AgentReviewDto) => void] {
  const [review, setReview] = useState<AgentReviewDto | null>(null);
  const update = useCallback((value: AgentReviewDto) => setReview(current => mergeReviewFindings(current, value)), []);
  useEffect(() => {
    if (reviewId === null) return;
    let live = true;
    const bridge = window.bridge;
    void Promise.resolve().then(() => bridge.getAgentReview(reviewId)).then(read => { if (live) update(read); }, () => {});
    const stop = followAgentReview(bridge, reviewId, update);
    return () => { live = false; stop(); };
  }, [reviewId, update]);
  return [review !== null && review.id === reviewId ? review : null, update];
}

/** Opens the pull request over Home at its Changes, scrolled to the comment's lines. */
function openInChanges(review: AgentReviewDto, finding: ReviewFindingDto): void {
  const lines = findingLines(finding);
  if (review.number === null) return;
  if (lines !== null) requestPullChanges(review.repo, review.number, { path: lines.path, side: lines.side, startLine: lines.startLine, endLine: lines.endLine, findingId: finding.id });
  zoomReference({ kind: 'pull', repo: review.repo, number: review.number, workspaceId: review.workspaceId, reviewId: review.id });
}

/** A message's words on one line, as a folded talk shows them. */

const NO_TURNS: readonly TranscriptTurn[] = [];

/** The review's latest turns, read while its question is answered and Home is in view; nothing is read otherwise. */
function useReviewTurns(review: AgentReviewDto, live: boolean): readonly TranscriptTurn[] {
  const [turns, setTurns] = useState<readonly TranscriptTurn[]>(NO_TURNS);
  const taskId = review.task.id;
  useEffect(() => {
    if (!live) return;
    let current = true;
    const stop = pollVisible(async () => {
      try {
        const page = await window.bridge.readAgentReviewHistory(review.id, taskId);
        if (current) setTurns(projectTranscript(page.events));
      }
      catch { /* The step stays as it was; the answer still arrives with the review. */ }
    }, 1500);
    return () => { current = false; stop(); };
  }, [live, review.id, taskId]);
  return live ? turns : NO_TURNS;
}

const STEP_ICONS: Record<ReplyStep['kind'], LucideIcon> = {
  waiting: Hourglass, preparing: LoaderCircle, reading: FileSearch, running: SquareTerminal, thinking: Lightbulb, writing: PenLine,
};

/** The step the reviewer is on, with its time, as one line under the talk. */
function StepLine({ step, since, now }: { step: ReplyStep; since: number | null; now: number }) {
  const Icon = STEP_ICONS[step.kind];
  const seconds = since === null ? null : Math.max(0, Math.floor((now - since) / 1000));
  return (
    <p className="private-reply" role="status">
      {step.kind !== 'waiting' && <LoaderCircle size={14} className="card-thread__spin private-reply__spin" aria-hidden="true" />}
      <Icon size={14} aria-hidden="true" /><span className="private-reply__words">{stepWords(step)}</span>
      {seconds !== null && step.kind !== 'waiting' && <span className="private-reply__time">{seconds}s</span>}
    </p>
  );
}

const talkOf = (messages: readonly ReviewMessageDto[]): ThreadMessage[] => messages.map(message => ({ id: message.id, mine: message.author === 'USER', text: message.body,
  at: message.createdAt, failed: false, from: REVIEWER }));

/**
 * A finished review's private comments in its Decide card, each the same finding card Summary and Changes draw, with its own private
 * talk and actions. Nothing here is posted until the user's review is.
 */
export function PrivateComments({ review, findings, onReview, limit, title, viewer: reader, onNavigate }: {
  review: AgentReviewDto;
  /** The open findings the card shows, the most severe first. */
  findings: { id: string }[];
  onReview: (review: AgentReviewDto) => void;
  /** How many show until the user asks for the rest. */
  limit?: number;
  /** On the pull request's own page: what the comments are there for. The first shows whole and the rest as a row each. */
  title?: string;
  /** Who reads them, off Home. */
  viewer?: { login: string; avatarUrl?: string | null } | null;
  /** Shows a comment's lines; by default the pull request opens over the page at them. */
  onNavigate?: (finding: ReviewFindingDto) => void;
}) {
  const asked = useAsk().viewer;
  const viewer = reader ?? asked;
  const [all, setAll] = useState(false);
  const { busy, actions, error } = useFindingActions({ review, onReviewChange: onReview, onNavigate: onNavigate ?? (finding => openInChanges(review, finding)) });
  const shown = findings.flatMap(each => review.findings.find(finding => finding.id === each.id) ?? []);
  const mine = shown.filter(finding => ['draft', 'inReviewText'].includes(findingPublication(review, finding).kind)).length;
  const hidden = all || limit === undefined ? 0 : Math.max(0, shown.length - limit);
  return (
    <section className="private-comments" aria-label="Private comments">
      <div className="private-comments__head">
        <Lock size={16} aria-hidden="true" />
        {title === undefined ? <><span>Private comments</span><span className="private-comments__dim">{shown.length}</span></> : <span>{title}</span>}
        <span className="private-comments__note">Only you see them until you submit your review</span>
        <span className="private-comments__mine" title="How many go out when you submit your review"><Check size={12} aria-hidden="true" />{mine} in your review</span>
      </div>
      {shown.slice(0, shown.length - hidden).map((finding, index) => <ReviewFindingCard key={finding.id} review={review} finding={finding} viewerLogin={viewer?.login ?? ''}
        viewerAvatarUrl={viewer?.avatarUrl ?? null} actions={actions} busy={busy} {...title !== undefined && { foldable: true, defaultOpen: index === 0 }} />)}
      {hidden > 0 && <button type="button" className="slate-tl-link private-comments__more" onClick={() => setAll(true)}>
        <ChevronDown aria-hidden="true" />{plural(hidden, 'more comment')}
      </button>}
      {error !== null && <div className="agr-error" role="alert">{error}</div>}
      <ReviewTalk review={review} />
    </section>
  );
}

/** A review's open private comments, read once its event in a card's activity opens them. */
export function ReviewComments({ reviewId }: { reviewId: string }) {
  const [review, setReview] = useFullReview(reviewId);
  if (review === null) return <p role="status" className="home-fold__note">Loading its comments…</p>;
  const open = openFindings(review);
  return open.length === 0 ? <p className="home-fold__note">It has no open comments.</p> : <PrivateComments review={review} findings={open} onReview={setReview} />;
}

/** The private talk about the whole review, under its comments: what the composer at the bottom asks the reviewer lands here. */
function ReviewTalk({ review }: { review: AgentReviewDto }) {
  const [open, setOpen] = useFold(`review-talk:${review.id}`, 'open');
  const messages = messagesFor(review, null);
  const question = openQuestion(messages);
  const live = replyStep(review, question, NO_TURNS) !== null;
  const turns = useReviewTurns(review, live);
  const now = useNow(live);
  const step = replyStep(review, question, turns);
  if (messages.length === 0) return null;
  return (
    <PrivateTalk name="Talk about this review" tip="Only you and the reviewer see this talk" messages={talkOf(messages)} only={REVIEWER} open={open || step !== null} onOpen={setOpen}>
      {step !== null && <StepLine step={step} since={Date.parse(review.activeTurn?.startedAt ?? '') || null} now={now} />}
    </PrivateTalk>
  );
}
