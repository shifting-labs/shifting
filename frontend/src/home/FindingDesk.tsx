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
import { useEffect, useRef, useState } from 'react';
import { ArrowUpRight, ChevronLeft, ChevronRight, MessageSquare, MessageSquareText, Undo2 } from 'lucide-react';
import { Button } from '@shifting/ui/slate';
import { IconButton } from '../cards/Card';
import { errorMessage } from '../errorMessage';
import MarkdownBody from '../pulls/MarkdownBody';
import { findingDiff } from '../pulls/commentDiff';
import { findingLines, findingSuggestion, type AgentReviewDto, type ReviewFindingDto } from '../pulls/agent-review/contracts';
import { draftItemFor, findingPublication, findingReviewText, messagesFor, queued } from '../pulls/agent-review/model';
import { severityOf } from '../pulls/agent-review/parts';
import type { FindingActions } from '../pulls/agent-review/ReviewFindingCard';
import { DEV, REVIEWER, type ThreadMessage } from './askInCard';
import { CommentDesk, CommentPlace, PrivateTalk, ReviewTick, WordsBox, focusWords, useBetterWords, type CommentDetail } from './CommentDesk';
import { AI_DRAFT, keepWords, keptWords, pickedWording, useCommentWords, useWordsRevision, withWording, YOU } from './commentWords';
import type { CardKind } from './HomeCard';
import { useHoldScope } from './hold';

const COMMENT: CardKind = { label: 'Review comment', icon: MessageSquareText };
const STARTERS = ['Are you sure?', 'Show me an example', 'How would you fix it?', 'Make it sound like me'];
/** How long typing rests before an edit goes to the user's review. */
const SAVE_MS = 600;

/** The words of a comment are kept under its review and its own id. */
export const wordsKey = (review: AgentReviewDto, finding: ReviewFindingDto): string => `${review.id}:${finding.id}`;

/** Where a comment stands with the user's review, as its list row and its open card both say. */
export function findingStanding(review: AgentReviewDto, finding: ReviewFindingDto) {
  const publication = findingPublication(review, finding);
  const item = draftItemFor(review.draft, finding.id);
  const posted = publication.kind === 'published' || review.draft?.postedSummaryFindingIds.includes(finding.id) === true;
  const sending = publication.kind === 'sending' || publication.kind === 'uncertain';
  const messages = messagesFor(review, finding.id);
  const asked = messages.filter(message => message.author === 'USER');
  const responding = review.state === 'OPEN' && (review.activeTurn?.state === 'ACCEPTED' || review.activeTurn?.state === 'RUNNING')
    && asked.some(message => message.turnId === review.activeTurn?.id && !queued(review, message));
  const waits = review.state === 'OPEN' && asked.some(message => queued(review, message));
  const developer = asked.filter(message => message.developerTaskId != null).at(-1);
  const developing = developer?.developerAnswering === true;
  // Its turn ended, and nothing of it is here.
  const unanswered = developer !== undefined && !developing
    && !messages.some(message => message.author === 'AGENT' && message.developerTaskId === developer.developerTaskId && Date.parse(message.createdAt) >= Date.parse(developer.createdAt));
  return {
    item, posted, sending, messages, responding, waits, developing, unanswered,
    included: publication.kind === 'draft' || publication.kind === 'inReviewText',
    publishable: publication.kind === 'publishable',
    blocked: publication.kind === 'blocked' ? publication.reason : null,
    uncertain: publication.kind === 'uncertain',
  };
}

/** An edit the user's review has a newer wording for, so it must not replace that one unseen. */
export type EditProblem = { finding: ReviewFindingDto; why: string | null; theirs: string | null };

/**
 * Saves the edits of comments in the user's review once typing rests, also after their card closed. An edit began from the wording the
 * review had then; when the review has another one by now, it is not saved until the user chose.
 */
