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
import { ChevronDown, ChevronUp, History } from 'lucide-react';
import { dayLabel, localDay } from '../assistant/model';
import { pollVisible } from '../ide/pollVisible';
import type { DecisionEventDto, TimelineEntry } from '../types';
import { useCardThread, type ThreadMessage } from './askInCard';
import type { Held } from './hold';
import { pullTarget } from './decisionWork';
import { Fold, FoldEnd } from './Folds';
import { pullTimeline } from './pullTimeline';
import { clockTime } from './today';
import '../css/decision-timeline.css';

const CHANGED = 'shifting:decision-history';

/** Only settled actions belong in the timeline. Undo removes a hold before it can leave a receipt. */
export function receiptEvent(held: Held): DecisionEventDto[] {
  if (held.event === undefined || held.doneAt === null || (held.phase !== 'done' && held.phase !== 'failed')) return [];
  const answer = held.chosen === undefined ? undefined : held.options?.[held.chosen];
  const label = held.phase === 'failed' ? 'Action failed' : answer !== undefined ? 'You answered' : held.done;
  const text = held.phase === 'failed' ? [held.pending, held.error].filter(Boolean).join(' · ') : answer ?? held.reply ?? held.verdict;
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
  // A direct reply can appear both in the agent's turn and as the answer to a card message.
  const rows = [...unique.values()];
  const answer = (entry: TimelineEntry) => `${Date.parse(entry.at)}:${entry.text}`;
  const replies = new Set(rows.filter(row => row.id.startsWith('finished:') || row.id.startsWith('review-message:')).map(answer));
  return rows.filter(row => !row.id.startsWith('talk:') || !replies.has(answer(row)))
    .sort((a, b) => Date.parse(b.at) - Date.parse(a.at) || a.id.localeCompare(b.id));
}

/** Keep private discussion alongside the decision it informed, even after the card's conversation rotates. */
function conversation(first: DecisionEventDto, messages: ThreadMessage[]): DecisionEventDto[] {
  return messages.flatMap(message => message.id === 'sending' ? [] : [{
    ...first, id: `talk:${message.id}`, at: message.at, text: message.text.slice(0, 65536),
    label: message.mine ? 'You asked privately' : message.failed ? 'Reply failed' : `${message.from?.name ?? 'Assistant'} · Private reply`,
  }]);
}

export function DecisionTimeline({ events, messages }: { events: DecisionEventDto[]; messages: ThreadMessage[] }) {
  const [first] = events;
  const talk = conversation(first, messages);
  const failed = useSaveEvents(talk);
  return <>
    <Fold item={first.work} name="timeline" label="Timeline" hint="Requests, replies and activity">
      {() => <Timeline key={first.work} event={first} current={[...events, ...talk]} />}
    </Fold>
    {failed && <p role="status" className="home-fold__note">Couldn’t save the conversation to this timeline.</p>}
  </>;
}

function Timeline({ event, current }: { event: DecisionEventDto; current: TimelineEntry[] }) {
  const [saved, setSaved] = useState<TimelineEntry[] | null>(null);
  const [error, setError] = useState(false);
  const [limit, setLimit] = useState(12);
  const { work, workspaceId } = event;
  useEffect(() => {
    let live = true;
    const pull = pullTarget({ work, workspaceId });
    let read = 0;
    const load = async () => {
      const version = ++read;
      const [history, remote] = await Promise.allSettled([window.bridge.decisionTimeline(work), pull === null ? [] : pullTimeline(pull)]);
      if (!live || read !== version) return;
      setError(history.status === 'rejected' || remote.status === 'rejected');
      setSaved([...(history.status === 'fulfilled' ? history.value : []), ...(remote.status === 'fulfilled' ? remote.value : [])]);
    };
    const stop = pollVisible(load, 60_000);
    const refresh = (event: Event) => {
      if (event instanceof CustomEvent && event.detail instanceof Set && event.detail.has(work)) void load();
    };
    window.addEventListener(CHANGED, refresh);
    return () => { live = false; stop(); window.removeEventListener(CHANGED, refresh); };
  }, [work, workspaceId]);
  const entries = timelineRows([...current, ...(saved ?? [])]);
  const active = new Set(current.filter(row => !row.id.startsWith('talk:')).map(row => row.id));
  return <>
    {saved === null && <p role="status" className="home-fold__note">Loading history…</p>}
    {error && <p role="status" className="home-fold__note">Some history couldn’t be loaded.</p>}
    <ol className="decision-timeline" aria-label="Activity, newest first">
      {entries.slice(0, limit).map((row, index) => {
        const day = localDay(row.at);
        return <li key={row.id}>
          {(index === 0 || day !== localDay(entries[index - 1].at)) && <h4>{dayLabel(day)}</h4>}
          <div className={`decision-timeline__event${active.has(row.id) ? ' is-live' : ''}`}>
            <div className="decision-timeline__head">
              <strong>{row.label}</strong>
              {active.has(row.id) && <span>Current</span>}
              <time dateTime={row.at} title={new Date(row.at).toLocaleString()}>{clockTime(row.at)}</time>
            </div>
            {row.text.length > 320 || row.text.split('\n').length > 4
              ? <details><summary>{row.text.slice(0, 150)}…</summary><p>{row.text}</p></details> : row.text && <p>{row.text}</p>}
          </div>
        </li>;
      })}
    </ol>
    {entries.length > limit && <button type="button" className="upfront-link is-small" onClick={() => setLimit(size => size + 24)}>
      Show earlier activity ({entries.length - limit})</button>}
    <FoldEnd item={work} name="timeline" label="Hide timeline" />
  </>;
}

/** A reply may have arrived after the last request left Decide. Reading an existing thread does not start one. */
function SavedTimeline({ event }: { event: DecisionEventDto }) {
  const pull = pullTarget(event);
  const ref = pull === null ? event.work : `pr:${pull.repo}#${pull.number}`;
  const { messages } = useCardThread(ref, false);
  const talk = conversation(event, messages);
  const failed = useSaveEvents(talk);
  return <>
    {failed && <p role="status" className="home-fold__note">Couldn’t save the conversation to this timeline.</p>}
    <Timeline event={event} current={talk} />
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
