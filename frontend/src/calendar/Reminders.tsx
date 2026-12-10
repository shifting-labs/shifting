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
import { AlarmClock, Bell, CalendarDays, Check, Link2, Monitor, Repeat, Smartphone, Trash2, X } from 'lucide-react';
import { useEffect, useRef, useState, type FocusEvent, type FormEvent, type KeyboardEvent as KeyEvent, type MouseEvent, type ReactNode } from 'react';
import { errorMessage } from '../errorMessage';
import { ringsAt } from '../notices/contracts';
import { isoDay } from '../recent/model';
import type { ReminderDraft, ReminderDto, ReminderRepeat } from '../types';
import { HOUR, clock24, hoursOf } from './day';
import { sameMonth, stepCursor, weekdayDate } from './model';
import { MonthGrid } from './Sources';

export const ALARMS: { minutes: number; label: string }[] = [
  { minutes: 0, label: 'At the time' }, { minutes: 5, label: '5 min before' }, { minutes: 10, label: '10 min before' },
  { minutes: 30, label: '30 min before' }, { minutes: 60, label: '1 hour before' },
];
const REPEATS: { repeat: ReminderRepeat; label: string }[] = [
  { repeat: 'NEVER', label: 'Never' }, { repeat: 'DAILY', label: 'Every day' }, { repeat: 'WEEKDAYS', label: 'Every weekday' }, { repeat: 'WEEKLY', label: 'Every week' },
];

/** A reminder at one of its times; a repeating one is listed once per time. */
export const reminderKey = (reminder: ReminderDto): string => `${reminder.id}|${reminder.at}`;

export const remindersOn = (reminders: ReminderDto[], day: string): ReminderDto[] => reminders.filter(reminder => isoDay(new Date(reminder.at)) === day);

/** Whether its alarm is going off now: not done, and its time has come. */
export const ringing = (reminder: ReminderDto, now: Date): boolean => reminder.doneAt === null && ringsAt(reminder) <= now.getTime();

/** A reminder on the hours: an amber pill at its time, struck through once done. */
export function ReminderPill({ reminder, now, open, onPick }: { reminder: ReminderDto; now: Date; open: boolean; onPick: (click: MouseEvent<HTMLElement>) => void }) {
  const done = reminder.doneAt !== null;
  const label = `Reminder: ${reminder.title}, ${clock24(reminder.at)}${done ? ', done' : ringing(reminder, now) ? ', ringing' : ''}`;
  return (
    <button type="button" className={`cal-rem${done ? ' is-done' : ''}${open ? ' is-on' : ''}`} style={{ top: hoursOf(reminder.at) * HOUR - 12 }}
      aria-label={label} title={label} onClick={onPick}>
      <AlarmClock size={14} aria-hidden="true" /><span className="cal-rem__title">{reminder.title}</span><span className="cal-rem__time">{clock24(reminder.at)}</span>
    </button>
  );
}

