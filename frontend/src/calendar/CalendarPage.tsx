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

import StarButton from '../starred/StarButton';
import { GoogleHostProvider, useEventLayer, useGoogle } from '@shifting/google/renderer';
import type { GoogleCalendar } from '@shifting/google/contracts';
import { Button } from '@shifting/ui/slate';
import { useCallback, useEffect, useId, useLayoutEffect, useMemo, useRef, useState, type MouseEvent, type RefObject } from 'react';
import { AlarmClock, Calendar1, CalendarDays, CalendarRange, ChevronLeft, ChevronRight, PanelRightClose, PanelRightOpen, Plus, RefreshCw, type LucideIcon } from 'lucide-react';
import { openArtifact } from '../artifacts/ArtifactsPage';
import { errorMessage } from '../errorMessage';
import { googleHost, type AskAboutGoogle } from '../integrations/google';
import { useHandled } from '../home/useHandled';
import { useAssistant } from '../assistant/useAssistant';
import { useTodayAgenda, type PickMark } from '../home/useTodayAgenda';
import { isoDay } from '../recent/model';
import { moveTab } from '../tabNavigation';
import type { CalendarMeetingDto, CalendarMeetingsDto, CalendarRangeDto, CalendarSourcesDto, ReminderDto, ReportSpan, WeeklyReportDto } from '../types';
import { withAbout, type About } from '../ContextChip';
import { DayView, usePickPopover, type DayViewProps } from './DayView';
import { datedDays, reportSpan, spanLabel, stepCursor, storySubjects, viewSpan, viewTitle, type CalendarData, type CalendarView } from './model';
import { ReminderForm, ReminderPopover, reminderKey } from './Reminders';
import { calendarAsk, onCalendarAsk, takeCalendarAsk } from './report';
import ReportSheet from './ReportSheet';
import { MonthView } from './MonthView';
import { AssistantColumn, CalendarComposer } from './AssistantColumn';
import { setCalendarScreen, setEventEditor } from './offers';
import Sources from './Sources';
import { SummarizeChips, SummaryPanel } from './Summary';
import { WeekView } from './WeekView';
import '../css/calendar.css';
import '../css/top-bar.css';

const VIEWS: { view: CalendarView; label: string; icon: LucideIcon }[] = [
  { view: 'day', label: 'Day', icon: Calendar1 },
  { view: 'week', label: 'Week', icon: CalendarRange },
  { view: 'month', label: 'Month', icon: CalendarDays },
];

