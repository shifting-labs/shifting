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
import { useContext, useId, useMemo, useState, type ReactNode } from 'react';
import { ArrowDown, ChevronDown, ChevronUp, GitPullRequest, MessageSquareReply } from 'lucide-react';
import { TimelineItem, TimelineQuote, type ContextEvent, type TimelineTone } from '@shifting/ui/slate';
import { plural } from '@shifting/ui/displayText';
import { renderMarkdown } from '../agents/markdown';
import { HomeCardActions, TimelineItem as PageCards, activityLine, hasCards, hasLine } from '../pulls/PullOverview';
import type { PullDetailUpdater } from '../pulls/pullDetail';
import MarkdownBody from '../pulls/MarkdownBody';
import { useStoredPullRequest } from '../pulls/PullRequestStateIcon';
import { useHostingPresentation } from '../pulls/PullRequestWorkspace';
import { ReviewThreadCodeTitle } from '../pulls/ReviewThreadCard';
import type { AgendaTargetDto, PullRequestDetailDto, PullRequestDto } from '../types';
import UserAvatar, { PersonLogin, ReadsAsYou } from '../UserAvatar';
import { useAsk } from './askInCard';
import { eventTime } from './HomeCard';
import { Files, Scoped } from './pullFiles';
import type { MovedThread, PullEvent } from './pullTimeline';
import { useStoredBrief, type StoredThread } from './storedThreads';
import type { DeskHow } from './ThreadDesk';
import { stepTime } from './today';

/** How a card's threads are answered: what opens the desk at a thread's end, the desk's place while it is open, and what resolves the thread. */
export type ThreadDesks = (thread: StoredThread) => { onOpen?: (how: DeskHow) => void; slot: ReactNode; resolve: ReactNode };

/**
 * A card about something on a host: its people and the pull request page's parts open there, with the user as You, long comments cut, and
 * Reply on the card's desk if it has one. Inside one, another changes nothing.
 */
export function PullParts({ target, desk, viewer: login, children }: {
  target: AgendaTargetDto | null;
  desk?: ThreadDesks;
  /** The user, where no card's asking names them. */
  viewer?: string | null;
  children: ReactNode;
}) {
  const within = useContext(ReadsAsYou) !== null;
  const asked = useAsk().viewer?.login;
  const viewer = login ?? asked ?? '';
  const actions = useMemo(() => ({ desk }), [desk]);
  if (within || target === null || target.repo === null || target.kind !== 'PULL' && target.kind !== 'ISSUE') return children;
  return <Scoped where={{ workspaceId: target.workspaceId ?? undefined, accountId: target.accountId ?? undefined }}><ReadsAsYou value={viewer}><HomeCardActions value={actions}>{children}</HomeCardActions></ReadsAsYou></Scoped>;
}

/**
 * The page patches its whole detail after a write; a card holds only the stored activity, so a write patches that until it is read again.
 */
export function usePatchedActivity(activity: readonly StoredThread[]): [StoredThread[], PullDetailUpdater] {
  const [patched, setPatched] = useState<{ from: readonly StoredThread[]; activity: StoredThread[] } | null>(null);
  const update: PullDetailUpdater = (_repo, _number, change) => setPatched(current => {
    const recentActivity = current?.from === activity ? current.activity : [...activity];
    // ponytail: the updaters of comments and threads read and write only a detail's activity, so the rest of it is never kept here.
    return { from: activity, activity: change({ recentActivity } as PullRequestDetailDto).recentActivity };
  });
  return [patched?.from === activity ? patched.activity : activity as StoredThread[], update];
}

/** What every event is drawn with. */
export type PullDrawing = { pull: PullRequestDto; viewer: string | undefined; webBaseUrl: string | undefined; onUpdate: PullDetailUpdater };

/** Comments and threads as the page draws them. */
function Cards({ activities, pull, viewer, onUpdate }: { activities: StoredThread[] } & PullDrawing) {
  return <PageCards activities={activities} pr={pull} viewerLogin={viewer} onDetailUpdate={onUpdate} />;
}

/** How many lines of the description show until the rest is asked for. */
const DESCRIPTION_LINES = 4;

const THREAD = 'data-activity-thread';

/** Takes the user from a thread's old place to where it shows, past a fold. */
function showThread(from: HTMLElement, thread: number | null): void {
  const list = from.closest('.decision-timeline');
  const find = () => list?.querySelector<HTMLElement>(`[${THREAD}="${thread}"]`) ?? null;
  if (find() === null) list?.querySelector<HTMLButtonElement>('.slate-tl-more button')?.click();
  requestAnimationFrame(() => {
    const shown = find();
    shown?.setAttribute('tabindex', '-1');
    shown?.focus({ preventScroll: true });
    shown?.scrollIntoView({ block: 'start', behavior: 'smooth' });
  });
}

