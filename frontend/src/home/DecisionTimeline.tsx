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
import { Bot, ChevronDown, ChevronRight, ChevronUp, CircleCheck, CircleDot, CircleQuestionMark, CircleX, Eye, FilePen, GitCommitHorizontal, GitMerge, GitPullRequest, History,
  ListChecks, MessageSquare, ShieldCheck, Sparkle, SquareTerminal } from 'lucide-react';
import { Timeline as Rail, TimelineCode, TimelineCommits, TimelineDecision, TimelineGroup, TimelineItem, TimelineMore, TimelineQuote, type ContextEvent }
  from '@shifting/ui/slate';
import Avatar from '../Avatar';
import { plural } from '@shifting/ui/displayText';
import { renderMarkdown } from '../agents/markdown';
import { ActivitySection, DecisionNowItem, PersonName, eventTime, type DecisionNow, type DecisionSince } from './HomeCard';
import { dayLabel, localDay } from '../assistant/model';
import { pollVisible } from '../ide/pollVisible';
import { QUESTION_NOTICE } from '../notices/contracts';
import type { DecisionEventDto, TimelineEntry } from '../types';
import { useAsk, useCardThread, type ThreadMessage } from './askInCard';
import type { Held } from './hold';
import { pullTarget } from './decisionWork';
import { Fold, FoldEnd } from './Folds';
import { useFold } from './foldState';
import { pullTimeline } from './pullTimeline';
import { contextLine, useTaskActivity } from './taskActivity';
import { stepTime } from './today';
import { timelineEvent, type EventAttachment, type EventIcon, type TimelineEventView } from './timelineEvent';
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

/** The PR timeline may include several tasks. Only preview the selected task's own history above its controls. */
export function taskContext(rows: TimelineEntry[], selected: DecisionEventDto, shown: (string | null | undefined)[]): TimelineEntry[] {
  if (selected.taskId === null) return [];
  const own = rows.filter(row => row.taskId === selected.taskId && row.id !== selected.id && row.text.trim() !== '');
  const request = (row: TimelineEntry) => row.id.startsWith('request:');
  const original = own.findLast(request);
  const latest = own.find(request);
  const decision = own.find(row => row.label === 'You answered') ?? own.find(row => row.id.startsWith('resolved:') || row.id.startsWith('decision:'));
  const reply = own.find(row => !shown.includes(row.text)
    && (row.id.startsWith('finished:') || row.id.startsWith('review-message:') || row.id.startsWith('report:')));
  return [original, latest, decision, reply].flatMap((row, index, all) => {
    if (!row || all.indexOf(row) !== index || shown.includes(row.text)) return [];
    return [index === 0 ? { ...row, label: 'Original request' } : row];
  });
}

/**
 * A request card's own request, the event its history ends in: `own` finds the row it stands for among the history, which then leaves the
 * rail with the rows the request shows itself (`shown`, by id), and `item` draws the request with that row.
 */
export type PinnedRequest = { own?: (rows: TimelineEntry[]) => TimelineEntry | undefined; shown?: ReadonlySet<string>; item: (own: TimelineEntry | undefined) => ReactNode };

