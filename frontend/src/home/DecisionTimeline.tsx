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
import { useEffect, useRef, useState, type ReactNode } from 'react';
import { Asterisk, Bot, ChevronDown, ChevronRight, ChevronUp, CircleCheck, CircleDot, CircleQuestionMark, CircleX, GitPullRequest, History, ListChecks, Lock, MessageSquare,
  ShieldCheck, Sparkle, SquareTerminal } from 'lucide-react';
import { Timeline as Rail, TimelineCode, TimelineDecision, TimelineGroup, TimelineItem, TimelineMore, TimelineQuote } from '@shifting/ui/slate';
import { plural } from '@shifting/ui/displayText';
import { renderMarkdown } from '../agents/markdown';
import { useHostingPresentation } from '../pulls/PullRequestWorkspace';
import { ActivitySection, DecisionNowItem, eventTime, type DecisionNow, type DecisionSince } from './HomeCard';
import { dayLabel, localDay } from '../assistant/model';
import { pollVisible } from '../ide/pollVisible';
import { QUESTION_NOTICE } from '../notices/contracts';
import type { DecisionEventDto, TimelineEntry } from '../types';
import { useAsk, useCardThread, type ThreadMessage } from './askInCard';
import type { Held } from './hold';
import { pullTarget } from './decisionWork';
import { Fold, FoldEnd } from './Folds';
import { ReviewComments } from './PrivateComments';
import { PullEventItem, PullParts, usePatchedActivity, waitedEvents, type PullDrawing } from './PullActivity';
import { pullEvents, readStoredPull, type PullEvent, type StoredPull } from './pullTimeline';
import { contextLine, useTaskActivity } from './taskActivity';
import { isPrivate, timelineEvent, type EventAttachment, type EventIcon, type TimelineEventView } from './timelineEvent';
import '../css/decision-timeline.css';

const CHANGED = 'shifting:decision-history';

/** Only settled actions belong in the timeline. Undo removes a hold before it can leave a receipt. */
export function receiptEvent(held: Held): DecisionEventDto[] {
  if (held.event === undefined || held.doneAt === null || (held.phase !== 'done' && held.phase !== 'failed')) return [];
  const answer = held.chosen === undefined ? undefined : held.options?.[held.chosen];
  const label = held.phase === 'failed' ? 'Action failed' : answer !== undefined ? 'You answered' : held.done;
  const choice = answer !== undefined && held.event.id.startsWith(QUESTION_NOTICE) ? `${held.verdict} ${answer}` : answer;
  const text = held.phase === 'failed' ? [held.pending, held.error].filter(Boolean).join(' · ') : choice ?? held.reply ?? held.verdict;
  const id = held.phase === 'done' && held.resolutionId ? held.resolutionId : `decision:${held.key}:${held.at}`;
  return [{ ...held.event, id, at: new Date(held.doneAt).toISOString(), label: label.slice(0, 400), text: text.slice(0, 65536) }];
}

/** Home refreshes often. Send only new or revised facts, keyed independently of the order of a snapshot. */
export function useSaveEvents(events: DecisionEventDto[]): boolean {
  const known = useRef(new Map<string, string>());
  const [failed, setFailed] = useState(false);
  useEffect(() => {
    const changes = events.filter(event => {
      const key = JSON.stringify([event.work, event.id]);
      const value = JSON.stringify([event.label, event.title, event.text, event.taskId, event.reviewId]);
      if (known.current.get(key) === value) return false;
      known.current.set(key, value);
      return true;
    });
    if (changes.length === 0) return;
    const save = async () => {
      for (let i = 0; i < changes.length; i += 100) await window.bridge.saveDecisionEvents(changes.slice(i, i + 100));
      setFailed(false);
      window.dispatchEvent(new CustomEvent(CHANGED, { detail: new Set(changes.map(event => event.work)) }));
    };
    void save().catch(() => {
      setFailed(true);
      // A later snapshot can retry the same idempotent write without repeating the user's action.
      for (const event of changes) known.current.delete(JSON.stringify([event.work, event.id]));
    });
  });
  return failed;
}

