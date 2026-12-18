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
import { Bot, ChevronDown, ChevronUp, CircleCheck, CircleDot, CircleQuestionMark, CircleX, Eye, FileDiff, GitCommitHorizontal, GitMerge, GitPullRequest, History,
  ListChecks, MessageSquare, ShieldCheck, Sparkle, SquareTerminal } from 'lucide-react';
import { Timeline as Rail, TimelineCode, TimelineCommits, TimelineDecision, TimelineDisclosure, TimelineGroup, TimelineItem, TimelineMore, TimelineQuote }
  from '@shifting/ui/slate';
import Avatar from '../Avatar';
import { plural } from '@shifting/ui/displayText';
import { ActivitySection, DecisionNowItem, type DecisionLogLine, type DecisionNow } from './HomeCard';
import { dayLabel, localDay } from '../assistant/model';
import { pollVisible } from '../ide/pollVisible';
import { QUESTION_NOTICE } from '../notices/contracts';
import type { DecisionEventDto, TimelineEntry } from '../types';
import { useCardThread, type ThreadMessage } from './askInCard';
import type { Held } from './hold';
import { pullTarget } from './decisionWork';
import { Fold, FoldEnd } from './Folds';
import { useFold } from './foldState';
import { pullTimeline } from './pullTimeline';
import { useTaskActivity, type LogLine } from './taskActivity';
import { clockTime } from './today';
import { timelineEvent, type EventAttachment, type EventIcon } from './timelineEvent';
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

export function DecisionTimeline({ selected, events, messages, shown = [], now, talking = false }: {
  selected: DecisionEventDto; events: DecisionEventDto[]; messages: ThreadMessage[]; shown?: (string | null | undefined)[];
  /** On a decision card, the item that waits on the user: the history is open, under its heading, and ends in it. */
  now?: DecisionNow;
  /** The card's conversation shows in the card itself, so its messages stay out of the history while it does. */
  talking?: boolean;
}) {
  const talk = conversation(selected, messages);
  const failed = useSaveEvents(talk);
  const [unfolded] = useFold(selected.work, 'timeline');
  const open = unfolded || now !== undefined;
  const history = useHistory(selected, open);
  if (now !== undefined) {
    return <>
      <Timeline key={selected.id} event={selected} current={[...events, ...(talking ? [] : talk)]} now={now} talking={talking} {...history} />
      {failed && <p role="status" className="home-fold__note">Couldn’t save the conversation to this timeline.</p>}
    </>;
  }
  const context = taskContext(history.saved ?? [], selected, shown);
  return <>
    {context.length > 0 && <dl className="decision-context" aria-label="Task context">
      {context.map(row => <div key={row.id}><dt>{row.label}</dt><dd><EntryText text={row.text} /></dd></div>)}
    </dl>}
    <Fold item={selected.work} name="timeline" label="Timeline">
      {() => <Timeline key={selected.id} event={selected} current={[...events, ...talk]} {...history} />}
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
  commit: <GitCommitHorizontal />, comment: <MessageSquare />, approved: <CircleCheck />, changes: <FileDiff />, push: <GitCommitHorizontal />, notice: <CircleDot />,
};

function Attachment({ value }: { value: EventAttachment }) {
  switch (value.kind) {
    case 'quote': return <TimelineQuote>{value.text}</TimelineQuote>;
    case 'code': return <TimelineCode>{value.text}</TimelineCode>;
    case 'commits': return <TimelineCommits commits={value.commits} />;
    case 'decision': return <TimelineDecision answer={value.answer} />;
    case 'commands': return <TimelineDisclosure label="Show commands" openLabel="Hide commands">
      {value.lines.map((line, index) => <TimelineCode key={index}>{line}</TimelineCode>)}
    </TimelineDisclosure>;
  }
}

/** A log line of the task, as the question's context lists it. */
const contextLine = ({ at, kind, text, result, additions, deletions, status }: LogLine): DecisionLogLine =>
  ({ time: clockTime(at), dateTime: at, kind, text, result, additions, deletions, status });

