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

import { GoogleHostProvider, useEventLayer, useGoogle } from '@shifting/google/renderer';
import type { GoogleCalendar } from '@shifting/google/contracts';
import { Button } from '@shifting/ui/slate';
import { Fragment, useCallback, useEffect, useMemo, useRef, useState, type MouseEvent } from 'react';
import { ArrowRight, Calendar1, CalendarDays, CalendarRange, ChevronLeft, ChevronRight, Clapperboard, FileText, Plus, RefreshCw, Sparkles, type LucideIcon } from 'lucide-react';
import { openArtifact } from '../artifacts/ArtifactsPage';
import { errorMessage } from '../errorMessage';
import { googleHost } from '../integrations/google';
import { useHandled } from '../home/useHandled';
import { useTodayAgenda, type PickMark } from '../home/useTodayAgenda';
import { isoDay, shiftDay } from '../recent/model';
import type {
  AgendaCalendarDto, CalendarMeetingDto, CalendarMeetingsDto, CalendarRangeDto, CalendarSourcesDto, WeeklyReportDto, WeeklyReportMarkDto,
} from '../types';
import { DayView, type DayViewProps } from './DayView';
import {
  KINDS, WEEKDAY_SHORT, busyBlocks, bySize, chips, datedDays, datedVerb, daysAfter, duration, peekLabel,
  refShort, sameMonth, shade, shortDate, stepCursor, viewSpan, viewTitle, storySubjects, weekday, weekdayDate,
  type CalendarData, type CalendarView, type Chip, type Tone,
} from './model';
import { askedReport, onReportAsked, reportButton, takeAskedReport, type ReportButton } from './report';
import ReportSheet, { Spinner } from './ReportSheet';
import Sources from './Sources';
import { WeekView } from './WeekView';
import '../css/calendar.css';

const VIEWS: { view: CalendarView; label: string; icon: LucideIcon }[] = [
  { view: 'day', label: 'Day', icon: Calendar1 },
  { view: 'week', label: 'Week', icon: CalendarRange },
  { view: 'month', label: 'Month', icon: CalendarDays },
];

/** The month's days, read again on focus and on Refresh; the week and month also read the busy times their picks and tracks use. */
function useCalendarRange(from: string, to: string, withBusy: boolean, reread: number) {
  const key = `${from}:${to}`;
  const [range, setRange] = useState<{ key: string; value: CalendarRangeDto } | null>(null);
  const [busy, setBusy] = useState<{ key: string; value: Record<string, AgendaCalendarDto> } | null>(null);
  const [error, setError] = useState<{ key: string; message: string } | null>(null);
  useEffect(() => {
    let live = true;
    const read = () => {
      void Promise.resolve().then(() => window.bridge.getCalendarDays(from, to)).then(
        value => { if (live) setRange({ key, value }); },
        (failure: unknown) => { if (live) setError({ key, message: errorMessage(failure) }); });
      // The calendar read can take seconds; the days draw first and the busy times join them.
      if (withBusy) void Promise.resolve().then(() => window.bridge.getCalendarBusy(from, to)).then(value => { if (live) setBusy({ key, value: value.days }); }, () => undefined);
    };
    read();
    window.addEventListener('focus', read);
    return () => {
      live = false;
      window.removeEventListener('focus', read);
    };
  }, [from, to, key, withBusy, reread]);
  return { range: range?.key === key ? range.value : null, busy: busy?.key === key ? busy.value : null, error: error?.key === key ? error.message : null };
}

/** Which calendars show; a change shows at once and is kept when the backend saved it. */
function useSources() {
  const [sources, setSources] = useState<CalendarSourcesDto | null>(null);
  const [version, setVersion] = useState(0);
  useEffect(() => {
    let live = true;
    void Promise.resolve().then(() => window.bridge.getCalendarSources()).then(value => { if (live) setSources(value); }, () => undefined);
    return () => { live = false; };
  }, []);
  const show = (key: string, shown: boolean) => {
    setSources(current => current === null ? current : {
      ...current,
      work: key === 'work' ? shown : current.work,
      reminders: key === 'reminders' ? shown : current.reminders,
      accounts: current.accounts.map(account => ({ ...account, calendars: account.calendars.map(calendar => calendar.key === key ? { ...calendar, shown } : calendar) })),
    });
    void Promise.resolve().then(() => window.bridge.showCalendarSource(key, shown)).then(value => { setSources(value); setVersion(count => count + 1); }, () => undefined);
  };
  return { sources, show, version };
}

