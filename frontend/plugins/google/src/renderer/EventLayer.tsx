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
import { AlignLeft, Check, CircleHelp, Clock, LoaderCircle, Mail, MapPin, Pencil, Sparkles, SquareArrowOutUpRight, Trash2, Users, Video, X, XCircle } from 'lucide-react';
import { useState, type CSSProperties, type MouseEvent, type ReactNode, type RefObject } from 'react';
import type { GoogleAccount, GoogleCalendar, GoogleEvent, GoogleEventDetail, GoogleEventDraft, GoogleReply } from '../contracts';
import { clockOf, instant, isoDay, shiftDay, when } from './calendarFormat';
import { useGoogleHost } from './host';
import { People } from './MailComposer';
import PersonMark from './PersonMark';

/** An event on a calendar grid: the account it was read with, and its calendar's colour and name. */
export type EventItem = { profile: string; event: GoogleEvent; color: string; calendar: string };
type Open = EventItem & { left: number; top: number; maxHeight: number };
type Form = { profile: string; calendarId: string; title: string; day: string; startTime: string; endTime: string; allDay: boolean; guests: string[]; description: string;
  meet: boolean };
/** `saved` runs once Google took a new event the dialog was opened with, such as one the Assistant offered. */
type Dialog = { form: Form; editing: GoogleEvent | null; review: boolean; saving: boolean; error: string | null; saved?: () => void };

/** A new event's values to open the dialog with: its account and calendar, title, times, guests, description and whether it gets a Meet link. */
export type EventFill = { profile: string; calendarId: string; title: string; start: string; end: string; guests: string[]; description: string; meet: boolean };
type Review = { kind: 'reply'; reply: Exclude<GoogleReply, 'NEEDS_ACTION'> } | { kind: 'delete' } | null;

export const errorText = (cause: unknown, fallback: string) => cause instanceof Error ? cause.message : fallback;
const draftOf = (form: Form): GoogleEventDraft => ({
  calendarId: form.calendarId, title: form.title.trim(), description: form.description, allDay: form.allDay, attendees: form.guests, meet: form.meet,
  start: form.allDay ? form.day : instant(form.day, form.startTime), end: form.allDay ? shiftDay(form.day, 1) : instant(form.day, form.endTime),
});
const REPLY_WORD: Record<Exclude<GoogleReply, 'NEEDS_ACTION'>, string> = { ACCEPTED: 'Yes', DECLINED: 'No', TENTATIVE: 'Maybe' };

/**
 * An event's popover, and the dialog that creates or edits one; every write is reviewed first. The popover is placed in {@code body}, the
 * dialog covers the page it is drawn in. {@code day} is where a new event starts, and {@code onChanged} runs after Google took a change.
 */
export function useEventLayer({ accounts, calendars, body, day, onChanged }: {
  accounts: GoogleAccount[]; calendars: Record<string, GoogleCalendar[]>; body: RefObject<HTMLElement | null>; day: string; onChanged: () => Promise<void> | void;
}): {
  open: EventItem | null; pick: (item: EventItem, click: MouseEvent<HTMLElement>) => void; create: () => void;
  createFrom: (fill: EventFill, saved: () => void) => void; popover: ReactNode; dialog: ReactNode;
} {
  const { bridge } = useGoogleHost();
  const [open, setOpen] = useState<Open | null>(null);
  const [detail, setDetail] = useState<GoogleEventDetail | null>(null);
  const [detailError, setDetailError] = useState<string | null>(null);
  const [review, setReview] = useState<Review>(null);
  const [writing, setWriting] = useState(false);
  const [writeError, setWriteError] = useState<string | null>(null);
  const [dialog, setDialog] = useState<Dialog | null>(null);

  const pick = (item: EventItem, click: MouseEvent<HTMLElement>) => {
    const host = body.current?.getBoundingClientRect();
    const rect = click.currentTarget.getBoundingClientRect();
    if (!host) return;
    const width = Math.min(380, host.width - 32);
    const left = rect.left - host.left - width - 12 >= 8 ? rect.left - host.left - width - 12 : Math.min(rect.right - host.left + 12, host.width - width - 8);
    // Beside the event, and high enough that a long invite fits; it scrolls only when the window is shorter than the invite.
    const top = Math.max(12, Math.min(rect.top - host.top - 40, host.height - 640));
    setOpen({ ...item, left: Math.max(8, left), top, maxHeight: host.height - top - 12 });
    setDetail(null); setDetailError(null); setReview(null); setWriteError(null);
    bridge.readGoogleEvent(item.profile, item.event.calendarId, item.event.id)
      .then(read => setDetail(read)).catch(cause => setDetailError(errorText(cause, 'The event could not be read.')));
  };
  const close = () => { setOpen(null); setDetail(null); setReview(null); setWriteError(null); };

  const write = async (action: () => Promise<void>) => {
    setWriting(true); setWriteError(null);
    try { await action(); close(); await onChanged(); } catch (cause) { setWriteError(errorText(cause, 'Google Calendar did not take that change.')); } finally { setWriting(false); }
  };

  const newForm = (): Form => {
    const account = accounts[0];
    const primary = (calendars[account?.profile ?? ''] ?? []).find(calendar => calendar.primary);
    return { profile: account?.profile ?? '', calendarId: primary?.id ?? 'primary', title: '', day, startTime: '14:00', endTime: '14:45',
      allDay: false, guests: [], description: '', meet: false };
  };
  const editForm = (item: GoogleEventDetail, profile: string): Form => ({
    profile, calendarId: item.event.calendarId, title: item.event.title, description: item.description,
    day: item.event.allDay ? item.event.start : isoDay(new Date(item.event.start)), allDay: item.event.allDay,
    startTime: item.event.allDay ? '09:00' : clockOf(item.event.start), endTime: item.event.allDay ? '10:00' : clockOf(item.event.end),
    guests: item.attendees.filter(person => !person.self).map(person => person.email), meet: false,
  });
  const save = async () => {
    if (!dialog) return;
    const { form, editing } = dialog;
    setDialog({ ...dialog, saving: true, error: null });
    try {
      if (editing) await bridge.updateGoogleEvent(form.profile, editing.id, draftOf(form));
      else await bridge.createGoogleEvent(form.profile, draftOf(form));
      setDialog(null); close(); dialog.saved?.(); await onChanged();
    } catch (cause) {
      setDialog(value => value && { ...value, saving: false, error: errorText(cause, 'Google Calendar did not save it.') });
    }
  };
  const create = () => { close(); setDialog({ form: newForm(), editing: null, review: false, saving: false, error: null }); };
  const createFrom = (fill: EventFill, saved: () => void) => {
    close();
    setDialog({ form: { profile: fill.profile, calendarId: fill.calendarId, title: fill.title, day: isoDay(new Date(fill.start)), startTime: clockOf(fill.start),
      endTime: clockOf(fill.end), allDay: false, guests: fill.guests, description: fill.description, meet: fill.meet }, editing: null, review: false, saving: false, error: null, saved });
  };

  return {
    open,
    pick,
    create,
    createFrom,
    popover: open && <EventPopover open={open} detail={detail} error={detailError} review={review} writing={writing} writeError={writeError}
      onClose={close} onReview={setReview}
      onReply={reply => { void write(() => bridge.answerGoogleInvite(open.profile, open.event.calendarId, open.event.id, reply)); }}
      onDelete={() => { void write(() => bridge.deleteGoogleEvent(open.profile, open.event.calendarId, open.event.id)); }}
      onEdit={() => { if (detail) setDialog({ form: editForm(detail, open.profile), editing: detail.event, review: false, saving: false, error: null }); }} />,
    dialog: dialog && <EventDialog dialog={dialog} accounts={accounts} calendars={calendars} onChange={setDialog} onSave={() => { void save(); }} onClose={() => setDialog(null)} />,
  };
}