export function timelineRows(entries: TimelineEntry[]): TimelineEntry[] {
  const unique = new Map<string, TimelineEntry>();
  for (const entry of entries) {
    if (Number.isFinite(Date.parse(entry.at))) unique.set(entry.id, entry);
  }
  // A reply can also be the turn's report or the answer to a card message.
  const rows = [...unique.values()];
  const answer = (entry: TimelineEntry) => `${Date.parse(entry.at)}:${entry.text}`;
  const replies = new Set(rows.filter(row => row.id.startsWith('finished:') || row.id.startsWith('review-message:')).map(answer));
  return rows.filter(row => !(row.id.startsWith('talk:') || row.id.startsWith('report:')) || !replies.has(answer(row)))
    .sort((a, b) => Date.parse(b.at) - Date.parse(a.at) || a.id.localeCompare(b.id));
}

/** Keep private discussion alongside the decision it informed, even after the card's conversation rotates. */
function conversation(first: DecisionEventDto, messages: ThreadMessage[]): DecisionEventDto[] {
  return messages.flatMap(message => message.id === 'sending' ? [] : [{
    ...first, id: `talk:${message.id}`, at: message.at, text: message.text.slice(0, 65536),
    label: message.mine ? 'You asked privately' : message.failed ? 'Reply failed' : `${message.from?.name ?? 'Assistant'} · Private reply`,
  }]);
}

/**
 * A request card's own request, the event its history ends in: `own` finds the pull request's event it stands for, newest first, which then
 * leaves the rail; the threads the request shows itself (`shown`, by id) leave a line at their place, and `item` draws the request.
 */
export type PinnedRequest = {
  own?: (events: PullEvent[]) => PullEvent | undefined;
  shown?: ReadonlySet<number | null>;
  /** What else the request shows itself, such as the commits since a review. */
  leaves?: (event: PullEvent) => boolean;
  item: (own: { event: PullEvent; drawing: PullDrawing } | undefined) => ReactNode;
  /** A thread's desk is open, which keeps the thread on screen. */
  open?: boolean;
};

export function DecisionTimeline({ selected, events, messages, now, request, talking = false, requests }: {
  selected: DecisionEventDto; events: DecisionEventDto[]; messages: ThreadMessage[];
  /** On a decision card, the item that waits on the user, which its history ends in. */
  now?: DecisionNow;
  /** On a request card, as `now` is on an agent's question. */
  request?: PinnedRequest;
  /** The card's conversation shows in the card itself, so its messages stay out of the history while it does. */
  talking?: boolean;
  /** The other live requests on the same work, by their event's id: the link on that event selects one, as the card's own. */
  requests?: ReadonlyMap<string, () => void>;
}) {
  const talk = conversation(selected, messages);
  const failed = useSaveEvents(talk);
  const history = useHistory(selected);
  return <>
    <Timeline key={selected.id} event={selected} current={[...events, ...(talking ? [] : talk)]} now={now} request={request} talking={talking} requests={requests}
      {...history} />
    {failed && <p role="status" className="home-fold__note">Couldn’t save the conversation to this timeline.</p>}
  </>;
}

const NOTHING: StoredPull = { pull: null, activity: [] };

function useHistory({ work, workspaceId }: DecisionEventDto) {
  const [saved, setSaved] = useState<TimelineEntry[] | null>(null);
  const [stored, setStored] = useState<StoredPull>(NOTHING);
  const [error, setError] = useState(false);
  useEffect(() => {
    let live = true;
    const pull = pullTarget({ work, workspaceId });
    let read = 0;
    const load = async () => {
      const version = ++read;
      const [history, remote] = await Promise.allSettled([window.bridge.decisionTimeline(work), pull === null ? NOTHING : readStoredPull(pull)]);
      if (!live || read !== version) return;
      setError(history.status === 'rejected' || remote.status === 'rejected');
      if (history.status === 'fulfilled') setSaved(history.value);
      if (remote.status === 'fulfilled') setStored(remote.value);
    };
    const stop = pollVisible(load, 60_000);
    const refresh = (event: Event) => {
      if (event instanceof CustomEvent && event.detail instanceof Set && event.detail.has(work)) void load();
    };
    window.addEventListener(CHANGED, refresh);
    return () => { live = false; stop(); window.removeEventListener(CHANGED, refresh); };
  }, [work, workspaceId]);
  return { saved, stored, error };
}

