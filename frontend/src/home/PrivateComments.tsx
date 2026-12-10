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
import {
  ArrowUpRight, Check, ChevronDown, ChevronRight, CircleAlert, CircleCheck, Copy, FileSearch, Files, Hourglass, Lightbulb, ListMinus, ListPlus, LoaderCircle, Lock,
  MessageSquare, MessageSquareReply, PenLine, Pencil, RotateCw, Send, Sparkles, SquareTerminal, Undo2, Wrench, X, type LucideIcon,
} from 'lucide-react';
import { Button } from '@shifting/ui/slate';
import { relativeTime } from '@shifting/ui/relativeTime';
import { followAgentReview } from '../agents/agentConversations';
import { projectTranscript, type TranscriptTurn } from '../agents/transcript';
import { plainLine } from '../assistant/Cards';
import { IconButton } from '../cards/Card';
import { errorMessage } from '../errorMessage';
import { zoomReference } from '../githubReference';
import { pollVisible } from '../ide/pollVisible';
import { useNow } from '../useNow';
import { CommentExcerpt } from '../pulls/CodeExcerpt';
import MarkdownBody from '../pulls/MarkdownBody';
import { requestPullChanges } from '../pulls/changesRequest';
import { findingDiff } from '../pulls/commentDiff';
import { findingLines, findingSuggestion, type AgentReviewDto, type ReviewFindingDto, type ReviewMessageDto } from '../pulls/agent-review/contracts';
import { findingReviewText, mergeReviewFindings, messagesFor } from '../pulls/agent-review/model';
import { severityOf } from '../pulls/agent-review/parts';
import type { FindingActions } from '../pulls/agent-review/ReviewFindingCard';
import { useFindingActions } from '../pulls/agent-review/useFindingActions';
import { CardThread, DEV, REVIEWER, namedFirst, useAsk, withoutName, type Answerer, type CardAgent, type ThreadMessage } from './askInCard';
import { focusComposer, moveComposer, returnWords, showComposerIn, useAskTarget } from './askTarget';
import { WordsBox, useBetterWords } from './CommentDesk';
import { AI_DRAFT, YOU, keepWords, pickedWording, useCommentWords, useWordsRevision, withWording, withWordsNow } from './commentWords';
import { boxText, findingStanding, settleEdit, useSavedEdits, wordsKey, type EditProblem } from './findingWords';
import { setFold, useAllOpen, useFold } from './foldState';
import { useHoldScope } from './hold';
import { MoreMenu, type MoreChoice } from './MoreMenu';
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

/** Opens the pull request over Home. */
function openPull(review: AgentReviewDto): void {
  if (review.number !== null) zoomReference({ kind: 'pull', repo: review.repo, number: review.number, workspaceId: review.workspaceId, reviewId: review.id });
}

/** Opens the pull request over Home at its Changes, scrolled to the comment's lines. */
function openInChanges(review: AgentReviewDto, finding: ReviewFindingDto): void {
  const lines = findingLines(finding);
  if (review.number === null) return;
  if (lines !== null) requestPullChanges(review.repo, review.number, { path: lines.path, side: lines.side, startLine: lines.startLine, endLine: lines.endLine, findingId: finding.id });
  openPull(review);
}

const DEVELOPER: CardAgent[] = [{ mention: 'dev', who: DEV, detail: 'Ask the dev agent. It reads this talk, and answers here.' }];

/** What a comment's outdated words are checked with. The review adds that the code moved since. */
const CHECK_AGAIN = 'Check this comment again at the current head.';

/** Where a comment's folds are kept on this Mac: thin, code, talk and evidence. */
const foldItem = (review: AgentReviewDto, finding: ReviewFindingDto): string => `comment:${review.id}:${finding.id}`;

/** The number a comment goes by, from its label (F-2 is 2), so it never moves when another comment is resolved. */
export const commentNumber = (finding: ReviewFindingDto): string => /\d+/.exec(finding.label)?.[0] ?? finding.label;

/** A comment's words on one line, as its thin card and its talk's fold show them. */
const firstLine = (text: string): string => plainLine(text.split('\n').find(line => line.trim() !== '') ?? '');

const NO_TURNS: readonly TranscriptTurn[] = [];

/** The review's latest turns, read while one of its questions is answered and Home is in view; nothing is read otherwise. */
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

