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
import { CalendarDays } from 'lucide-react';
import type { AgendaCalendarDto } from '../types';

/** A stretch of today: gone by, a busy time, a pick's free time by its number, or free time no pick needs; minutes since midnight. */
export type DaySegment = { from: number; to: number; kind: 'past' | 'busy' | 'pick' | 'free'; pick?: number; now?: boolean };

const DAY_START = 9 * 60;
const DAY_END = 18 * 60;
/** A free gap shorter than this takes no pick. */
const SHORTEST = 15;

const minutesOf = (clock: string): number => Number(clock.slice(0, 2)) * 60 + Number(clock.slice(3, 5));
export const clockOf = (minutes: number): string => `${Math.floor(minutes / 60)}${minutes % 60 === 0 ? '' : `:${String(minutes % 60).padStart(2, '0')}`}`;

/**
 * Today from the calendar's busy times: what has gone by, then each busy time, and the free times between them taken by the open picks in
 * order, one each. The working day is 9:00 to 18:00, or longer where the calendar is.
 */
export function daySegments(calendar: Pick<AgendaCalendarDto, 'busy'>, picks: number, now: number): DaySegment[] {
  const busy = calendar.busy.map(block => ({ from: minutesOf(block.from), to: minutesOf(block.to) })).filter(block => block.to > block.from)
    .sort((left, right) => left.from - right.from);
  const start = Math.min(DAY_START, ...busy.map(block => block.from));
  const end = Math.max(DAY_END, ...busy.map(block => block.to));
  const segments: DaySegment[] = now > start ? [{ from: start, to: Math.min(now, end), kind: 'past' }] : [];
  let at = Math.max(start, Math.min(now, end));
  let next = 1;
  const free = (to: number) => {
    if (to <= at) return;
    const takes = next <= picks && to - at >= SHORTEST;
    segments.push({ from: at, to, kind: takes ? 'pick' : 'free', ...takes ? { pick: next++ } : {}, ...at === now || at < now && now < to ? { now: true } : {} });
  };
  for (const block of busy) {
    if (block.to <= at) continue;
    free(block.from);
    segments.push({ from: Math.max(at, block.from), to: block.to, kind: 'busy', ...block.from <= now && now < block.to ? { now: true } : {} });
    at = block.to;
  }
  free(end);
  return segments;
}

/** What the line says of now: free until the next busy time, busy until it ends, or nothing once the day is over. */
export function nowText(segments: DaySegment[]): string | null {
  const current = segments.find(each => each.now === true);
  if (current === undefined) return null;
  return current.kind === 'busy' ? `Busy until ${clockOf(current.to)}` : `You are free until ${clockOf(current.to)}`;
}

/** Today's hours as a line: gone by, busy, and each pick in the free time it fills, with when each starts under it. */
export default function DayLine({ calendar, picks, now }: { calendar: AgendaCalendarDto; picks: number; now: Date }) {
  if (calendar.state !== 'used' || calendar.allDay) return null;
  const minutes = now.getHours() * 60 + now.getMinutes();
  const segments = daySegments(calendar, picks, minutes);
  if (segments.length === 0) return null;
  const said = nowText(segments);
  const last = segments.at(-1);
  return (
    <div className="day-line">
      {said !== null && <span className="day-line__now">{said}</span>}
      <div className="day-line__row" role="list" aria-label={`Your day, from ${clockOf(segments[0].from)} to ${clockOf(last?.to ?? segments[0].to)}`}>
        {segments.map(each => {
          const span = `${clockOf(each.from)} to ${clockOf(each.to)}`;
          return (
            <div key={`${each.kind}:${each.from}`} role="listitem" className={`day-line__part is-${each.kind}${each.now === true ? ' is-now' : ''}`} style={{ flexGrow: each.to - each.from }}
              aria-label={`${span}, ${each.kind === 'pick' ? `pick ${each.pick}` : each.kind}${each.now === true ? ', now' : ''}`}>
              <span className="day-line__bar" title={each.kind === 'busy' ? `Busy ${span}` : span}>
                {each.kind === 'busy' && <CalendarDays size={14} aria-hidden="true" />}
                {each.kind === 'pick' && <span className="day-line__pick">{each.pick}</span>}
                {each.kind === 'pick' && each.now === true && <span className="day-line__tag">Now</span>}
              </span>
              <span className="day-line__at">{clockOf(each.from)}</span>
            </div>
          );
        })}
      </div>
    </div>
  );
}
