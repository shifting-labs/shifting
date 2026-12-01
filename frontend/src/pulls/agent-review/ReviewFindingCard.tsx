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
import { useReviewDraft } from '../ReviewDrafts';
import { useState, type ReactNode } from 'react';
import {
  ArrowUpRight, BookOpen, ChevronDown, CircleCheck, Clock, Code, Copy, Database, Layers, Link2, Lock, MoreHorizontal, Pencil, Undo2, Wrench, Check,
} from 'lucide-react';
import Avatar from '../../Avatar';
import MarkdownBody, { markdownBlocks, type SuggestionBase } from '../MarkdownBody';
import CodeExcerpt from '../CodeExcerpt';
import { commentIndexTarget } from '../ReviewCommentIndex';
import { findingConversation } from '../local-review/conversation';
import ReviewComposer from './ReviewComposer';
import ReviewThread from './ReviewThread';
import { findingLines } from './contracts';
import type { AgentReviewDto, ReviewFindingDto } from './contracts';
import { askLabel, draftItemFor, findingPublication, findingReviewText, messagesFor, queued, shortSha } from './model';
import { MenuButton, SeverityTile, severityOf } from './parts';

export type FindingActions = {
  onRequestFix?: (finding: ReviewFindingDto, instruction: string) => Promise<void>;
  onAsk: (finding: ReviewFindingDto, message: string) => Promise<void>;
  /** Asks the dev agent of the user's own pull request, whose answer joins the finding's talk. */
  onAskDeveloper?: (finding: ReviewFindingDto, message: string) => Promise<void>;
  /** Resolves the finding privately; with remember, the reason is also kept as the user's rule for the finding's file. */
  onResolve: (finding: ReviewFindingDto, reason: string, remember?: boolean) => Promise<void>;
  onReopen: (finding: ReviewFindingDto) => Promise<void>;
  /** Adds the finding to the pending review, with `body` as its text when the user edited it first. */
  onAddToReview: (finding: ReviewFindingDto, body?: string) => Promise<void>;
  onPostNow: (finding: ReviewFindingDto, body: string) => Promise<void>;
  /** Saves against the draft version Edit opened on, so a change made meanwhile conflicts instead of being overwritten. */
  onEditDraft: (finding: ReviewFindingDto, body: string, expectedVersion: number) => Promise<void>;
  onRemoveFromReview: (finding: ReviewFindingDto) => Promise<void>;
  /** Opens the finding at its diff location, or returns to its card from Changes; absent when there is nowhere to go. */
  onNavigate?: (finding: ReviewFindingDto) => void;
};

/** Where the card is drawn: Summary, under its line in Changes, below a file in Changes, or inside a pull request's card on Home. */
export type FindingPlace = 'summary' | 'inline' | 'file' | 'home';

// An excerpt longer than this folds; a narrow card folds two lines sooner, which the stylesheet does.
const EXCERPT_LINES = 8;
const NARROW_EXCERPT_LINES = 6;