/** Where an answer stands, as one line under the talk: the step the reviewer is on, or that none came, with the way to ask again. */
type Reply = { sending: boolean; step: ReplyStep | null; since: number | null; ended: 'stopped' | 'none' | null; onAgain: () => void };

function ReplyLine({ reply, now }: { reply: Reply; now: number }) {
  const { sending, step, since, ended, onAgain } = reply;
  if (sending) return <p className="private-reply" role="status"><LoaderCircle size={14} className="card-thread__spin" aria-hidden="true" />Sending</p>;
  if (step !== null) {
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
  if (ended === null) return null;
  return (
    <p className="private-reply is-ended" role="status">
      <CircleAlert size={14} aria-hidden="true" />
      <span className="private-reply__words">{ended === 'stopped' ? 'You stopped it' : 'No answer: its turn ended without one'}</span>
      <Button variant="outline" size="sm" type="button" onClick={onAgain}>{ended === 'stopped' ? 'Continue' : 'Try again'}</Button>
    </p>
  );
}

/** A reply's step in one word, for a folded talk and a thin card. */
const stepWord = (reply: Reply): string | null => reply.sending ? 'Sending' : reply.step === null ? null
  : reply.step.kind === 'writing' ? 'Writing' : reply.step.kind === 'waiting' ? 'Waiting' : stepWords(reply.step).split(' ')[0];

const talkOf = (messages: readonly ReviewMessageDto[]): ThreadMessage[] => messages.map(message => ({ id: message.id, mine: message.author === 'USER', text: message.body,
  at: message.createdAt, failed: false, from: message.developerTaskId != null ? DEV : REVIEWER }));

/**
 * A finished review's private comments in its Decide card: a box each, with the words that would post, where they are, its own private
 * talk, and what can be done with it. Reply makes it what Home's composer asks about; nothing here is posted until the user's review is.
 */
export function PrivateComments({ cardKey, review, findings, onReview, mine: own = false }: {
  cardKey: string;
  review: AgentReviewDto;
  /** The open findings the card shows, the most severe first. */
  findings: { id: string }[];
  onReview: (review: AgentReviewDto) => void;
  /** The pull request is the user's own, so its dev agent can be asked too. Both agents read a comment's one talk. */
  mine?: boolean;
}) {
  const ask = useAsk();
  useWordsRevision();
  const { busy, actions } = useFindingActions({ review, onReviewChange: onReview, onNavigate: finding => openInChanges(review, finding) });
  const idOf = (finding: ReviewFindingDto) => `${cardKey}:${finding.id}`;
  const asked = review.findings.find(finding => ask.id === idOf(finding));
  const listed = findings.flatMap(each => review.findings.find(finding => finding.id === each.id) ?? []);
  // The comment in the composer stays when it leaves the list, such as once it is posted.
  const shown = asked === undefined || listed.includes(asked) ? listed : [...listed, asked];
  const edits = useSavedEdits({ review, findings: shown, busy, onEditDraft: actions.onEditDraft });
  // Asking about a comment goes straight to its agent, whose answer joins the comment's private talk. It has no way to post.
  const [refused, setRefused] = useState<{ finding: string; why: string } | null>(null);
  const [sending, setSending] = useState<string | null>(null);
  const [stopped, setStopped] = useState<readonly string[]>([]);
  const live = review.messages.some(message => replyStep(review, message, []) !== null);
  const turns = useReviewTurns(review, live);
  const now = useNow(live);
  const agents = own && review.number !== null ? DEVELOPER : [];
  /** Where the newest question of a comment's talk stands. */
  const replyOf = (finding: ReviewFindingDto): Reply => {
    const question = openQuestion(messagesFor(review, finding.id));
    const step = replyStep(review, question, turns);
    const asked = question !== undefined && question.developerTaskId == null && question.turnId !== null && review.state === 'OPEN';
    return {
      sending: sending === finding.id,
      step,
      since: step === null ? null : Date.parse(review.activeTurn?.startedAt ?? question?.createdAt ?? '') || null,
      ended: !asked || step !== null || sending === finding.id ? null : stopped.includes(question.id) ? 'stopped' : 'none',
      onAgain: () => { if (question !== undefined) void askAgent(finding, question.body); },
    };
  };
  const askAgent = (finding: ReviewFindingDto, words: string): Promise<boolean> => {
    setRefused(null);
    setSending(finding.id);
    // With one agent, a name typed first is the user's own words.
    const developer = agents.length > 0 && namedFirst(words) === 'dev' ? actions.onAskDeveloper : undefined;
    const text = developer === undefined ? words : withoutName(words);
    const known = [findingReviewText(finding), ...messagesFor(review, finding.id).map(message => message.body)];
    return (developer ?? actions.onAsk)(finding, withWordsNow(text, boxText(review, finding), known)).then(() => true, (failure: unknown) => {
      setRefused({ finding: finding.id, why: errorMessage(failure) });
      return false;
    }).finally(() => setSending(current => current === finding.id ? null : current));
  };
  /** Stops the turn answering a comment, which the review's own Stop does. */
  const stop = (finding: ReviewFindingDto) => {
    const question = openQuestion(messagesFor(review, finding.id));
    if (question !== undefined) setStopped(current => [...current, question.id]);
    void window.bridge.stopAgentReview(review.id).then(onReview, (failure: unknown) => setRefused({ finding: finding.id, why: errorMessage(failure) }));
  };
  const source = review.number === null ? { label: 'this review', tip: review.repo } : { label: `#${review.number}`, tip: `${review.repo}#${review.number}` };
  const diff = asked === undefined ? null : findingDiff(asked);
  useAskTarget(asked === undefined ? null : {
    id: idOf(asked),
    about: source,
    comment: { label: diff === null ? 'Whole change' : diff.range },
    header: <ComposerChip number={commentNumber(asked)} file={diff?.path ?? null} range={diff === null ? 'Whole change' : diff.range}
      talk={messagesFor(review, asked.id).length} step={stepWord(replyOf(asked))} onBack={() => moveComposer(ask.leave)} />,
    answerer: REVIEWER, agents, quick: [], busy: false, error: refused?.finding === asked.id ? refused.why : null,
    onStop: replyOf(asked).step === null || replyOf(asked).step?.kind === 'waiting' ? undefined : () => stop(asked),
    onSend: text => askAgent(asked, text),
  }, 'comment');
  // Reply moves the composer itself to just under the comment, with the comment's chip already in it.
  const reply = (finding: ReviewFindingDto) => {
    setFold(foldItem(review, finding), 'thin', false);
    if (asked?.id !== finding.id) moveComposer(() => ask.enter(idOf(finding)));
    focusComposer();
  };
  const items = shown.map(finding => foldItem(review, finding));
  const allThin = useAllOpen(items, 'thin');
  const mine = shown.filter(finding => findingStanding(review, finding).included).length;
  return (
    <section className="private-comments" aria-label="Private comments" data-moves-root="">
      <div className="private-comments__head">
        <Lock size={16} aria-hidden="true" />
        <span>Private comments</span>
        <span className="private-comments__dim">{shown.length}</span>
        <span className="private-comments__note">Only you see them until you submit your review</span>
        <span className="private-comments__mine" title="How many go out when you submit your review"><Check size={12} aria-hidden="true" />{mine} in your review</span>
        {shown.length > 1 && <Button variant="ghost" size="sm" type="button" className="private-comments__all"
          onClick={() => { for (const item of items) setFold(item, 'thin', !allThin); }}>{allThin ? 'Unfold all' : 'Fold all'}</Button>}
      </div>
      {shown.map(finding => (
        <PrivateComment key={finding.id} review={review} finding={finding} actions={actions} busy={busy} here={asked?.id === finding.id} reply={replyOf(finding)} now={now}
          problem={edits.problem?.finding.id === finding.id ? edits.problem : null} retry={edits.retry}
          onReply={() => reply(finding)}
          onAsk={question => { void askAgent(finding, question).then(sent => { if (!sent) returnWords(idOf(finding), question); }); }} />
      )).flatMap((box, index) => shown[index].id === asked?.id ? [box, <div key="dock" className="private-dock" ref={showComposerIn} />] : [box])}
      <ReviewTalk review={review} turns={turns} now={now} />
    </section>
  );
}

/** The comment the composer asks about, over its words: which one, where, how long its talk is, and the way back to the whole review. */
function ComposerChip({ number, file, range, talk, step, onBack }: { number: string; file: string | null; range: string; talk: number; step: string | null; onBack: () => void }) {
  const name = file?.slice(file.lastIndexOf('/') + 1);
  return (
    <div className="private-chip" title={`Your words go to the reviewer with comment ${number} and its talk`}>
      <MessageSquareReply size={14} aria-hidden="true" />
      <span className="private-comment__number">{number}</span>
      <span className="private-chip__name">Comment {number}</span>
      <span className="private-chip__place">{name === undefined ? range : <><code title={file ?? undefined}>{name}</code> · {range}</>}</span>
      {talk > 0 && <span className="private-chip__talk">· talk {talk}</span>}
      {step !== null && <span className="private-chip__step" role="status"><LoaderCircle size={12} className="card-thread__spin" aria-hidden="true" />{step}</span>}
      <IconButton label="Back to the whole review" title="Back to the whole review (Esc)" onClick={onBack}><X size={14} aria-hidden="true" /></IconButton>
    </div>
  );
}

/** Where a comment is: its file, with the whole path on hover, and its lines; or the whole change. */
function Place({ diff }: { diff: ReturnType<typeof findingDiff> }) {
  const path = diff?.path ?? undefined;
  return <>
    {path !== undefined && <code className="private-comment__file" title={path}>{path.slice(path.lastIndexOf('/') + 1)}</code>}
    <span className="private-comment__range">{diff?.range ?? 'Whole change'}</span>
  </>;
}

/** One private comment: open as a box, or folded into one thin row. */
function PrivateComment({ review, finding, actions, busy, here, reply, now, problem, retry, onReply, onAsk }: {
  review: AgentReviewDto;
  finding: ReviewFindingDto;
  actions: FindingActions;
  busy: boolean;
  /** Where its newest question stands. */
  reply: Reply;
  now: number;
  /** It is what the composer asks about. */
  here: boolean;
  /** Why its last edit is not in the user's review. */
  problem: EditProblem | null;
  retry: () => void;
  onReply: () => void;
  /** Asks the reviewer about it, privately, with these words. */
  onAsk: (question: string) => void;
}) {
  const scope = useHoldScope();
  const fold = foldItem(review, finding);
  const [thin, setThin] = useFold(fold, 'thin');
  const [code, setCode] = useFold(fold, 'code');
  const [talkOpen, setTalkOpen] = useFold(fold, 'talk');
  const [evidence, setEvidence] = useFold(fold, 'evidence');
  const key = wordsKey(review, finding);
  const { item, posted, sending, messages, responding, waits, developing, unanswered, included, publishable, blocked, uncertain } = findingStanding(review, finding);
  const post = scope?.part?.(`post:${finding.id}`);
  const resolving = scope?.part?.(`resolve:${finding.id}`);
  const posting = post?.phase === 'held' || post?.phase === 'running';
  const closing = resolving?.phase === 'held' || resolving?.phase === 'running';
  const edited = useCommentWords(key, { by: REVIEWER.name, text: findingReviewText(finding) }, item?.body ?? null);
  // Once it is on its way, what was sent is what shows.
  const words = item !== null && (posted || sending) ? { versions: [{ by: YOU, text: item.body }], at: 0, base: null } : edited;
  const { text } = words.versions[words.at];
  const lines = findingLines(finding);
  const diff = findingDiff(finding);
  const [editing, setEditing] = useState(false);
  const [form, setForm] = useState<{ kind: 'resolve' | 'fix'; text: string; remember: boolean } | null>(null);
  const [reason, setReason] = useState('');
  const [doing, setDoing] = useState<'add' | 'remove' | 'check' | 'fix' | null>(null);
  const [error, setError] = useState<string | null>(null);
  const waiting = responding ? 'The reviewer is answering' : waits ? 'Your question waits for the reviewer' : null;
  const stopped = busy || posting || closing || doing !== null;
  // A comment about the whole change joins the review's summary as it is, where its words can be edited.
  const locked = posted ? 'It is posted' : sending ? 'Wait until its delivery is confirmed' : posting ? 'It is about to be posted' : undefined;
  const keep = (next: typeof edited) => keepWords(key, next);
  // An edit of a comment in the review begins from the wording the review has.
  const baseFor = (next: string) => item === null || !included || next.trim() === item.body ? null : edited.base ?? item.body;
  const focusBox = () => window.setTimeout(() => document.querySelector<HTMLTextAreaElement>(`.private-comment[data-finding-id="${finding.id}"] .comment-words textarea`)?.focus());
  // Only a click puts an agent's words in the comment, ready to edit, and nothing is posted.
  const pick = (next: string, by: string) => {
    keep(pickedWording(edited, { by, text: next }, baseFor(next)));
    setEditing(true);
    focusBox();
  };
  const better = useBetterWords({ text, locked: locked !== undefined, onPick: next => pick(next, AI_DRAFT),
    load: current => review.number === null ? Promise.resolve([]) : window.bridge.commentWords(current, review.repo, review.number, review.workspaceId) });
  const number = commentNumber(finding);
  const severity = severityOf(finding.severity);
  const level = severity.toLowerCase();
  const run = (which: 'add' | 'remove' | 'check' | 'fix', action: () => Promise<void>, then?: () => void) => {
    setError(null);
    setDoing(which);
    void action().then(then, (cause: unknown) => setError(errorMessage(cause))).finally(() => setDoing(null));
  };
  const add = () => run('add', () => actions.onAddToReview(finding, lines === null ? undefined : text.trim()));
  const remove = () => {
    // Out of the review, the words in the box stay as they are.
    keep({ ...edited, base: null });
    run('remove', () => actions.onRemoveFromReview(finding));
  };
  const canPost = publishable && lines !== null && !stopped && waiting === null && text.trim() !== '';
  const postNow = () => {
    if (post === undefined || !canPost) return;
    const body = text.trim();
    post.hold({ pending: 'Posting comment', done: 'Comment posted', icon: MessageSquare, tone: 'link' }, { verdict: body.split('\n')[0] }, () => actions.onPostNow(finding, body));
  };
  const submit = () => {
    if (form === null) return;
    const said = form.text.trim();
    if (form.kind === 'fix') {
      if (actions.onRequestFix !== undefined && said !== '') run('fix', () => actions.onRequestFix?.(finding, said) ?? Promise.resolve(), () => setForm(null));
      return;
    }
    const { remember } = form;
    setForm(null);
    setReason(said);
    if (resolving === undefined) run('check', () => actions.onResolve(finding, said, remember));
    else resolving.hold({ pending: 'Resolving', done: 'Resolved', icon: CircleCheck, tone: 'muted' }, { verdict: said === '' ? firstLine(text) : said },
      () => actions.onResolve(finding, said, remember));
  };
  const edit = () => {
    setThin(false);
    setEditing(true);
    focusBox();
  };
  const hasEvidence = finding.walkthrough != null || finding.evidence.length > 0 || finding.memories.length > 0;
  const more: MoreChoice[] = [
    ...canPost ? [{ id: 'post', label: 'Post now', icon: <Send size={14} aria-hidden="true" />, hint: '5 s to undo', run: postNow }] : [],
    ...locked === undefined ? [{ id: 'edit', label: 'Edit words', icon: <Pencil size={14} aria-hidden="true" />, hint: '', run: edit }] : [],
    ...locked === undefined && review.number !== null ? [{ id: 'better', label: 'Better words', icon: <Sparkles size={14} aria-hidden="true" />, hint: 'nothing posted',
      run: () => { setThin(false); setEditing(true); better.start(); } }] : [],
    ...actions.onRequestFix !== undefined && finding.state === 'OPEN' ? [{ id: 'fix', label: 'Request fix', icon: <Wrench size={14} aria-hidden="true" />, hint: 'dev agent',
      run: () => { setThin(false); setForm({ kind: 'fix', text: 'Please investigate and address this finding.', remember: false }); } }] : [],
    { id: 'copy', label: 'Copy words', icon: <Copy size={14} aria-hidden="true" />, hint: '', run: () => { void navigator.clipboard.writeText(text.trim()); } },
    ...hasEvidence ? [{ id: 'evidence', label: evidence ? 'Hide evidence' : 'Show evidence', icon: <Files size={14} aria-hidden="true" />, hint: 'never posted',
      run: () => { setThin(false); setEvidence(!evidence); } }] : [],
  ];
  const talk = talkOf(messages);
  // The reviewer's work shows as the line under the talk; the dev agent's as its own typing.
  const answerer: Answerer | null = developing ? DEV : null;
  const word = stepWord(reply);
  // A talk whose answer is on its way, or never came, stays open, whatever its fold.
  const showTalk = talkOpen || here || answerer !== null || word !== null || reply.ended !== null;
  const last = messages.at(-1);
  const note = waits && review.queuePause !== null ? `${review.queuePause} Resume it in the reviewer’s conversation.`
    : unanswered ? 'The dev agent ended without an answer here. Ask it again, or read its task.' : null;
  const trouble = error ?? (post?.phase === 'failed' ? `It was not posted: ${post.failed ?? 'try again'}` : resolving?.phase === 'failed' ? `It was not resolved: ${resolving.failed ?? 'try again'}` : null);

  if (closing) {
    return (
      <div className="private-comment is-thin" data-finding-id={finding.id} data-moves="" role="status" aria-label={`Comment ${number}, resolving`}>
        <CircleCheck size={16} className="private-comment__resolved" aria-hidden="true" />
        <span className="private-comment__number">{number}</span>
        <span className="private-comment__first">{resolving?.phase === 'held' ? 'Resolving' : 'Resolved'}{reason === '' ? '' : ` · ${reason}`}</span>
        <Button variant="outline" size="sm" type="button" disabled={resolving?.phase !== 'held'} onClick={() => resolving?.undo()}><Undo2 size={14} aria-hidden="true" />Undo</Button>
      </div>
    );
  }
  if (thin && !here) {
    return (
      <div className="private-comment is-thin" data-finding-id={finding.id} data-moves="" aria-label={`Comment ${number}, folded`}>
        <button type="button" className="private-comment__open" aria-expanded="false" title={`Unfold comment ${number}`} onClick={() => setThin(false)}>
          <ChevronRight size={16} aria-hidden="true" />
          <span className="private-comment__number">{number}</span>
          <Place diff={diff} />
          <span className={`private-comment__dot is-${level}`} title={`${severity} severity`} />
          <span className="private-comment__first">{firstLine(text)}</span>
        </button>
        {word !== null && <span className="private-comment__step" role="status"><LoaderCircle size={12} className="card-thread__spin" aria-hidden="true" />{word}</span>}
        {messages.length > 0 && <span className="private-comment__talks" title={`Private talk: ${messages.length} messages`}><Lock size={12} aria-hidden="true" />{messages.length}</span>}
        {included && <span className="private-comment__mine" title="In my review"><Check size={14} aria-label="In my review" /></span>}
        <IconButton label={`Reply to comment ${number}`} title="Reply" onClick={onReply}><MessageSquareReply size={16} aria-hidden="true" /></IconButton>
        <MoreMenu options={more} />
      </div>
    );
  }
  return (
    <article className={`private-comment${here ? ' is-here' : ''}`} data-finding-id={finding.id} data-moves="" aria-label={`Comment ${number}`}>
      <div className="private-comment__head">
        <IconButton label={`Fold comment ${number}`} title="Fold into one line" onClick={() => setThin(true)}><ChevronDown size={16} aria-hidden="true" /></IconButton>
        <span className="private-comment__number">{number}</span>
        <Place diff={diff} />
        <span className={`private-comment__level is-${level}`}><span className={`private-comment__dot is-${level}`} />{severity}</span>
        <span className="upfront__spacer" />
        {posted ? <span className="private-comment__badge is-posted"><Check size={12} aria-hidden="true" />Posted</span>
          : sending ? <span className="private-comment__badge">{uncertain ? 'Not confirmed' : 'Sending'}</span>
            : included ? <span className="private-comment__badge"><Check size={12} className="private-comment__check" aria-hidden="true" />In my review</span> : null}
        {finding.outdated && !posted && <span className="private-comment__badge is-outdated" title="The code changed after the review. This is the code it was found in.">Outdated</span>}
        <MoreMenu options={more} />
      </div>
      {editing ? (
        <WordsBox label={`Words of comment ${number}`} words={words} locked={locked !== undefined} why={locked} repository={review.repo} suggestion={findingSuggestion(finding)}
          onWrite={next => keep(withWording(edited, { by: YOU, text: next }, baseFor(next)))}
          onTurn={at => keep({ ...edited, at, base: baseFor(edited.versions[at].text) })}>
          {review.number === null || locked !== undefined ? undefined : better.button}
          <Button variant="outline" size="sm" type="button" onClick={() => { better.close(); setEditing(false); }}>Done</Button>
        </WordsBox>
      ) : (
        <div className="private-comment__words"><MarkdownBody body={text} repository={review.repo} suggestion={findingSuggestion(finding)} /></div>
      )}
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
      {included && lines !== null && text.trim() === '' && <p className="private-comment__note" role="status">Your review keeps the last words. Write something, or remove it.</p>}
      {uncertain && <p className="private-comment__note" role="alert">Its delivery was not confirmed. Check the pull request, then confirm it in Submit review. It is not sent again by itself.</p>}
      {evidence && hasEvidence && (
        <div className="comment-desk__evidence private-comment__evidence" role="group" aria-label="Evidence, never posted" tabIndex={0}>
          {finding.walkthrough != null && <MarkdownBody body={finding.walkthrough} repository={review.repo} />}
          {finding.evidence.map(each => (
            <details key={each.ref}><summary title={each.provenance}><code>{each.source}</code><span>{each.explanation}</span></summary><pre>{each.excerpt}</pre></details>
          ))}
          {finding.memories.length > 0 && <div><span>From repository memory</span>{finding.memories.map(memory => <p key={memory.id} title={memory.id}>{memory.line}</p>)}</div>}
        </div>
      )}
      {(diff !== null || messages.length > 0 && !showTalk) && (
        <div className="private-comment__folds">
          {diff !== null && <button type="button" className="private-comment__fold is-code" aria-expanded={code} onClick={() => setCode(!code)}>
            {code ? <ChevronDown size={16} aria-hidden="true" /> : <ChevronRight size={16} aria-hidden="true" />}<span>Code</span>
          </button>}
          {messages.length > 0 && !showTalk && last !== undefined && <button type="button" className="private-comment__fold is-talk" aria-expanded="false" onClick={() => setTalkOpen(true)}>
            <ChevronRight size={16} aria-hidden="true" /><Lock size={16} aria-hidden="true" /><span className="private-comment__fold-name">Private talk</span>
            <span className="private-comments__dim">{messages.length}</span>
            <span className="private-comment__last">{last.author === 'USER' ? `You: ${firstLine(last.body)}` : `${last.developerTaskId != null ? DEV.name : REVIEWER.name}: ${firstLine(last.body)}`}</span>
            <span className="private-comments__dim">{relativeTime(last.createdAt)}</span>
          </button>}
        </div>
      )}
      {code && diff !== null && <CommentExcerpt diff={diff} />}
      {showTalk && (messages.length > 0 || answerer !== null || word !== null) && (
        <section className="private-comment__talk" aria-label={`Private talk about comment ${number}`}>
          <div className="private-comment__talk-head">
            <IconButton label="Fold the private talk" title="Fold the private talk" onClick={() => setTalkOpen(false)}><ChevronDown size={16} aria-hidden="true" /></IconButton>
            <Lock size={16} aria-hidden="true" /><span>Private talk</span>
            <span className="private-comments__dim" title="Only you and the agent you ask see this talk">Never posted</span>
          </div>
          <CardThread messages={talk} waiting={answerer} only={REVIEWER} label={`Private talk about comment ${number}`}
            use={{ text, locked: locked !== undefined, label: 'Use in comment', onUse: pick }} />
          <ReplyLine reply={reply} now={now} />
          {note !== null && <p className="private-comment__note" role="status">{note}</p>}
        </section>
      )}
      {form !== null ? (
        <form className="comment-desk__form private-comment__form" onSubmit={event => { event.preventDefault(); submit(); }}>
          <input autoFocus aria-label={form.kind === 'resolve' ? 'Why it is resolved' : 'What to fix'} value={form.text}
            placeholder={form.kind === 'resolve' ? 'Why is it resolved? (optional)' : 'What should the dev agent fix?'}
            onChange={event => setForm({ ...form, text: event.target.value })}
            onKeyDown={event => { if (event.key === 'Escape') { event.preventDefault(); setForm(null); } }} />
          {form.kind === 'resolve' && lines !== null && (
            <label title={`Saves your reason as a rule agents get for ${lines.path}`}>
              <input type="checkbox" checked={form.remember} onChange={event => setForm({ ...form, remember: event.target.checked })} />Remember as a rule
            </label>
          )}
          <Button size="sm" type="submit" disabled={stopped || form.text.trim() === '' && (form.kind === 'fix' || form.remember)}>
            {form.kind === 'resolve' ? 'Resolve' : 'Send to the dev agent'}
          </Button>
          <Button variant="ghost" size="sm" type="button" onClick={() => setForm(null)}>Cancel</Button>
        </form>
      ) : (
        <div className="private-comment__actions">
          <Button variant="outline" size="sm" type="button" aria-pressed={here} title="Ask the reviewer about this comment, privately" onClick={onReply}>
            <MessageSquareReply size={14} aria-hidden="true" />Reply
          </Button>
          {finding.outdated && finding.state === 'OPEN' && !posted && (
            <Button variant="outline" size="sm" type="button" disabled={stopped || waiting !== null} title={waiting ?? 'Asks the reviewer to check it against the current code'}
              onClick={() => run('check', async () => onAsk(CHECK_AGAIN))}>
              {doing === 'check' ? <LoaderCircle size={14} className="card-thread__spin" aria-hidden="true" /> : <RotateCw size={14} aria-hidden="true" />}Check it again
            </Button>
          )}
          {!posted && !sending && (included ? (
            <Button variant="outline" size="sm" type="button" disabled={stopped || waiting !== null} title={waiting ?? 'It stays here, private, and leaves your review'} onClick={remove}>
              {doing === 'remove' ? <LoaderCircle size={14} className="card-thread__spin" aria-hidden="true" /> : <ListMinus size={14} aria-hidden="true" />}Remove from my review
            </Button>
          ) : (
            <Button variant="outline" size="sm" type="button" disabled={stopped || waiting !== null || !publishable || text.trim() === ''}
              title={waiting ?? blocked ?? 'Posts when you submit your review'} onClick={add}>
              {doing === 'add' ? <LoaderCircle size={14} className="card-thread__spin" aria-hidden="true" /> : <ListPlus size={14} aria-hidden="true" />}Add to my review
            </Button>
          ))}
          {finding.state === 'OPEN' && !posted && (
            <Button variant="outline" size="sm" type="button" disabled={stopped || waiting !== null} title={waiting ?? 'Closes this comment privately. Nothing is posted.'}
              onClick={() => setForm({ kind: 'resolve', text: '', remember: false })}>
              <CircleCheck size={14} aria-hidden="true" />Resolve
            </Button>
          )}
          {posting && <>
            <span className="private-comment__status" role="status">{post?.phase === 'held' ? 'Posts in 5 seconds' : 'Posting…'}</span>
            <Button variant="outline" size="sm" type="button" disabled={post?.phase !== 'held'} onClick={() => post?.undo()}><Undo2 size={14} aria-hidden="true" />Undo</Button>
          </>}
          {trouble !== null && <span className="private-comment__error" role="alert">{trouble}</span>}
          <span className="upfront__spacer" />
          {lines !== null && (
            <Button variant="outline" size="sm" type="button" onClick={() => actions.onNavigate?.(finding)}>View in Changes<ArrowUpRight size={14} aria-hidden="true" /></Button>
          )}
        </div>
      )}
    </article>
  );
}

/** The private talk about the whole review, under its comments: what the composer at the bottom asks the reviewer lands here. */
function ReviewTalk({ review, turns, now }: { review: AgentReviewDto; turns: readonly TranscriptTurn[]; now: number }) {
  const [open, setOpen] = useFold(`review-talk:${review.id}`, 'open');
  const messages = messagesFor(review, null);
  const question = openQuestion(messages);
  const step = replyStep(review, question, turns);
  const reply: Reply = { sending: false, step, since: step === null ? null : Date.parse(review.activeTurn?.startedAt ?? '') || null, ended: null, onAgain: () => {} };
  const last = messages.at(-1);
  if (last === undefined) return null;
  if (!open && step === null) {
    return (
      <button type="button" className="private-comment__fold is-review" data-moves="" aria-expanded="false" onClick={() => setOpen(true)}>
        <ChevronRight size={16} aria-hidden="true" /><Lock size={16} aria-hidden="true" /><span className="private-comment__fold-name">Talk about this review</span>
        <span className="private-comments__dim">{messages.length}</span>
        <span className="private-comment__last">{last.author === 'USER' ? `You: ${firstLine(last.body)}` : `${REVIEWER.name}: ${firstLine(last.body)}`}</span>
        <span className="private-comments__dim">{relativeTime(last.createdAt)}</span>
      </button>
    );
  }
  return (
    <section className="private-comment__talk is-review" data-moves="" aria-label="Talk about this review">
      <div className="private-comment__talk-head">
        <IconButton label="Fold the talk about this review" title="Fold the talk about this review" onClick={() => setOpen(false)}><ChevronDown size={16} aria-hidden="true" /></IconButton>
        <Lock size={16} aria-hidden="true" /><span>Talk about this review</span>
        <span className="private-comments__dim" title="Only you and the reviewer see this talk">Never posted</span>
      </div>
      <CardThread messages={talkOf(messages)} waiting={null} only={REVIEWER} label="Talk about this review" />
      <ReplyLine reply={reply} now={now} />
    </section>
  );
}