/** A span's meetings from the shown calendars, read again on focus, when a calendar is shown or hidden, and fresh on Refresh. */
function useMeetings(from: string | null, to: string, version: number) {
  const [read, setRead] = useState<{ key: string; value: CalendarMeetingsDto } | null>(null);
  const [fresh, setFresh] = useState(0);
  const span = `${from}:${to}`;
  const key = `${span}:${version}`;
  useEffect(() => {
    if (from === null) return;
    let live = true;
    const load = (again: boolean) => void Promise.resolve().then(() => window.bridge.getCalendarMeetings(from, to, again))
      .then(value => { if (live) setRead({ key, value }); }, () => undefined);
    load(fresh > 0);
    const onFocus = () => load(false);
    window.addEventListener('focus', onFocus);
    return () => {
      live = false;
      window.removeEventListener('focus', onFocus);
    };
  }, [from, to, key, fresh]);
  // A calendar shown or hidden keeps the last read on screen until the new one is back.
  const shown = read !== null && read.key.startsWith(`${span}:`) ? read.value : null;
  return { meetings: shown?.meetings ?? null, problems: shown?.problems ?? [], refresh: useCallback(() => setFresh(count => count + 1), []) };
}

/** The report marks of a span's weeks, and the open week's report, read again while the Assistant writes one. */
function useWeekReports(from: string, to: string, open: string | null) {
  const key = `${from}:${to}`;
  const [marks, setMarks] = useState<{ key: string; value: WeeklyReportMarkDto[] } | null>(null);
  const [reread, setReread] = useState(0);
  useEffect(() => {
    let live = true;
    void Promise.resolve().then(() => window.bridge.getWeeklyReportMarks(from, to)).then(value => { if (live) setMarks({ key, value }); }, () => undefined);
    return () => { live = false; };
  }, [from, to, key, reread]);
  const shown = marks?.key === key ? marks.value : [];
  // A summary that is done turns Writing… into Report, whether or not its report is open.
  const waiting = shown.some(mark => mark.drafting);
  useEffect(() => {
    if (!waiting) return;
    const timer = window.setTimeout(() => setReread(count => count + 1), 2000);
    return () => window.clearTimeout(timer);
  }, [waiting, marks]);
  const [report, setReport] = useState<{ week: string; value: WeeklyReportDto | null } | null>(null);
  const current = open !== null && report?.week === open ? report.value : null;
  const drafting = current?.drafting ?? false;
  useEffect(() => {
    if (open === null) return;
    let live = true;
    const read = () => void Promise.resolve().then(() => window.bridge.getWeeklyReport(open)).then(value => { if (live) setReport({ week: open, value }); }, () => undefined);
    read();
    const timer = drafting ? window.setInterval(read, 2000) : undefined;
    return () => {
      live = false;
      window.clearInterval(timer);
    };
  }, [open, drafting]);
  const keep = (value: WeeklyReportDto) => {
    setReport({ week: value.week, value });
    setMarks(known => known === null ? known : { ...known, value: [...known.value.filter(mark => mark.week !== value.week), { week: value.week, drafting: value.drafting }] });
  };
  const markOf = (week: string): WeeklyReportMarkDto | undefined => current?.week === week ? { week, drafting: current.drafting } : shown.find(mark => mark.week === week);
  const write = (week: string) => window.bridge.writeWeeklyReport(week).then(written => { keep(written); return written; });
  return { marks: shown, report: current, markOf, write, keep };
}

function useViewer(): string | null {
  const [login, setLogin] = useState<string | null>(null);
  useEffect(() => {
    void Promise.resolve().then(() => window.bridge.getUserProfile()).then(profile => setLogin(profile.login), () => undefined);
  }, []);
  return login;
}

/** The time now, moved on each minute so the grid's line and the next meeting keep up. */
function useNow(): Date {
  const [now, setNow] = useState(() => new Date());
  useEffect(() => {
    const timer = window.setInterval(() => setNow(new Date()), 60_000);
    return () => window.clearInterval(timer);
  }, []);
  return now;
}