/** The first sentence of a comment as plain words, for the one row a folded card has. */
function firstLine(body: string): string {
  const text = body.replace(/```[\s\S]*?```/g, ' ').replace(/[`*_>#]/g, '').replace(/\s+/g, ' ').trim();
  return text.split(/(?<=[.!?])\s/)[0] ?? text;
}

/**
 * One finding: where it is, the comment that would be posted, the code it is about, and what can be done with it.
 *
 * The same card is drawn on every surface, with one finding ID and one discussion. A card under its own diff line leaves
 * out the path and the code those rows already show, and a card on Home starts as one row.
 */
export default function ReviewFindingCard({
  review,
  finding,
  viewerLogin,
  viewerAvatarUrl,
  place = 'summary',
  actions,
  busy = false,
  defaultOpen,
  ask,
}: {
  review: AgentReviewDto;
  finding: ReviewFindingDto;
  viewerLogin: string;
  viewerAvatarUrl: string | null;
  place?: FindingPlace;
  actions: FindingActions;
  busy?: boolean;
  /** Resolved and withdrawn findings start as one row unless told otherwise. */
  defaultOpen?: boolean;
  /** What puts Home's composer on this comment, in place of the card's own Ask; it closes the private thread. */
  ask?: ReactNode;
}) {
  const [walkthroughOpen, setWalkthroughOpen] = useState(false);
  const [evidenceOpen, setEvidenceOpen] = useState(false);
  const [memoryOpen, setMemoryOpen] = useState(false);
  const [allLines, setAllLines] = useState(false);
  const [composer, setComposer] = useReviewDraft<'ask' | 'resolve' | 'post' | 'draft' | 'fix' | null>(`finding:${finding.id}:composer`, null);
  const [fixSent, setFixSent] = useState(false);
  const [copied, setCopied] = useState(false);
  const [remember, setRemember] = useReviewDraft(`finding:${finding.id}:remember`, false);
  const [text, setText] = useReviewDraft(`finding:${finding.id}:text`, '');
  const [editVersion, setEditVersion] = useReviewDraft<number | null>(`finding:${finding.id}:version`, null);
  const [error, setError] = useState<string | null>(null);
  const publication = findingPublication(review, finding);
  const awaitingConfirmation = publication.kind === 'sending' || publication.kind === 'uncertain';
  const messages = messagesFor(review, finding.id);
  const responding = review.state === 'OPEN' && (review.activeTurn?.state === 'ACCEPTED' || review.activeTurn?.state === 'RUNNING')
    && messages.some(message => message.author === 'USER' && message.turnId === review.activeTurn?.id && !queued(review, message));
  const waitingReason = responding ? 'Agent responding'
    : review.state === 'OPEN' && messages.some(message => message.author === 'USER' && queued(review, message)) ? 'Question queued' : null;
  const actionsDisabled = busy || waitingReason !== null;
  const item = draftItemFor(review.draft, finding.id);
  const reviewText = item === null && finding.path === null && review.draft?.body.includes(finding.body.trim()) ? review.draft.body : null;
  // The text that would post: the user's own edit once the finding is in their review.
  const outgoingBody = reviewText ?? (item !== null && !item.published ? item.body : null);
  // Null for a finding about the whole pull request, such as a commit message: it has no code, no suggestion and no line to post on.
  const lines = findingLines(finding);
  const suggestion: SuggestionBase | undefined = lines !== null && lines.side === 'RIGHT'
    ? { startLine: lines.startLine, lines: finding.excerpt }
    : undefined;
  const withdrawn = finding.state === 'WITHDRAWN';
  const resolved = finding.state === 'RESOLVED';
  const posted = publication.kind === 'published' || review.draft?.postedSummaryFindingIds.includes(finding.id) === true;
  const mine = publication.kind === 'draft' || publication.kind === 'inReviewText';
  const provisional = publication.kind === 'blocked' && publication.reason.startsWith('Publishing unlocks');
  const home = place === 'home';
  // Deleted ranges can omit intervening context; do not invent their individual line numbers.
  const completeExcerpt = lines !== null && finding.excerpt.length === lines.endLine - lines.startLine + 1;
  const span = lines === null ? '' : lines.startLine === lines.endLine ? `${lines.startLine}` : `${lines.startLine}–${lines.endLine}`;
  const cut = lines === null ? -1 : lines.path.lastIndexOf('/');
  const file = lines === null ? '' : lines.path.slice(cut + 1);
  const severity = severityOf(finding.severity);

  const openComposer = (kind: Exclude<typeof composer, null>, initial: string) => {
    if (actionsDisabled) return;
    setError(null);
    setComposer(kind);
    setText(initial);
  };
  const close = () => {
    setError(null);
    setComposer(null);
    setText('');
    setRemember(false);
    setEditVersion(null);
  };
  const attempt = async (action: () => Promise<void>, failure: string) => {
    setError(null);
    try { await action(); return true; }
    catch (cause) { setError(cause instanceof Error ? cause.message : failure); return false; }
  };
  const submit = async () => {
    const body = text.trim();
    if (actionsDisabled || (composer === 'post' && awaitingConfirmation)
      || (body === '' && !(composer === 'resolve' && !remember) && !(composer === 'draft' && reviewText !== null))) return;
    if (await attempt(async () => {
      if (composer === 'fix') { await actions.onRequestFix?.(finding, body); setFixSent(true); }
      if (composer === 'ask') await actions.onAsk(finding, body);
      if (composer === 'resolve') await actions.onResolve(finding, body, remember);
      if (composer === 'post') await actions.onPostNow(finding, body);
      if (composer === 'draft') await actions.onEditDraft(finding, body, editVersion ?? review.draft?.version ?? 0);
    }, 'Could not send your message.')) close();
  };
  const add = (body?: string) => {
    if (actionsDisabled) return;
    void attempt(() => actions.onAddToReview(finding, body), 'Could not add this finding to your review.').then(done => { if (done && body !== undefined) close(); });
  };
  const remove = () => {
    if (actionsDisabled || awaitingConfirmation) return;
    void attempt(() => actions.onRemoveFromReview(finding), 'Could not remove this comment.');
  };
  const postNow = () => {
    if (actionsDisabled || awaitingConfirmation) return;
    void attempt(() => actions.onPostNow(finding, findingReviewText(finding)), 'Could not post this comment.');
  };
  const copy = () => {
    setCopied(false);
    void navigator.clipboard.writeText(findingConversation(review, finding)).then(() => setCopied(true), () => setError('Could not copy. Try again.'));
  };

  type Chip = { tone: string; icon: typeof Check; label: string; tip: string };
  const chipOf = ({ tone, icon: Icon, label, tip }: Chip, when = '') => <span className={`sm-chip is-${tone}${when}`} title={tip}>
    <Icon size={12} strokeWidth={1.5} aria-hidden="true" />{label}</span>;
  // What happened to the finding leads its one row; where its comment stands shows once it is open.
  const closed: Chip | null = resolved ? { tone: 'resolved', icon: CircleCheck, label: 'Resolved', tip: finding.resolvedByTaskId != null ? 'Resolved by the developer' : 'Resolved by you' }
    : withdrawn ? { tone: 'withdrawn', icon: Undo2, label: 'Withdrawn', tip: 'Withdrawn by the reviewer' } : null;
  const standing: Chip | null = posted ? { tone: 'posted', icon: ArrowUpRight, label: 'Posted', tip: 'Posted on GitHub under your name' }
    : publication.kind === 'uncertain' ? { tone: 'outdated', icon: Clock, label: 'Unconfirmed', tip: 'GitHub did not confirm this comment' }
      : publication.kind === 'sending' ? { tone: 'posted', icon: Clock, label: 'Sending', tip: 'Being posted on GitHub' }
        : closed !== null ? null
          : provisional ? { tone: 'prov', icon: Clock, label: 'Provisional', tip: 'Found while the review still runs. It can change or be withdrawn.' }
            : finding.outdated ? { tone: 'outdated', icon: Clock, label: 'Outdated', tip: `The code changed after this was found at ${shortSha(finding.validatedHeadSha)}.` }
              : mine ? { tone: 'mine', icon: Check, label: 'In my review', tip: 'In your draft review on GitHub. Posts when you submit that review.' }
                : null;
  // A resolved or withdrawn finding says why in its one row, and again above its comment once opened.
  const reason = resolved ? finding.stateReason || (finding.resolvedByTaskId != null ? 'Resolved by the developer.' : 'Resolved by you.')
    : withdrawn ? finding.stateReason || 'The reviewer withdrew it.' : null;
  const comment = outgoingBody ?? finding.body;
  // A suggested change already shows the reviewed lines, as the ones it replaces; the excerpt under it would repeat them.
  const suggests = suggestion !== undefined
    && markdownBlocks(comment, review.repo).some(block => block.kind === 'code' && block.language.toLowerCase() === 'suggestion');
  // On Home the card leads with whether its comment goes out with the user's review, as a box to tick.
  const pickable = home && closed === null && !posted && !awaitingConfirmation && (mine || publication.kind === 'publishable' || provisional);
  const shownStanding = home && mine ? null : standing;
  const references = finding.evidence.length === 0 ? '' : `${finding.evidence.length} ${finding.evidence.length === 1 ? 'reference' : 'references'}`;

  const disabledReason = waitingReason ?? undefined;
  const editReason = waitingReason ?? (awaitingConfirmation ? 'Wait for delivery confirmation' : posted ? 'Already posted'
    : mine ? undefined : publication.kind === 'blocked' ? publication.reason : undefined);
  const canEdit = !actionsDisabled && !awaitingConfirmation && (mine || (publication.kind === 'publishable' && lines !== null));
  const postReason = waitingReason ?? (lines === null ? 'A finding about the whole change joins your review’s summary instead'
    : mine ? 'In your draft review. It posts when you submit that review.'
      : publication.kind === 'blocked' ? publication.reason : posted ? 'Already posted' : awaitingConfirmation ? 'Wait for delivery confirmation' : undefined);
  const canPost = !actionsDisabled && publication.kind === 'publishable' && lines !== null;
  const navigable = actions.onNavigate !== undefined && lines !== null;
  const fromChanges = place === 'inline' || place === 'file';
  const edit = () => {
    if (mine) { setEditVersion(review.draft?.version ?? 0); openComposer('draft', outgoingBody ?? ''); }
    else openComposer('post', findingReviewText(finding));
  };

  const editor = composer !== null && (
    <ReviewComposer
      key={composer}
      repository={review.repo}
      workspaceId={review.workspaceId}
      value={text}
      suggestion={composer === 'post' ? suggestion : undefined}
      autoFocus
      busy={busy}
      disabledReason={waitingReason ?? (composer === 'post' && awaitingConfirmation ? 'Wait for delivery confirmation before sending again.' : null)}
      allowEmpty={(composer === 'resolve' && !remember) || (composer === 'draft' && reviewText !== null)}
      extra={composer === 'resolve' && lines !== null ? <label className="sm-check" title={`Saves your reason as a rule agents get for ${lines.path}`}>
        <input type="checkbox" checked={remember} disabled={busy} onChange={event => setRemember(event.target.checked)} />Remember this as a rule</label>
        : composer === 'post' ? <button type="button" className="fc__add" disabled={actionsDisabled || text.trim() === ''}
          title="Add to your draft review on GitHub. Nothing posts until you submit it." onClick={() => add(text.trim())}>Add to my review</button>
          : composer === 'ask' && <span className="sm-local"><Lock size={12} strokeWidth={1.5} aria-hidden="true" />Stays local</span>}
      placeholder={composer === 'fix' ? 'Tell the developer what to fix…' : composer === 'resolve' ? 'Why is it resolved? (optional)'
        : composer === 'ask' ? 'Ask the reviewer about this finding…' : reviewText !== null ? 'Your review summary…' : 'The text as it will post (edits here never change the finding)'}
      ariaLabel={composer === 'fix' ? 'Instructions for the development agent' : composer === 'resolve' ? 'Why it’s resolved' : composer === 'ask' ? 'Ask the reviewer about this finding' : reviewText !== null ? 'Review summary text' : 'Text to post'}
      primaryLabel={composer === 'fix' ? 'Send to developer' : composer === 'resolve' ? 'Resolve' : composer === 'ask' ? askLabel(review) : composer === 'post' ? 'Post now' : 'Save'}
      outgoing={composer === 'ask' || composer === 'resolve' || composer === 'fix' ? null : ''}
      onChange={setText}
      onSubmit={composer === 'ask' ? submit : () => { void submit(); }}
      onCancel={close} />
  );

  const rows = finding.excerpt.map((source, index) => ({
    lineNumber: completeExcerpt && lines !== null ? lines.startLine + index : null,
    prefix: lines?.side === 'LEFT' ? '-' as const : completeExcerpt && lines !== null && finding.addedLines?.includes(lines.startLine + index) ? '+' as const : ' ' as const,
    text: source,
  }));
  const folds = !allLines && rows.length > NARROW_EXCERPT_LINES;
  const toggle = (label: string, pressed: boolean, flip: () => void, title: string, icon: ReactNode) => <button type="button" className="fc-act is-tog"
    aria-pressed={pressed} title={title} onClick={flip}>{icon}{label}</button>;

  return (
    <article className={`fc${home ? ' is-narrow' : ''}${resolved || withdrawn || home ? ' can-fold' : ''}`}
      id={`agent-review-finding-${finding.id}`} data-finding-id={finding.id} data-review-closed={withdrawn || resolved || undefined}>
      <details open={defaultOpen ?? !(resolved || withdrawn)}>
        <summary className="fc__head">
          {pickable && <button type="button" className="fc__pick" aria-pressed={mine} disabled={actionsDisabled || provisional}
            title={disabledReason ?? (provisional ? 'Wait for the review to finish. Provisional findings can change.'
              : mine ? 'Goes out with your review. Click to leave it out.' : 'Left out of your review. Click to add it.')}
            onClick={event => { event.preventDefault(); if (mine) remove(); else add(); }}>
            <span className="fc__box" aria-hidden="true">{mine && <Check size={11} strokeWidth={3} />}</span>{mine ? 'In my review' : 'Left out'}
          </button>}
          <SeverityTile severity={severity} quiet={resolved || withdrawn} />
          {place === 'summary' || home
            ? lines === null ? <span className="fc__where is-whole is-open"><Layers size={13} strokeWidth={1.5} aria-hidden="true" />Whole change</span>
              : <span className="fc__where is-open" title={`${lines.path}:${span}`}>
                <span className="fc__path"><bdi>{lines.path.slice(0, cut + 1)}<b>{file}</b></bdi></span><span className="fc__range">:{span}</span>
              </span>
            : <span className="fc__where is-open"><span className="fc__range">{lines === null ? 'Whole change' : `${lines.startLine === lines.endLine ? 'Line' : 'Lines'} ${span}`}</span></span>}
          <span className="fc__short is-folded">{lines === null ? 'Whole change' : <>{file}<span className="sm-dim">:{lines.startLine}</span></>}</span>
          <span className="fc__line1 is-folded">{reason ?? firstLine(comment)}</span>
          {shownStanding !== null && chipOf(shownStanding, closed === null ? '' : ' is-open')}
          {closed !== null && chipOf(closed, ' is-folded')}
          <span className="fc__id" title={posted ? 'Posted on GitHub' : 'Local · never posted'}>
            {!posted && <Lock className="is-open" size={11} strokeWidth={1.5} aria-hidden="true" />}{finding.label} · rev {finding.revision}
          </span>
          {navigable && !fromChanges && !home && <button type="button" className="sm-ib is-open" aria-label="View in Changes" title="View in Changes"
            onClick={() => actions.onNavigate?.(finding)}><Code size={14} strokeWidth={1.5} aria-hidden="true" /></button>}
          {home && closed === null && !posted && <>
            <button type="button" className="fc-act is-open" disabled={!canEdit} title={editReason ?? 'Edit the text before it posts'}
              onClick={event => { event.preventDefault(); edit(); }}>Edit</button>
            {mine && <button type="button" className="fc-act is-open" disabled={actionsDisabled || awaitingConfirmation}
              title={disabledReason ?? (reviewText !== null ? 'Remove this finding’s text from your review summary' : 'Remove from your draft review')}
              onClick={event => { event.preventDefault(); remove(); }}>Remove</button>}
          </>}
          <span className="fc__chev" aria-hidden="true"><ChevronDown size={14} strokeWidth={1.5} /></span>
        </summary>
        <div className="fc__body">
          {reason !== null && <div className="fc__reason">
            {closed !== null && chipOf(closed)}
            <span>{reason}{outgoingBody !== null ? ' Your saved review is unchanged.' : ''}</span>
          </div>}
          {publication.kind === 'uncertain' && <div className="fc__reason" role="alert">
            <span>GitHub did not confirm this comment. Check the <a href={review.pullRequest?.htmlUrl}>pull request in your browser</a>, then open Submit review and choose
              Confirmed posted if it is there, or Confirmed not posted to prepare it again. It is saved here and is not sent again by itself.</span>
          </div>}
          <div className="fc__comment"
            {...commentIndexTarget('agent', `Agent review · ${finding.label} · ${finding.state.toLowerCase()} · ${finding.outdated ? 'Outdated · ' : ''}${finding.title}`, finding.body)}>
            <MarkdownBody body={comment} repository={review.repo} suggestion={suggestion} />
          </div>
          {(place === 'summary' || place === 'file' || home) && lines !== null && rows.length > 0 && !suggests && <div className={`cx${folds ? ' is-folded' : ''}`}>
            <CodeExcerpt path={lines.path} lines={allLines ? rows : rows.slice(0, EXCERPT_LINES)} />
            {folds && <button type="button" className={`cx__more${rows.length > EXCERPT_LINES ? '' : ' is-narrow-only'}`} onClick={() => setAllLines(true)}>
              <ChevronDown size={12} strokeWidth={1.5} aria-hidden="true" />
              {rows.length > EXCERPT_LINES && <span className="is-wide-only">{rows.length - EXCERPT_LINES} more lines</span>}
              <span className="is-narrow-only">{rows.length - NARROW_EXCERPT_LINES} more lines</span>
            </button>}
          </div>}
          {home && (finding.walkthrough != null || references !== '') && <button type="button" className="fc__more" aria-expanded={walkthroughOpen || evidenceOpen}
            title="How the reviewer got here, step by step, and what it read. Never posted."
            onClick={() => { const next = !(walkthroughOpen || evidenceOpen); setWalkthroughOpen(next); setEvidenceOpen(next); }}>
            <ChevronDown size={12} strokeWidth={1.5} aria-hidden="true" />Evidence
            <span className="sm-dim">{[finding.walkthrough != null ? 'walkthrough' : '', references].filter(Boolean).join(' · ')}</span>
          </button>}
        </div>
        {walkthroughOpen && finding.walkthrough != null && <div className="fc__sub">
          <div className="fc__sub-head"><span className="sm-label">Walkthrough</span><span className="sm-dim sm-small">never posted</span></div>
          <div className="fc__walk"><MarkdownBody body={finding.walkthrough} repository={review.repo} /></div>
        </div>}
        {evidenceOpen && finding.evidence.length > 0 && <div className="fc__sub">
          <span className="sm-label">Evidence · {finding.evidence.length} {finding.evidence.length === 1 ? 'reference' : 'references'}</span>
          {finding.evidence.map(evidence => <div className="fc__ref" key={evidence.ref}>
            <details>
              <summary title={evidence.provenance}><span className="sm-cite">{evidence.source}</span><span className="sm-muted">{evidence.explanation}</span></summary>
              <pre>{evidence.excerpt}</pre>
            </details>
          </div>)}
        </div>}
        {memoryOpen && finding.memories.length > 0 && <div className="fc__sub">
          <span className="sm-label">From repository memory</span>
          {finding.memories.map(memory => <div className="fc__ref" key={memory.id}>
            <Database size={13} strokeWidth={1.5} aria-hidden="true" /><span title={memory.id}>{memory.line}</span>
          </div>)}
        </div>}
        {home && closed === null && ask !== undefined ? <div className="fc__sub fc__private">
          {messages.length > 0 ? <details open={messages.length <= 4}>
            <summary title="Only you see this. Nothing here is posted."><Lock size={11} strokeWidth={1.5} aria-hidden="true" />Private thread
              <span className="sm-dim">{messages.length}</span></summary>
            <ReviewThread review={review} messages={messages} viewerLogin={viewerLogin} viewerAvatarUrl={viewerAvatarUrl} />
          </details> : <span className="fc__private-label" title="Only you see this. Nothing here is posted.">
            <Lock size={11} strokeWidth={1.5} aria-hidden="true" />Private thread<span className="sm-dim">only you see it</span></span>}
          {ask}
        </div> : messages.length > 0 && <div className="fc__sub">
          <ReviewThread review={review} messages={messages} viewerLogin={viewerLogin} viewerAvatarUrl={viewerAvatarUrl} />
        </div>}
        {composer !== null ? <div className={`fc__sub fc__compose${composer === 'post' ? ' is-post' : composer === 'draft' ? '' : ' is-private'}`}>
          {composer === 'resolve' && <span className="sm-label">Why it’s resolved</span>}
          {(composer === 'post' || composer === 'draft') && lines !== null && <div className="fc__posts">
            <span className="sm-avatar"><Avatar login={viewerLogin || 'You'} avatarUrl={viewerAvatarUrl} size={16} allowGitHubFallback={false} /></span>
            Posts as {viewerLogin || 'you'} on {lines.startLine === lines.endLine ? 'line' : 'lines'} {span} at {shortSha(finding.validatedHeadSha)}
          </div>}
          {editor}
          {error && <span className="sm-error" role="alert">{error}</span>}
        </div> : <footer className="fc__foot">
          {!home && finding.walkthrough != null && toggle('Walkthrough', walkthroughOpen, () => setWalkthroughOpen(value => !value), 'Step by step, with code. Never posted.',
            <BookOpen size={13} strokeWidth={1.5} aria-hidden="true" />)}
          {!home && finding.evidence.length > 0 && toggle(String(finding.evidence.length), evidenceOpen, () => setEvidenceOpen(value => !value),
            `Evidence · ${finding.evidence.length} ${finding.evidence.length === 1 ? 'reference' : 'references'}`, <Link2 size={13} strokeWidth={1.5} aria-hidden="true" />)}
          {!home && finding.memories.length > 0 && toggle(String(finding.memories.length), memoryOpen, () => setMemoryOpen(value => !value),
            `${finding.memories.length} ${finding.memories.length === 1 ? 'rule' : 'rules'} from repository memory`, <Database size={13} strokeWidth={1.5} aria-hidden="true" />)}
          {responding && <span className="fc__note" role="status"><span className="agr-spinner" aria-hidden="true" /> Agent responding</span>}
          {fixSent && <span className="fc__note" role="status">Sent to developer</span>}
          {copied && <span className="fc__note" role="status">Copied</span>}
          {home ? <>
            {finding.state === 'OPEN' && <button type="button" className="fc-act" disabled={actionsDisabled} title={disabledReason}
              onClick={() => openComposer('resolve', '')}>Resolve</button>}
            {actions.onRequestFix !== undefined && finding.state === 'OPEN' && <button type="button" className="fc-act" disabled={actionsDisabled}
              title={disabledReason ?? 'Asks the developing agent to fix this'}
              onClick={() => openComposer('fix', 'Please investigate and address this finding.')}>Request fix</button>}
            {navigable && <button type="button" className="fc-act" onClick={() => actions.onNavigate?.(finding)}>View in Changes
              <ArrowUpRight size={12} strokeWidth={1.5} aria-hidden="true" /></button>}
            <span className="sm-gap" />
            {closed === null && !posted && <button type="button" className="fc__post" disabled={!canPost}
              title={postReason ?? `Posts this comment on GitHub as ${viewerLogin || 'you'}`} onClick={postNow}>Post comment</button>}
          </> : <>
            <span className="sm-gap" />
            <button type="button" className="fc-act" disabled={actionsDisabled || review.state === 'CLOSED'} title={disabledReason}
              onClick={() => openComposer('ask', '')}>{withdrawn ? 'Ask why' : 'Ask'}</button>
            {resolved && <button type="button" className="fc-act is-main" disabled={actionsDisabled} title={disabledReason}
              onClick={() => { void actions.onReopen(finding); }}>Reopen</button>}
            {finding.state === 'OPEN' && <button type="button" className="fc-act is-wide-only" disabled={actionsDisabled} title={disabledReason}
              onClick={() => openComposer('resolve', '')}>Resolve</button>}
            {posted && item?.publication?.url != null && <a className="fc-act is-main" href={item.publication.url}>View on GitHub</a>}
            {mine && <button type="button" className="fc-act" disabled={actionsDisabled || awaitingConfirmation}
              title={disabledReason ?? (reviewText !== null ? 'Remove this finding’s text from your review summary' : 'Remove from your draft review')} onClick={remove}>Remove</button>}
            {(publication.kind === 'publishable' || provisional) && <button type="button" className="fc-act is-main" disabled={actionsDisabled || provisional}
              title={disabledReason ?? (provisional ? 'Wait for the review to finish. Provisional findings can change.'
                : lines === null ? 'Adds this text to your review summary, which you can edit before submitting'
                  : 'Add to your draft review on GitHub. Nothing posts until you submit it.')}
              onClick={() => add()}>Add to review</button>}
            <MenuButton up label="More actions" title="More" button={{ className: 'sm-ib', content: <MoreHorizontal size={14} strokeWidth={1.5} aria-hidden="true" /> }}>
              {closeMenu => {
                const pick = (action: () => void) => () => { closeMenu(); action(); };
                return <>
                  {actions.onNavigate !== undefined && (lines !== null || fromChanges) && <button type="button" role="menuitem" className="sm-menu__i"
                    onClick={pick(() => actions.onNavigate?.(finding))}><Code size={14} strokeWidth={1.5} aria-hidden="true" />{fromChanges ? 'Open in Summary' : 'View in Changes'}</button>}
                  <button type="button" role="menuitem" className="sm-menu__i" disabled={!canEdit} title={editReason} onClick={pick(edit)}>
                    <Pencil size={14} strokeWidth={1.5} aria-hidden="true" />Edit text before posting</button>
                  <button type="button" role="menuitem" className="sm-menu__i" disabled={!canPost}
                    title={postReason ?? `Posts this comment on GitHub as ${viewerLogin || 'you'}`} onClick={pick(postNow)}>
                    <ArrowUpRight size={14} strokeWidth={1.5} aria-hidden="true" />Post now</button>
                  <div className="sm-menu__sep" />
                  {actions.onRequestFix !== undefined && <button type="button" role="menuitem" className="sm-menu__i" disabled={actionsDisabled || finding.state !== 'OPEN'}
                    title={disabledReason ?? (finding.state !== 'OPEN' ? 'Only an open finding can be sent to the developer' : 'Asks the developing agent to fix this')}
                    onClick={pick(() => openComposer('fix', 'Please investigate and address this finding.'))}><Wrench size={14} strokeWidth={1.5} aria-hidden="true" />Request fix</button>}
                  {finding.state === 'OPEN' && <button type="button" role="menuitem" className="sm-menu__i is-narrow-only" disabled={actionsDisabled} title={disabledReason}
                    onClick={pick(() => openComposer('resolve', ''))}><CircleCheck size={14} strokeWidth={1.5} aria-hidden="true" />Resolve…</button>}
                  <button type="button" role="menuitem" className="sm-menu__i" title="Copies this finding and its discussion as text" onClick={pick(copy)}>
                    <Copy size={14} strokeWidth={1.5} aria-hidden="true" />Copy conversation</button>
                </>;
              }}
            </MenuButton>
          </>}
          {error && <span className="sm-error" role="alert">{error}</span>}
        </footer>}
      </details>
    </article>
  );
}
