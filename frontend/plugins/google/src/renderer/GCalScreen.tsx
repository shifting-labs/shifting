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
import { Button, Textarea } from '@shifting/ui/slate';
import {
  AlignLeft, Check, ChevronLeft, ChevronRight, CircleHelp, Clock, LoaderCircle, Mail, MapPin, Pencil, Plus, RefreshCw, Sparkles, SquareArrowOutUpRight,
  Trash2, Users, Video, X, XCircle,
} from 'lucide-react';
import { useCallback, useEffect, useMemo, useRef, useState, type CSSProperties, type MouseEvent } from 'react';
import { dayLayout, eventHours, type GoogleAccount, type GoogleCalendar, type GoogleEvent, type GoogleEventDetail, type GoogleEventDraft, type GoogleReply } from '../contracts';
import {
  clockOf, COLORS, coversDay, HOUR, instant, isoDay, onDay, parseDay, rangeTitle, shiftDay, shownDays, when,
} from './calendarFormat';
import { useGoogleHost } from './host';
import { People } from './MailComposer';
import PersonMark from './PersonMark';
import { useGoogle } from './useGoogle';

// Calendars and events stay in memory while Shifting runs; nothing is stored. Hidden calendars are a choice for this run too.
const calendarCache = new Map<string, GoogleCalendar[]>();
const eventCache = new Map<string, GoogleEvent[]>();
const hiddenCalendars = new Set<string>();

type Placed = { profile: string; event: GoogleEvent; color: string; calendar: string };
type Open = { profile: string; event: GoogleEvent; left: number; top: number; maxHeight: number };
type Form = { profile: string; calendarId: string; title: string; day: string; startTime: string; endTime: string; allDay: boolean; guests: string[]; description: string };
type Dialog = { form: Form; editing: GoogleEvent | null; review: boolean; saving: boolean; error: string | null };

