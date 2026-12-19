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
import { Check, ChevronDown, ChevronRight, FileSearch, Hourglass, Lightbulb, LoaderCircle, Lock, PenLine, SquareTerminal, type LucideIcon } from 'lucide-react';
import { plural } from '@shifting/ui/displayText';
import { relativeTime } from '@shifting/ui/relativeTime';
import { followAgentReview } from '../agents/agentConversations';
import { plainLine } from '../agents/markdown';
import { projectTranscript, type TranscriptTurn } from '../agents/transcript';
import { IconButton } from '../cards/Card';
import { zoomReference } from '../githubReference';
import { pollVisible } from '../ide/pollVisible';
import { useNow } from '../useNow';
import { requestPullChanges } from '../pulls/changesRequest';
import { findingLines, type AgentReviewDto, type ReviewFindingDto, type ReviewMessageDto } from '../pulls/agent-review/contracts';
import { findingPublication, mergeReviewFindings, messagesFor, openFindings } from '../pulls/agent-review/model';
import ReviewFindingCard from '../pulls/agent-review/ReviewFindingCard';
import { useFindingActions } from '../pulls/agent-review/useFindingActions';
import { CardThread, REVIEWER, useAsk, type ThreadMessage } from './askInCard';
import { useFold } from './foldState';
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
const firstLine = (text: string): string => plainLine(text.split('\n').find(line => line.trim() !== '') ?? '');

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
export function PrivateComments({ review, findings, onReview, limit }: {
  review: AgentReviewDto;
  /** The open findings the card shows, the most severe first. */
  findings: { id: string }[];
  onReview: (review: AgentReviewDto) => void;
  /** How many show until the user asks for the rest. */
  limit?: number;
}) {
  const { viewer } = useAsk();
  const [all, setAll] = useState(false);
  const { busy, actions, error } = useFindingActions({ review, onReviewChange: onReview, onNavigate: finding => openInChanges(review, finding) });
  const shown = findings.flatMap(each => review.findings.find(finding => finding.id === each.id) ?? []);
  const mine = shown.filter(finding => ['draft', 'inReviewText'].includes(findingPublication(review, finding).kind)).length;
  const hidden = all || limit === undefined ? 0 : Math.max(0, shown.length - limit);
  return (
    <section className="private-comments" aria-label="Private comments">
      <div className="private-comments__head">
        <Lock size={16} aria-hidden="true" />
        <span>Private comments</span>
        <span className="private-comments__dim">{shown.length}</span>
        <span className="private-comments__note">Only you see them until you submit your review</span>
        <span className="private-comments__mine" title="How many go out when you submit your review"><Check size={12} aria-hidden="true" />{mine} in your review</span>
      </div>
      {shown.slice(0, shown.length - hidden).map(finding => <ReviewFindingCard key={finding.id} review={review} finding={finding} viewerLogin={viewer?.login ?? ''}
        viewerAvatarUrl={viewer?.avatarUrl ?? null} actions={actions} busy={busy} />)}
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
  const last = messages.at(-1);
  if (last === undefined) return null;
  if (!open && step === null) {
    return (
      <button type="button" className="private-comment__fold is-review" aria-expanded="false" onClick={() => setOpen(true)}>
        <ChevronRight size={16} aria-hidden="true" /><Lock size={16} aria-hidden="true" /><span className="private-comment__fold-name">Talk about this review</span>
        <span className="private-comments__dim">{messages.length}</span>
        <span className="private-comment__last">{last.author === 'USER' ? `You: ${firstLine(last.body)}` : `${REVIEWER.name}: ${firstLine(last.body)}`}</span>
        <span className="private-comments__dim">{relativeTime(last.createdAt)}</span>
      </button>
    );
  }
  return (
    <section className="private-comment__talk is-review" aria-label="Talk about this review">
      <div className="private-comment__talk-head">
        <IconButton label="Fold the talk about this review" title="Fold the talk about this review" onClick={() => setOpen(false)}><ChevronDown size={16} aria-hidden="true" /></IconButton>
        <Lock size={16} aria-hidden="true" /><span>Talk about this review</span>
        <span className="private-comments__dim" title="Only you and the reviewer see this talk">Never posted</span>
      </div>
      <CardThread messages={talkOf(messages)} waiting={null} only={REVIEWER} label="Talk about this review" />
      {step !== null && <StepLine step={step} since={Date.parse(review.activeTurn?.startedAt ?? '') || null} now={now} />}
    </section>
  );
}