const ICONS: Record<EventIcon, ReactNode> = {
  ask: <MessageSquare />, agent: <Bot />, assistant: <Sparkle />, question: <CircleQuestionMark />, approval: <ShieldCheck />, decided: <CircleCheck />,
  denied: <CircleX />, stopped: <CircleX />, review: <Asterisk />, commands: <SquareTerminal />, plan: <ListChecks />, notice: <CircleDot />,
};

/** What the link that opens clamped words whole calls them, by the event's kind; anything else's are a comment. */
const WHOLE: Partial<Record<EventIcon, string>> = {
  review: 'Show the whole review', plan: 'Show the whole plan', agent: 'Show the whole message', assistant: 'Show the whole message', ask: 'Show the whole message',
};

/** Who did it, as the sentence starts: an agent has its robot before its name. */
export function actorOf({ actor }: Pick<TimelineEventView, 'actor'>): ReactNode {
  return actor === 'Dev agent' ? <><span className="decision-timeline__bot" aria-hidden="true"><Bot /></span>{actor}</> : actor;
}

function Attachment({ value, icon, repo }: { value: EventAttachment; icon: EventIcon; repo?: string }) {
  switch (value.kind) {
    case 'quote': return <TimelineQuote more={WHOLE[icon] ?? 'Show the whole comment'}>{renderMarkdown(value.text, repo)}</TimelineQuote>;
    case 'code': return <TimelineCode>{value.text}</TimelineCode>;
    case 'decision': return <TimelineDecision answer={value.answer} />;
    case 'commands': return <div className="decision-timeline__steps">{value.lines.map((line, index) => <TimelineCode key={index}>{line}</TimelineCode>)}</div>;
  }
}

/** The way to another live request on the work, from its own event. */
const answerLink = (onAnswer: (() => void) | undefined): ReactNode =>
  onAnswer !== undefined && <button type="button" className="slate-tl-link" onClick={onAnswer}>Answer this request</button>;

/** One of Shifting's own events on the rail; a run of steps, or a review's comments, folds behind its link. `mixed` with the pull request's, what only the user sees has a lock. */
function EventRow({ row, repo, current, mixed, onAnswer }: { row: TimelineEntry; repo?: string; current: boolean; mixed: boolean; onAnswer?: () => void }) {
  const [open, setOpen] = useState(false);
  const view = timelineEvent(row);
  const { attachment } = view;
  const steps = attachment?.kind === 'commands' ? attachment.lines.length : null;
  const review = view.icon === 'review' ? row.reviewId ?? null : null;
  const Chevron = open ? ChevronDown : ChevronRight;
  return (
    <TimelineItem icon={ICONS[view.icon]} tone={view.tone} actor={actorOf(view)} action={view.action} time={eventTime(row.at)} dateTime={row.at} current={current}
      aside={mixed && isPrivate(row) && <span className="only-you" title="Only you see this; it is not on the pull request"><Lock size={14} aria-label="Only you see this" /></span>}
      link={<>
        {steps !== null && <button type="button" className="slate-tl-link" aria-expanded={open} onClick={() => setOpen(!open)}>
          {open ? 'Hide steps' : `Show ${plural(steps, 'step')}`}<Chevron aria-hidden="true" />
        </button>}
        {review !== null && <button type="button" className="slate-tl-link" aria-expanded={open} onClick={() => setOpen(!open)}>
          {open ? 'Hide its comments' : 'Show its comments'}<Chevron aria-hidden="true" />
        </button>}
        {answerLink(onAnswer)}
      </>}>
      {attachment !== undefined && (steps === null || open) && <Attachment value={attachment} icon={view.icon} repo={repo} />}
      {review !== null && open && <div className="activity-review"><ReviewComments reviewId={review} /></div>}
    </TimelineItem>
  );
}

/** An event of a card's history: one of Shifting's own, or one of the pull request's. */
export type TimelineRow = { id: string; at: string; place: number } & ({ kind: 'own'; entry: TimelineEntry } | { kind: 'pull'; event: PullEvent });

/** Shifting's events and the pull request's as one history, newest first. */
const joined = (entries: TimelineEntry[], events: PullEvent[]): TimelineRow[] => [
  ...entries.map((entry): TimelineRow => ({ kind: 'own', id: entry.id, at: entry.at, place: Date.parse(entry.at), entry })),
  ...events.map((event): TimelineRow => ({ kind: 'pull', id: event.id, at: event.at, place: event.place, event })),
].sort((a, b) => b.place - a.place || a.id.localeCompare(b.id));

