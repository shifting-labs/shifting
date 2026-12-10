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

import { Check, ChevronLeft, ChevronRight, Plus } from 'lucide-react';
import type { CSSProperties, MouseEvent, ReactNode } from 'react';
import { shiftDay } from '../recent/model';
import { settingsRoute } from '../settings/routes';
import type { CalendarDayDto, CalendarSourcesDto } from '../types';
import { daysAfter, sameMonth, shade, viewSpan, viewTitle, weekday, weekdayDate } from './model';

const WEEKDAY_LETTERS = ['M', 'T', 'W', 'T', 'F', 'S', 'S'];

const toSettings = (event: MouseEvent<HTMLAnchorElement>) => {
  event.preventDefault();
  window.location.hash = settingsRoute('google');
};

/** A month's weeks from Monday, with steps to the months around it; `day` draws each day. */
export function MonthGrid({ month, onMonth, day }: { month: string; onMonth: (steps: number) => void; day: (day: string) => ReactNode }) {
  const { from } = viewSpan('month', month);
  const cells: string[] = [];
  for (let each = from; cells.length < 42 && (sameMonth(each, month) || daysAfter(each, month) < 0 || weekday(each) !== 0); each = shiftDay(each, 1)) cells.push(each);
  return (
    <>
      <div className="cal-mini__head">
        <span>{viewTitle('month', month)}</span>
        <span className="cal-mini__steps">
          <button type="button" className="cal-step" aria-label="Previous month" title="Previous month" onClick={() => onMonth(-1)}><ChevronLeft size={14} aria-hidden="true" /></button>
          <button type="button" className="cal-step" aria-label="Next month" title="Next month" onClick={() => onMonth(1)}><ChevronRight size={14} aria-hidden="true" /></button>
        </span>
      </div>
      <div className="cal-mini__grid">
        {WEEKDAY_LETTERS.map((letter, index) => <span key={index} className="cal-mini__weekday" aria-hidden="true">{letter}</span>)}
        {cells.map(day)}
      </div>
    </>
  );
}

/** The cursor's month, shaded by what each day finished, and every calendar the page can show, each with its box to show or hide it. */
export default function Sources({ cursor, today, days, sources, onPick, onMonth, onShow }: {
  cursor: string;
  today: string;
  days: Map<string, CalendarDayDto> | null;
  sources: CalendarSourcesDto | null;
  onPick: (day: string) => void;
  onMonth: (steps: number) => void;
  onShow: (key: string, shown: boolean) => void;
}) {
  const work = sources?.work ?? true;
  return (
    <aside className="cal-sources" aria-label="Calendars">
      <section className="cal-mini" aria-label={viewTitle('month', cursor)}>
        <MonthGrid month={cursor} onMonth={onMonth} day={day => {
          const count = daysAfter(day, today) > 0 ? 0 : days?.get(day)?.finished.length ?? 0;
          const level = work ? shade(count) : 0;
          return (
            <button key={day} type="button" aria-label={weekdayDate(day)} aria-current={day === cursor ? 'date' : undefined} title={`${weekdayDate(day)} · ${count} finished`}
              className={`cal-mini__day is-h${level}${day === today ? ' is-today' : ''}${day === cursor ? ' is-cursor' : ''}${sameMonth(day, cursor) ? '' : ' is-outside'}`}
              onClick={() => onPick(day)}>
              {Number(day.slice(8))}
            </button>
          );
        }} />
        <div className="cal-mini__legend" aria-hidden="true">
          <span>Less</span>{[1, 2, 3, 4].map(level => <span key={level} className={`cal-legend__swatch is-h${level}`} />)}<span>More finished</span>
        </div>
      </section>
      <section className="cal-cals" aria-labelledby="cal-cals-title">
        <h2 id="cal-cals-title" className="cal-cals__title">Calendars</h2>
        <div className="cal-cals__group">
          <div className="cal-cals__owner">Shifting</div>
          <Source name="My work" color="gray" shown={work} onClick={() => onShow('work', !work)} />
          <Source name="Reminders" color="amber" shown={sources?.reminders ?? true} onClick={() => onShow('reminders', !(sources?.reminders ?? true))} />
        </div>
        {(sources?.accounts ?? []).map(account => (
          <div key={account.accountId} className="cal-cals__group">
            <div className="cal-cals__owner cal-cut" title={account.email}>{account.email}</div>
            {account.problem !== null && (
              <p className="cal-cals__problem">{account.problem} <a href={settingsRoute('google')} onClick={toSettings}>Settings</a></p>
            )}
            {account.calendars.map(calendar => (
              <Source key={calendar.key} name={calendar.name} color={calendar.color} shown={calendar.shown} onClick={() => onShow(calendar.key, !calendar.shown)} />
            ))}
          </div>
        ))}
        <a className="cal-cals__add" href={settingsRoute('google')} onClick={toSettings}><Plus size={14} aria-hidden="true" />Add Google account</a>
      </section>
    </aside>
  );
}

function Source({ name, color, shown, onClick }: { name: string; color: string; shown: boolean; onClick: () => void }) {
  return (
    <button type="button" role="checkbox" aria-checked={shown} className="cal-source" style={{ '--c': `var(--label-${color})` } as CSSProperties}
      title={shown ? `${name} shows. Click to hide it.` : `${name} is hidden. Click to show it.`} onClick={onClick}>
      <span className={`cal-source__box${shown ? ' is-on' : ''}`} aria-hidden="true">{shown && <Check size={12} strokeWidth={3} />}</span>
      <span className="cal-cut">{name}</span>
    </button>
  );
}
