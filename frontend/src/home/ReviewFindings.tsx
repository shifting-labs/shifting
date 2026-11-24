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
import { useEffect, useState, type MouseEvent as ReactMouseEvent } from 'react';
import { zoomReference } from '../githubReference';
import { requestPullChanges } from '../pulls/changesRequest';
import { routedPullRequestBridge } from '../pulls/PullRequestWorkspace';
import { findingLines, type AgentReviewDto, type ReviewDraftDto, type ReviewDraftItemDto, type ReviewFindingDto } from '../pulls/agent-review/contracts';
import ReviewFindingCard, { type FindingActions } from '../pulls/agent-review/ReviewFindingCard';
import { draftItemFor, findingPublication, findingReviewText } from '../pulls/agent-review/model';
import { useFindingActions } from '../pulls/agent-review/useFindingActions';
import { AskPill, CardComposer, REVIEWER, useAsk } from './askInCard';

/** The review a card's findings come from, read in full once the card shows, then kept as its actions change it. */
export function useFullReview(reviewId: string | null): [AgentReviewDto | null, (review: AgentReviewDto) => void] {
  const [review, setReview] = useState<AgentReviewDto | null>(null);
  useEffect(() => {
    if (reviewId === null) return;
    let live = true;
    window.bridge.getAgentReview(reviewId).then(read => { if (live) setReview(read); }, () => {});
    return () => { live = false; };
  }, [reviewId]);
  return [review !== null && review.id === reviewId ? review : null, setReview];
}

/**
 * Whether a finding goes out with the card's Post: every finding on a line starts in the review, as the design has it, until the user
 * takes it out; one already sent, or one the review cannot publish yet, does not count.
 */
export function inReview(review: AgentReviewDto, finding: ReviewFindingDto, excluded: ReadonlySet<string>): boolean {
  if (excluded.has(finding.id) || findingLines(finding) === null) return false;
  const kind = findingPublication(review, finding).kind;
  return kind === 'publishable' || kind === 'draft';
}

const virtualId = (finding: ReviewFindingDto) => `home:${finding.id}`;

/**
 * The review as a finding's card should draw it: a finding still in the review shows as a pending comment, as it will be once posted.
 * Nothing is written until the user posts, edits a comment, or acts on the finding.
 */
export function withPending(review: AgentReviewDto, finding: ReviewFindingDto, excluded: ReadonlySet<string>): AgentReviewDto {
  const lines = findingLines(finding);
  if (lines === null || review.number === null || !inReview(review, finding, excluded) || draftItemFor(review.draft, finding.id) !== null) return review;
  const draft: ReviewDraftDto = review.draft ?? { repo: review.repo, number: review.number, body: '', event: 'COMMENT', reviewPublication: null, items: [],
    postedSummaryFindingIds: [], version: 0, updatedAt: new Date(0).toISOString() };
  const item: ReviewDraftItemDto = { id: virtualId(finding), source: 'AGENT_FINDING', findingId: finding.id, findingRevision: finding.revision,
    commitId: finding.validatedHeadSha, path: lines.path, side: lines.side, line: lines.endLine, startLine: lines.startLine === lines.endLine ? null : lines.startLine,
    body: findingReviewText(finding), included: true, published: false, publication: null };
  return { ...review, draft: { ...draft, items: [...draft.items, item] } };
}

/** Opens the pull request over Home at its Changes, scrolled to the finding's lines. */
function openInChanges(review: AgentReviewDto, finding: ReviewFindingDto): void {
  const lines = findingLines(finding);
  if (review.number === null) return;
  if (lines !== null) requestPullChanges(review.repo, review.number, { path: lines.path, side: lines.side, startLine: lines.startLine, endLine: lines.endLine, findingId: finding.id });
  zoomReference({ kind: 'pull', repo: review.repo, number: review.number, workspaceId: review.workspaceId });
}