/** The line a thread leaves where its review is, which leads to it. */
function MovedLine({ thread, reply }: MovedThread) {
  const { path, line, originalLine, startLine, originalStartLine } = thread.payload;
  return (
    <button type="button" className="moved-thread" title="Show this thread" onClick={event => showThread(event.currentTarget, thread.remoteId)}>
      <ReviewThreadCodeTitle path={path} line={line ?? originalLine} startLine={line === null ? originalStartLine : startLine} />
      <span>{reply === null ? 'Shown below' : <><PersonLogin login={reply.actor} /> replied {eventTime(reply.at)}</>}<ArrowDown size={14} aria-hidden="true" /></span>
    </button>
  );
}

/** A thread where it shows, which its old place's line finds. */
function Thread({ thread, ...drawing }: { thread: StoredThread } & PullDrawing) {
  return <div className="activity-thread" {...{ [THREAD]: thread.remoteId }}><Cards activities={[thread]} {...drawing} /></div>;
}

type EventLine = { icon: ReactNode; tone: TimelineTone; actor: ReactNode; action: ReactNode; attachment?: ReactNode };

/** Who did what, as an event's line says it. */
function lineOf(event: PullEvent, { pull, webBaseUrl }: PullDrawing): EventLine {
  switch (event.kind) {
    case 'opened': return { icon: <GitPullRequest />, tone: 'success', actor: <UserAvatar login={event.actor} avatarUrl={pull.authorAvatarUrl} inline leads />,
      action: 'opened the pull request' };
    case 'group': return activityLine(event.activities, pull, pull.headRef, webBaseUrl);
    case 'replies': {
      const avatarUrl = event.threads[0].payload.comments.at(-1)?.actorAvatarUrl;
      return { icon: <MessageSquareReply />, tone: 'neutral', actor: <UserAvatar login={event.actor} avatarUrl={avatarUrl} inline leads />,
        action: event.threads.length > 1 ? `replied in ${plural(event.threads.length, 'thread')}`
          : event.to === null ? 'added to a comment' : <>replied to <PersonLogin login={event.to} within /></> };
    }
  }
}

const withoutMoved = ({ activities, moved }: Extract<PullEvent, { kind: 'group' }>) => activities.filter(each => !moved.some(({ thread }) => thread === each));

/**
 * The pull request opened, which heads its activity as on its page: how many commits and files it has, whose count lists them, then its
 * description, a long one cut.
 */
function Opened({ event, link, ...drawing }: { event: PullEvent; link?: ReactNode } & PullDrawing) {
  const { repo, number, updatedAt } = drawing.pull;
  const { workspaceId, accountId } = useHostingPresentation();
  const brief = useStoredBrief(repo, number, workspaceId, accountId, updatedAt);
  const [listed, setListed] = useState(false);
  const id = useId();
  const commits = brief?.commits ?? 0;
  const files = brief?.changedFiles ?? 0;
  const body = brief?.body.trim() ?? '';
  return (
    <TimelineItem {...lineOf(event, drawing)} time={eventTime(event.at)} dateTime={event.at} link={<>
      {(commits > 0 || files > 0) && <span className="opened-size">· {commits > 0 && plural(commits, 'commit')}{commits > 0 && files > 0 && ', '}
        {files > 0 && <button type="button" aria-expanded={listed} aria-controls={id} title={listed ? 'Hide the files' : 'Show the files'} onClick={() => setListed(!listed)}>
          {plural(files, 'file')} changed</button>}</span>}
      {link}
    </>}>
      {(body !== '' || listed) && <div className="activity-cards__list">
        {listed && <div id={id}><Files item={`pr:${repo}#${number}`} where={{ repo, number, workspaceId, accountId }} /></div>}
        {body !== '' && <TimelineQuote lines={DESCRIPTION_LINES} more="Show the whole description"><MarkdownBody body={body} repository={repo} /></TimelineQuote>}
      </div>}
    </TimelineItem>
  );
}

/**
 * One event of the pull request on a card's rail, as its page draws it: its line, its comments and threads, and a line for each thread that shows
 * elsewhere. `plain` leaves the description and files out of the event that opened it, for a card that shows them itself.
 */
