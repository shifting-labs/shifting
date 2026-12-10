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
import { useState } from 'react';
import { ArrowUpRight, ChevronLeft, ChevronRight, MessageSquare, MessageSquareText, Undo2 } from 'lucide-react';
import { Button } from '@shifting/ui/slate';
import { IconButton } from '../cards/Card';
import { errorMessage } from '../errorMessage';
import MarkdownBody from '../pulls/MarkdownBody';
import { findingDiff } from '../pulls/commentDiff';
import { findingLines, findingSuggestion, type AgentReviewDto, type ReviewFindingDto } from '../pulls/agent-review/contracts';
import { findingReviewText } from '../pulls/agent-review/model';
import { severityOf } from '../pulls/agent-review/parts';
import type { FindingActions } from '../pulls/agent-review/ReviewFindingCard';
import { DEV, REVIEWER, type ThreadMessage } from './askInCard';
import { CommentDesk, CommentPlace, PrivateTalk, ReviewTick, WordsBox, focusWords, useBetterWords, type CommentDetail } from './CommentDesk';
import { AI_DRAFT, keepWords, pickedWording, useCommentWords, withWording, YOU } from './commentWords';
import { findingStanding, settleEdit, wordsKey, type EditProblem } from './findingWords';
import type { CardKind } from './HomeCard';
import { useHoldScope } from './hold';