/** Something another party did on the pull request, such as CI or a reviewer, as a line of the question's context. */
function pullLine(row: TimelineEntry): DecisionLogLine {
  const view = timelineEvent(row);
  return { time: clockTime(row.at), dateTime: row.at, kind: 'event', text: view.action, actor: view.person ?? view.actor,
    status: view.tone === 'success' ? 'ok' : view.tone === 'destructive' ? 'failed' : undefined };
}

/**
 * Slate's activity rail: oldest first, grouped by day, the last few events with the rest behind Show earlier. On a decision card it is
 * Slate's ActivityTimeline under its heading, ending in the item that waits on the user, which stands for the request the card shows;
 * that item carries the task's latest log and what happened on the pull request since, read live and never saved.
 */
function Timeline({ event, current, saved, pullRows, error, now, talking = false }: {
  event: DecisionEventDto; current: TimelineEntry[]; saved: TimelineEntry[] | null; pullRows: TimelineEntry[]; error: boolean; now?: DecisionNow; talking?: boolean;
}) {
  const [limit, setLimit] = useState(8);
  const activity = useTaskActivity(event);
  const rows = timelineRows([...current, ...(saved ?? []), ...pullRows, ...activity.rows])
    .filter(row => now === undefined || (row.id !== event.id && !(talking && row.id.startsWith('talk:'))));
  const active = new Set(now !== undefined ? [] : current.filter(row => !row.id.startsWith('talk:')).map(row => row.id));
  const notes = <>
    {((saved === null && !error) || activity.loading) && <p role="status" className="home-fold__note">Loading history…</p>}
    {(error || activity.error) && <p role="status" className="home-fold__note">Some history couldn’t be loaded.</p>}
  </>;
  const items = (shown: TimelineEntry[]) => shown.flatMap((row, index) => {
    const day = localDay(row.at);
    const view = timelineEvent(row);
    const item = <TimelineItem key={row.id} icon={ICONS[view.icon]} tone={view.tone}
      avatar={view.person === undefined ? undefined : <Avatar login={view.person} size={24} />}
      actor={view.actor} action={view.action} time={clockTime(row.at)} dateTime={row.at}
      current={active.has(row.id) && index === shown.length - 1}>
      {view.attachment !== undefined && <Attachment value={view.attachment} />}
    </TimelineItem>;
    return index === 0 || day !== localDay(shown[index - 1].at) ? [<TimelineGroup key={`day:${day}`} label={dayLabel(day)} />, item] : [item];
  });
  if (now !== undefined) {
    const oldest = rows.toReversed();
    // The count is only whole once every page of the task's history is in.
    const meta = oldest.length === 0 || activity.earlier != null ? undefined
      : `Started ${new Date(oldest[0].at).toLocaleDateString('en-US', { month: 'short', day: 'numeric' })} · ${plural(oldest.length, 'event')}`;
    const log = [...activity.lines.map(contextLine), ...pullRows.filter(row => Date.parse(row.at) > Date.parse(now.at)).map(pullLine)]
      .sort((a, b) => Date.parse(a.dateTime) - Date.parse(b.dateTime));
    return <ActivitySection meta={meta} notes={notes} refit={now.answered !== undefined}
      pinned={<DecisionNowItem now={now} log={log} total={oldest.length} />}>{items(oldest)}</ActivitySection>;
  }
  const shown = rows.slice(0, limit).reverse();
  const hidden = rows.length - shown.length;
  const earlier = hidden > 0 ? () => setLimit(size => size + 24) : activity.earlier ?? undefined;
  return <>
    {notes}
    <Rail className="decision-timeline" aria-label="Activity, oldest first">
      {earlier !== undefined && <TimelineMore count={hidden} onClick={earlier}>{hidden > 0 ? undefined : 'Show earlier events'}</TimelineMore>}
      {items(shown)}
    </Rail>
    <FoldEnd item={event.work} name="timeline" label="Hide timeline" />
  </>;
}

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