/** One calendar for the user's work, their Google meetings, and what comes back on coming days. */
export default function CalendarPage() {
  const host = useMemo(() => googleHost(), []);
  return <GoogleHostProvider host={host}><CalendarScreen /></GoogleHostProvider>;
}

function CalendarScreen() {
  // Home's Report opens the page at its week with the report beside it; otherwise the page opens on today.
  const [view, setView] = useState<CalendarView>(() => askedReport() === null ? 'day' : 'week');
  const [cursor, setCursor] = useState(() => askedReport() ?? isoDay(new Date()));
  const [sheet, setSheet] = useState(() => askedReport() !== null);
  const [selected, setSelected] = useState<string | null>(null);
  const [making, setMaking] = useState(false);
  const [reportError, setReportError] = useState<string | null>(null);
  const [storyError, setStoryError] = useState<string | null>(null);
  const [closedHere, setClosedHere] = useState<ReadonlySet<string>>(new Set());
  const [reread, setReread] = useState(0);
  const { from, to } = viewSpan(view, cursor);
  const month = viewSpan('month', cursor);
  const { range, busy, error } = useCalendarRange(month.from, month.to, view === 'month', reread);
  const sources = useSources();
  const meetings = useMeetings(view === 'month' ? null : from, to, sources.version);
  const { status } = useGoogle(window.bridge);
  const { agenda, mark, start } = useTodayAgenda();
  const handled = useHandled();
  const viewer = useViewer();
  const now = useNow();
  const grid = useRef<HTMLElement>(null);
  const today = range?.today ?? isoDay(now);
  useEffect(() => {
    takeAskedReport();
    return onReportAsked(() => {
      const week = askedReport();
      takeAskedReport();
      if (week === null) return;
      setView('week');
      setCursor(week);
      setSheet(true);
    });
  }, []);
  const reports = useWeekReports(from, to, view === 'week' && sheet ? from : null);
  const data = useMemo<CalendarData | null>(() => range === null ? null : {
    today: range.today,
    days: new Map(range.days.map(day => [day.day, day])),
    busy: busy ?? {},
    dated: datedDays(handled, agenda, range.today),
    agenda,
    viewer,
    closedHere,
  }, [range, busy, handled, agenda, viewer, closedHere]);
  const accounts = useMemo(() => status?.accounts ?? [], [status]);
  // The event dialog lists calendars by the account's sign-in, which the backend's sources name by account id.
  const calendars = useMemo(() => Object.fromEntries(accounts.map(account => [account.profile,
    (sources.sources?.accounts.find(each => each.accountId === account.accountId)?.calendars ?? [])
      .map((calendar): GoogleCalendar => ({ id: calendar.id, name: calendar.name, primary: calendar.primary }))])), [accounts, sources.sources]);
  const names = useMemo(() => new Map((sources.sources?.accounts ?? []).flatMap(account => account.calendars.map(calendar => [calendar.key, `${calendar.name} · ${account.email}`]))),
    [sources.sources]);
  const layer = useEventLayer({ accounts, calendars, body: grid, day: view === 'month' ? today : cursor, onChanged: meetings.refresh });
  const pickMeeting = (meeting: CalendarMeetingDto, click: MouseEvent<HTMLElement>) => layer.pick({
    profile: meeting.profile, color: `var(--label-${meeting.color})`, calendar: names.get(meeting.calendarKey) ?? '',
    event: { id: meeting.id, calendarId: meeting.calendarId, title: meeting.title, start: meeting.start, end: meeting.end, allDay: meeting.allDay,
      myReply: meeting.declined ? 'DECLINED' : null, mine: meeting.mine },
  }, click);
  const markPick = (ref: string, value: PickMark | null) => {
    if (value !== null) setClosedHere(current => new Set(current).add(ref));
    mark(ref, value);
  };
  const move = (next: { view?: CalendarView; cursor?: string }) => {
    if (next.view !== undefined) setView(next.view);
    if (next.cursor !== undefined) setCursor(next.cursor);
    if (next.view !== undefined && next.view !== 'week') setSheet(false);
    setStoryError(null);
    setReportError(null);
  };
  const openDay = (day: string) => move({ view: 'day', cursor: day });
  const weekDays = data === null ? [] : [...data.days.values()].filter(day => day.day >= from && day.day <= to);
  const button = reportButton(reports.markOf(from));
  const openReport = (week: string) => {
    setReportError(null);
    if (reports.markOf(week) !== undefined) {
      move({ view: 'week', cursor: week });
      setSheet(true);
      return;
    }
    reports.write(week).then(() => {
      move({ view: 'week', cursor: week });
      setSheet(true);
    }, (failure: unknown) => setReportError(errorMessage(failure)));
  };
  const shownReport = view === 'week' && sheet ? reports.report : null;
  const subjects = storySubjects(weekDays, today);
  const makeStory = () => {
    if (subjects.length === 0) return;
    setMaking(true);
    setStoryError(null);
    window.bridge.makeStory(subjects).then(story => openArtifact(story.workspaceId, story.artifactId), (failure: unknown) => setStoryError(errorMessage(failure)))
      .finally(() => setMaking(false));
  };
  const refresh = () => {
    setReread(count => count + 1);
    meetings.refresh();
  };
  const step = view === 'day' ? 'day' : view;
  const gridProps: DayViewProps | null = data === null ? null : {
    day: cursor, data, now, meetings: meetings.meetings, problems: meetings.problems, showWork: sources.sources?.work ?? true, openMeeting: layer.open?.event.id ?? null,
    onPickMeeting: pickMeeting, gridRef: grid, popover: layer.popover, onMark: markPick, onStart: start,
  };
  return (
    <div className="cal-page">
      <header className="cal-top">
        <h1>Calendar</h1>
        <div className="cal-seg" role="tablist" aria-label="Calendar view">
          {VIEWS.map(({ view: each, label, icon: Icon }) => (
            <button key={each} type="button" role="tab" aria-selected={view === each} className="cal-seg__item" onClick={() => move({ view: each })}>
              <Icon size={13} aria-hidden="true" />{label}
            </button>
          ))}
        </div>
        <div className="cal-steps">
          <button type="button" className="cal-step" title={`Previous ${step}`} aria-label={`Previous ${step}`} onClick={() => move({ cursor: stepCursor(view, cursor, -1) })}>
            <ChevronLeft size={15} aria-hidden="true" />
          </button>
          <button type="button" className="cal-step" title={`Next ${step}`} aria-label={`Next ${step}`} onClick={() => move({ cursor: stepCursor(view, cursor, 1) })}>
            <ChevronRight size={15} aria-hidden="true" />
          </button>
        </div>
        <Button variant="outline" size="sm" type="button" onClick={() => { move({ cursor: today }); setSheet(false); }}>Today</Button>
        <h2 className="cal-title">{viewTitle(view, cursor)}</h2>
        <span className="cal-top__grow" />
        {view === 'week' && (
          <div className="cal-head__actions" style={data === null ? { opacity: 0.5 } : undefined}>
            {daysAfter(from, today) <= 0 && <Button size="sm" variant="outline" type="button" title={button.title} onClick={() => { if (data !== null) openReport(from); }}>
              <ReportIcon button={button} size={14} />{button.label}
            </Button>}
            <Button size="sm" variant="outline" type="button" disabled={making || subjects.length === 0}
              title={subjects.length === 0 ? 'Nothing finished this week to tell yet'
                : 'Draft a story page in Artifacts from the week\'s work: its timeline, what you asked and decided, and what you learned'} onClick={makeStory}>
              <Clapperboard size={14} aria-hidden="true" />{making ? 'Writing the story…' : 'Make a story'}
            </Button>
          </div>
        )}
        <Button variant="ghost" size="icon-sm" type="button" className="cal-quiet" aria-label="Refresh" title="Refresh" onClick={refresh}>
          <RefreshCw aria-hidden="true" />
        </Button>
        {accounts.length > 0 && <Button size="sm" type="button" onClick={layer.create}><Plus aria-hidden="true" />Event</Button>}
      </header>
      {(storyError ?? reportError ?? (data === null ? error : null)) !== null && (
        <div className="cal-note" role="alert">{storyError ?? reportError ?? error}</div>
      )}
      <div className="cal-body">
        <Sources cursor={cursor} today={today} days={data?.days ?? null} sources={sources.sources} onShow={sources.show}
          onPick={day => {
            setCursor(day);
            setSelected(day);
          }}
          onMonth={steps => move({ cursor: stepCursor('month', cursor, steps) })} />
        {gridProps === null ? <main className="cal-main" /> : view === 'day' ? (
          <DayView {...gridProps} />
        ) : view === 'week' ? (
          <WeekView {...gridProps} from={from} onSelect={setCursor} onOpenDay={openDay} sheet={shownReport !== null && (
            <ReportSheet key={`${shownReport.week}:${shownReport.draftedAt}:${shownReport.drafting}`} report={shownReport} onClose={() => setSheet(false)}
              onWriteAgain={() => reports.write(shownReport.week).then(() => undefined)} onSaved={reports.keep} />
          )} />
        ) : (
          <main className="cal-main">
            <div className="cal-scroll">
              <div className="cal-column">
                <MonthView cursor={cursor} from={from} data={gridProps.data} selected={selected} reports={reports.marks} onOpenReport={openReport}
                  onOpenDay={openDay} onSelect={day => {
                    // The picked day becomes the one Day and Week open on.
                    setCursor(day);
                    setSelected(day);
                  }} />
              </div>
            </div>
          </main>
        )}
      </div>
      {layer.dialog}
    </div>
  );
}

