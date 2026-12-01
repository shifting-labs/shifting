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
import { useCallback, useEffect, useState, type MouseEvent as ReactMouseEvent } from 'react';
import { followAgentReview } from '../agents/agentConversations';
import { errorMessage } from '../errorMessage';
import { zoomReference } from '../githubReference';
import { requestPullChanges } from '../pulls/changesRequest';
import { findingLines, type AgentReviewDto, type ReviewFindingDto } from '../pulls/agent-review/contracts';
import ReviewFindingCard from '../pulls/agent-review/ReviewFindingCard';
import { draftItemFor, mergeReviewFindings } from '../pulls/agent-review/model';
import { useFindingActions } from '../pulls/agent-review/useFindingActions';
import { AskPill, REVIEWER, useAsk } from './askInCard';
import { useAskTarget } from './askTarget';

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

/** Opens the pull request over Home at its Changes, scrolled to the finding's lines. */
function openInChanges(review: AgentReviewDto, finding: ReviewFindingDto): void {
  const lines = findingLines(finding);
  if (review.number === null) return;
  if (lines !== null) requestPullChanges(review.repo, review.number, { path: lines.path, side: lines.side, startLine: lines.startLine, endLine: lines.endLine, findingId: finding.id });
  zoomReference({ kind: 'pull', repo: review.repo, number: review.number, workspaceId: review.workspaceId, reviewId: review.id });
}

/**
 * A review card's findings on Home: each is the review's own private finding card, the first open. A finding's Ask puts Home's
 * composer on it, to the reviewer; another finding's header carries it there.
 */
export function ReviewFindings({ cardKey, review, findings, onReview }: {
  cardKey: string;
  review: AgentReviewDto;
  /** The open findings the card shows, the most severe first. */
  findings: { id: string }[];
  onReview: (review: AgentReviewDto) => void;
}) {
  const ask = useAsk();
  const found = useFindingActions({ review, onReviewChange: onReview, onNavigate: finding => openInChanges(review, finding) });
  const { busy, error, actions } = found;
  // Open all and Fold all draw every card again, opened or folded; until then the first is open.
  const [all, setAll] = useState<{ open: boolean; turn: number } | null>(null);
  const shown = findings.flatMap(each => review.findings.find(finding => finding.id === each.id) ?? []);
  // While the composer is in one of these findings, another one's header opens that finding and carries the composer there.
  const carry = (event: ReactMouseEvent<HTMLElement>, finding: ReviewFindingDto) => {
    const head = event.target instanceof Element ? event.target.closest('summary.fc__head') : null;
    if (head === null || ask.id === null || !ask.id.startsWith(`${cardKey}:`)) return;
    event.preventDefault();
    const details = head.parentElement;
    if (details instanceof HTMLDetailsElement) details.open = true;
    ask.move({ type: 'header', card: cardKey, finding: finding.id });
  };
  // Asking about a comment goes straight to the reviewer, whose answer joins the comment's private thread.
  const asked = ask.id?.startsWith(`${cardKey}:`) === true ? shown.find(finding => ask.id === `${cardKey}:${finding.id}`) : undefined;
  const at = asked === undefined ? null : findingLines(asked);
  const [refused, setRefused] = useState<{ finding: string; why: string } | null>(null);
  useAskTarget(asked === undefined ? null : {
    id: `${cardKey}:${asked.id}`,
    about: review.number === null ? { label: 'this review', tip: review.repo } : { label: `#${review.number}`, tip: `${review.repo}#${review.number}` },
    comment: { label: `${asked.label} · ${at === null ? 'whole change' : `${at.path.slice(at.path.lastIndexOf('/') + 1)}:${at.startLine}`}`, onLeave: ask.leave },
    answerer: REVIEWER, agents: [], quick: [], busy: false, error: refused?.finding === asked.id ? refused.why : null,
    onSend: text => {
      setRefused(null);
      return actions.onAsk(asked, text).then(() => true, (failure: unknown) => {
        setRefused({ finding: asked.id, why: errorMessage(failure) });
        return false;
      });
    },
  }, 'comment');
  const mine = shown.filter(finding => { const item = draftItemFor(review.draft, finding.id); return item !== null && !item.published; }).length;
  return (
    <div className="upfront-findings">
      <div className="upfront-findings__head">
        <span className="upfront-findings__label">{shown.length === 1 ? 'Your comment' : 'Your comments'}</span>
        {shown.length > 1 && <>
          <span title="How many of these comments go out with your review">{mine} of {shown.length} in your review</span>
          <span className="upfront__spacer" />
          <button type="button" className="upfront-findings__all" onClick={() => setAll(current => ({ open: true, turn: (current?.turn ?? 0) + 1 }))}>Open all</button>
          <button type="button" className="upfront-findings__all" onClick={() => setAll(current => ({ open: false, turn: (current?.turn ?? 0) + 1 }))}>Fold all</button>
        </>}
      </div>
      {shown.map((finding, index) => {
        const id = `${cardKey}:${finding.id}`;
        return (
          <div key={`${finding.id}:${all?.turn ?? 0}`} className={`upfront-finding${finding === asked ? ' is-asking' : ''}`} onClickCapture={event => carry(event, finding)}>
            <ReviewFindingCard review={review} finding={finding} viewerLogin={ask.viewer?.login ?? ''} viewerAvatarUrl={ask.viewer?.avatarUrl ?? null}
              place="home" actions={actions} busy={busy} defaultOpen={all?.open ?? index === 0}
              ask={<AskPill id={id} placeholder="Ask the reviewer about this comment…" />} />
          </div>
        );
      })}
      {error !== null && <div className="assistant-card__fail" role="alert">{error}</div>}
    </div>
  );
}