/** The month's days, read again on focus and on Refresh. */
function useCalendarRange(from: string, to: string, reread: number) {
  const key = `${from}:${to}`;
  const [range, setRange] = useState<{ key: string; value: CalendarRangeDto } | null>(null);
  const [error, setError] = useState<{ key: string; message: string } | null>(null);
  const [loading, setLoading] = useState(true);
  useEffect(() => {
    let live = true;
    let latest = 0;
    const read = () => {
      const request = ++latest;
      setLoading(true);
      setError(null);
      void Promise.resolve().then(() => window.bridge.getCalendarDays(from, to)).then(
        value => { if (live && request === latest) setRange({ key, value }); },
        (failure: unknown) => { if (live && request === latest) setError({ key, message: errorMessage(failure) }); })
        .finally(() => { if (live && request === latest) setLoading(false); });
    };
    read();
    window.addEventListener('focus', read);
    return () => {
      live = false;
      window.removeEventListener('focus', read);
    };
  }, [from, to, key, reread]);
  return { range: range?.key === key ? range.value : null, error: error?.key === key ? error.message : null, loading };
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

/** A span's reminders, read again on focus and after a change here. */
function useReminders(from: string, to: string) {
  const key = `${from}:${to}`;
  const [read, setRead] = useState<{ key: string; value: ReminderDto[] } | null>(null);
  const [version, setVersion] = useState(0);
  useEffect(() => {
    let live = true;
    const load = () => void Promise.resolve().then(() => window.bridge.getReminders(from, to)).then(value => { if (live) setRead({ key, value }); }, () => undefined);
    load();
    window.addEventListener('focus', load);
    return () => {
      live = false;
      window.removeEventListener('focus', load);
    };
  }, [from, to, key, version]);
  return { reminders: read?.key === key ? read.value : [], changed: useCallback(() => setVersion(count => count + 1), []) };
}

/** The span's report while the Summary is open: undefined until read, null when it has none; read again every 2 s while the Assistant writes it. */
function useReport(span: ReportSpan, start: string, open: boolean) {
  const key = `${span}:${start}`;
  const [read, setRead] = useState<{ key: string; value: WeeklyReportDto | null } | null>(null);
  const current = open && read?.key === key ? read.value : undefined;
  const drafting = current?.drafting ?? false;
  useEffect(() => {
    if (!open) return;
    let live = true;
    const load = () => void Promise.resolve().then(() => window.bridge.getReport(span, start)).then(value => { if (live) setRead({ key, value }); }, () => undefined);
    load();
    const timer = drafting ? window.setInterval(load, 2000) : undefined;
    return () => {
      live = false;
      window.clearInterval(timer);
    };
  }, [open, span, start, key, drafting]);
  const keep = useCallback((value: WeeklyReportDto) => setRead({ key: `${value.span}:${value.start}`, value }), []);
  const write = (which: ReportSpan, first: string) => window.bridge.writeReport(which, first).then(written => { keep(written); return written; });
  return { report: current, keep, write };
}

function useViewer(): string | null {
  const [login, setLogin] = useState<string | null>(null);
  useEffect(() => {
    void Promise.resolve().then(() => window.bridge.getUserProfile()).then(profile => setLogin(profile.login), () => undefined);
  }, []);
  return login;
}

const FOLD_KEY = 'shifting.calendar.column-folded';

/** Whether the right column is folded away, kept across launches. */
function useStoredFold(): [boolean, (folded: boolean) => void] {
  const [folded, setFolded] = useState(() => {
    try { return window.localStorage.getItem(FOLD_KEY) === 'true'; }
    catch { return false; }
  });
  const set = useCallback((next: boolean) => {
    setFolded(next);
    try { window.localStorage.setItem(FOLD_KEY, String(next)); } catch { /* the choice is optional */ }
  }, []);
  return [folded, set];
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

type GoogleSubject = Parameters<NonNullable<AskAboutGoogle>>[0];

/**
 * One calendar for the user's work, their Google meetings, and what comes back on coming days. With the Assistant on, its composer sits
 * under the right column, and an event's Ask about this names the event there.
 */
export default function CalendarPage({ assistantOn = false }: { assistantOn?: boolean }) {
  const ask = useRef<(subject: GoogleSubject) => void>(() => undefined);
  const host = useMemo(() => googleHost(assistantOn ? subject => ask.current(subject) : undefined), [assistantOn]);
  return <GoogleHostProvider host={host}><CalendarScreen assistantOn={assistantOn} askRef={ask} /></GoogleHostProvider>;
}

/** What the day's composer suggests; Tab or → types it in, as Home's composer does. */
const DAY_SUGGESTION = 'move my 2 pm to 4 pm';

const PLACEHOLDERS: Record<Column, string> = {
  day: `Ask about your days, or say what to arrange: “${DAY_SUGGESTION}”`,
  summary: 'Ask about this span, or say what to change in the summary',
  assistant: 'Reply, or ask for something else',
};

/** What the right column shows: the view's own day or month, the Summary, or the Assistant's conversation. */
type Column = 'day' | 'summary' | 'assistant';

function CalendarScreen({ assistantOn, askRef }: { assistantOn: boolean; askRef: RefObject<(subject: GoogleSubject) => void> }) {
  const panelId = useId();
  // Home's Report opens the page at its week with its Summary, and a reminder's alert at its day; otherwise the page opens on today.
  const [view, setView] = useState<CalendarView>(() => calendarAsk()?.report === true ? calendarAsk()?.span ?? 'week' : 'day');
  const [cursor, setCursor] = useState(() => calendarAsk()?.day ?? isoDay(new Date()));
  const [column, setColumn] = useState<Column>(() => calendarAsk()?.report === true ? 'summary' : 'day');
  const summary = column === 'summary';
  // The summary is mounted inside each grid, so switching spans replaces its focused tab.
  const spanTab = useRef<HTMLButtonElement>(null);
  const focusSpan = useRef(false);
  useLayoutEffect(() => {
    if (focusSpan.current) spanTab.current?.focus();
    focusSpan.current = false;
  }, [view]);
  const [draft, setDraft] = useState('');
  const [about, setAbout] = useState<About | null>(null);
  const [folded, setFolded] = useStoredFold();
  const [history, setHistory] = useState(false);
  const [askError, setAskError] = useState<string | null>(null);
  const composer = useRef<HTMLTextAreaElement>(null);
  // The conversation the right column shows, and a message waiting for the column to switch to the conversation it begins.
  const [conversation, setConversation] = useState<string | null>(null);
  const [outgoing, setOutgoing] = useState<{ conversation: string; text: string } | null>(null);
  // A conversation nobody wrote in yet, read in place of one while none is shown.
  const [blank] = useState(() => crypto.randomUUID());
  // The span's report, open over the grid.
  const [sheet, setSheet] = useState(false);
  // The reminder being written: a new one, or one opened for Edit.
  const [form, setForm] = useState<{ reminder: ReminderDto | null } | null>(null);
  const [making, setMaking] = useState(false);
  const [reportError, setReportError] = useState<string | null>(null);
  const [storyError, setStoryError] = useState<string | null>(null);
  const [closedHere, setClosedHere] = useState<ReadonlySet<string>>(new Set());
  const [reread, setReread] = useState(0);
  const { from, to } = viewSpan(view, cursor);
  const month = viewSpan('month', cursor);
  const { range, error, loading } = useCalendarRange(month.from, month.to, reread);
  const sources = useSources();
  const meetings = useMeetings(from, to, sources.version);
  const { reminders, changed: remindersChanged } = useReminders(from, to);
  const { status } = useGoogle(window.bridge);
  const { agenda, mark, start } = useTodayAgenda();
  const handled = useHandled();
  const viewer = useViewer();
  const now = useNow();
  const grid = useRef<HTMLElement>(null);
  const today = range?.today ?? isoDay(now);
  useEffect(() => {
    takeCalendarAsk();
    return onCalendarAsk(() => {
      const asked = calendarAsk();
      takeCalendarAsk();
      if (asked === null) return;
      setView(asked.report ? asked.span ?? 'week' : 'day');
      setCursor(asked.day);
      setColumn(asked.report ? 'summary' : 'day');
      setSheet(false);
      if (asked.report) setFolded(false);
    });
  }, [setFolded]);
  const span = reportSpan(view, cursor);
  const reports = useReport(view, span.from, summary);
  const data = useMemo<CalendarData | null>(() => range === null ? null : {
    today: range.today,
    days: new Map(range.days.map(day => [day.day, day])),
    dated: datedDays(handled, agenda, range.today),
    agenda,
    viewer,
    closedHere,
  }, [range, handled, agenda, viewer, closedHere]);
  const accounts = useMemo(() => status?.accounts ?? [], [status]);
  // The event dialog lists calendars by the account's sign-in, which the backend's sources name by account id.
  const calendars = useMemo(() => Object.fromEntries(accounts.map(account => [account.profile,
    (sources.sources?.accounts.find(each => each.accountId === account.accountId)?.calendars ?? [])
      .map((calendar): GoogleCalendar => ({ id: calendar.id, name: calendar.name, primary: calendar.primary }))])), [accounts, sources.sources]);
  const names = useMemo(() => new Map((sources.sources?.accounts ?? []).flatMap(account => account.calendars.map(calendar => [calendar.key, `${calendar.name} · ${account.email}`]))),
    [sources.sources]);
  const layer = useEventLayer({ accounts, calendars, body: grid, day: cursor, onChanged: meetings.refresh });
  const pickMeeting = (meeting: CalendarMeetingDto, click: MouseEvent<HTMLElement>) => layer.pick({
    profile: meeting.profile, color: `var(--label-${meeting.color})`, calendar: names.get(meeting.calendarKey) ?? '',
    event: { id: meeting.id, calendarId: meeting.calendarId, title: meeting.title, start: meeting.start, end: meeting.end, allDay: meeting.allDay,
      myReply: meeting.declined ? 'DECLINED' : meeting.invited ? 'NEEDS_ACTION' : null, mine: meeting.mine },
  }, click);
  const reminderPop = usePickPopover(grid, `${view}:${from}`);
  const shownReminders = sources.sources?.reminders === false ? [] : reminders;
  const openReminder = reminderPop.pick === null ? null : shownReminders.find(reminder => reminderKey(reminder) === reminderPop.pick?.ref) ?? null;
  const markPick = (ref: string, value: PickMark | null) => {
    if (value !== null) setClosedHere(current => new Set(current).add(ref));
    mark(ref, value);
  };
  const move = (next: { view?: CalendarView; cursor?: string }) => {
    if (next.view !== undefined) setView(next.view);
    if (next.cursor !== undefined) setCursor(next.cursor);
    setSheet(false);
    setStoryError(null);
    setReportError(null);
  };
  const openDay = (day: string) => move({ view: 'day', cursor: day });
  const closeForm = useCallback(() => setForm(null), []);
  const spanDays = data === null ? [] : [...data.days.values()].filter(day => day.day >= span.from && day.day <= span.to);
  const write = (which: ReportSpan, first: string) => {
    setReportError(null);
    reports.write(which, first).catch((failure: unknown) => setReportError(errorMessage(failure)));
  };
  // A click on Summarize drafts the span afresh, as it asks; a report the user changed, or one still being written, opens as it is.
  const summarize = (which: ReportSpan) => {
    const first = reportSpan(which, today).from;
    move({ view: which, cursor: today });
    setColumn('summary');
    void Promise.resolve().then(() => window.bridge.getReport(which, first)).then(found => {
      if (found !== null && (found.drafting || found.text !== found.drafted)) reports.keep(found);
      else write(which, first);
    }, (failure: unknown) => setReportError(errorMessage(failure)));
  };
  const shownReport = summary && sheet ? reports.report ?? null : null;
  const subjects = storySubjects(spanDays, today);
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
  const sheetView = shownReport !== null && (
    <ReportSheet key={`${shownReport.span}:${shownReport.start}:${shownReport.draftedAt}:${shownReport.drafting}`} report={shownReport} onClose={() => setSheet(false)}
      onWriteAgain={() => reports.write(shownReport.span, shownReport.start).then(() => undefined)} onSaved={reports.keep} />
  );
  // What the Calendar shows goes with a message sent from it, so the Assistant knows the view and the day.
  const screen = `calendar:${view}:${cursor}`;
  const assistant = useAssistant(column === 'assistant' && conversation !== null, conversation ?? blank);
  // The conversation shown in the column takes the composer's words; anything else starts a new one there.
  const talking = column === 'assistant' && conversation !== null;
  const askAssistant = (text: string) => {
    setAskError(null);
    const message = withAbout(about, text);
    if (talking) {
      setHistory(false);
      void assistant.send(message, [], screen).then(taken => {
        if (!taken) return;
        setDraft(current => current.trim() === text ? '' : current);
        setAbout(null);
      });
      return;
    }
    const begun = crypto.randomUUID();
    setConversation(begun);
    setOutgoing({ conversation: begun, text: message });
    setColumn('assistant');
    setHistory(false);
    setSheet(false);
    setDraft('');
    setAbout(null);
  };
  useEffect(() => {
    askRef.current = subject => {
      setFolded(false);
      const name = subject.title || '(no title)';
      setAbout({ kind: 'event', name, detail: subject.detail, words: `About the event "${name}", ${subject.detail}: ` });
      window.setTimeout(() => composer.current?.focus());
    };
  }, [askRef, setFolded]);
  // What the Calendar shows goes with a message sent from it, so the Assistant knows the view and the day.
  useEffect(() => setCalendarScreen(screen), [screen]);
  // A new conversation's first message goes once the column reads that conversation.
  const send = assistant.send;
  useEffect(() => {
    if (outgoing === null || outgoing.conversation !== conversation) return;
    setOutgoing(null);
    void send(outgoing.text, [], screen);
  }, [outgoing, conversation, send, screen]);
  useEffect(() => () => setCalendarScreen(null), []);
  // An event the Assistant offered opens in the editor here, filled in.
  const latestLayer = useRef(layer);
  useLayoutEffect(() => { latestLayer.current = layer; });
  useEffect(() => {
    setEventEditor((values, saved) => latestLayer.current.createFrom(values, saved));
    return () => setEventEditor(null);
  }, []);
  const side = column === 'assistant' ? <AssistantColumn conversation={conversation} chat={assistant.view} sending={assistant.sending} history={history} onHistory={setHistory}
    onOpen={setConversation} onBack={() => { setColumn('day'); setHistory(false); }} onRetry={assistant.retry} onRefresh={assistant.refresh} /> : summary && data !== null ? (
    <SummaryPanel span={view} from={span.from} to={span.to} label={spanLabel(view, cursor)} today={today} now={now} report={reports.report} days={spanDays}
      meetings={meetings.meetings ?? []} reminders={shownReminders} subjects={subjects} making={making} onBack={() => { setColumn('day'); setSheet(false); }}
      spanTab={spanTab} onSpan={which => { focusSpan.current = which !== view; move({ view: which }); }}
      onWrite={() => write(view, span.from)} onOpenReport={() => setSheet(true)} onMakeStory={makeStory} />
  ) : undefined;
  const gridProps: DayViewProps | null = data === null ? null : {
    day: cursor, data, now, meetings: meetings.meetings, problems: meetings.problems, showWork: sources.sources?.work ?? true, openMeeting: layer.open?.event.id ?? null,
    onPickMeeting: pickMeeting, gridRef: grid, onMark: markPick, onStart: start, reminders: shownReminders, openReminder: openReminder === null ? null : reminderKey(openReminder),
    onPickReminder: (reminder, click) => reminderPop.open(reminderKey(reminder), click),
    popover: <>
      {layer.popover}
      {openReminder !== null && reminderPop.pick !== null && (
        <ReminderPopover key={reminderKey(openReminder)} reminder={openReminder} place={reminderPop.pick} now={now} onClose={reminderPop.close}
          onEdit={() => { setForm({ reminder: openReminder }); reminderPop.close(); }} onChanged={remindersChanged} />
      )}
    </>,
    sheet: sheetView, side, folded, foot: (column === 'day' || assistantOn) && <div className="cal-foot">
      {column === 'day' && <SummarizeChips onSummarize={summarize} />}
      {assistantOn && <CalendarComposer draft={draft} about={about} onLeaveOut={() => setAbout(null)} placeholder={PLACEHOLDERS[column]} suggestion={column === 'day' ? DAY_SUGGESTION : null} reach={column === 'day'} busy={talking && (assistant.sending || assistant.busy)}
        error={askError ?? (talking ? assistant.error : null)} inputRef={composer} onDraft={setDraft} onSend={askAssistant} />}
    </div>,
  };
  return (
    <div className="cal-page">
      <header className="cal-top">
        <h1>Calendar</h1>
        {/* The kit's buttons set their display as !important, so a narrow page hides these through their box. */}
        <span className="cal-wide"><StarButton card={{ target: { kind: 'page', page: 'calendar' }, title: 'Calendar', meta: `${VIEWS.find(each => each.view === view)?.label ?? 'Day'} view` }} /></span>
        <div className="cal-seg" role="tablist" aria-label="Calendar view" onKeyDown={moveTab}>
          {VIEWS.map(({ view: each, label, icon: Icon }) => (
            <button key={each} type="button" role="tab" id={`${panelId}-${each}`} aria-controls={panelId} aria-selected={view === each} tabIndex={view === each ? 0 : -1}
              className="cal-seg__item" aria-label={label} title={label} onClick={() => move({ view: each })}>
              <Icon size={14} aria-hidden="true" /><span className="cal-label">{label}</span>
            </button>
          ))}
        </div>
        <div className="cal-steps">
          <button type="button" className="cal-step" title={`Previous ${step}`} aria-label={`Previous ${step}`} onClick={() => move({ cursor: stepCursor(view, cursor, -1) })}>
            <ChevronLeft size={16} aria-hidden="true" />
          </button>
          <button type="button" className="cal-step" title={`Next ${step}`} aria-label={`Next ${step}`} onClick={() => move({ cursor: stepCursor(view, cursor, 1) })}>
            <ChevronRight size={16} aria-hidden="true" />
          </button>
        </div>
        <Button variant="outline" size="sm" type="button" onClick={() => move({ cursor: today })}>Today</Button>
        <div className="cal-top__actions">
          <h2 className="cal-title">{viewTitle(view, cursor)}</h2>
          <Button variant="ghost" size="icon-sm" type="button" className="cal-quiet" aria-label="Refresh" title="Refresh calendar"
            aria-busy={loading} disabled={loading} onClick={refresh}>
            <RefreshCw aria-hidden="true" />
          </Button>
          <Button size="sm" variant="outline" type="button" aria-label="Reminder" title="Reminder" onClick={() => setForm({ reminder: null })}><AlarmClock aria-hidden="true" /><span className="cal-label">Reminder</span></Button>
          {accounts.length > 0 && <Button size="sm" type="button" aria-label="Event" title="Event" onClick={layer.create}><Plus aria-hidden="true" /><span className="cal-label">Event</span></Button>}
          <span className="cal-wide"><Button variant="ghost" size="icon-sm" type="button" className="cal-quiet" aria-expanded={!folded}
            aria-label={folded ? 'Show the right column' : 'Hide the right column'} title={folded ? 'Show the right column' : 'Hide the right column'} onClick={() => setFolded(!folded)}>
            {folded ? <PanelRightOpen aria-hidden="true" /> : <PanelRightClose aria-hidden="true" />}
          </Button></span>
        </div>
      </header>
      {(storyError ?? reportError) !== null && <div className="cal-note" role="alert">{storyError ?? reportError}</div>}
      {error !== null && <div className="cal-note cal-load-error" role="alert">
        <span>{data === null ? 'Couldn’t load the calendar.' : 'Couldn’t refresh. Showing the last loaded calendar.'} {error}</span>
        <Button variant="outline" size="sm" type="button" onClick={refresh}>Retry</Button>
      </div>}
      <div className="cal-body" id={panelId} role="tabpanel" aria-labelledby={`${panelId}-${view}`}>
        <Sources cursor={cursor} today={today} days={data?.days ?? null} sources={sources.sources} onShow={sources.show} onPick={setCursor}
          onMonth={steps => move({ cursor: stepCursor('month', cursor, steps) })} />
        {gridProps === null ? <main className="cal-main">
          {error === null && <div className="cal-loading" role="status">Loading calendar…</div>}
        </main> : view === 'day' ? (
          <DayView {...gridProps} />
        ) : view === 'week' ? (
          <WeekView {...gridProps} from={from} onSelect={setCursor} onOpenDay={openDay} />
        ) : (
          // The picked day becomes the one Day and Week open on.
          <MonthView {...gridProps} onSelect={setCursor} onOpenDay={openDay} />
        )}
      </div>
      {layer.dialog}
      {form !== null && <ReminderForm reminder={form.reminder} day={cursor} now={now} onClose={closeForm} onSaved={remindersChanged} />}
    </div>
  );
}