/** The report button's mark: the Assistant's sparkle before a report exists, the spinner while it writes, then the saved page. */
export function ReportIcon({ button, size }: { button: ReportButton; size: number }): React.JSX.Element {
  if (button.busy) return <Spinner />;
  return button.icon === 'sparkles' ? <Sparkles size={size} aria-hidden="true" /> : <FileText size={size} aria-hidden="true" />;
}


function Ink({ icon: Icon, tone, size = 15, className = 'cal-ink' }: { icon: LucideIcon; tone: Tone; size?: number; className?: string }) {
  return <Icon size={size} className={`${className} is-${tone}`} aria-hidden="true" />;
}

function ChipLine({ chip }: { chip: Chip }) {
  return (
    <span className="cal-chip" title={chip.tip}>
      <Ink icon={chip.icon} tone={chip.tone} size={14} /><span>{chip.n}</span><span className="cal-chip__word">{chip.word}</span>
    </span>
  );
}

/** Whether the user's calendar is turned on and read, or why not when the page should say so once. */
function calendarState(data: CalendarData): { used: boolean; missing: 'off' | 'not_connected' | null } {
  const states = Object.values(data.busy).map(day => day.state);
  return { used: states.includes('used'), missing: states.includes('not_connected') ? 'not_connected' : states.includes('off') ? 'off' : null };
}

