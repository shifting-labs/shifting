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

import { clock, weekdayDate, weekdayName } from '@shifting/ui/displayText';
import { Button, WaitButton } from '@shifting/ui/slate';
import { useEffect, useState } from 'react';
import { AlarmClock, ArrowRight, Calendar, Check, Clock, GitPullRequest, Mail, Users, Video } from 'lucide-react';
import { showGhost, useEventEditor } from '../calendar/offers';
import { openTarget } from '../home/TodayList';
import type { AssistantCalendarAnswer, AssistantCalendarOfferDto, AssistantItemDto } from '../types';
import { useAsyncAction } from '../useAsyncAction';
import { useOffered } from './unsent';

type Time = AssistantCalendarOfferDto['times'][number];
type Guest = AssistantCalendarOfferDto['guests'][number];

const span = (time: Time): string => `${clock(time.start)}–${clock(time.end)}`;
const sameDay = (a: Date, b: Date): boolean => a.toDateString() === b.toDateString();

/** "today", "tomorrow" or "Thu, Dec 10". */
function dayName(at: string, now = new Date()): string {
  const date = new Date(at);
  if (sameDay(date, now)) return 'today';
  const tomorrow = new Date(now);
  tomorrow.setDate(now.getDate() + 1);
  if (sameDay(date, tomorrow)) return 'tomorrow';
  return weekdayDate(date);
}

/** A time chip's words: "Thu 10:30", or "10:30" today. */
const chip = (time: Time): string => dayName(time.start) === 'today' ? clock(time.start) : `${weekdayName(time.start, 'short')} ${clock(time.start)}`;

/** Free, busy, or unknown when their calendar isn't shared with the user. */
function freeAt(guest: Guest, time: number): 'free' | 'busy' | 'unknown' {
  if (guest.free === null) return 'unknown';
  return guest.free[time] ? 'free' : 'busy';
}

/** Each guest by their address, whole: that is where an invitation goes, and a name or the start of an address can look like anybody's. */
function GuestRows({ guests, time }: { guests: Guest[]; time: number }): React.JSX.Element {
  return <>{guests.map(guest => {
    const state = freeAt(guest, time);
    return (
      <div key={guest.email} className="assistant-cal-row" title={guest.name || undefined}>
        <Users size={16} aria-hidden="true" /><span className="assistant-cal-address">{guest.email}</span>
        <span className={`assistant-cal-small is-${state}`}>{state === 'unknown' ? 'free time unknown' : state}</span>
      </div>
    );
  })}</>;
}