const calendarKey = (profile: string, calendarId: string) => `${profile}|${calendarId}`;
const errorText = (cause: unknown, fallback: string) => cause instanceof Error ? cause.message : fallback;
const REPLY_WORD: Record<Exclude<GoogleReply, 'NEEDS_ACTION'>, string> = { ACCEPTED: 'Yes', DECLINED: 'No', TENTATIVE: 'Maybe' };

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
  const [open, setOpen] = useState<Open | null>(null);
  const [detail, setDetail] = useState<GoogleEventDetail | null>(null);
  const [detailError, setDetailError] = useState<string | null>(null);
  const [review, setReview] = useState<{ kind: 'reply'; reply: Exclude<GoogleReply, 'NEEDS_ACTION'> } | { kind: 'delete' } | null>(null);
  const [writing, setWriting] = useState(false);
  const [writeError, setWriteError] = useState<string | null>(null);
  const [dialog, setDialog] = useState<Dialog | null>(null);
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

  const pick = (item: Placed, click: MouseEvent<HTMLButtonElement>) => {
    const host = body.current?.getBoundingClientRect();
    const rect = click.currentTarget.getBoundingClientRect();
    if (!host) return;
    const width = Math.min(380, host.width - 32);
    const left = rect.left - host.left - width - 12 >= 8 ? rect.left - host.left - width - 12 : Math.min(rect.right - host.left + 12, host.width - width - 8);
    // Beside the event, and high enough that a long invite fits; it scrolls only when the window is shorter than the invite.
    const top = Math.max(12, Math.min(rect.top - host.top - 40, host.height - 640));
    setOpen({ profile: item.profile, event: item.event, left: Math.max(8, left), top, maxHeight: host.height - top - 12 });
    setDetail(null); setDetailError(null); setReview(null); setWriteError(null);
    bridge.readGoogleEvent(item.profile, item.event.calendarId, item.event.id)
      .then(read => setDetail(read)).catch(cause => setDetailError(errorText(cause, 'The event could not be read.')));
  };
  const close = () => { setOpen(null); setDetail(null); setReview(null); setWriteError(null); };

  const write = async (action: () => Promise<void>) => {
    setWriting(true); setWriteError(null);
    try { await action(); close(); await load(true); } catch (cause) { setWriteError(errorText(cause, 'Google Calendar did not take that change.')); } finally { setWriting(false); }
  };

  const newForm = (): Form => {
    const account = accounts[0];
    const primary = (calendars[account?.profile ?? ''] ?? []).find(calendar => calendar.primary);
    return { profile: account?.profile ?? '', calendarId: primary?.id ?? 'primary', title: '', day: view === 'day' ? cursor : today, startTime: '14:00', endTime: '14:45',
      allDay: false, guests: [], description: '' };
  };
  const editForm = (item: GoogleEventDetail, profile: string): Form => ({
    profile, calendarId: item.event.calendarId, title: item.event.title, description: item.description,
    day: item.event.allDay ? item.event.start : isoDay(new Date(item.event.start)), allDay: item.event.allDay,
    startTime: item.event.allDay ? '09:00' : clockOf(item.event.start), endTime: item.event.allDay ? '10:00' : clockOf(item.event.end),
    guests: item.attendees.filter(person => !person.self).map(person => person.email),
  });
  const draftOf = (form: Form): GoogleEventDraft => ({
    calendarId: form.calendarId, title: form.title.trim(), description: form.description, allDay: form.allDay, attendees: form.guests,
    start: form.allDay ? form.day : instant(form.day, form.startTime), end: form.allDay ? shiftDay(form.day, 1) : instant(form.day, form.endTime),
  });
  const save = async () => {
    if (!dialog) return;
    const { form, editing } = dialog;
    setDialog({ ...dialog, saving: true, error: null });
    try {
      if (editing) await bridge.updateGoogleEvent(form.profile, editing.id, draftOf(form));
      else await bridge.createGoogleEvent(form.profile, draftOf(form));
      setDialog(null); close(); await load(true);
    } catch (cause) {
      setDialog(value => value && { ...value, saving: false, error: errorText(cause, 'Google Calendar did not save it.') });
    }
  };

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
        onClick={() => { close(); setDialog({ form: newForm(), editing: null, review: false, saving: false, error: null }); }}><Plus aria-hidden="true" />New event</Button>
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
            return <button type="button" className={`gw-allday${open?.event.id === item.event.id ? ' is-on' : ''}`} key={`${item.profile}|${item.event.calendarId}|${item.event.id}`}
              style={style({ '--c': item.color, gridColumn: `${first + 2} / ${last + 3}`, gridRow: row + 1 })} title={item.event.title} onClick={click => pick(item, click)}>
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
                    className={`gw-ev${invite ? ' is-invite' : ''}${item.event.myReply === 'DECLINED' ? ' is-declined' : ''}${open?.event.id === item.event.id ? ' is-on' : ''}`}
                    style={style({ '--c': item.color, top: start * HOUR + 1, height, left: `calc(${layout[index].column * 100 / layout[index].columns}% + 2px)`,
                      width: `calc(${100 / layout[index].columns}% - 4px)` })}
                    aria-label={label} title={label} onClick={click => pick(item, click)}>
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

        {open && <EventPopover open={open} detail={detail} error={detailError} review={review} writing={writing} writeError={writeError}
          color={placed.find(item => item.event.id === open.event.id)?.color ?? 'var(--label-gray)'}
          calendar={placed.find(item => item.event.id === open.event.id)?.calendar ?? ''}
          onClose={close} onReview={setReview}
          onReply={reply => { void write(() => bridge.answerGoogleInvite(open.profile, open.event.calendarId, open.event.id, reply)); }}
          onDelete={() => { void write(() => bridge.deleteGoogleEvent(open.profile, open.event.calendarId, open.event.id)); }}
          onEdit={() => { if (detail) setDialog({ form: editForm(detail, open.profile), editing: detail.event, review: false, saving: false, error: null }); }} />}
      </section>
    </div>

    {dialog && <EventDialog dialog={dialog} accounts={accounts} calendars={calendars} onChange={setDialog} onSave={() => { void save(); }} onClose={() => setDialog(null)} />}
  </main>;
}