/** The month, shaded by what each day finished, with the picked day beside it; drawn from data alone. */
export function MonthView({ cursor, from, data, selected, reports, onOpenReport, onSelect, onOpenDay }: {
  cursor: string; from: string; data: CalendarData; selected: string | null; reports: WeeklyReportMarkDto[]; onOpenReport: (week: string) => void;
  onSelect: (day: string) => void; onOpenDay: (day: string) => void;
}) {
  const saved = new Set(reports.filter(mark => !mark.drafting).map(mark => mark.week));
  const { used } = calendarState(data);
  const cells: string[] = [];
  for (let day = from; cells.length < 42 && (sameMonth(day, cursor) || daysAfter(day, cursor) < 0 || weekday(day) !== 0); day = shiftDay(day, 1)) cells.push(day);
  const inMonth = cells.filter(day => sameMonth(day, cursor));
  const monthFinished = inMonth.filter(day => daysAfter(day, data.today) <= 0).flatMap(day => data.days.get(day)?.finished ?? []);
  const shown = selected !== null && sameMonth(selected, cursor) ? selected : sameMonth(data.today, cursor) ? data.today : inMonth[0];
  return <>
    <div className="cal-monthchips">{chips(monthFinished).map(chip => <ChipLine key={chip.key} chip={chip} />)}</div>
    <div className="cal-month">
      <div className="cal-month__grid">
        <div className="cal-month__heads">{WEEKDAY_SHORT.map(name => <span key={name}>{name.toUpperCase()}</span>)}<span /></div>
        <div className="cal-month__cells">
          {cells.map((day, index) => {
            const after = daysAfter(day, data.today);
            const coming = after > 0;
            const count = coming ? 0 : data.days.get(day)?.finished.length ?? 0;
            const dated = coming ? data.dated.get(day)?.length ?? 0 : 0;
            const level = shade(count);
            const ring = day === shown ? 'is-selected' : after === 0 ? 'is-today' : coming ? 'is-coming' : '';
            const monday = cells[index - 6];
            return (
              <Fragment key={day}>
                <button type="button" className={`cal-cell is-h${coming ? 'c' : level} ${ring}${sameMonth(day, cursor) ? '' : ' is-outside'}`}
                  title={`${weekdayDate(day)}${coming ? (dated > 0 ? ` · ${dated} dated` : '') : ` · ${count} finished`}`} onClick={() => onSelect(day)}>
                  {Number(day.slice(8))}
                  {dated > 0 && <span className="cal-cell__dot" />}
                </button>
                {/* Each week ends with its saved report, when it has one. */}
                {index % 7 === 6 && (saved.has(monday)
                  ? <button type="button" className="cal-month__report" title={`Report saved · Week of ${viewTitle('week', monday)}`} aria-label={`Open the report of ${viewTitle('week', monday)}`}
                    onClick={() => onOpenReport(monday)}><FileText size={13} aria-hidden="true" /></button>
                  : <span />)}
              </Fragment>
            );
          })}
        </div>
        <div className="cal-legend">
          <span className="cal-legend__less">Less</span>
          {[0, 1, 2, 3, 4].map(level => <span key={level} className={`cal-legend__swatch is-h${level}`} />)}
          <span className="cal-legend__more">More finished</span>
          <span className="cal-legend__dot" />
          <span>Something dated</span>
          <span className="cal-legend__report"><FileText size={12} aria-hidden="true" />Report saved</span>
        </div>
      </div>
      <Peek day={shown} data={data} used={used} onOpen={() => onOpenDay(shown)} />
    </div>
  </>;
}


