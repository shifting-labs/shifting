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

import { GitCommitHorizontal, GitMerge } from 'lucide-react';
import { useEffect, useRef, type RefObject } from 'react';
import { shiftDay } from '../recent/model';
import type { CalendarMeetingDto } from '../types';
import { HOUR, coversDay } from './day';
import { DayColumn, DayPanel, Hours, PickPopover, Problems, UntimedChips, tint, usePickPopover, type DayViewProps } from './DayView';
import { WEEKDAY_SHORT, daysAfter, viewTitle } from './model';

export type WeekViewProps = DayViewProps & {
  /** The week's Monday. */
  from: string;
  onSelect: (day: string) => void;
  onOpenDay: (day: string) => void;
};

/** Seven days on one time grid, each headed by what it merged and committed, with the picked day beside them. */
export function WeekView(props: WeekViewProps) {
  return <>
    <main className="cal-main"><WeekGrid {...props} />{props.sheet}</main>
    {!props.folded && (
      <div className="cal-col">
        {props.side ?? <DayPanel day={props.day} data={props.data} now={props.now} meetings={props.meetings} onOpenDay={() => props.onOpenDay(props.day)} />}{props.foot}
      </div>
    )}
  </>;
}

/** The all-day meetings in rows, each across the days it covers, so two never share a cell. */
function allDayRows(meetings: CalendarMeetingDto[], days: string[]): { meeting: CalendarMeetingDto; first: number; last: number; row: number }[] {
  const rows: boolean[][] = [];
  return meetings.filter(meeting => days.some(day => coversDay(meeting, day))).map(meeting => {
    const covered = days.map(day => coversDay(meeting, day));
    const first = covered.indexOf(true);
    const last = covered.lastIndexOf(true);
    let row = rows.findIndex(taken => taken.slice(first, last + 1).every(used => !used));
    if (row < 0) row = rows.push(days.map(() => false)) - 1;
    for (let index = first; index <= last; index += 1) rows[row][index] = true;
    return { meeting, first, last, row };
  });
}

function WeekGrid({ from, day: selected, data, now, meetings, problems, showWork, openMeeting, onPickMeeting, reminders, openReminder, onPickReminder, gridRef, popover, onMark,
  onStart, onSelect }: WeekViewProps) {
  const scroller = useRef<HTMLDivElement>(null);
  const pick = usePickPopover(gridRef, from);
  useEffect(() => { if (scroller.current) scroller.current.scrollTop = 8 * HOUR - 8; }, [from]);
  const days = Array.from({ length: 7 }, (_, index) => shiftDay(from, index));
  const allDay = allDayRows(meetings ?? [], days);
  const meetingRows = allDay.reduce((rows, chip) => Math.max(rows, chip.row + 1), 0);
  const column = { data, now, meetings, showWork, openMeeting, onPickMeeting, reminders, openReminder, onPickReminder, onOpenPick: pick.open };
  return (
    <section ref={gridRef as RefObject<HTMLElement>} className="cal-day cal-week" aria-label={viewTitle('week', from)}>
      <Problems problems={problems} />
      <div className="cal-week__head">
        <span />
        {days.map((day, index) => {
          const read = daysAfter(day, data.today) <= 0 && showWork ? data.days.get(day) : undefined;
          const merged = read?.finished.filter(row => row.kind === 'merged').length ?? 0;
          const commits = read?.commits ?? 0;
          return (
            <button key={day} type="button" className={`cal-week__day${day === selected ? ' is-selected' : ''}`} aria-pressed={day === selected}
              title={merged + commits > 0 ? `${merged} merged, ${commits} commits` : undefined} onClick={() => onSelect(day)}>
              <span className="cal-week__date">
                <span className="cal-muted cal-small">{WEEKDAY_SHORT[index]}</span>
                <span className={`cal-week__number${day === data.today ? ' is-today' : ''}`}>{Number(day.slice(8))}</span>
              </span>
              <span className="cal-week__counts">
                {merged > 0 && <span className="cal-ink is-purple"><GitMerge size={12} aria-hidden="true" />{merged}</span>}
                {commits > 0 && <span><GitCommitHorizontal size={12} aria-hidden="true" />{commits}</span>}
              </span>
            </button>
          );
        })}
      </div>
      <div className="cal-week__allday">
        <span className="cal-day__label">All day</span>
        <div className="cal-week__chips">
          {allDay.map(({ meeting, first, last, row }) => (
            <button key={`${meeting.calendarKey}|${meeting.id}`} type="button" className={`cal-allday${openMeeting === meeting.id ? ' is-on' : ''}`} title={meeting.title}
              style={{ ...tint(meeting.color), gridColumn: `${first + 1} / ${last + 2}`, gridRow: row + 1 }} onClick={click => onPickMeeting(meeting, click)}>
              {meeting.title || '(no title)'}
            </button>
          ))}
          {days.map((day, index) => (
            <UntimedChips key={day} day={day} {...column} style={offset => ({ gridColumn: index + 1, gridRow: meetingRows + 1 + offset })} />
          ))}
        </div>
      </div>
      <div ref={scroller} className="cal-day__scroll">
        <div className="cal-day__grid" style={{ height: 24 * HOUR }}>
          <Hours />
          <div className="cal-week__cols">
            {days.map((day, index) => <DayColumn key={day} day={day} {...column} className={index > 4 ? ' is-weekend' : ''} />)}
          </div>
        </div>
      </div>
      <PickPopover pick={pick.pick} data={data} onClose={pick.close} onMark={onMark} onStart={onStart} />
      {popover}
    </section>
  );
}