export function DecisionTimeline({ selected, events, messages, shown = [], now, request, talking = false, requests }: {
  selected: DecisionEventDto; events: DecisionEventDto[]; messages: ThreadMessage[]; shown?: (string | null | undefined)[];
  /** On a decision card, the item that waits on the user: the history is open, under its heading, and ends in it. */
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
  const [unfolded] = useFold(selected.work, 'timeline');
  const open = unfolded || now !== undefined || request !== undefined;
  const history = useHistory(selected, open);
  if (now !== undefined || request !== undefined) {
    return <>
      <Timeline key={selected.id} event={selected} current={[...events, ...(talking ? [] : talk)]} now={now} request={request} talking={talking} requests={requests}
        {...history} />
      {failed && <p role="status" className="home-fold__note">Couldn’t save the conversation to this timeline.</p>}
    </>;
  }
  const context = taskContext(history.saved ?? [], selected, shown);
  return <>
    {context.length > 0 && <dl className="decision-context" aria-label="Task context">
      {context.map(row => <div key={row.id}><dt>{row.label}</dt><dd><EntryText text={row.text} /></dd></div>)}
    </dl>}
    <Fold item={selected.work} name="timeline" label="Timeline">
      {() => <Timeline key={selected.id} event={selected} current={[...events, ...talk]} requests={requests} {...history} />}
    </Fold>
    {!open && history.error && <p role="status" className="home-fold__note">Couldn’t load task context.</p>}
    {failed && <p role="status" className="home-fold__note">Couldn’t save the conversation to this timeline.</p>}
  </>;
}

function EntryText({ text }: { text: string }) {
  return text.length > 320 || text.split('\n').length > 4
    ? <details><summary>{text.slice(0, 150)}…</summary><p>{text}</p></details> : <p>{text}</p>;
}

function useHistory({ work, workspaceId, taskId }: DecisionEventDto, open: boolean) {
  const [saved, setSaved] = useState<TimelineEntry[] | null>(null);
  const [pullRows, setPullRows] = useState<TimelineEntry[]>([]);
  const [error, setError] = useState(false);
  useEffect(() => {
    if (!open && taskId === null) return;
    let live = true;
    const pull = open ? pullTarget({ work, workspaceId }) : null;
    let read = 0;
    const load = async () => {
      const version = ++read;
      const [history, remote] = await Promise.allSettled([window.bridge.decisionTimeline(work), pull === null ? [] : pullTimeline(pull)]);
      if (!live || read !== version) return;
      setError(history.status === 'rejected' || remote.status === 'rejected');
      if (history.status === 'fulfilled') setSaved(history.value);
      if (remote.status === 'fulfilled') setPullRows(remote.value);
    };
    const stop = pollVisible(load, 60_000);
    const refresh = (event: Event) => {
      if (event instanceof CustomEvent && event.detail instanceof Set && event.detail.has(work)) void load();
    };
    window.addEventListener(CHANGED, refresh);
    return () => { live = false; stop(); window.removeEventListener(CHANGED, refresh); };
  }, [work, workspaceId, taskId, open]);
  return { saved, pullRows, error };
}

const ICONS: Record<EventIcon, ReactNode> = {
  ask: <MessageSquare />, agent: <Bot />, assistant: <Sparkle />, question: <CircleQuestionMark />, approval: <ShieldCheck />, decided: <CircleCheck />,
  denied: <CircleX />, stopped: <CircleX />, review: <Eye />, commands: <SquareTerminal />, plan: <ListChecks />, opened: <GitPullRequest />, merged: <GitMerge />,
  commit: <GitCommitHorizontal />, comment: <MessageSquare />, approved: <CircleCheck />, changes: <FilePen />, push: <GitCommitHorizontal />, notice: <CircleDot />,
};

/** What the link that opens clamped words whole calls them, by the event's kind; anything else's are a comment. */
const WHOLE: Partial<Record<EventIcon, string>> = {
  review: 'Show the whole review', approved: 'Show the whole review', changes: 'Show the whole review', plan: 'Show the whole plan',
  agent: 'Show the whole message', assistant: 'Show the whole message',
};

const same = (login: string, viewer: string | undefined) => viewer !== undefined && login.toLowerCase() === viewer.toLowerCase();

/** Who did it, as the sentence starts: a person's picture or an agent's robot, then the name; the user is You. */
export function actorOf(view: Pick<TimelineEventView, 'person' | 'actor'>, viewer?: string): ReactNode {
  if (view.person !== undefined) {
    return <><Avatar login={view.person} size={20} className="decision-timeline__face" />{same(view.person, viewer) ? 'You' : <PersonName login={view.actor ?? view.person} />}</>;
  }
  return view.actor === 'Dev agent' || view.actor === 'Reviewer' ? <><span className="decision-timeline__bot" aria-hidden="true"><Bot /></span>{view.actor}</> : view.actor;
}

function Attachment({ value, icon, repo }: { value: EventAttachment; icon: EventIcon; repo?: string }) {
  switch (value.kind) {
    case 'quote': return <TimelineQuote more={WHOLE[icon] ?? 'Show the whole comment'}>{renderMarkdown(value.text, repo)}</TimelineQuote>;
    case 'code': return <TimelineCode>{value.text}</TimelineCode>;
    case 'commits': return <TimelineCommits commits={value.commits} />;
    case 'decision': return <TimelineDecision answer={value.answer} />;
    case 'commands': return <div className="decision-timeline__steps">{value.lines.map((line, index) => <TimelineCode key={index}>{line}</TimelineCode>)}</div>;
  }
}

/** One event of the rail; a run of steps folds behind its link, and another live request on the work offers to answer it. */
function EventRow({ row, repo, current, viewer, onAnswer }: { row: TimelineEntry; repo?: string; current: boolean; viewer?: string; onAnswer?: () => void }) {
  const [open, setOpen] = useState(false);
  const view = timelineEvent(row);
  const { attachment } = view;
  const steps = attachment?.kind === 'commands' ? attachment.lines.length : null;
  const Chevron = open ? ChevronDown : ChevronRight;
  return (
    <TimelineItem icon={ICONS[view.icon]} tone={view.tone} actor={actorOf(view, viewer)} action={view.action} time={eventTime(row.at)} dateTime={row.at} current={current}
      link={<>
        {steps !== null && <button type="button" className="slate-tl-link" aria-expanded={open} onClick={() => setOpen(!open)}>
          {open ? 'Hide steps' : `Show ${plural(steps, 'step')}`}<Chevron aria-hidden="true" />
        </button>}
        {onAnswer !== undefined && <button type="button" className="slate-tl-link" onClick={onAnswer}>Answer this request</button>}
      </>}>
      {attachment !== undefined && (steps === null || open) && <Attachment value={attachment} icon={view.icon} repo={repo} />}
    </TimelineItem>
  );
}

/**
 * Where each other live request is answered from: its own event, or, for changes a reviewer asked for, the newest review that asked them,
 * which reads as the reviewer's words; that request's own row then goes.
 */
export function requestRows(rows: TimelineEntry[], requests: ReadonlyMap<string, () => void>): { rows: TimelineEntry[]; links: Map<string, () => void> } {
  const links = new Map(requests);
  const review = rows.find(row => row.id.startsWith('pull:') && row.label.endsWith(' · Changes requested'));
  const asked = rows.filter(row => row.id.startsWith('agenda:') && row.label === 'Changes requested' && links.has(row.id));
  if (review === undefined || asked.length === 0) return { rows, links };
  for (const row of asked) {
    links.set(review.id, links.get(row.id) ?? (() => {}));
    links.delete(row.id);
  }
  return { rows: rows.filter(row => !asked.includes(row)), links };
}

/** What others did on the pull request while the question waited, oldest first, each with what they wrote or pushed under it. */
export function waitedEvents(pullRows: TimelineEntry[], at: string, repo?: string, viewer?: string): ContextEvent[] {
  return pullRows.filter(row => Date.parse(row.at) > Date.parse(at)).map(row => {
    const view = timelineEvent(row);
    const { attachment } = view;
    const body = attachment?.kind === 'quote' ? <TimelineQuote>{renderMarkdown(attachment.text, repo)}</TimelineQuote>
      : attachment?.kind === 'commits' ? <TimelineCommits commits={attachment.commits} />
        : attachment?.kind === 'code' ? <TimelineCode>{attachment.text}</TimelineCode> : undefined;
    return { time: stepTime(row.at), dateTime: row.at, icon: ICONS[view.icon], avatar: view.person === undefined ? undefined : <Avatar login={view.person} size={20} />,
      actor: view.person === undefined ? view.actor ?? '' : same(view.person, viewer) ? 'You' : <PersonName login={view.actor ?? view.person} />, action: view.action, body };
  });
}

/**
 * Slate's activity rail: oldest first, grouped by day, the last few events with the rest behind Show earlier. On a decision card it is
 * Slate's ActivityTimeline under its heading, ending in the item that waits on the user, which stands for the request the card shows;
 * that item carries the task's latest log and what others did on the pull request since it asked, read live and never saved.
 */
function Timeline({ event, current, saved, pullRows, error, now, request, talking = false, requests = NO_REQUESTS }: {
  event: DecisionEventDto; current: TimelineEntry[]; saved: TimelineEntry[] | null; pullRows: TimelineEntry[]; error: boolean; now?: DecisionNow; request?: PinnedRequest;
  talking?: boolean; requests?: ReadonlyMap<string, () => void>;
}) {
  const [limit, setLimit] = useState(8);
  const viewer = useAsk().viewer?.login;
  const activity = useTaskActivity(event);
  const pull = pullTarget(event);
  const repo = pull?.repo ?? undefined;
  const pinned = now !== undefined || request !== undefined;
  const asked = now === undefined ? NaN : Date.parse(now.at);
  // What others did on the pull request after it asked shows in the question's own context instead.
  const all = timelineRows([...current, ...(saved ?? []), ...pullRows, ...activity.rows])
    .filter(row => !pinned || (row.id !== event.id && !(talking && row.id.startsWith('talk:')) && !(row.id.startsWith('pull:') && Date.parse(row.at) > asked)));
  // A request stands for its own row, which the rail leaves out.
  const own = request?.own?.(all);
  const { rows, links } = requestRows(own === undefined && request?.shown === undefined ? all : all.filter(row => row !== own && request?.shown?.has(row.id) !== true), requests);
  const active = new Set(now !== undefined ? [] : current.filter(row => !row.id.startsWith('talk:')).map(row => row.id));
  const notes = <>
    {((saved === null && !error) || activity.loading) && <p role="status" className="home-fold__note">Loading history…</p>}
    {(error || activity.error) && <p role="status" className="home-fold__note">Some history couldn’t be loaded.</p>}
  </>;
  const item = (row: TimelineEntry, last: boolean) =>
    <EventRow key={row.id} row={row} repo={repo} current={active.has(row.id) && last} viewer={viewer} onAnswer={links.get(row.id)} />;
  if (pinned) {
    const oldest = rows.toReversed();
    // The count is only whole once every page of the task's history is in.
    const meta = oldest.length === 0 || activity.earlier != null ? undefined
      : `${plural(oldest.length, 'event')} since ${new Date(oldest[0].at).toLocaleDateString('en-US', { month: 'short', day: 'numeric' })}`;
    const waited = now === undefined ? [] : waitedEvents(pullRows, now.at, repo, viewer);
    const since: DecisionSince = waited.length === 0 || now === undefined ? undefined
      : { icon: <GitPullRequest />, title: `On ${pull === null ? 'the pull request' : `#${pull.number}`} while it waited`, meta: `others, not ${now.who}`, events: waited };
    return <ActivitySection meta={meta} notes={notes} refit={now?.answered !== undefined}
      pinned={now !== undefined ? <DecisionNowItem now={now} log={activity.lines.map(contextLine)} since={since} /> : request?.item(own)}>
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
  const history = useHistory(event, true);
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