/** Whether an event is a review with this verdict. */
export const isReview = (event: PullEvent, state: 'APPROVED' | 'CHANGES_REQUESTED'): boolean =>
  event.kind === 'group' && event.activities[0].eventType === 'reviewed' && event.activities[0].payload.state?.toUpperCase() === state;

/**
 * Where each other live request is answered from: its own event, or, for changes a reviewer asked for, the newest review that asked them,
 * which reads as the reviewer's words; that request's own row then goes.
 */
export function requestRows(rows: TimelineRow[], requests: ReadonlyMap<string, () => void>): { rows: TimelineRow[]; links: Map<string, () => void> } {
  const links = new Map(requests);
  const review = rows.find(row => row.kind === 'pull' && isReview(row.event, 'CHANGES_REQUESTED'));
  const asked = rows.filter(row => row.kind === 'own' && row.id.startsWith('agenda:') && row.entry.label === 'Changes requested' && links.has(row.id));
  if (review === undefined || asked.length === 0) return { rows, links };
  for (const row of asked) {
    links.set(review.id, links.get(row.id) ?? (() => {}));
    links.delete(row.id);
  }
  return { rows: rows.filter(row => !asked.includes(row)), links };
}

type TimelineProps = {
  event: DecisionEventDto; current: TimelineEntry[]; saved: TimelineEntry[] | null; stored: StoredPull; error: boolean; now?: DecisionNow; request?: PinnedRequest;
  talking?: boolean; requests?: ReadonlyMap<string, () => void>;
};

/** A card's history, with the pull request's parts drawn as on its page. */
function Timeline(props: TimelineProps) {
  return <PullParts target={pullTarget(props.event)}><Activity {...props} /></PullParts>;
}

/**
 * Slate's activity rail: oldest first, grouped by day, the last few events with the rest behind Show earlier. On a decision card it is
 * Slate's ActivityTimeline under its heading, ending in the item that waits on the user, which stands for the request the card shows;
 * that item carries the task's latest log and what others did on the pull request since it asked, read live and never saved.
 */
