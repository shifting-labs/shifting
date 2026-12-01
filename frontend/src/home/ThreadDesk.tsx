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
import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { ArrowUpRight, MessageCircleReply, Send, Undo2 } from 'lucide-react';
import { relativeTime } from '@shifting/ui/relativeTime';
import { Button } from '@shifting/ui/slate';
import Avatar from '../Avatar';
import { sharedIds, useTalkOffer } from '../agents/SharedTalk';
import { commentSummaryText, isSummaryRequest, type TalkAgent } from '../agents/discussions/contracts';
import { retryTarget } from '../agents/discussions/DiscussionFooter';
import { renderMarkdown } from '../agents/markdown';
import { errorMessage } from '../errorMessage';
import { FixWithAgent, privateThreadKey } from '../pulls/PrivateThread';
import { findCodeTask, loadAgentReviewContext } from '../pulls/PullsScreen';
import type { AgentReviewDto } from '../pulls/agent-review/contracts';
import { threadDiff } from '../pulls/commentDiff';
import { usePullCommentThreads } from '../pulls/usePullCommentThreads';
import type { AgendaTargetDto, AgentTaskDto, PullTimelineCommentDto } from '../types';
import { DEV, REVIEWER, TALK_AGENTS, namedFirst, useAsk, withoutName, type Answerer, type CardAgent, type ThreadMessage } from './askInCard';
import { keepDraft, returnWords, useAskDraft, useAskTarget, useShownPlace } from './askTarget';
import { CommentDesk, CommentPlace, PrivateTalk, WordsBox, focusWords, useBetterWords, type CommentDetail } from './CommentDesk';
import { AI_DRAFT, YOU, pickedWording, withWordsNow, withWording, type CommentWords } from './commentWords';
import type { CardKind } from './HomeCard';
import type { PartHold } from './hold';
import type { StoredThread } from './storedThreads';

const THREAD: CardKind = { label: 'Review thread', icon: MessageCircleReply };
const STARTERS = ['Is this right?', 'How would you fix it?', 'Help me answer it', 'Make it sound like me'];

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

/**
 * A review thread open in the window: its code, what people wrote there, and the user's reply on the left, and the private talk about it
 * on the right. Only Send reply and Resolve reach the host, each after five seconds with Undo. Mount it while its card asks about it.
 */