function Peek({ day, data, used, onOpen }: { day: string; data: CalendarData; used: boolean; onOpen: () => void }) {
  const after = daysAfter(day, data.today);
  const coming = after > 0;
  const finished = bySize(data.days.get(day)?.finished ?? []);
  const dated = data.dated.get(day) ?? [];
  const busy = used && after >= 0 ? data.busy[day]?.busy ?? [] : [];
  const hours = busyBlocks(used && after >= 0 ? data.busy[day] : undefined).reduce((sum, block) => sum + block.e - block.s, 0);
  const rows = coming
    ? dated.map(each => ({ kind: each.kind, title: `${datedVerb(each)} · ${each.title}`, subject: each.subject }))
    : finished.map(row => ({ kind: row.kind, title: (KINDS[row.kind].verb !== '' && row.kind !== 'approved' && row.kind !== 'reviewed' ? `${KINDS[row.kind].verb} · ` : '') + row.title,
      subject: row.subject }));
  const count = rows.length;
  return (
    <div className="cal-peek">
      <div className="cal-peek__head">
        <span className="cal-peek__label">{peekLabel(day, data.today)}</span>
        <span className="cal-peek__date">{shortDate(day)}</span>
        {count > 0 && <span className="cal-peek__count">{count}</span>}
      </div>
      {!coming && finished.length > 0 && (
        <div className="cal-peek__chips">
          {chips(finished).map(chip => (
            <span key={chip.key} className="cal-peek__chip" title={chip.tip}><Ink icon={chip.icon} tone={chip.tone} size={13} /><span>{chip.n}</span><span className="cal-chip__word">{chip.word}</span></span>
          ))}
        </div>
      )}
      {busy.length > 0 && <div className="cal-peek__busy">Busy {duration(hours)} · {busy.length} {busy.length > 1 ? 'meetings' : 'meeting'}</div>}
      {count === 0 && <div className="cal-peek__empty">{coming ? 'Nothing dated' : 'Nothing finished'}</div>}
      {rows.slice(0, 6).map((row, index) => (
        <div key={`${row.kind}:${row.subject ?? ''}:${index}`} className="cal-peek__row" title={row.title}>
          <Ink icon={KINDS[row.kind].icon} tone={KINDS[row.kind].tone} size={14} />
          <span className="cal-peek__title">{row.title}</span>
          <span className="cal-peek__ref">{refShort(row.subject)}</span>
        </div>
      ))}
      {count > 6 && <div className="cal-peek__more">+{count - 6} more</div>}
      <button type="button" className="cal-peek__open" onClick={onOpen}>Open day<ArrowRight size={13} aria-hidden="true" /></button>
    </div>
  );
}