export function useSavedEdits({ review, findings, busy, onEditDraft }: {
  review: AgentReviewDto;
  findings: readonly ReviewFindingDto[];
  /** Another action is at work; the edit waits for what it leaves. */
  busy: boolean;
  onEditDraft: FindingActions['onEditDraft'];
}): { problem: EditProblem | null; retry: () => void } {
  useWordsRevision();
  const [saving, setSaving] = useState<{ key: string; text: string } | null>(null);
  const [failed, setFailed] = useState<{ key: string; text: string; version: number; why: string } | null>(null);
  const version = review.draft?.version ?? 0;
  const edits = findings.flatMap(finding => {
    const key = wordsKey(review, finding);
    const words = keptWords(key);
    const item = draftItemFor(review.draft, finding.id);
    if (words === null || words.base === null || item === null || item.published || item.publication != null) return [];
    // A review keeps its comments without the spaces around them.
    return [{ finding, key, base: words.base, text: words.versions[words.at].text.trim(), item }];
  });
  // While an edit is being saved, the review can already show it.
  const conflict = edits.find(edit => edit.item.body !== edit.base && edit.item.body !== edit.text
    && !(saving?.key === edit.key && saving.text === edit.item.body));
  const next = edits.find(edit => edit.item.body === edit.text || edit.item.body === edit.base && edit.text !== ''
    // Once the review changed, what it refused before can be saved.
    && !(failed?.key === edit.key && failed.text === edit.text && failed.version === version));
  const save = () => {
    if (next === undefined || saving !== null) return;
    const { finding, key, text, item } = next;
    const done = () => {
      const now = keptWords(key);
      // Typed on meanwhile, the rest is an edit of what was just saved.
      if (now !== null) keepWords(key, { ...now, base: now.versions[now.at].text.trim() === text ? null : text });
      setFailed(null);
    };
    if (item.body === text) { done(); return; }
    setSaving({ key, text });
    void onEditDraft(finding, text, version)
      .then(done, (cause: unknown) => setFailed({ key, text, version, why: errorMessage(cause) }))
      .finally(() => setSaving(null));
  };
  const latest = useRef(save);
  useEffect(() => { latest.current = save; });
  const waiting = next === undefined || saving !== null || busy ? null : JSON.stringify([next.key, next.text, next.item.body]);
  useEffect(() => {
    if (waiting === null) return;
    const timer = window.setTimeout(() => latest.current(), SAVE_MS);
    return () => window.clearTimeout(timer);
  }, [waiting]);
  // A card that closes before typing rested still saves the edit.
  useEffect(() => () => latest.current(), []);
  const unsaved = failed === null ? undefined : edits.find(edit => edit.key === failed.key && edit.text === failed.text);
  return {
    problem: conflict !== undefined ? { finding: conflict.finding, why: null, theirs: conflict.item.body }
      : unsaved !== undefined && failed !== null ? { finding: unsaved.finding, why: failed.why, theirs: null } : null,
    retry: () => setFailed(null),
  };
}

/** Uses the wording the review has, or keeps the user's and lets it replace that one, now that they have seen it. */
export function settleEdit(key: string, theirs: string, mine: boolean): void {
  const words = keptWords(key);
  if (words === null) return;
  if (mine) { keepWords(key, { ...words, base: theirs }); return; }
  const at = words.versions.findIndex(each => each.text.trim() === theirs);
  keepWords(key, at >= 0 ? { ...words, at, base: null } : { versions: [...words.versions, { by: YOU, text: theirs }], at: words.versions.length, base: null });
}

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

/** The words in a comment's box, open or not. */
export function boxText(review: AgentReviewDto, finding: ReviewFindingDto): string {
  const item = draftItemFor(review.draft, finding.id);
  const words = keptWords(wordsKey(review, finding));
  return words !== null && (item === null || words.base !== null) ? words.versions[words.at].text : item?.body ?? findingReviewText(finding);
}

/** A comment's words in the list: what posts with the user's review, else what its box holds. */
export function listedText(review: AgentReviewDto, finding: ReviewFindingDto): string {
  const item = draftItemFor(review.draft, finding.id);
  if (item !== null) return item.body;
  const words = keptWords(wordsKey(review, finding));
  return words === null ? findingReviewText(finding) : words.versions[words.at].text;
}