export function ThreadDesk({ id, target, source, tip, onOpen, thread, head, answered, mine, words, onWords, send, resolving, onResolve }: {
  /** What the composer holds its words under. */
  id: string;
  target: AgendaTargetDto;
  source: string;
  tip: string;
  onOpen: () => void;
  thread: StoredThread;
  /** The pull request's newest commit, as stored. */
  head: string | null;
  /** The words the reply answers. */
  answered: PullTimelineCommentDto | null;
  /** The pull request is the user's own, so its task can fix what the thread asks for. */
  mine: boolean;
  words: CommentWords;
  onWords: (next: CommentWords) => void;
  send: { title: string; run: () => void };
  resolving: PartHold;
  onResolve: () => Promise<void>;
}) {
  const ask = useAsk();
  const place = useShownPlace('comment');
  const { repo, number } = target;
  const { payload } = thread;
  const diff = threadDiff(payload);
  const talk = useThreadTalk(target, thread, answered ?? payload.comments.at(-1) ?? null, mine);
  const [refused, setRefused] = useState<string | null>(null);
  const [detail, setDetail] = useState<CommentDetail>('code');
  const [opened] = useState(() => ({ comments: payload.comments.map(each => each.remoteId), head }));
  const changed = changedSince(opened, thread, head, ask.viewer?.login);
  const { text } = words.versions[words.at];
  const label = { label: source, tip };

  const question = (asked: string, to: TalkAgent, shared: string[]): Promise<boolean> => {
    setRefused(null);
    return talk.ask(withWordsNow(asked, text, talk.messages.map(message => message.text)), to, shared).then(() => true, (cause: unknown) => {
      setRefused(errorMessage(cause));
      return false;
    });
  };
  const draft = useAskDraft(id);
  const picked = !talk.both || draft.to === null ? talk.first : MENTIONED[draft.to];
  const agent = TALK_AGENTS[picked];
  const blocked = talk.blocked(picked);
  useAskTarget({ id, about: label, comment: { label: diff?.range ?? 'Whole file' }, answerer: TALK_AGENTS[talk.first], agents: talk.both ? COMMENT_AGENTS : [], quick: [], busy: false,
    error: refused, sharing: talk.both ? { offers: talk.offers, startsReview: false } : undefined,
    onSend: (asked, shared) => {
      // With one agent, a name typed first is the user's own words.
      const named = talk.both ? namedFirst(asked) : null;
      return question(named === null ? asked : withoutName(asked), named === null ? talk.first : MENTIONED[named], shared);
    } }, 'comment');
  const pick = (next: string, by: string) => {
    onWords(pickedWording(words, { by, text: next }, null));
    focusWords();
  };
  const better = useBetterWords({ text, locked: false, onPick: next => pick(next, AI_DRAFT),
    load: current => repo === null || number === null ? Promise.resolve([]) : window.bridge.commentWords(current, repo, number, target.workspaceId ?? undefined) });

  // An empty reply is there to be written.
  const empty = text === '';
  const shown = place !== null;
  const started = useRef(false);
  useEffect(() => {
    if (!shown || started.current) return;
    started.current = true;
    if (empty) focusWords();
  }, [shown, empty]);
  // The newest comment shows from its start, and what people wrote before it is above.
  const posts = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => {
    const newest = posts.current?.lastElementChild;
    if (posts.current !== null && newest instanceof HTMLElement) posts.current.scrollTop = newest.offsetTop;
  }, [payload.comments.length, place, detail]);
  if (place === null) return null;
  const held = resolving.phase === 'held';
  const resolveWord = payload.resolved ? 'Reopen' : 'Resolve';
  return createPortal(
    <CommentDesk kind={THREAD} source={source} tip={tip} onOpen={onOpen} back={{ label: 'Back to the card', onBack: ask.leave }}
      words={<>
        <CommentPlace diff={diff} file={payload.path} whole="Whole file" detail={better.choosing ? null : detail} onDetail={next => { better.close(); setDetail(next); }}
          level={<>
            {payload.outdated && <span title="The code changed after this thread began. This is the code it began on.">Outdated</span>}
            {payload.resolved && <span>Resolved</span>}
          </>} />
        {payload.comments.length > 1 && <span className="comment-thread__count">{payload.comments.length} comments, the newest at the bottom</span>}
        <div ref={posts} className="comment-thread" role="list" aria-label="The thread" tabIndex={0}>
          {payload.comments.map((post, index) => {
            const own = post.actor !== null && post.actor.toLowerCase() === ask.viewer?.login.toLowerCase();
            return (
              <div key={post.remoteId ?? index} className="comment-thread__post" role="listitem">
                <Avatar login={post.actor ?? 'unknown'} avatarUrl={post.actorAvatarUrl} size={24} />
                <div>
                  <span className="comment-thread__who">{[own ? 'You' : post.actor ?? 'Unknown', post.timestamp === null ? null : relativeTime(post.timestamp)].filter(Boolean).join(' · ')}</span>
                  {/* Plain links only: a card never reaches the host to fill itself. */}
                  <div className="card-thread__text">{renderMarkdown(post.body ?? '', null, true)}</div>
                </div>
              </div>
            );
          })}
        </div>
        {changed !== null && <p className="comment-desk__note is-new" role="status">{changed} Your reply is as you left it.</p>}
        <WordsBox label={answered?.actor == null ? 'Your reply' : `Your reply to ${answered.actor}`} words={words} locked={false}
          onWrite={next => onWords(withWording(words, { by: YOU, text: next }, null))} onTurn={at => onWords({ ...words, at })}>
          {better.button}
        </WordsBox>
        {better.choices}
      </>}
      talk={<PrivateTalk with={agent} messages={talk.messages} waiting={talk.waiting} starters={STARTERS} disabled={blocked !== null || talk.waiting !== null}
        tip={talk.both ? 'Only you and the agents you ask see this. Nothing here is posted.' : `Only you and the ${agent.name.toLowerCase()} see this. Nothing here is posted.`}
        use={{ text, locked: false, onUse: pick }}
        note={talk.retry !== undefined ? <Button variant="outline" size="sm" type="button" onClick={() => {
          setRefused(null);
          void talk.retry?.().catch((cause: unknown) => setRefused(errorMessage(cause)));
        }}>Ask again</Button> : blocked === null ? undefined : <>{blocked}{talk.setup}</>}
        onAsk={asked => {
          const { alone } = draft;
          keepDraft(id, { alone: false });
          void question(asked, picked, alone ? [] : sharedIds(talk.offers.find(offer => offer.to === picked) ?? null))
            .then(sent => { if (!sent) returnWords(id, asked, '', alone); });
        }} />}
      footer={<>
        <Button size="sm" type="button" disabled={text.trim() === ''} title={send.title} onClick={send.run}><Send size={14} aria-hidden="true" />Send reply</Button>
        {talk.fix !== undefined && answered?.actor != null && (
          <FixWithAgent fix={talk.fix} workspaceId={talk.workspaceId} disabledReason={talk.fixDisabledReason} comment={{ author: answered.actor, body: answered.body ?? '',
            url: answered.htmlUrl ?? tip, location: payload.path === null ? null : diff === null ? payload.path : `${payload.path}, ${diff.range.toLowerCase()}` }} />
        )}
        {held ? <Button variant="outline" size="sm" type="button" onClick={resolving.undo}><Undo2 size={14} aria-hidden="true" />Undo</Button>
          : <Button variant="ghost" size="sm" type="button" disabled={resolving.phase === 'running'} title={`${resolveWord}s the thread for everyone, after 5 seconds with Undo`}
            onClick={() => resolving.hold({ pending: payload.resolved ? 'Reopening thread' : 'Resolving thread', done: payload.resolved ? 'Thread reopened' : 'Thread resolved',
              icon: MessageCircleReply, tone: 'link' }, {}, onResolve)}>{resolveWord}</Button>}
        {held && <span className="comment-desk__status" role="status">{payload.resolved ? 'Reopens' : 'Resolves'} in 5 seconds</span>}
        {resolving.phase === 'failed' && <span className="comment-desk__error" role="alert">It did not work: {resolving.failed ?? 'try again'}</span>}
        <span className="upfront__spacer" />
        <span className="comment-desk__changes">
          <Button variant="ghost" size="sm" type="button" onClick={onOpen}>Open<ArrowUpRight size={14} aria-hidden="true" /></Button>
        </span>
      </>} />, place);
}
