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
import { createPortal } from 'react-dom';
import { ChevronRight, Lock } from 'lucide-react';
import { Button } from '@shifting/ui/slate';
import { followAgentReview } from '../agents/agentConversations';
import { plainLine } from '../assistant/Cards';
import { errorMessage } from '../errorMessage';
import { zoomReference } from '../githubReference';
import { requestPullChanges } from '../pulls/changesRequest';
import { findingDiff } from '../pulls/commentDiff';
import { findingLines, type AgentReviewDto, type ReviewFindingDto } from '../pulls/agent-review/contracts';
import { findingReviewText, mergeReviewFindings, messagesFor } from '../pulls/agent-review/model';
import { severityOf } from '../pulls/agent-review/parts';
import { useFindingActions } from '../pulls/agent-review/useFindingActions';
import { DEV, REVIEWER, namedFirst, useAsk, withoutName, type CardAgent } from './askInCard';
import { focusComposer, returnWords, useAskTarget, useShownPlace } from './askTarget';
import { DeskSlot, ReviewTick } from './CommentDesk';
import { useHoldScope } from './hold';
import { keepWords, keptWords, useWordsRevision, withWordsNow } from './commentWords';
import { FindingDesk } from './FindingDesk';
import { boxText, findingStanding, listedText, useSavedEdits, wordsKey } from './findingWords';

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

/** Opens the pull request over Home. */
function openPull(review: AgentReviewDto): void {
  if (review.number !== null) zoomReference({ kind: 'pull', repo: review.repo, number: review.number, workspaceId: review.workspaceId, reviewId: review.id });
}

/** Opens the pull request over Home at its Changes, scrolled to the finding's lines. */
function openInChanges(review: AgentReviewDto, finding: ReviewFindingDto): void {
  const lines = findingLines(finding);
  if (review.number === null) return;
  if (lines !== null) requestPullChanges(review.repo, review.number, { path: lines.path, side: lines.side, startLine: lines.startLine, endLine: lines.endLine, findingId: finding.id });
  openPull(review);
}

/**
 * A review card's comments on Home, a row each with the words that post, where they are, and whether they go out with the user's review. A
 * row opens its comment in the window, where Home's composer asks its reviewer about it, privately.
 */
const DEVELOPER: CardAgent[] = [{ mention: 'dev', who: DEV, detail: 'Ask the dev agent. It reads this talk, and answers here.' }];