function Activity({ event, current, saved, stored, error, now, request, talking = false, requests = NO_REQUESTS }: TimelineProps) {
  const [limit, setLimit] = useState(8);
  const viewer = useAsk().viewer?.login;
  const { server } = useHostingPresentation();
  const [pullActivity, onUpdate] = usePatchedActivity(stored.activity);
  const activity = useTaskActivity(event);
  const target = pullTarget(event);
  const repo = target?.repo ?? undefined;
  const pinned = now !== undefined || request !== undefined;
  const asked = now === undefined ? NaN : Date.parse(now.at);
  const entries = timelineRows([...current, ...(saved ?? []), ...activity.rows]).filter(row => !pinned || (row.id !== event.id && !(talking && row.id.startsWith('talk:'))));
  const { pull } = stored;
  const drawing = pull === null ? null : { pull, viewer, webBaseUrl: server?.webBaseUrl, onUpdate };
  const events = pull === null ? [] : pullEvents({ pull, activity: pullActivity }, entries.map(row => Date.parse(row.at)), request?.shown);
  // A request stands for its own event, which the rail leaves out. What others did after a question shows in the question's own context instead.
  const own = request?.own?.(events.toReversed());
  const { rows, links } = requestRows(joined(entries, events.filter(each => each !== own && request?.leaves?.(each) !== true && !(Date.parse(each.at) > asked))), requests);
  const active = new Set(now !== undefined ? [] : current.filter(row => !row.id.startsWith('talk:')).map(row => row.id));
  const notes = <>
    {((saved === null && !error) || activity.loading) && <p role="status" className="home-fold__note">Loading history…</p>}
    {(error || activity.error) && <p role="status" className="home-fold__note">Some history couldn’t be loaded.</p>}
  </>;
  const item = (row: TimelineRow, last: boolean) => row.kind === 'own'
    ? <EventRow key={row.id} row={row.entry} repo={repo} current={active.has(row.id) && last} mixed={pull !== null} onAnswer={links.get(row.id)} />
    : drawing !== null && <PullEventItem key={row.id} event={row.event} link={answerLink(links.get(row.id))} {...drawing} />;
  if (pinned) {
    const oldest = rows.toReversed();
    // The count is only whole once every page of the task's history is in.
    const meta = oldest.length === 0 || activity.earlier != null ? undefined
      : `${plural(oldest.length, 'event')} since ${new Date(oldest[0].at).toLocaleDateString('en-US', { month: 'short', day: 'numeric' })}`;
    const waited = now === undefined || drawing === null ? [] : waitedEvents(events, now.at, drawing);
    const since: DecisionSince = waited.length === 0 || now === undefined ? undefined
      : { icon: <GitPullRequest />, title: `On ${target === null ? 'the pull request' : `#${target.number}`} while it waited`, meta: `others, not ${now.who}`, events: waited };
    return <ActivitySection meta={meta} notes={notes} refit={now?.answered !== undefined} hold={request?.open}
      pinned={now !== undefined ? <DecisionNowItem now={now} log={activity.lines.map(contextLine)} since={since} />
        : request?.item(own === undefined || drawing === null ? undefined : { event: own, drawing })}>
      {oldest.map((row, index) => item(row, index === oldest.length - 1))}
    </ActivitySection>;
  }
  const shown = rows.slice(0, limit).reverse();
  const hidden = rows.length - shown.length;
  const earlier = hidden > 0 ? () => setLimit(size => size + 24) : activity.earlier ?? undefined;
  return <>
    {notes}
    <Rail className="decision-timeline" aria-label="Activity, oldest first">
      {earlier !== undefined && <TimelineMore count={hidden} onClick={earlier}>{hidden > 0 ? undefined : 'Show earlier events'}</TimelineMore>}
      {shown.flatMap((row, index) => {
        const day = localDay(row.at);
        const entry = item(row, index === shown.length - 1);
        return index === 0 || day !== localDay(shown[index - 1].at) ? [<TimelineGroup key={`day:${day}`} label={dayLabel(day)} />, entry] : [entry];
      })}
    </Rail>
    <FoldEnd item={event.work} name="timeline" label="Hide timeline" />
  </>;
}

const NO_REQUESTS: ReadonlyMap<string, () => void> = new Map();

/** A reply may have arrived after the last request left Decide. Reading an existing thread does not start one. */
function SavedTimeline({ event }: { event: DecisionEventDto }) {
  const pull = pullTarget(event);
  const ref = pull === null ? event.work : `pr:${pull.repo}#${pull.number}`;
  const { messages } = useCardThread(ref, false);
  const talk = conversation(event, messages);
  const failed = useSaveEvents(talk);
  const history = useHistory(event);
  return <>
    {failed && <p role="status" className="home-fold__note">Couldn’t save the conversation to this timeline.</p>}
    <Timeline key={event.taskId} event={event} current={talk} {...history} />
  </>;
}

/** Keep work accessible between asks without adding resolved actions to the Decide queue. */
export function TimelineList() {
  const [open, setOpen] = useState(false);
  const [rows, setRows] = useState<DecisionEventDto[] | null>(null);
  const [error, setError] = useState(false);
  useEffect(() => {
    if (!open) return;
    let live = true;
    const stop = pollVisible(async () => {
      try {
        const latest = await window.bridge.decisionTimelines();
        if (live) { setRows(latest); setError(false); }
      }
      catch { if (live) setError(true); }
    }, 60_000);
    return () => { live = false; stop(); };
  }, [open]);
  return <>
    <button type="button" className="decision-history" aria-expanded={open} onClick={() => setOpen(!open)}>
      <History size={14} aria-hidden="true" />Decision history<span className="upfront__spacer" />
      {open ? <ChevronUp size={14} aria-hidden="true" /> : <ChevronDown size={14} aria-hidden="true" />}
    </button>
    {open && <div className="decision-history__list">
      {error ? <p role="status">Couldn’t load decision history.</p> : rows === null ? <p role="status">Loading history…</p>
        : rows.length === 0 ? <p>No open tasks or pull requests with decisions.</p> : rows.map(row => {
          const pull = pullTarget(row);
          return <Fold key={row.work} item={row.work} name="timeline" label={pull === null ? 'Task' : `${pull.repo}#${pull.number}`} hint={row.title}>
            {() => <SavedTimeline event={row} />}
          </Fold>;
        })}
    </div>}
  </>;
}
