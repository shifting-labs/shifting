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
import { useEffect, useMemo, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { LoaderCircle, Lock, MessageCircleReply, Undo2, Wrench } from 'lucide-react';
import { Button } from '@shifting/ui/slate';
import Composer from '../Composer';
import { SharePanel, ShareButton, sharedIds, useTalkOffer } from '../agents/SharedTalk';
import { commentSummaryText, isSummaryRequest, type TalkAgent } from '../agents/discussions/contracts';
import { retryTarget } from '../agents/discussions/DiscussionFooter';
import { errorMessage } from '../errorMessage';
import MarkdownBody from '../pulls/MarkdownBody';
import { CommentHeading } from '../pulls/MarkdownEditor';
import { FixWithAgent, privateThreadKey } from '../pulls/PrivateThread';
import { findCodeTask, loadAgentReviewContext } from '../pulls/PullsScreen';
import type { AgentReviewDto } from '../pulls/agent-review/contracts';
import { threadRange } from '../pulls/commentDiff';
import { usePullCommentThreads } from '../pulls/usePullCommentThreads';
import type { AgendaTargetDto, AgentTaskDto, PullTimelineCommentDto } from '../types';
import { useAsyncAction } from '../useAsyncAction';
import { AskPeople, DEV, REVIEWER, TALK_AGENTS, namedFirst, useAsk, withoutName, type Answerer, type CardAgent, type ThreadMessage } from './askInCard';
import { keepDraft, returnWords, showThreadDesk, useAskDraft, useDeskPlace } from './askTarget';
import { pickedWording, withWordsNow, type CommentWords } from './commentWords';
import type { HoldWords, PartHold } from './hold';
import { PrivateTalk } from './PrivateTalk';
import { ReplyBox, caretAtEnd } from './ReplyBox';
import type { StoredThread } from './storedThreads';

const STARTERS = ['Is this right?', 'How would you fix it?', 'Help me answer it'];

/** A question to either of them changes nothing in the code, and is never posted. */
const COMMENT_AGENTS: CardAgent[] = [
  { mention: 'dev', who: DEV, detail: 'Ask the dev agent privately' },
  { mention: 'reviewer', who: REVIEWER, detail: 'Ask the reviewer privately' },
];
const MENTIONED: Record<CardAgent['mention'], TalkAgent> = { dev: 'DEVELOPER', reviewer: 'REVIEWER' };

type Host = { workspaceId: string | undefined; review: AgentReviewDto | null; task: AgentTaskDto | null };

/**
 * Where the talk about a pull request's threads is kept, as its own page picks it: with the task of the user's own pull request, or with
 * its review. Someone else's is only ever talked over with its reviewer, also where a task of the user's is open on it.
 */
export async function findTalkHost(repo: string, number: number, workspaceId: string | undefined, mine: boolean): Promise<Host> {
  const { workspaceId: found, review } = await loadAgentReviewContext(window.bridge, repo, number, workspaceId);
  if (found === undefined) return { workspaceId: undefined, review: null, task: null };
  return mine ? { workspaceId: found, review, task: await findCodeTask(window.bridge, found, repo, number) }
    : { workspaceId: found, review: await window.bridge.findAgentReview(found, repo, number), task: null };
}

/** The private talk about a thread's comments, oldest first, and the way to go on with it. */
function useThreadTalk({ repo, number, workspaceId }: AgendaTargetDto, thread: StoredThread, about: PullTimelineCommentDto | null, mine: boolean) {
  const [host, setHost] = useState<Host | null>(null);
  const [failed, setFailed] = useState<string | null>(null);
  const [again, setAgain] = useState(0);
  useEffect(() => {
    if (repo === null || number === null) return;
    let current = true;
    setFailed(null);
    void findTalkHost(repo, number, workspaceId ?? undefined, mine)
      .then(found => { if (current) setHost(found); }, (cause: unknown) => { if (current) setFailed(errorMessage(cause)); });
    return () => { current = false; };
  }, [repo, number, workspaceId, mine, again]);
  const pr = useMemo(() => repo === null || number === null ? null : { repo, number }, [repo, number]);
  const source = usePullCommentThreads({ pr, fixable: mine, workspaceId: host?.workspaceId ?? workspaceId ?? undefined, review: host?.review ?? null,
    task: host?.task ?? null, loading: host === null && failed === null, error: failed, active: true,
    onReviewChange: review => setHost(current => current === null ? current : { ...current, review }), onReload: () => setAgain(value => value + 1) });

  const keyOf = (comment: PullTimelineCommentDto) => comment.remoteId === null ? [] : [privateThreadKey('review_comment', comment.remoteId)];
  const talks = thread.payload.comments.flatMap(keyOf).flatMap(key => {
    const latest = source?.threads.get(key);
    return [...source?.earlierThreads?.get(key) ?? [], ...source?.talks?.get(key) ?? (latest === undefined ? [] : [latest])];
  });
  const agentOf = (taskId: string): Answerer => taskId === host?.task?.id ? DEV : REVIEWER;
  const messages = talks.flatMap(talk => talk.messages.filter(message => !isSummaryRequest(message) || message.error !== null).flatMap((message): ThreadMessage[] => [
    { id: message.id, mine: message.author === 'USER', text: commentSummaryText(message.body) ?? message.body, at: message.createdAt, failed: false, from: agentOf(talk.taskId),
      ...message.shared === undefined ? {} : { shared: message.shared } },
    ...message.error === null ? [] : [{ id: `${message.id}:error`, mine: false, text: message.error, at: message.createdAt, failed: true, from: agentOf(talk.taskId) }],
  ])).toSorted((left, right) => Date.parse(left.at) - Date.parse(right.at));
  const pending = talks.find(talk => talk.pending);
  const stuck = talks.flatMap(talk => {
    const message = talk.pending ? null : retryTarget(talk);
    return message === null ? [] : [{ talk, message }];
  }).at(-1);
  const [key] = about === null ? [] : keyOf(about);
  const both = source?.agents !== undefined && key !== undefined;
  const first: TalkAgent = both ? source.agentFor?.(key) ?? source.agents?.[0] ?? 'REVIEWER' : host?.task == null ? 'REVIEWER' : 'DEVELOPER';
  const blocked = (to: TalkAgent): string | null => {
    const status = key === undefined ? undefined : source?.statusFor?.(key, both ? to : undefined) ?? source;
    return status === undefined ? 'An agent cannot read this thread yet'
      : status.disabledReason ?? status.sendDisabledReason ?? (status.busy && pending === undefined ? status.busyReason : null);
  };
  const said = JSON.stringify([key, talks.map(talk => [talk.id, talk.version, talk.pending])]);
  const offerTo = (to: TalkAgent) => both && source.offer !== undefined ? () => source.offer?.(key, to) ?? Promise.resolve(null) : undefined;
  const developer = useTalkOffer(offerTo('DEVELOPER'), said);
  const reviewer = useTalkOffer(offerTo('REVIEWER'), said);
  return {
    /** Who answers unless the user picks the other, and whether there is another. */
    first,
    both,
    offers: [developer.offer, reviewer.offer].filter(offer => offer !== null),
    messages,
    waiting: pending === undefined ? null : agentOf(pending.taskId),
    blocked,
    setup: source?.setup,
    retry: source === undefined || stuck === undefined ? undefined : () => source.retry(stuck.talk, stuck.message.id),
    ask: async (question: string, to: TalkAgent, shared: string[]) => {
      const reason = blocked(to);
      if (source === undefined || key === undefined || reason !== null) throw new Error(reason ?? 'An agent cannot read this thread yet');
      try { await (both ? source.ask(key, question, to, shared) : source.ask(key, question)); }
      catch (cause) {
        // What it would have shared may have changed.
        developer.reread();
        reviewer.reread();
        throw cause;
      }
    },
    fix: source?.fix,
    fixDisabledReason: source?.fixDisabledReason ?? null,
    workspaceId: source?.workspaceId ?? host?.workspaceId,
  };
}

/** What happened to a thread and its code since it was opened here. */
export function changedSince(opened: { comments: readonly (number | null)[]; head: string | null }, thread: StoredThread, head: string | null, viewer: string | undefined): string | null {
  const people = [...new Set(thread.payload.comments.filter(each => !opened.comments.includes(each.remoteId) && each.actor !== null
    && each.actor.toLowerCase() !== viewer?.toLowerCase()).map(each => each.actor))];
  const replied = people.length === 0 ? null : `${people.join(' and ')} replied after you opened this.`;
  const pushed = opened.head === null || head === null || opened.head === head ? null : 'New commits were pushed after you opened this.';
  return [replied, pushed].filter(each => each !== null).join(' ') || null;
}

/** What an open thread shows at its end: the reply to write, or the question to ask an agent about it. */
export type DeskHow = 'reply' | 'ask';

/** The end of an open thread, where its desk shows in place of the thread's own buttons. */
export function DeskSlot() {
  return <footer className="lrc__foot is-composing thread-desk" ref={showThreadDesk} />;
}

/**
 * One box at the end of a review thread in its card: the reply, in the pull request page's comment box, or a private question to an agent.
 * Their talk stays over it, and folds to a line while the user replies. Only Reply posts, after five seconds with Undo. Mount it while its
 * card has the thread open.
 */
export function ThreadDesk({ id, target, tip, thread, head, answered, mine, how, onHow, words, onWords, send }: {
  /** What its question is kept under until it is sent. */
  id: string;
  target: AgendaTargetDto;
  tip: string;
  thread: StoredThread;
  /** The pull request's newest commit, as stored. */
  head: string | null;
  /** The words the reply answers. */
  answered: PullTimelineCommentDto | null;
  /** The pull request is the user's own, so its task can fix what the thread asks for. */
  mine: boolean;
  how: DeskHow;
  onHow: (how: DeskHow) => void;
  words: CommentWords;
  onWords: (next: CommentWords) => void;
  send: { title: string; run: () => void; held: PartHold };
}) {
  const ask = useAsk();
  const place = useDeskPlace();
  const { payload } = thread;
  const range = threadRange(payload);
  const talk = useThreadTalk(target, thread, answered ?? payload.comments.at(-1) ?? null, mine);
  const { busy, error, run } = useAsyncAction();
  const [unfolded, setUnfolded] = useState(false);
  const [sharing, setSharing] = useState(false);
  const [opened] = useState(() => ({ comments: payload.comments.map(each => each.remoteId), head }));
  const changed = changedSince(opened, thread, head, ask.viewer?.login);
  const { text } = words.versions[words.at];

  const draft = useAskDraft(id);
  // With one agent, a name typed first is the user's own words.
  const named = talk.both ? namedFirst(draft.text) : null;
  const picked = named ?? draft.to;
  const to = talk.both && picked !== null ? MENTIONED[picked] : talk.first;
  const agent = TALK_AGENTS[to];
  const name = agent.name.toLowerCase();
  const offer = talk.offers.find(each => each.to === to) ?? null;
  const blocked = talk.blocked(to);
  const ready = blocked === null && talk.waiting === null && !busy;
  const question = (asked: string) => {
    const wanted = (talk.both ? withoutName(asked) : asked).trim();
    if (wanted === '' || !ready) return;
    const { alone } = draft;
    setSharing(false);
    keepDraft(id, { alone: false, ...asked === draft.text ? { text: '' } : {} });
    void run(() => talk.ask(withWordsNow(wanted, text, talk.messages.map(message => message.text)), to, alone ? [] : sharedIds(offer)).catch((cause: unknown) => {
      returnWords(id, asked, '', alone);
      throw cause;
    }));
  };

  // Each box takes the caret as it opens, with its buttons in view over Home's composer; a thread that only moves in the card takes nothing.
  const root = useRef<HTMLDivElement>(null);
  const box = useRef<HTMLTextAreaElement>(null);
  const started = useRef<DeskHow | null>(null);
  const shown = place !== null;
  useEffect(() => {
    if (!shown || started.current === how) return;
    started.current = how;
    root.current?.scrollIntoView({ block: 'nearest' });
    caretAtEnd(box);
  }, [shown, how]);
  if (place === null) return null;

  const replying = how === 'reply';
  const hint = `Ask the ${name} about this thread`;
  const close = <Button variant="ghost" size={replying ? 'default' : 'sm'} type="button" title="Close (Esc)" onClick={ask.leave}>Close</Button>;
  const talked = talk.messages.length > 0 || talk.waiting !== null;
  const { held } = send;
  return createPortal(
    <div ref={root} className="thread-desk__body" role="group" aria-label={replying ? 'Your reply' : 'Ask privately'}>
      {changed !== null && <p className="thread-desk__note is-new" role="status">{changed} Your reply is as you left it.</p>}
      {held.phase === 'held' || held.phase === 'running' ? <>
        <CommentHeading viewer={ask.viewer}>You</CommentHeading>
        <MarkdownBody body={text} repository={target.repo ?? undefined} />
        <div className="thread-desk__held" role="status">
          <LoaderCircle size={16} className="card-thread__spin" aria-hidden="true" />{held.phase === 'held' ? 'Posts in 5 seconds' : 'Posting'}
          {held.phase === 'held' && <Button variant="outline" size="sm" type="button" onClick={held.undo}><Undo2 aria-hidden="true" />Undo</Button>}
        </div>
      </> : <>
        {talked && (
          <PrivateTalk name="Private talk" messages={talk.messages} waiting={talk.waiting} only={agent}
            tip={`Only you and the ${talk.both ? 'agents you ask' : name} see this. Nothing here is posted.`}
            use={{ text, onUse: (next, by) => { onWords(pickedWording(words, { by, text: next }, null)); setUnfolded(false); onHow('reply'); } }}
            open={!replying || unfolded} onOpen={replying ? setUnfolded : undefined}>
            {talk.retry !== undefined && <Button variant="outline" size="sm" type="button" disabled={busy} onClick={() => { void run(() => talk.retry?.()); }}>Ask again</Button>}
          </PrivateTalk>
        )}
        {replying ? (
          <ReplyBox label="Your reply" placeholder={answered?.actor == null ? 'Write a reply…' : `Reply to ${answered.actor}…`} target={target} words={words} onWords={onWords}
            inputRef={box} onSubmit={send.run}>
            <span className="comment-box__start">
              <button type="button" title="Ask an agent about this thread. Nothing is posted." onClick={() => onHow('ask')}><Lock size={16} aria-hidden="true" />Ask privately</button>
              {talk.fix !== undefined && answered?.actor != null && (
                <FixWithAgent icon={<Wrench size={16} aria-hidden="true" />} fix={talk.fix} workspaceId={talk.workspaceId} disabledReason={talk.fixDisabledReason}
                  comment={{ author: answered.actor, body: answered.body ?? '', url: answered.htmlUrl ?? tip,
                    location: payload.path === null ? null : range === null ? payload.path : `${payload.path}, ${range.toLowerCase()}` }} />
              )}
            </span>
            {close}
            <Button type="button" disabled={text.trim() === ''} title={send.title} onClick={send.run}>Reply</Button>
          </ReplyBox>
        ) : <>
          {!talked && <div className="thread-desk__starters">
            {STARTERS.map(starter => <Button key={starter} variant="outline" size="sm" type="button" disabled={!ready} onClick={() => question(starter)}>{starter}</Button>)}
          </div>}
          <Composer variant="thin" inputRef={box} aria-label={hint} placeholder={hint} value={draft.text} maxLength={16 * 1024} busy={busy}
            onChange={event => keepDraft(id, { text: event.target.value })} onSubmit={() => question(draft.text)} submitEnabled={ready && draft.text.trim() !== ''}
            submitLabel={`Ask ${name}`} submitTitle="Ask (Enter) · Shift+Enter for a new line" submitContent={<><agent.icon size={14} aria-hidden="true" />Ask {name}</>}
            notice={<>
              {offer !== null && sharing && <SharePanel offer={offer} off={draft.alone} onOff={alone => keepDraft(id, { alone })} onClose={() => setSharing(false)} />}
              {blocked !== null && <div className="thread-desk__note" role="status">{blocked}{talk.setup}</div>}
              {error !== null && <p className="thread-desk__error" role="alert">{error}</p>}
            </>}
            end={<>
              {talk.both && <AskPeople people={COMMENT_AGENTS} who={agent}
                onPick={({ mention }) => { keepDraft(id, { to: mention, text: named === null ? draft.text : withoutName(draft.text) }); box.current?.focus(); }} />}
              {offer !== null && <ShareButton offer={offer} off={draft.alone} open={sharing} onToggle={() => setSharing(now => !now)} />}
              <span className="home-ask__private" title="Only you and the agent you ask see this. Nothing here is posted."><Lock size={14} aria-hidden="true" />Private</span>
            </>}>
            {close}
          </Composer>
        </>}
      </>}
    </div>, place);
}

/** Resolves a thread for everyone, or takes that back, in its own row of buttons, after five seconds with Undo. */
export function ResolveThread({ resolved, held, onResolve }: { resolved: boolean; held: PartHold; onResolve: () => Promise<void> }) {
  const name = resolved ? 'Unresolve' : 'Resolve';
  const words: HoldWords = { pending: resolved ? 'Unresolving thread' : 'Resolving thread', done: resolved ? 'Thread unresolved' : 'Thread resolved', icon: MessageCircleReply, tone: 'link' };
  return (
    <span className="thread-resolve">
      {held.phase === 'held' ? <>
        <span role="status">{name}s in 5 seconds</span>
        <button className="lrc__action" type="button" onClick={held.undo}>Undo</button>
      </> : <>
        {held.phase === 'failed' && <span className="thread-desk__error" role="alert">It did not work: {held.failed ?? 'try again'}</span>}
        <button className="lrc__action" type="button" disabled={held.phase === 'running'} title={`${name}s the thread for everyone, after 5 seconds with Undo`}
          onClick={() => held.hold(words, {}, onResolve)}>{name}</button>
      </>}
    </span>
  );
}