function EventPopover({ open, detail, error, review, writing, writeError, color, calendar, onClose, onReview, onReply, onDelete, onEdit }: {
  open: Open; detail: GoogleEventDetail | null; error: string | null;
  review: { kind: 'reply'; reply: Exclude<GoogleReply, 'NEEDS_ACTION'> } | { kind: 'delete' } | null; writing: boolean; writeError: string | null;
  color: string; calendar: string; onClose: () => void; onReview: (review: { kind: 'reply'; reply: Exclude<GoogleReply, 'NEEDS_ACTION'> } | { kind: 'delete' } | null) => void;
  onReply: (reply: Exclude<GoogleReply, 'NEEDS_ACTION'>) => void; onDelete: () => void; onEdit: () => void;
}) {
  const host = useGoogleHost();
  const [allGuests, setAllGuests] = useState(false);
  const [allText, setAllText] = useState(false);
  const event = detail?.event ?? open.event;
  const invite = event.myReply !== null && !event.mine;
  const guests = detail?.attendees ?? [];
  const tally = (reply: GoogleReply) => guests.filter(person => person.reply === reply).length;
  const yes = tally('ACCEPTED'); const no = tally('DECLINED'); const waiting = tally('NEEDS_ACTION') + tally('TENTATIVE');
  const others = guests.filter(person => !person.self).length;
  const ask = host.askAbout && <Button variant="ghost" size="sm" type="button" className={`gw-ask${host.askBlocked ? ' gw-blocked' : ''}`}
    aria-disabled={host.askBlocked !== undefined} title={host.askBlocked ?? 'Start a task with your default agent, with Google Workspace picked and this event named'}
    onClick={() => !host.askBlocked && host.askAbout?.({ kind: 'event', profile: open.profile, id: event.id, title: event.title, detail: when(event) })}><Sparkles aria-hidden="true" className="gw-ai" />Ask about this</Button>;
  return <div className="gw-pop" role="dialog" aria-label={event.title || 'Event'} style={{ left: open.left, top: open.top, maxHeight: open.maxHeight }}>
    <div className="gw-pop-head">
      <span className="gw-sw" style={{ '--c': color } as CSSProperties} aria-hidden="true" />
      <span className="gw-cap gw-cut gw-grow">{calendar}</span>
      {detail?.editable && <>
        <Button variant="ghost" size="icon-sm" type="button" className="gw-quiet" aria-label="Edit event" title="Edit event" onClick={onEdit}><Pencil aria-hidden="true" /></Button>
        <Button variant="ghost" size="icon-sm" type="button" className="gw-quiet" aria-label="Delete event" title="Delete event" onClick={() => onReview({ kind: 'delete' })}>
          <Trash2 aria-hidden="true" /></Button>
      </>}
      {detail?.link && <Button variant="ghost" size="icon-sm" type="button" className="gw-quiet" aria-label="Open in Google Calendar" title="Open in Google Calendar"
        onClick={() => { if (detail.link) void host.openExternal(detail.link); }}><SquareArrowOutUpRight aria-hidden="true" /></Button>}
      <Button variant="ghost" size="icon-sm" type="button" className="gw-quiet" aria-label="Close" title="Close" onClick={onClose}><X aria-hidden="true" /></Button>
    </div>
    <div className="gw-pop-body">
      <h3>{event.title || '(no title)'}</h3>
      <div className="gw-prow"><Clock aria-hidden="true" /><span>{when(event)}</span></div>
      {error && <p className="gw-sm gw-bad gw-wrap" role="alert">{error}</p>}
      {!detail && !error && <p className="gw-cap"><LoaderCircle className="gw-spin" aria-hidden="true" />Reading the event</p>}
      {detail?.video && <div className="gw-prow"><Video aria-hidden="true" /><span className="gw-min">
        <button type="button" className="gw-link" onClick={() => { if (detail.video) void host.openExternal(detail.video); }}>Join the video call</button>
        <span className="gw-cap gw-cut gw-block">{detail.video.replace(/^https:\/\//, '')}</span></span></div>}
      {detail?.place && <div className="gw-prow"><MapPin aria-hidden="true" /><span className="gw-wrap">{detail.place}</span></div>}
      {detail && detail.organizer.email && !detail.organizer.email.endsWith('calendar.google.com') && <div className="gw-prow"><Users aria-hidden="true" />
        <span className="gw-min">
          {guests.length > 0 && <span className="gw-guests" title={`${yes} yes, ${no} no, ${waiting} waiting`}>
            <span>{guests.length === 1 ? '1 guest' : `${guests.length} guests`}</span>
            <span className="gw-tally"><span><Check aria-hidden="true" className="gw-good" />{yes}</span>
              {no > 0 && <span><X aria-hidden="true" className="gw-bad" />{no}</span>}{waiting > 0 && <span><CircleHelp aria-hidden="true" />{waiting}</span>}</span>
          </span>}
          <ul className="gw-people-list">
            {(allGuests ? guests : guests.slice(0, 4)).map(person => <li className="gw-line" key={person.email}>
              <span className="gw-badged"><PersonMark size={24} /><span className={`gw-reply is-${person.reply.toLowerCase()}`} title={person.reply === 'ACCEPTED' ? 'Yes'
                : person.reply === 'DECLINED' ? 'No' : person.reply === 'TENTATIVE' ? 'Maybe' : 'Waiting'}>
                {person.reply === 'ACCEPTED' ? <Check aria-hidden="true" /> : person.reply === 'DECLINED' ? <X aria-hidden="true" /> : <CircleHelp aria-hidden="true" />}</span></span>
              <span className="gw-cut">{person.name || person.email}{person.self ? ' (you)' : ''}</span>
              <span className="gw-cap">{person.organizer ? 'Organiser' : person.optional ? 'Optional' : ''}</span>
            </li>)}
            {guests.length === 0 && <li className="gw-line"><PersonMark size={24} /><span className="gw-cut">{detail.organizer.name || detail.organizer.email}</span>
              <span className="gw-cap">Organiser</span></li>}
            {!allGuests && guests.length > 4 && <li><button type="button" className="gw-link gw-sm" onClick={() => setAllGuests(true)}>{guests.length - 4} more</button></li>}
          </ul>
        </span></div>}
      {detail?.description && <div className="gw-prow"><AlignLeft aria-hidden="true" /><span className="gw-min">
        <span className={`gw-desc${allText ? '' : ' is-folded'}`}>{detail.description}</span>
        {detail.description.length > 160 && <button type="button" className="gw-link gw-sm" onClick={() => setAllText(value => !value)}>{allText ? 'Less' : 'More'}</button>}
      </span></div>}
    </div>
    {writeError && <p className="gw-pop-error gw-sm gw-bad gw-wrap" role="alert">{writeError}</p>}
    {review?.kind === 'reply' && detail && <div className="gw-pop-foot gw-pop-review">
      <div className="gw-line gw-top"><span className={`gw-tile ${review.reply === 'DECLINED' ? 'is-bad' : review.reply === 'ACCEPTED' ? 'is-good' : 'is-info'}`}>
        {review.reply === 'ACCEPTED' ? <Check aria-hidden="true" /> : review.reply === 'DECLINED' ? <X aria-hidden="true" /> : <CircleHelp aria-hidden="true" />}</span>
        <span className="gw-stack-2"><span>Reply {REPLY_WORD[review.reply]} to {event.title || 'this event'}</span>
          <span className="gw-sub">{detail.organizer.name || detail.organizer.email || 'The organiser'} sees your reply. Other guests see it in the guest list.</span></span></div>
      <div className="gw-pop-buttons"><Button variant="outline" size="sm" type="button" disabled={writing} onClick={() => onReview(null)}>Cancel</Button>
        <Button size="sm" type="button" disabled={writing} onClick={() => onReply(review.reply)}>{writing && <LoaderCircle className="gw-spin" aria-hidden="true" />}Send reply</Button></div>
    </div>}
    {review?.kind === 'delete' && <div className="gw-pop-foot gw-pop-review">
      <div className="gw-line gw-top"><span className="gw-tile is-bad"><Trash2 aria-hidden="true" /></span>
        <span className="gw-stack-2"><span>Delete {event.title || 'this event'}?</span>
          <span className="gw-sub">{when(event)}.{others > 0 ? ` Google doesn't email your ${others === 1 ? 'guest' : `${others} guests`} about it.` : ''}</span></span></div>
      <div className="gw-pop-buttons"><Button variant="outline" size="sm" type="button" disabled={writing} onClick={() => onReview(null)}>Cancel</Button>
        <Button variant="destructive" size="sm" type="button" disabled={writing} onClick={onDelete}>{writing && <LoaderCircle className="gw-spin" aria-hidden="true" />}Yes, delete event</Button></div>
    </div>}
    {!review && detail && (invite ? <div className="gw-pop-foot">
      <span className="gw-muted">Going?</span>
      {(['ACCEPTED', 'DECLINED', 'TENTATIVE'] as const).map(reply => <Button key={reply} variant="outline" size="sm" type="button" aria-pressed={event.myReply === reply}
        className={event.myReply === reply ? 'gw-picked' : ''} onClick={() => onReview({ kind: 'reply', reply })}>{REPLY_WORD[reply]}</Button>)}
      <span className="gw-grow" />{ask}
    </div> : ask && <div className="gw-pop-foot gw-end">{ask}</div>)}
  </div>;
}

function EventDialog({ dialog, accounts, calendars, onChange, onSave, onClose }: {
  dialog: Dialog; accounts: GoogleAccount[]; calendars: Record<string, GoogleCalendar[]>;
  onChange: (dialog: Dialog) => void; onSave: () => void; onClose: () => void;
}) {
  const { form, editing } = dialog;
  const set = (change: Partial<Form>) => onChange({ ...dialog, form: { ...form, ...change } });
  const valid = form.title.trim().length > 0 && (form.allDay || form.endTime > form.startTime);
  const owner = accounts.find(account => account.profile === form.profile);
  const calendarName = (calendars[form.profile] ?? []).find(calendar => calendar.id === form.calendarId)?.name ?? form.calendarId;
  const title = dialog.review ? (editing ? 'Review the change' : 'Review the new event') : editing ? 'Edit event' : 'New event';
  const preview: GoogleEvent = { id: '', calendarId: form.calendarId, title: form.title, allDay: form.allDay, myReply: null, mine: true,
    start: form.allDay ? form.day : instant(form.day, form.startTime), end: form.allDay ? shiftDay(form.day, 1) : instant(form.day, form.endTime) };
  return <div className="gw-scrim">
    <form className="gw-dialog" aria-label={title} onSubmit={submit => { submit.preventDefault(); if (dialog.review) onSave(); else if (valid) onChange({ ...dialog, review: true }); }}>
      <div className="gw-dialog-head"><h3>{title}</h3>
        <Button variant="ghost" size="icon-sm" type="button" className="gw-quiet" aria-label="Close" onClick={onClose}><X aria-hidden="true" /></Button></div>
      {!dialog.review ? <div className="gw-dialog-body">
        <label className="gw-label"><span>Title</span><input className="gw-input" aria-label="Title" value={form.title} onChange={change => set({ title: change.target.value })} /></label>
        <div className="gw-when">
          <label className="gw-label gw-grow"><span>Date</span><input className="gw-input" type="date" aria-label="Date" value={form.day} onChange={change => set({ day: change.target.value })} /></label>
          {!form.allDay && <>
            <label className="gw-label gw-time"><span>Starts</span><input className="gw-input" type="time" aria-label="Starts" value={form.startTime} onChange={change => set({ startTime: change.target.value })} /></label>
            <label className="gw-label gw-time"><span>Ends</span><input className="gw-input" type="time" aria-label="Ends" value={form.endTime} onChange={change => set({ endTime: change.target.value })} /></label>
          </>}
          <label className="gw-check"><input type="checkbox" checked={form.allDay} onChange={change => set({ allDay: change.target.checked })} />All day</label>
        </div>
        <label className="gw-label"><span>Calendar</span>
          <select className="gw-input" aria-label="Calendar" value={`${form.profile}|${form.calendarId}`} disabled={editing !== null}
            onChange={change => { const [profile, ...rest] = change.target.value.split('|'); set({ profile, calendarId: rest.join('|') }); }}>
            {accounts.map(account => (calendars[account.profile] ?? []).map(calendar => <option key={`${account.profile}|${calendar.id}`} value={`${account.profile}|${calendar.id}`}>
              {calendar.name} · {account.email}</option>))}
          </select></label>
        <People label="Guests" people={form.guests} onChange={guests => set({ guests })} />
        <label className="gw-label"><span>Description</span>
          <Textarea aria-label="Description" rows={3} value={form.description} onChange={change => set({ description: change.target.value })} /></label>
      </div> : <div className="gw-dialog-body">
        <div className="gw-review">
          <div className="gw-line gw-strong">{form.title.trim()}</div>
          <div className="gw-prow"><Clock aria-hidden="true" /><span>{when(preview)}</span></div>
          <div className="gw-prow"><Users aria-hidden="true" /><span className="gw-wrap">{form.guests.length ? form.guests.join(', ') : 'No guests'}</span></div>
          <div className="gw-prow"><Mail aria-hidden="true" /><span className="gw-cut">{calendarName} · {owner?.email}</span></div>
          {form.description && <div className="gw-prow"><AlignLeft aria-hidden="true" /><span className="gw-muted gw-wrap">{form.description}</span></div>}
        </div>
        {form.guests.length > 0 && <div className="gw-line gw-top"><span className={`gw-tile ${editing ? '' : 'is-info'}`}><Mail aria-hidden="true" /></span>
          <span className="gw-stack-2">{editing ? <><span>Your guests aren't emailed about this change</span><span className="gw-sub">They see it in their calendars.</span></>
            : <><span>{form.guests.length === 1 ? `${form.guests[0]} gets` : `${form.guests.length} guests get`} an invitation email</span>
              <span className="gw-sub">From {owner?.email}, as soon as you save.</span></>}</span></div>}
        {dialog.error && <div className="gw-line gw-top" role="alert"><span className="gw-tile is-bad"><XCircle aria-hidden="true" /></span>
          <span className="gw-stack-2"><span>Not saved.</span><span className="gw-sub gw-wrap">{dialog.error}</span></span></div>}
      </div>}
      <div className="gw-dialog-foot">
        {dialog.review ? <>
          <Button variant="outline" size="sm" type="button" disabled={dialog.saving} onClick={() => onChange({ ...dialog, review: false, error: null })}>Edit</Button>
          <Button size="sm" type="submit" disabled={dialog.saving}>{dialog.saving && <LoaderCircle className="gw-spin" aria-hidden="true" />}
            {editing ? 'Save' : form.guests.length ? 'Save and invite' : 'Save'}</Button>
        </> : <>
          <Button variant="ghost" size="sm" type="button" className="gw-quiet" onClick={onClose}>Cancel</Button>
          <Button size="sm" type="submit" disabled={!valid}>Review</Button>
        </>}
      </div>
    </form>
  </div>;
}