const aboutTarget = (about: string) => {
  const match = /^([^/\s]+\/[^#\s]+)#(\d+)$/.exec(about);
  return match === null ? null : { kind: 'PULL' as const, workspaceId: null, repo: match[1], number: Number(match[2]), id: null, connectionId: null, cloudId: null };
};

/**
 * An event, a move or an email the Assistant offered on the Calendar. The user picks a time, keeps or drops the reminder, and may change the
 * email's words; nothing reaches Google until Send invite, Move and send, or Send. Edit opens a new event in the Calendar's own editor.
 * While it waits, its time is drawn dashed on the Calendar's grid.
 */
export default function CalendarOfferCard({ item, answered, onAnswered }: { item: AssistantItemDto; answered: boolean; onAnswered: () => void }): React.JSX.Element | null {
  const offer = item.calendar ?? null;
  const [time, setTime] = useOffered(item.id, answered, 'time', 0);
  const [remind, setRemind] = useOffered(item.id, answered, 'remind', true);
  const [editing, setEditing] = useState(false);
  const [subject, setSubject] = useOffered(item.id, answered, 'subject', offer?.mail?.subject ?? '');
  const [body, setBody] = useOffered(item.id, answered, 'body', offer?.mail?.body ?? '');
  const { busy, error, run } = useAsyncAction();
  const editor = useEventEditor();
  const open = offer !== null && !answered;
  const chosen = offer?.times[time] ?? null;
  useEffect(() => {
    if (!open || chosen === null) return;
    showGhost(item.id, { id: item.id, title: offer.title, start: chosen.start, end: chosen.end, color: 'blue' });
    return () => showGhost(item.id, null);
  }, [open, item.id, offer?.title, chosen?.start, chosen?.end]); // eslint-disable-line react-hooks/exhaustive-deps -- drawn again only when the time changes
  if (!open) return null;
  const answer = (choice: AssistantCalendarAnswer) => run(async () => {
    await window.bridge.answerAssistantCalendar(item.conversationId, item.id, choice);
    onAnswered();
  });
  const send = () => answer({ send: true, time, remind, subject: offer.mail === null ? undefined : subject, body: offer.mail === null ? undefined : body });
  const edit = () => {
    if (offer.kind !== 'EVENT') {
      setEditing(true);
      return;
    }
    if (editor === null || chosen === null || offer.calendarId === null) return;
    editor({ profile: offer.profile, calendarId: offer.calendarId, title: offer.title, start: chosen.start, end: chosen.end, guests: offer.guests.map(guest => guest.email),
      description: offer.description, meet: offer.meet }, () => void answer({ send: false, edited: true }));
  };
  const where = [offer.kind === 'EVENT' ? 'New event' : offer.kind === 'MAIL' ? 'Email' : null, offer.calendar, offer.account].filter(part => part !== null).join(' · ');
  const action = offer.kind === 'EVENT' ? 'Send invite' : offer.kind === 'MOVE' ? (offer.mail === null ? 'Move' : 'Move and send') : 'Send';
  const ready = offer.mail === null || subject.trim() !== '' && body.trim() !== '';
  const about = offer.about === null ? null : aboutTarget(offer.about);
  return <>
    {offer.kind === 'EVENT' && offer.times.length > 1 && (
      <div className="assistant-cal-times" role="group" aria-label="Times">
        {offer.times.map((each, index) => (
          <button key={each.start} type="button" className={`assistant-cal-chip${index === time ? ' is-on' : ''}`} aria-pressed={index === time} onClick={() => setTime(index)}>
            {index === time && <Check size={12} aria-hidden="true" />}{chip(each)}
          </button>
        ))}
      </div>
    )}
    <section className="assistant-cal-offer" aria-label={`Offered: ${offer.title}`}>
      <div className="assistant-cal-offer__head">
        <span className="assistant-cal-offer__tile">{offer.kind === 'MAIL' ? <Mail size={16} aria-hidden="true" /> : <Calendar size={16} aria-hidden="true" />}</span>
        <div className="assistant-cal-offer__name"><div className="assistant-cal-cut">{offer.title}</div><div className="assistant-cal-small assistant-cal-cut">{where}</div></div>
      </div>
      {chosen !== null && offer.kind === 'EVENT' && (
        <div className="assistant-cal-offer__rows">
          <div className="assistant-cal-row"><Clock size={16} aria-hidden="true" /><span>{dayName(chosen.start)}</span><span className="assistant-cal-time">{span(chosen)}</span></div>
          <GuestRows guests={offer.guests} time={time} />
          {offer.meet && <div className="assistant-cal-row"><Video size={16} aria-hidden="true" /><span>Google Meet link</span></div>}
        </div>
      )}
      {chosen !== null && offer.kind === 'MOVE' && offer.was !== null && (
        <div className="assistant-cal-offer__rows">
          <div className="assistant-cal-row">
            <Clock size={16} aria-hidden="true" /><span className="assistant-cal-time is-was">{span(offer.was)}</span><ArrowRight size={14} aria-hidden="true" />
            <span className="assistant-cal-time">{span(chosen)}</span><span className="assistant-cal-muted">{dayName(chosen.start)}</span>
          </div>
          <GuestRows guests={offer.guests} time={0} />
        </div>
      )}
      {offer.kind === 'EVENT' && (about !== null || offer.description !== '') && (
        <div className="assistant-cal-note">
          {offer.about !== null && (about === null ? <span className="assistant-cal-cut">{offer.about}</span>
            : <button type="button" className="assistant-cal-link" onClick={() => openTarget(about)}><GitPullRequest size={14} aria-hidden="true" /><span className="assistant-cal-cut">{offer.about}</span></button>)}
          {offer.description !== '' && <p className="assistant-cal-muted">{offer.description}</p>}
        </div>
      )}
      {offer.mail !== null && <>
        {offer.kind === 'MOVE' && <div className="assistant-cal-rule" />}
        <div className="assistant-cal-row">
          <Mail size={16} aria-hidden="true" /><span className="assistant-cal-grow assistant-cal-address">{offer.kind === 'MOVE' ? `Email to ${offer.mail.to.length === 1 ? '1 guest' : `${offer.mail.to.length} guests`}`
            : `To ${offer.mail.to.join(', ')}`}</span><span className="assistant-cal-small">from {offer.account}</span>
        </div>
        {editing ? (
          <div className="assistant-cal-note">
            <input className="assistant-cal-input" aria-label="Subject" value={subject} maxLength={300} readOnly={busy} onChange={event => setSubject(event.target.value)} />
            <textarea className="assistant-cal-input" aria-label="Email" value={body} rows={5} maxLength={5000} readOnly={busy} onChange={event => setBody(event.target.value)} />
          </div>
        ) : (
          <div className="assistant-cal-note"><div className="assistant-cal-subject">{subject}</div><p className="assistant-cal-muted">{body}</p></div>
        )}
      </>}
      {offer.kind === 'EVENT' && offer.remindMinutes !== null && (
        <label className="assistant-cal-row">
          <AlarmClock size={16} className="assistant-cal-amber" aria-hidden="true" />
          <span className="assistant-cal-grow">Remind me {offer.remindMinutes === 0 ? 'when it starts' : `${offer.remindMinutes} min before`}</span>
          <input type="checkbox" role="switch" className="assistant-cal-switch" checked={remind} disabled={busy} onChange={event => setRemind(event.target.checked)} />
        </label>
      )}
      {error !== null && <p className="assistant-error" role="alert">{error}</p>}
      <div className="assistant-cal-offer__actions">
        <WaitButton size="sm" busy={busy} disabled={!ready} onClick={send}>{action}</WaitButton>
        {(offer.kind !== 'EVENT' || editor !== null) && !editing && <Button size="sm" variant="outline" type="button" disabled={busy} onClick={edit}>Edit</Button>}
        <span className="assistant-cal-grow" />
        <WaitButton size="sm" variant="ghost" className="assistant-cal-quiet" busy={busy} onClick={() => answer({ send: false })}>Cancel</WaitButton>
      </div>
    </section>
  </>;
}
