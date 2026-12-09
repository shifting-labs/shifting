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
import { Button } from '@shifting/ui/slate';
import { ChevronLeft, ChevronRight, Plus, RefreshCw } from 'lucide-react';
import { useCallback, useEffect, useMemo, useRef, useState, type CSSProperties } from 'react';
import { dayLayout, eventHours, type GoogleAccount, type GoogleCalendar, type GoogleEvent } from '../contracts';
import { clockOf, COLORS, coversDay, HOUR, isoDay, onDay, parseDay, rangeTitle, shiftDay, shownDays, when } from './calendarFormat';
import { errorText, useEventLayer, type EventItem } from './EventLayer';
import { useGoogleHost } from './host';
import PersonMark from './PersonMark';
import { useGoogle } from './useGoogle';

// Calendars and events stay in memory while Shifting runs; nothing is stored. Hidden calendars are a choice for this run too.
const calendarCache = new Map<string, GoogleCalendar[]>();
const eventCache = new Map<string, GoogleEvent[]>();
const hiddenCalendars = new Set<string>();

type Placed = EventItem;
const calendarKey = (profile: string, calendarId: string) => `${profile}|${calendarId}`;

export default function GCalScreen() {
  const host = useGoogleHost();
  const { bridge } = host;
  const { status } = useGoogle(bridge);
  const accounts = useMemo(() => status?.accounts ?? [], [status]);
  const today = isoDay(new Date());
  const [view, setView] = useState<'day' | 'week'>('week');
  const [cursor, setCursor] = useState(today);
  const days = useMemo(() => shownDays(view, cursor), [view, cursor]);
  const from = parseDay(days[0]).toISOString();
  const to = parseDay(shiftDay(days[days.length - 1], 1)).toISOString();
  const [calendars, setCalendars] = useState<Record<string, GoogleCalendar[]>>(() => Object.fromEntries(calendarCache));
  const [events, setEvents] = useState<Record<string, GoogleEvent[]>>({});
  const [hidden, setHidden] = useState<Set<string>>(() => new Set(hiddenCalendars));
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [now, setNow] = useState(() => new Date());
  const scroller = useRef<HTMLDivElement>(null);
  const body = useRef<HTMLElement>(null);
  const generation = useRef(0);

  const colors = useMemo(() => {
    const map = new Map<string, string>();
    accounts.flatMap(account => (calendars[account.profile] ?? []).map(calendar => calendarKey(account.profile, calendar.id)))
      .forEach((key, index) => map.set(key, `var(${COLORS[index % COLORS.length]})`));
    return map;
  }, [accounts, calendars]);

  const load = useCallback(async (user: boolean) => {
    const current = ++generation.current;
    setLoading(true);
    if (user) setError(null);
    try {
      await Promise.all(accounts.map(async (account: GoogleAccount) => {
        const list = await bridge.listGoogleCalendars(account.profile);
        calendarCache.set(account.profile, list);
        if (current === generation.current) setCalendars(value => ({ ...value, [account.profile]: list }));
        for (const calendar of list) {
          const key = calendarKey(account.profile, calendar.id);
          if (hiddenCalendars.has(key)) continue;
          const read = await bridge.listGoogleEvents(account.profile, calendar.id, from, to);
          eventCache.set(`${key}|${from}`, read);
          if (current === generation.current) setEvents(value => ({ ...value, [key]: read }));
        }
      }));
    } catch (cause) {
      // A refresh the user started says it failed; a quiet one keeps the week on screen.
      if (current === generation.current && (user || eventCache.size === 0)) setError(errorText(cause, 'Google Calendar could not be read.'));
    } finally {
      if (current === generation.current) setLoading(false);
    }
  }, [accounts, bridge, from, to]);

  useEffect(() => {
    setEvents(Object.fromEntries([...eventCache].filter(([key]) => key.endsWith(`|${from}`)).map(([key, value]) => [key.slice(0, -from.length - 1), value])));
    if (accounts.length) void load(false);
  }, [from, accounts.length]); // eslint-disable-line react-hooks/exhaustive-deps -- read again when the range or the accounts change
  useEffect(() => { if (scroller.current) scroller.current.scrollTop = 8 * HOUR; }, []);
  useEffect(() => { const timer = window.setInterval(() => setNow(new Date()), 60_000); return () => window.clearInterval(timer); }, []);

  const placed: Placed[] = accounts.flatMap(account => (calendars[account.profile] ?? []).flatMap(calendar => {
    const key = calendarKey(account.profile, calendar.id);
    if (hidden.has(key)) return [];
    return (events[key] ?? []).map(event => ({ profile: account.profile, event, color: colors.get(key) ?? 'var(--label-gray)', calendar: `${calendar.name} · ${account.email}` }));
  }));

  const toggle = (key: string) => {
    const next = new Set(hidden);
    if (next.has(key)) next.delete(key); else next.add(key);
    if (next.has(key)) hiddenCalendars.add(key); else hiddenCalendars.delete(key);
    setHidden(next);
    if (!next.has(key) && !events[key]) void load(false);
  };

  const layer = useEventLayer({ accounts, calendars, body, day: view === 'day' ? cursor : today, onChanged: () => load(true) });

  const allDay = placed.filter(item => item.event.allDay && days.some(day => coversDay(item.event, day)));
  const lanes: Placed[][] = [];
  for (const item of allDay) {
    const span = days.map(day => coversDay(item.event, day));
    const lane = lanes.find(row => row.every(other => !days.some((day, index) => span[index] && coversDay(other.event, day))));
    if (lane) lane.push(item); else lanes.push([item]);
  }
  const step = view === 'day' ? 1 : 7;
  const nowTop = (now.getHours() + now.getMinutes() / 60) * HOUR;
  const style = (value: Record<string, string | number>) => value as CSSProperties;

  return <main className="gw-page" aria-label="Google Calendar">
    <header className="gw-head gw-cal-head">
      <h1>Google Calendar</h1>
      <div className="gw-seg" role="group" aria-label="View">
        <button type="button" aria-pressed={view === 'day'} onClick={() => setView('day')}>Day</button>
        <button type="button" aria-pressed={view === 'week'} onClick={() => setView('week')}>Week</button>
      </div>
      <Button variant="ghost" size="icon-sm" type="button" className="gw-quiet" aria-label={view === 'day' ? 'Previous day' : 'Previous week'}
        title={view === 'day' ? 'Previous day' : 'Previous week'} onClick={() => setCursor(shiftDay(cursor, -step))}><ChevronLeft aria-hidden="true" /></Button>
      <Button variant="ghost" size="icon-sm" type="button" className="gw-quiet" aria-label={view === 'day' ? 'Next day' : 'Next week'}
        title={view === 'day' ? 'Next day' : 'Next week'} onClick={() => setCursor(shiftDay(cursor, step))}><ChevronRight aria-hidden="true" /></Button>
      <Button variant="outline" size="sm" type="button" onClick={() => setCursor(today)}>Today</Button>
      <h2 className="gw-range gw-cut">{rangeTitle(days)}</h2>
      <Button variant="ghost" size="icon-sm" type="button" className="gw-quiet" aria-label="Refresh" title="Refresh" disabled={loading} onClick={() => { void load(true); }}>
        <RefreshCw aria-hidden="true" className={loading ? 'gw-spin' : ''} />
      </Button>
      <Button size="sm" type="button" disabled={accounts.length === 0}
        onClick={layer.create}><Plus aria-hidden="true" />New event</Button>
    </header>
    {error && <p className="gw-list-error gw-cal-error" role="alert">{error}{/ended|Reconnect/.test(error) && <a className="gw-link" href={host.settingsUrl}>Settings</a>}</p>}

    <div className="gw-panes">
      <aside className="gw-cals" aria-label="Calendars">
        {accounts.map(account => <div className="gw-cal-account" key={account.profile}>
          <div className="gw-line gw-cal-owner"><PersonMark size={20} /><span className="gw-cap gw-cut">{account.email}</span></div>
          {(calendars[account.profile] ?? []).map(calendar => {
            const key = calendarKey(account.profile, calendar.id);
            const shown = !hidden.has(key);
            return <button type="button" role="switch" aria-checked={shown} className="gw-fold gw-cal-toggle" key={key}
              title={shown ? 'Shown. Click to hide.' : 'Hidden. Click to show.'} style={style({ '--c': colors.get(key) ?? 'var(--label-gray)' })} onClick={() => toggle(key)}>
              <span className={`gw-sw${shown ? '' : ' is-off'}`} aria-hidden="true" /><span className={`gw-cut gw-grow${shown ? '' : ' gw-muted'}`}>{calendar.name}</span>
            </button>;
          })}
        </div>)}
      </aside>

      <section ref={body} className="gw-cal-body" aria-label={rangeTitle(days)} style={style({ '--cols': days.length })}>
        <div className="gw-cal-row gw-cal-days">
          <span />
          {days.map(day => <div className="gw-cal-day" key={day}>
            <span className="gw-muted gw-sm">{parseDay(day).toLocaleDateString('en-US', { weekday: 'short' })}</span>
            <span className={`gw-cal-date${day === today ? ' is-today' : ''}`}>{parseDay(day).getDate()}</span>
          </div>)}
        </div>
        <div className="gw-cal-row gw-cal-allday" style={style({ gridTemplateRows: `repeat(${Math.max(1, lanes.length)}, 22px)` })}>
          <span className="gw-cap gw-cal-allday-label">all-day</span>
          {lanes.flatMap((lane, row) => lane.map(item => {
            const first = days.findIndex(day => coversDay(item.event, day));
            const last = days.length - 1 - [...days].reverse().findIndex(day => coversDay(item.event, day));
            return <button type="button" className={`gw-allday${layer.open?.event.id === item.event.id ? ' is-on' : ''}`} key={`${item.profile}|${item.event.calendarId}|${item.event.id}`}
              style={style({ '--c': item.color, gridColumn: `${first + 2} / ${last + 3}`, gridRow: row + 1 })} title={item.event.title} onClick={click => layer.pick(item, click)}>
              {item.event.title || '(no title)'}</button>;
          }))}
        </div>
        <div ref={scroller} className="gw-cal-scroll">
          <div className="gw-cal-row gw-cal-hours">
            <div>{Array.from({ length: 24 }, (_, hour) => <div className="gw-cap gw-cal-hour" key={hour}>{hour === 0 ? '' : `${String(hour).padStart(2, '0')}:00`}</div>)}</div>
            {days.map(day => {
              const items = placed.filter(item => onDay(item.event, day));
              const hours = items.map(item => eventHours(item.event, day));
              const layout = dayLayout(hours);
              return <div className="gw-cal-column" key={day}>
                {Array.from({ length: 24 }, (_, hour) => <div className="gw-hourline" key={hour} />)}
                {day === today && <div className="gw-now" style={{ top: nowTop }} aria-label={`Now, ${clockOf(now.toISOString())}`} />}
                {items.map((item, index) => {
                  const { start, end } = hours[index];
                  const height = Math.max(18, (end - start) * HOUR - 2);
                  const invite = item.event.myReply === 'NEEDS_ACTION' && !item.event.mine;
                  const label = `${item.event.title || '(no title)'}, ${when(item.event)}${invite ? ', waiting for your reply' : ''}`;
                  return <button type="button" key={`${item.profile}|${item.event.calendarId}|${item.event.id}`}
                    className={`gw-ev${invite ? ' is-invite' : ''}${item.event.myReply === 'DECLINED' ? ' is-declined' : ''}${layer.open?.event.id === item.event.id ? ' is-on' : ''}`}
                    style={style({ '--c': item.color, top: start * HOUR + 1, height, left: `calc(${layout[index].column * 100 / layout[index].columns}% + 2px)`,
                      width: `calc(${100 / layout[index].columns}% - 4px)` })}
                    aria-label={label} title={label} onClick={click => layer.pick(item, click)}>
                    <span className="gw-cut">{item.event.title || '(no title)'}</span>
                    {height >= 40 && <span className="gw-cut gw-muted">{clockOf(item.event.start)} – {clockOf(item.event.end)}</span>}
                  </button>;
                })}
              </div>;
            })}
          </div>
          {view === 'day' && placed.every(item => !onDay(item.event, cursor) && !coversDay(item.event, cursor)) && !loading
            && <p className="gw-cal-nothing gw-muted gw-sm">Nothing on {parseDay(cursor).toLocaleDateString('en-US', { weekday: 'long' })}</p>}
        </div>

        {layer.popover}
      </section>
    </div>

    {layer.dialog}
  </main>;
}