export function ReviewFindings({ cardKey, review, findings, onReview, mine: own = false }: {
  cardKey: string;
  review: AgentReviewDto;
  /** The open findings the card shows, the most severe first. */
  findings: { id: string }[];
  onReview: (review: AgentReviewDto) => void;
  /** The pull request is the user's own, so its dev agent can be asked too. Both agents already read a comment's one talk. */
  mine?: boolean;
}) {
  const ask = useAsk();
  const scope = useHoldScope();
  useWordsRevision();
  const place = useShownPlace('comment');
  const { busy, actions } = useFindingActions({ review, onReviewChange: onReview, onNavigate: finding => openInChanges(review, finding) });
  const [error, setError] = useState<string | null>(null);
  const idOf = (finding: ReviewFindingDto) => `${cardKey}:${finding.id}`;
  const asked = review.findings.find(finding => ask.id === idOf(finding));
  const listed = findings.flatMap(each => review.findings.find(finding => finding.id === each.id) ?? []);
  // The open comment stays open when it leaves the list, such as once it is posted.
  const shown = asked === undefined || listed.includes(asked) ? listed : [...listed, asked];
  const edits = useSavedEdits({ review, findings: shown, busy, onEditDraft: actions.onEditDraft });
  const at = asked === undefined ? -1 : shown.indexOf(asked);
  // Asking about a comment goes straight to its agent, whose answer joins the comment's private thread. It has no way to post.
  const [refused, setRefused] = useState<{ finding: string; why: string } | null>(null);
  const agents = own && review.number !== null ? DEVELOPER : [];
  const askAgent = (finding: ReviewFindingDto, asked: string): Promise<boolean> => {
    setRefused(null);
    // With one agent, a name typed first is the user's own words.
    const developer = agents.length > 0 && namedFirst(asked) === 'dev' ? actions.onAskDeveloper : undefined;
    const text = developer === undefined ? asked : withoutName(asked);
    const known = [findingReviewText(finding), ...messagesFor(review, finding.id).map(message => message.body)];
    return (developer ?? actions.onAsk)(finding, withWordsNow(text, boxText(review, finding), known)).then(() => true, (failure: unknown) => {
      setRefused({ finding: finding.id, why: errorMessage(failure) });
      return false;
    });
  };
  const source = review.number === null ? { label: 'this review', tip: review.repo } : { label: `#${review.number}`, tip: `${review.repo}#${review.number}` };
  const diff = asked === undefined ? null : findingDiff(asked);
  useAskTarget(asked === undefined ? null : {
    id: idOf(asked),
    about: source,
    comment: { label: diff === null ? 'Whole change' : diff.range },
    answerer: REVIEWER, agents, quick: [], busy: false, error: refused?.finding === asked.id ? refused.why : null,
    onSend: text => askAgent(asked, text),
  }, 'comment');
  const open = (finding: ReviewFindingDto) => {
    ask.enter(idOf(finding));
    focusComposer();
  };
  const toggle = (finding: ReviewFindingDto, included: boolean) => {
    setError(null);
    const text = listedText(review, finding);
    const words = keptWords(wordsKey(review, finding));
    // Out of the review, an edit of it stays as the comment's words.
    if (included && words !== null) keepWords(wordsKey(review, finding), { ...words, base: null });
    void (included ? actions.onRemoveFromReview(finding) : actions.onAddToReview(finding, finding.path === null ? undefined : text))
      .catch((cause: unknown) => setError(errorMessage(cause)));
  };
  const mine = shown.filter(finding => findingStanding(review, finding).included).length;
  return (
    <div className="upfront-findings">
      <div className="upfront-findings__head">
        <span>{shown.length === 1 ? 'Your comment' : 'Your comments'}</span>
        {shown.length > 1 && <span title="How many of these comments go out with your review">{mine} of {shown.length} in your review</span>}
        <span className="upfront__spacer" />
        {shown.length > 1 && <Button variant="ghost" size="sm" type="button" onClick={() => open(shown[0])}>Read one by one</Button>}
      </div>
      <div className="comment-rows" role="list" aria-label="Comments">
        {shown.map(finding => {
          const { included, publishable, blocked, posted, sending, messages, responding, waits } = findingStanding(review, finding);
          const text = listedText(review, finding);
          const where = findingDiff(finding);
          const file = where?.path?.slice(where.path.lastIndexOf('/') + 1);
          const severity = finding.severity === null ? null : severityOf(finding.severity);
          const phase = scope?.part?.(finding.id).phase ?? null;
          const posting = phase === 'held' || phase === 'running';
          const state = posting ? 'Posting' : posted ? 'Posted' : sending ? 'Sending' : phase === 'failed' ? 'Not posted' : finding.outdated ? 'Outdated' : null;
          const tick = included ? 'In my review. Click to leave it out.' : blocked ?? 'Left out. Click to add it to your review.';
          return (
            <div key={finding.id} className="comment-row" role="listitem" data-finding-id={finding.id}>
              <ReviewTick on={included} disabled={busy || responding || waits || posting || posted || sending || !included && !publishable || scope?.acting !== undefined} title={tick}
                label={`${finding.label}: ${tick}`} onToggle={() => toggle(finding, included)} />
              <button type="button" className="comment-row__open" title="Read, edit or talk about this comment" onClick={() => open(finding)}>
                <span className="comment-row__said">
                  <span className="comment-row__text">{plainLine(text.split('\n').find(line => line.trim() !== '') ?? '')}</span>
                  <span className="comment-row__place">
                    {file !== undefined && <code title={where?.path ?? undefined}>{file}</code>}
                    <span>{where?.range ?? 'Whole change'}</span>
                    {messages.length > 0 && <span title="Private messages about this comment"><Lock size={12} aria-hidden="true" />{messages.length}</span>}
                    {state !== null && <span>{state}</span>}
                  </span>
                </span>
                {severity !== null && <span className={`comment-desk__level is-${severity.toLowerCase()}`}>{severity}</span>}
                <ChevronRight size={16} aria-hidden="true" />
              </button>
              {asked?.id === finding.id && <DeskSlot />}
            </div>
          );
        })}
      </div>
      {edits.problem !== null && edits.problem.finding !== asked && (
        <div className="assistant-card__fail" role="alert">Your edit of {edits.problem.finding.label} is not in your review yet. Open it to choose its words.</div>
      )}
      {error !== null && <div className="assistant-card__fail" role="alert">{error}</div>}
      {asked !== undefined && place !== null && createPortal(
        <FindingDesk key={asked.id} review={review} finding={asked} position={at + 1} count={shown.length} actions={actions} busy={busy} source={source}
          problem={edits.problem?.finding.id === asked.id ? edits.problem : null} retry={edits.retry} onBack={ask.leave}
          onOpen={() => openPull(review)}
          onMove={step => { const next = shown[at + step]; if (next !== undefined) ask.move({ type: 'header', card: cardKey, finding: next.id }); }}
          onAsk={question => { void askAgent(asked, question).then(sent => { if (!sent) returnWords(idOf(asked), question); }); }} />, place)}
    </div>
  );
}