/** An open reminder's card: what and when, then Done, Snooze while it rings, Edit and Delete. */
export function ReminderPopover({ reminder, place, now, onClose, onEdit, onChanged }: {
  reminder: ReminderDto; place: { top: number; left: number }; now: Date; onClose: () => void; onEdit: () => void; onChanged: () => void;
}) {
  const [deleting, setDeleting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const run = (action: Promise<unknown>) => {
    setError(null);
    action.then(() => { onChanged(); onClose(); }, (failure: unknown) => setError(errorMessage(failure)));
  };
  const repeat = REPEATS.find(each => each.repeat === reminder.repeat);
  const alarm = ALARMS.find(each => each.minutes === reminder.alarmMinutes);
  return (
    <div className="cal-pickpop cal-rempop" role="dialog" aria-label={reminder.title} style={{ top: place.top, left: place.left }}>
      <button type="button" className="cal-pickpop__close" aria-label="Close" title="Close" onClick={onClose}><X size={14} aria-hidden="true" /></button>
      <div className="cal-rempop__title"><AlarmClock size={16} aria-hidden="true" /><span>{reminder.title}</span></div>
      <div className="cal-muted cal-small">
        {weekdayDate(isoDay(new Date(reminder.at)))} · {clock24(reminder.at)}{alarm !== undefined && alarm.minutes > 0 ? ` · alarm ${alarm.label}` : ''}
        {reminder.repeat !== 'NEVER' && repeat !== undefined && <> · <Repeat size={12} aria-hidden="true" /> {repeat.label}</>}
      </div>
      {reminder.link !== null && <div className="cal-rempop__link"><Link2 size={14} aria-hidden="true" /><span className="cal-cut">{reminder.link.ref} · {reminder.link.title}</span></div>}
      {reminder.note !== '' && <p className="cal-rempop__note">{reminder.note}</p>}
      {deleting ? (
        <div className="cal-rempop__actions">
          <span className="cal-small">Delete this reminder{reminder.repeat === 'NEVER' ? '' : ' and every time it repeats'}?</span>
          <Button size="sm" variant="destructive" type="button" onClick={() => run(window.bridge.deleteReminder(reminder.id))}>Delete</Button>
          <Button size="sm" variant="ghost" type="button" onClick={() => setDeleting(false)}>Keep</Button>
        </div>
      ) : (
        <div className="cal-rempop__actions">
          {reminder.doneAt === null ? (
            <Button size="sm" type="button" onClick={() => run(window.bridge.reminderDone(reminder.id))}><Check size={14} aria-hidden="true" />Done</Button>
          ) : <span className="cal-muted cal-small">Done</span>}
          {ringing(reminder, now) && (
            <Button size="sm" variant="outline" type="button" onClick={() => run(window.bridge.snoozeReminder(reminder.id))}>Snooze 10 min</Button>
          )}
          <Button size="sm" variant="ghost" type="button" onClick={onEdit}>Edit</Button>
          <Button size="icon-sm" variant="ghost" type="button" className="cal-rempop__delete" aria-label="Delete reminder" title="Delete reminder" onClick={() => setDeleting(true)}>
            <Trash2 aria-hidden="true" />
          </Button>
        </div>
      )}
      {error !== null && <p className="cal-note" role="alert">{error}</p>}
    </div>
  );
}

/** The next whole half hour on a day: now's on today, the morning's start on any other day. */
export function nextSlot(day: string, now: Date): string {
  if (day !== isoDay(now)) return '09:00';
  const minutes = Math.min(23 * 60 + 30, Math.ceil((now.getHours() * 60 + now.getMinutes() + 1) / 30) * 30);
  return `${String(Math.floor(minutes / 60)).padStart(2, '0')}:${String(minutes % 60).padStart(2, '0')}`;
}

/** New reminder, or Edit reminder: what, a note, what it links to, when, its alarm and repeat, and where it rings. */
export function ReminderForm({ reminder, day, now, onClose, onSaved }: {
  reminder: ReminderDto | null; day: string; now: Date; onClose: () => void; onSaved: () => void;
}) {
  const start = reminder === null ? null : new Date(reminder.at);
  const [title, setTitle] = useState(reminder?.title ?? '');
  const [note, setNote] = useState(reminder?.note ?? '');
  const [link, setLink] = useState(reminder?.link ?? null);
  const [date, setDate] = useState(start === null ? day : isoDay(start));
  const [time, setTime] = useState(start === null ? nextSlot(day, now) : clock24(start));
  const [alarm, setAlarm] = useState(reminder?.alarmMinutes ?? 0);
  const [repeat, setRepeat] = useState<ReminderRepeat>(reminder?.repeat ?? 'NEVER');
  const [mac, setMac] = useState(reminder?.notifyMac ?? true);
  const [phone, setPhone] = useState(reminder?.notifyPhone ?? true);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const first = useRef<HTMLInputElement>(null);
  useEffect(() => {
    first.current?.focus();
    const onKey = (event: KeyboardEvent) => { if (event.key === 'Escape') onClose(); };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [onClose]);
  const at = new Date(`${date}T${time}`);
  const ready = title.trim() !== '' && CLOCK.test(time) && !Number.isNaN(at.getTime());
  const save = (event: FormEvent) => {
    event.preventDefault();
    if (!ready || saving) return;
    const draft: ReminderDraft = { title: title.trim(), note: note.trim(), link, at: at.toISOString(), alarmMinutes: alarm, repeat, notifyMac: mac, notifyPhone: phone };
    setSaving(true);
    setError(null);
    window.bridge.saveReminder(draft, reminder?.id).then(() => { onSaved(); onClose(); }, (failure: unknown) => { setError(errorMessage(failure)); setSaving(false); });
  };
  return (
    <div className="cal-scrim" onMouseDown={event => { if (event.target === event.currentTarget) onClose(); }}>
      <form className="cal-dialog" aria-labelledby="cal-rem-heading" onSubmit={save}>
        <div className="cal-dialog__head">
          <AlarmClock size={16} className="cal-ink is-yellow" aria-hidden="true" />
          <h2 id="cal-rem-heading">{reminder === null ? 'New reminder' : 'Edit reminder'}</h2>
          <button type="button" className="cal-pickpop__close" aria-label="Close" title="Close" onClick={onClose}><X size={14} aria-hidden="true" /></button>
        </div>
        <label className="cal-field">
          <span className="cal-field__label">What</span>
          <input ref={first} className="cal-input" value={title} maxLength={300} onChange={event => setTitle(event.target.value)} />
        </label>
        <label className="cal-field">
          <span className="cal-field__label">Note</span>
          <textarea className="cal-input is-note" rows={2} value={note} maxLength={4000} onChange={event => setNote(event.target.value)} />
        </label>
        {link !== null && (
          <div className="cal-field">
            <span className="cal-field__label">Linked to</span>
            <span className="cal-linkchip"><Link2 size={14} aria-hidden="true" /><span className="cal-cut">{link.ref} · {link.title}</span>
              <button type="button" aria-label="Remove link" title="Remove link" onClick={() => setLink(null)}><X size={12} aria-hidden="true" /></button></span>
          </div>
        )}
        <div className="cal-dialog__grid">
          <div className="cal-field"><label className="cal-field__label" htmlFor="cal-rem-day">Day</label>
            <DayField id="cal-rem-day" value={date} today={isoDay(now)} onChange={setDate} /></div>
          <div className="cal-field"><label className="cal-field__label" htmlFor="cal-rem-time">Time</label>
            <TimeField id="cal-rem-time" value={time} onChange={setTime} /></div>
          <label className="cal-field"><span className="cal-field__label">Alarm</span>
            <select className="cal-input" value={alarm} onChange={event => setAlarm(Number(event.target.value))}>
              {ALARMS.map(each => <option key={each.minutes} value={each.minutes}>{each.label}</option>)}
            </select></label>
          <label className="cal-field"><span className="cal-field__label">Repeat</span>
            <select className="cal-input" value={repeat} onChange={event => setRepeat(event.target.value as ReminderRepeat)}>
              {REPEATS.map(each => <option key={each.repeat} value={each.repeat}>{each.label}</option>)}
            </select></label>
        </div>
        <div className="cal-field">
          <span className="cal-field__label">Notify on</span>
          <Toggle icon={<Monitor size={16} aria-hidden="true" />} name="This Mac" on={mac} onChange={setMac} />
          <Toggle icon={<Smartphone size={16} aria-hidden="true" />} name="iPhone" on={phone} onChange={setPhone} />
        </div>
        {error !== null && <p className="cal-note" role="alert">{error}</p>}
        <div className="cal-dialog__actions">
          <Button variant="ghost" size="sm" type="button" onClick={onClose}>Cancel</Button>
          <Button size="sm" type="submit" disabled={!ready || saving}><Bell size={14} aria-hidden="true" />{saving ? 'Saving…' : 'Save reminder'}</Button>
        </div>
      </form>
    </div>
  );
}

const CLOCK = /^([01]\d|2[0-3]):[0-5]\d$/;
const TIMES = Array.from({ length: 96 }, (_, index) => `${String(Math.floor(index / 4)).padStart(2, '0')}:${String(index % 4 * 15).padStart(2, '0')}`);

/** A field's own list closes when focus leaves the field. */
const leaves = (close: () => void) => (event: FocusEvent<HTMLElement>) => { if (!event.currentTarget.contains(event.relatedTarget)) close(); };

// The system's date and time pickers paint the chosen value blue whatever the page's colours, so the form draws its own.
function DayField({ id, value, today, onChange }: { id: string; value: string; today: string; onChange: (day: string) => void }) {
  const [month, setMonth] = useState<string | null>(null);
  const year = value.slice(0, 4) === today.slice(0, 4) ? '' : `, ${value.slice(0, 4)}`;
  return (
    <div className="cal-drop" onBlur={leaves(() => setMonth(null))}
      onKeyDown={event => { if (event.key === 'Escape' && month !== null) { event.stopPropagation(); setMonth(null); } }}>
      <button id={id} type="button" className="cal-input cal-drop__button" aria-haspopup="dialog" aria-expanded={month !== null}
        onClick={() => setMonth(month === null ? value : null)}>
        {weekdayDate(value)}{year}<CalendarDays size={14} aria-hidden="true" />
      </button>
      {month !== null && (
        <div className="cal-drop__pop cal-mini" role="dialog" aria-label="Choose a day" onMouseDown={event => event.preventDefault()}>
          <MonthGrid month={month} onMonth={steps => setMonth(stepCursor('month', month, steps))} day={day => (
            <button key={day} type="button" aria-label={weekdayDate(day)} aria-pressed={day === value}
              className={`cal-mini__day${day === today ? ' is-today' : ''}${day === value ? ' is-cursor' : ''}${sameMonth(day, month) ? '' : ' is-outside'}`}
              onClick={() => { onChange(day); setMonth(null); }}>
              {Number(day.slice(8))}
            </button>
          )} />
        </div>
      )}
    </div>
  );
}

/** A time to type, or to choose from every quarter hour. */
function TimeField({ id, value, onChange }: { id: string; value: string; onChange: (time: string) => void }) {
  const [open, setOpen] = useState(false);
  const list = useRef<HTMLUListElement>(null);
  const near = TIMES.find(each => each >= value) ?? TIMES[TIMES.length - 1];
  useEffect(() => {
    const item = list.current?.querySelector<HTMLElement>(`[data-time="${near}"]`);
    if (open && list.current && item) list.current.scrollTop = item.offsetTop - (list.current.clientHeight - item.offsetHeight) / 2;
  }, [open, near]);
  const key = (event: KeyEvent<HTMLInputElement>) => {
    if (event.key === 'Escape' && open) {
      event.stopPropagation();
      setOpen(false);
    } else if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault();
      const next = event.key === 'ArrowDown' ? TIMES.find(each => each > value) : TIMES.findLast(each => each < value);
      if (next !== undefined) onChange(next);
      setOpen(true);
    }
  };
  return (
    <div className="cal-drop" onBlur={leaves(() => setOpen(false))}>
      <input id={id} className="cal-input is-mono" required value={value} maxLength={5} autoComplete="off" role="combobox" aria-expanded={open} aria-controls={`${id}-list`}
        onFocus={() => setOpen(true)} onMouseDown={() => setOpen(true)} onKeyDown={key} onChange={event => onChange(event.target.value)} />
      {open && (
        <ul id={`${id}-list`} ref={list} className="cal-drop__pop is-list" role="listbox" aria-label="Times" onMouseDown={event => event.preventDefault()}>
          {TIMES.map(each => (
            <li key={each} role="option" aria-selected={each === value} data-time={each} className="cal-drop__item" onClick={() => { onChange(each); setOpen(false); }}>{each}</li>
          ))}
        </ul>
      )}
    </div>
  );
}

function Toggle({ icon, name, on, onChange }: { icon: ReactNode; name: string; on: boolean; onChange: (on: boolean) => void }) {
  return (
    <div className="cal-toggle">
      {icon}<span>{name}</span>
      <button type="button" role="switch" aria-checked={on} aria-label={`Notify on ${name === 'This Mac' ? 'this Mac' : name}`} className="cal-switch"
        onClick={() => onChange(!on)}><span /></button>
    </div>
  );
}