const COMMENT: CardKind = { label: 'Review comment', icon: MessageSquareText };
const STARTERS = ['Are you sure?', 'Show me an example', 'How would you fix it?', 'Make it sound like me'];
/** One private comment of a review, open in the window. Mount it once for each comment. */
export function FindingDesk({ review, finding, position, count, problem, retry, actions, busy, source, onOpen, onMove, onBack, onAsk }: {
  review: AgentReviewDto;
  finding: ReviewFindingDto;
  position: number;
  count: number;
  /** Why its last edit is not in the user's review. */
  problem: EditProblem | null;
  retry: () => void;
  actions: FindingActions;
  busy: boolean;
  source: { label: string; tip: string };
  onOpen: () => void;
  /** Goes to the comment before (-1) or after (1). */
  onMove: (step: -1 | 1) => void;
  onBack: () => void;
  /** Asks the reviewer about it, privately. */
  onAsk: (question: string) => void;
}) {
  const scope = useHoldScope();
  const key = wordsKey(review, finding);
  const { item, posted, sending, messages, responding, waits, developing, unanswered, included, publishable, blocked, uncertain } = findingStanding(review, finding);
  const post = scope?.part?.(finding.id);
  const holding = post?.phase === 'held' || post?.phase === 'running';
  const edited = useCommentWords(key, { by: REVIEWER.name, text: findingReviewText(finding) }, item?.body ?? null);
  // Once it is on its way, what was sent is what shows.
  const words = item !== null && (posted || sending) ? { versions: [{ by: YOU, text: item.body }], at: 0, base: null } : edited;
  const { text } = words.versions[words.at];
  const lines = findingLines(finding);
  const diff = findingDiff(finding);
  const [detail, setDetail] = useState<CommentDetail>('code');
  const [form, setForm] = useState<{ kind: 'resolve' | 'fix'; text: string; remember: boolean } | null>(null);
  const [error, setError] = useState<string | null>(null);
  const waitingReason = responding ? 'The reviewer is answering' : waits ? 'Your question waits for the reviewer' : null;
  const stopped = busy || holding || waitingReason !== null;
  // A comment about the whole change joins the review's summary as it is, where its text can be edited.
  const why = posted ? 'It is posted' : sending ? 'Wait until its delivery is confirmed' : holding ? 'It is about to be posted'
    : lines === null ? 'It joins your review’s summary, where you can edit it' : blocked ?? undefined;
  const last = position === count;
  const attempt = (action: () => Promise<void>, then?: () => void) => {
    setError(null);
    void action().then(then, (cause: unknown) => setError(errorMessage(cause)));
  };
  const keep = (next: typeof edited) => keepWords(key, next);
  // An edit of a comment in the review begins from the wording the review has.
  const baseFor = (next: string) => item === null || !included || next.trim() === item.body ? null : edited.base ?? item.body;
  // Only a click puts an agent's words in the box, and nothing is posted.
  const pick = (next: string, by: string) => {
    keep(pickedWording(edited, { by, text: next }, baseFor(next)));
    focusWords();
  };
  const better = useBetterWords({ text, locked: why !== undefined, onPick: next => pick(next, AI_DRAFT),
    load: current => review.number === null ? Promise.resolve([]) : window.bridge.commentWords(current, review.repo, review.number, review.workspaceId) });
  const add = () => attempt(() => actions.onAddToReview(finding, lines === null ? undefined : text.trim()));
  const leaveOut = () => {
    // Out of the review, the words in the box stay as they are.
    keep({ ...edited, base: null });
    attempt(() => actions.onRemoveFromReview(finding));
  };
  const canPost = publishable && lines !== null && !stopped && text.trim() !== '';
  const postNow = () => {
    if (post === undefined || !canPost) return;
    const body = text.trim();
    post.hold({ pending: 'Posting comment', done: 'Comment posted', icon: MessageSquare, tone: 'link' },
      { verdict: body.split('\n')[0] }, () => actions.onPostNow(finding, body));
  };
  const submitForm = () => {
    if (form === null) return;
    const said = form.text.trim();
    if (form.kind === 'resolve') attempt(() => actions.onResolve(finding, said, form.remember), onBack);
    else if (actions.onRequestFix !== undefined && said !== '') attempt(() => actions.onRequestFix?.(finding, said) ?? Promise.resolve(), () => setForm(null));
  };
  const severity = finding.severity === null ? null : severityOf(finding.severity);
  const range = diff === null ? 'the whole change' : `${diff.range[0].toLowerCase()}${diff.range.slice(1)}`;
  const talk: ThreadMessage[] = messages.map(message => ({ id: message.id, mine: message.author === 'USER', text: message.body, at: message.createdAt, failed: false,
    from: message.developerTaskId != null ? DEV : REVIEWER }));
  const paused = waits && review.queuePause !== null ? `${review.queuePause} Resume it in the reviewer’s conversation.`
    : unanswered ? 'The dev agent ended without an answer here. Ask it again, or read its task.' : undefined;
  const hasEvidence = finding.walkthrough != null || finding.evidence.length > 0 || finding.memories.length > 0;
  const trouble = error ?? (post?.phase === 'failed' ? `It was not posted: ${post.failed ?? 'try again'}` : null);

  return (
    <CommentDesk kind={COMMENT} source={source.label} tip={source.tip} onOpen={onOpen} back={{ label: 'All comments', onBack }}
      pager={count > 1 && (
        <span className="comment-desk__pager">
          <IconButton label="Previous comment" title="Previous comment" disabled={position === 1} onClick={() => onMove(-1)}><ChevronLeft size={16} aria-hidden="true" /></IconButton>
          <span>{position} of {count}</span>
          <IconButton label="Next comment" title="Next comment" disabled={last} onClick={() => onMove(1)}><ChevronRight size={16} aria-hidden="true" /></IconButton>
        </span>
      )}
      include={!posted && !sending && (
        <ReviewTick on={included} disabled={stopped || !included && (!publishable || text.trim() === '')} onToggle={included ? leaveOut : add}
          title={waitingReason ?? (included ? 'Posts with your review. Click to leave it out.' : blocked ?? 'Not in your review. Click to add it.')}>
          {included ? 'In my review' : 'Left out'}
        </ReviewTick>
      )}
      words={<>
        <CommentPlace diff={diff} onOpen={lines === null ? undefined : () => actions.onNavigate?.(finding)} detail={better.choosing ? null : detail}
          onDetail={next => { better.close(); setDetail(next); }}
          level={<>
            {severity !== null && <span className={`comment-desk__level is-${severity.toLowerCase()}`}>{severity}</span>}
            {finding.outdated && <span title="The code changed after this was found. This is the code it was found in.">Outdated</span>}
          </>}
          evidence={hasEvidence ? <>
            {finding.walkthrough != null && <MarkdownBody body={finding.walkthrough} repository={review.repo} />}
            {finding.evidence.map(each => (
              <details key={each.ref}><summary title={each.provenance}><code>{each.source}</code><span>{each.explanation}</span></summary><pre>{each.excerpt}</pre></details>
            ))}
            {finding.memories.length > 0 && <div><span>From repository memory</span>{finding.memories.map(memory => <p key={memory.id} title={memory.id}>{memory.line}</p>)}</div>}
          </> : undefined} />
        <WordsBox label={`${posted ? 'Your posted comment' : 'Your comment'} on ${range}`} words={words} locked={why !== undefined} why={why} repository={review.repo} suggestion={findingSuggestion(finding)}
          onWrite={next => keep(withWording(edited, { by: YOU, text: next }, baseFor(next)))}
          onTurn={at => keep({ ...edited, at, base: baseFor(edited.versions[at].text) })}>
          {review.number === null || why !== undefined ? undefined : better.button}
        </WordsBox>
        {better.choices}
        {problem?.theirs != null && (
          <div className="comment-desk__conflict" role="alert">
            <span>Your review now has other words for this comment: “{problem.theirs}”</span>
            <Button variant="outline" size="sm" type="button" onClick={() => settleEdit(key, problem.theirs ?? '', false)}>Use those</Button>
            <Button variant="outline" size="sm" type="button" onClick={() => settleEdit(key, problem.theirs ?? '', true)}>Keep mine</Button>
          </div>
        )}
        {problem?.why != null && (
          <div className="comment-desk__conflict" role="alert">
            <span>Your edit is not in your review yet: {problem.why}</span>
            <Button variant="outline" size="sm" type="button" onClick={retry}>Try again</Button>
          </div>
        )}
        {included && lines !== null && text.trim() === '' && <p className="comment-desk__note" role="status">Your review keeps the last words. Write something, or leave it out.</p>}
        {uncertain && <p className="comment-desk__note" role="alert">Its delivery was not confirmed. Check the pull request, then confirm it in Submit review. It is not sent again by itself.</p>}
      </>}
      talk={<PrivateTalk with={REVIEWER} messages={talk} waiting={responding || waits && review.queuePause === null ? REVIEWER : developing ? DEV : null} starters={STARTERS}
        disabled={waitingReason !== null || review.state === 'CLOSED'} note={paused} use={{ text, locked: why !== undefined, onUse: pick }} onAsk={onAsk}
        tip={review.sourceTaskId == null ? 'Only you and the reviewer see this. Nothing here is posted.'
          : 'You, the reviewer and the dev agent can all read this talk. Nothing here is posted.'} />}
      footer={form !== null ? (
        <form className="comment-desk__form" onSubmit={event => { event.preventDefault(); submitForm(); }}>
          <input autoFocus aria-label={form.kind === 'resolve' ? 'Why it is resolved' : 'What to fix'} value={form.text}
            placeholder={form.kind === 'resolve' ? 'Why is it resolved? (optional)' : 'What should the dev agent fix?'}
            onChange={event => setForm({ ...form, text: event.target.value })}
            onKeyDown={event => { if (event.key === 'Escape') { event.preventDefault(); setForm(null); } }} />
          {form.kind === 'resolve' && lines !== null && (
            <label title={`Saves your reason as a rule agents get for ${lines.path}`}>
              <input type="checkbox" checked={form.remember} onChange={event => setForm({ ...form, remember: event.target.checked })} />Remember this as a rule
            </label>
          )}
          <Button size="sm" type="submit" disabled={stopped || form.text.trim() === '' && (form.kind === 'fix' || form.remember)}>
            {form.kind === 'resolve' ? 'Resolve' : 'Send to the dev agent'}
          </Button>
          <Button variant="ghost" size="sm" type="button" onClick={() => setForm(null)}>Cancel</Button>
        </form>
      ) : <>
        {posted || included || !publishable
          ? <Button size="sm" type="button" onClick={() => last ? onBack() : onMove(1)}>{last ? 'See all comments' : 'Next comment'}</Button>
          : <Button size="sm" type="button" disabled={stopped || text.trim() === ''} title={waitingReason ?? 'Posts when you submit your review'} onClick={add}>Add to my review</Button>}
        {holding ? (
          <Button variant="outline" size="sm" type="button" disabled={post?.phase !== 'held'} onClick={() => post?.undo()}><Undo2 size={14} aria-hidden="true" />Undo</Button>
        ) : !included && !posted && !sending && lines !== null && (
          <Button variant="ghost" size="sm" type="button" disabled={!canPost} title={waitingReason ?? blocked ?? 'Post only this comment now, after 5 seconds with Undo'} onClick={postNow}>Post now</Button>
        )}
        {actions.onRequestFix !== undefined && finding.state === 'OPEN' && (
          <Button variant="ghost" size="sm" type="button" disabled={stopped} title={waitingReason ?? 'Asks the dev agent to fix this'}
            onClick={() => setForm({ kind: 'fix', text: 'Please investigate and address this finding.', remember: false })}>Request fix</Button>
        )}
        {finding.state === 'OPEN' && (
          <Button variant="ghost" size="sm" type="button" disabled={stopped} title={waitingReason ?? 'Closes this comment privately. Nothing is posted.'}
            onClick={() => setForm({ kind: 'resolve', text: '', remember: false })}>Resolve</Button>
        )}
        {post?.phase === 'held' && <span className="comment-desk__status" role="status">Posts in 5 seconds</span>}
        {post?.phase === 'running' && <span className="comment-desk__status" role="status">Posting…</span>}
        {trouble !== null && <span className="comment-desk__error" role="alert">{trouble}</span>}
        <span className="upfront__spacer" />
        {lines !== null && <span className="comment-desk__changes">
          <Button variant="ghost" size="sm" type="button" onClick={() => actions.onNavigate?.(finding)}>View in Changes<ArrowUpRight size={14} aria-hidden="true" /></Button>
        </span>}
      </>} />
  );
}