function EventPopover({ open, detail, error, review, writing, writeError, onClose, onReview, onReply, onDelete, onEdit }: {
  open: Open; detail: GoogleEventDetail | null; error: string | null;
  review: Review; writing: boolean; writeError: string | null;
  onClose: () => void; onReview: (review: Review) => void;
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
    aria-disabled={host.askBlocked !== undefined} title={host.askBlocked ?? 'Ask the Assistant about this event'}
    onClick={() => !host.askBlocked && host.askAbout?.({ kind: 'event', profile: open.profile, id: event.id, title: event.title, detail: when(event) })}><Sparkles aria-hidden="true" className="gw-ai" />Ask about this</Button>;
  return <div className="gw-pop" role="dialog" aria-label={event.title || 'Event'} style={{ left: open.left, top: open.top, maxHeight: open.maxHeight }}>
    <div className="gw-pop-head">
      <span className="gw-sw" style={{ '--c': open.color } as CSSProperties} aria-hidden="true" />
      <span className="gw-cap gw-cut gw-grow">{open.calendar}</span>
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
  const { DayField, TimeField } = useGoogleHost();
  const { form, editing } = dialog;
  const set = (change: Partial<Form>) => onChange({ ...dialog, form: { ...form, ...change } });
  const valid = form.title.trim().length > 0 && (form.allDay || form.endTime > form.startTime);
  const owner = accounts.find(account => account.profile === form.profile);
  const calendarName = (calendars[form.profile] ?? []).find(calendar => calendar.id === form.calendarId)?.name ?? form.calendarId;
  const title = dialog.review ? (editing ? 'Review the change' : 'Review the new event') : editing ? 'Edit event' : 'New event';
  const { start, end } = draftOf(form);
  const preview: GoogleEvent = { id: '', calendarId: form.calendarId, title: form.title, allDay: form.allDay, myReply: null, mine: true, start, end };
  return <div className="gw-scrim">
    <form className="gw-dialog" aria-label={title} onSubmit={submit => { submit.preventDefault(); if (dialog.review) onSave(); else if (valid) onChange({ ...dialog, review: true }); }}>
      <div className="gw-dialog-head"><h3>{title}</h3>
        <Button variant="ghost" size="icon-sm" type="button" className="gw-quiet" aria-label="Close" onClick={onClose}><X aria-hidden="true" /></Button></div>
      {!dialog.review ? <div className="gw-dialog-body">
        <label className="gw-label"><span>Title</span><input className="gw-input" aria-label="Title" value={form.title} onChange={change => set({ title: change.target.value })} /></label>
        <div className="gw-when">
          <div className="gw-label gw-grow"><label htmlFor="gw-event-day">Date</label><DayField id="gw-event-day" value={form.day} onChange={day => set({ day })} /></div>
          {!form.allDay && <>
            <div className="gw-label gw-time"><label htmlFor="gw-event-start">Starts</label>
              <TimeField id="gw-event-start" value={form.startTime} onChange={startTime => set({ startTime })} /></div>
            <div className="gw-label gw-time"><label htmlFor="gw-event-end">Ends</label><TimeField id="gw-event-end" value={form.endTime} onChange={endTime => set({ endTime })} /></div>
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
          {form.meet && <div className="gw-prow"><Video aria-hidden="true" /><span>Google Meet link</span></div>}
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