/**
 * A review card's findings on Home: each is the review's own private finding card, the first open. A finding's Ask moves Home's
 * composer into it, to the reviewer; another finding's header carries it there. Taking a finding out of the review, or putting it
 * back, only changes what the card's Post sends.
 */
export function ReviewFindings({ cardKey, review, findings, excluded, onReview, onExclude }: {
  cardKey: string;
  review: AgentReviewDto;
  /** The open findings the card shows, the most severe first. */
  findings: { id: string }[];
  excluded: ReadonlySet<string>;
  onReview: (review: AgentReviewDto) => void;
  onExclude: (findingId: string, out: boolean) => void;
}) {
  const ask = useAsk();
  const { actions, error } = useFindingActions({ review, onReviewChange: onReview, onNavigate: finding => openInChanges(review, finding) });
  const shown = findings.flatMap(each => review.findings.find(finding => finding.id === each.id) ?? []);
  const own: FindingActions = {
    ...actions,
    onAddToReview: async finding => onExclude(finding.id, false),
    onRemoveFromReview: async finding => {
      // A comment the user already saved in the pull request's review leaves it there too.
      if (draftItemFor(review.draft, finding.id) !== null) await actions.onRemoveFromReview(finding);
      onExclude(finding.id, true);
    },
    onEditDraft: async (finding, body, version) => {
      if (draftItemFor(review.draft, finding.id) !== null || review.number === null) { await actions.onEditDraft(finding, body, version); return; }
      // Editing a comment that is only pending here saves it in the review first, with the user's words.
      const bridge = routedPullRequestBridge(window.bridge, review.workspaceId);
      const draft = await bridge.addReviewDraftFinding(review.repo, review.number, review.draft?.version ?? 0, review.id, finding.id);
      const item = draft.items.find(each => each.findingId === finding.id);
      if (item !== undefined) await bridge.editReviewDraftComment(review.repo, review.number, draft.version, item.id, body, true);
      onReview(await window.bridge.getAgentReview(review.id));
    },
  };
  // While the composer is in one of these findings, another one's header opens that finding and carries the composer there.
  const carry = (event: ReactMouseEvent<HTMLElement>, finding: ReviewFindingDto) => {
    const head = event.target instanceof Element ? event.target.closest('summary.lrc__head') : null;
    if (head === null || ask.id === null || !ask.id.startsWith(`${cardKey}:`)) return;
    event.preventDefault();
    const details = head.parentElement;
    if (details instanceof HTMLDetailsElement) details.open = true;
    ask.move({ type: 'header', card: cardKey, finding: finding.id });
  };
  return (
    <div className="upfront-findings">
      {shown.map((finding, index) => {
        const id = `${cardKey}:${finding.id}`;
        const active = ask.id === id;
        const lines = findingLines(finding);
        const place = lines === null ? 'whole change' : `${lines.path.slice(lines.path.lastIndexOf('/') + 1)}:${lines.startLine}`;
        return (
          <div key={finding.id} className={`upfront-finding${active ? ' is-asking' : ''}`} onClickCapture={event => carry(event, finding)}>
            <ReviewFindingCard review={withPending(review, finding, excluded)} finding={finding} viewerLogin={ask.viewer?.login ?? ''} viewerAvatarUrl={ask.viewer?.avatarUrl ?? null}
              projection="review" actions={own} defaultOpen={index === 0}
              ask={{
                active,
                pill: <AskPill id={id} placeholder="Ask the reviewer about this finding…" />,
                composer: active ? <CardComposer id={id} answerer={REVIEWER} about={`${finding.label} · ${place}`} placeholder="Ask the reviewer about this finding…"
                  error={null} busy={false} onSend={text => actions.onAsk(finding, text).then(() => true, () => false)} /> : null,
              }} />
          </div>
        );
      })}
      {error !== null && <div className="assistant-card__fail" role="alert">{error}</div>}
    </div>
  );
}