export function PullEventItem({ event, link, plain = false, ...drawing }: { event: PullEvent; link?: ReactNode; plain?: boolean } & PullDrawing) {
  if (event.kind === 'opened' && !plain) return <Opened event={event} link={link} {...drawing} />;
  if (event.kind === 'group' && !hasLine(event.activities)) {
    const here = withoutMoved(event);
    return (
      <li className="slate-tl-item activity-cards" data-slot="timeline-item">
        <div className="slate-tl-body">
          {here.length > 0 && <Cards activities={here} {...drawing} />}
          {event.moved.map(moved => <MovedLine key={moved.thread.remoteId} {...moved} />)}
          {link}
        </div>
      </li>
    );
  }
  const { attachment, ...line } = lineOf(event, drawing);
  const here = event.kind === 'group' ? withoutMoved(event) : [];
  const shows = [
    attachment != null && <div key="attachment">{attachment}</div>,
    here.length > 0 && hasCards(here) && <Cards key="cards" activities={here} {...drawing} />,
    ...event.kind === 'group' ? event.moved.map(moved => <MovedLine key={moved.thread.remoteId} {...moved} />) : [],
    ...event.kind === 'replies' ? event.threads.map(thread => <Thread key={thread.remoteId} thread={thread} {...drawing} />) : [],
  ].filter(Boolean);
  return (
    <TimelineItem {...line} time={eventTime(event.at)} dateTime={event.at} link={link}>
      {shows.length > 0 && <div className="activity-cards__list">{shows}</div>}
    </TimelineItem>
  );
}

/** What an event says under a line that already names who did it: their words without a head of their own, then its threads. */
export function EventBody({ event, ...drawing }: { event: PullEvent } & PullDrawing) {
  if (event.kind === 'opened') return null;
  const words = event.kind === 'group' ? event.activities[0].body?.trim() ?? '' : '';
  const threads = event.kind === 'group' ? withoutMoved(event).filter(each => each.eventType === 'review_thread') : event.threads;
  const { attachment } = lineOf(event, drawing);
  return <>
    {attachment}
    {words !== '' && <TimelineQuote more={event.kind === 'group' && event.activities[0].eventType === 'reviewed' ? 'Show the whole review' : 'Show the whole comment'}>
      {renderMarkdown(words, drawing.pull.repo)}
    </TimelineQuote>}
    {threads.map(thread => <Thread key={thread.remoteId} thread={thread} {...drawing} />)}
  </>;
}

const says = (event: PullEvent): boolean => event.kind === 'replies' || event.kind === 'group'
  && (hasCards(event.activities) || ['committed', 'removed_from_merge_queue'].includes(event.activities[0].eventType));

/** What others did on the pull request while a question waited, oldest first, each with what they wrote or pushed under it. */
export function waitedEvents(events: readonly PullEvent[], at: string, drawing: PullDrawing): ContextEvent[] {
  return events.filter(event => Date.parse(event.at) > Date.parse(at)).map(event => {
    const { icon, actor, action } = lineOf(event, drawing);
    return { time: stepTime(event.at), dateTime: event.at, icon, actor, action, body: says(event) ? <EventBody event={event} {...drawing} /> : undefined };
  });
}

/** The review threads a request is about, as the page draws them, the first `limit` with the rest behind a link. */
export function RequestThreads({ target, threads, limit = threads.length }: { target: AgendaTargetDto; threads: readonly StoredThread[]; limit?: number }) {
  const { repo, number, workspaceId, accountId } = target;
  const pull = useStoredPullRequest(repo ?? '', number, workspaceId ?? undefined, accountId ?? undefined);
  const viewer = useAsk().viewer?.login;
  const [patched, onUpdate] = usePatchedActivity(threads);
  const [all, setAll] = useState(false);
  if (pull === null || patched.length === 0) return null;
  const rest = patched.length - limit;
  const Chevron = all ? ChevronUp : ChevronDown;
  return <>
    {(all ? patched : patched.slice(0, limit)).map(thread => <Thread key={thread.remoteId} thread={thread} pull={pull} viewer={viewer} webBaseUrl={undefined} onUpdate={onUpdate} />)}
    {rest > 0 && <button type="button" className="slate-tl-link" aria-expanded={all} onClick={() => setAll(!all)}>
      <Chevron aria-hidden="true" />{all ? 'Show fewer threads' : plural(rest, 'more thread')}
    </button>}
  </>;
}

/** The event a request stands for, as the line under what its card asks: who did it and when. */
export function RequestLine({ event, ...drawing }: { event: PullEvent } & PullDrawing) {
  const line = lineOf(event, drawing);
  return <p className="slate-tl-text"><span className="slate-tl-actor">{line.actor}</span>{' '}<span className="slate-tl-action">{line.action}</span>{' '}
    <time className="slate-tl-time" dateTime={event.at}>{eventTime(event.at)}</time></p>;
}
