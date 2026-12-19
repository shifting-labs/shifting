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
import { ThinComposer } from '@shifting/ui/Composer';
import { ArrowLeft, Ellipsis, LoaderCircle, Mail, Send, Trash2, UsersRound, X, XCircle } from 'lucide-react';
import { useState, type KeyboardEvent } from 'react';
import { display, draftTitle, fullTime, type Draft } from './mailFormat';

const EMAIL = /^[^\s@<>(),;:"]+@[^\s@<>(),;:"]+\.[^\s@<>(),;:"]+$/;
export type SendState = { state: 'editing' | 'review' | 'sending' } | { state: 'failed'; reason: string };

/** People typed into To, Cc or an event's guests: an address becomes a chip on Enter, comma or leaving the field. */
export function People({ label, people, onChange }: { label: string; people: string[]; onChange: (people: string[]) => void }) {
  const [typed, setTyped] = useState('');
  const commit = () => {
    const added = typed.split(/[,;\s]+/).map(value => value.trim()).filter(Boolean);
    if (added.length) onChange([...people, ...added.filter(value => !people.includes(value))]);
    setTyped('');
  };
  const key = (event: KeyboardEvent<HTMLInputElement>) => {
    if (event.key === 'Enter' || event.key === ',') { event.preventDefault(); commit(); }
    else if (event.key === 'Backspace' && typed === '' && people.length) onChange(people.slice(0, -1));
  };
  return <div className="gw-field">
    <span className="gw-flabel">{label}</span>
    <div className="gw-people">
      {people.map(person => <span className={`gw-chip${EMAIL.test(person) ? '' : ' is-invalid'}`} key={person}>
        <span className="gw-cut">{person}</span>
        <button type="button" aria-label={`Remove ${person}`} onClick={() => onChange(people.filter(value => value !== person))}><X aria-hidden="true" /></button>
      </span>)}
      <input aria-label={label === 'To' ? 'Add a recipient' : label === 'Cc' ? 'Add a Cc recipient' : `Add ${label.toLowerCase()}`} value={typed} onChange={event => setTyped(event.target.value)} onKeyDown={key} onBlur={commit} />
    </div>
  </div>;
}

const readyToSend = (draft: Draft) => draft.to.length > 0 && [...draft.to, ...draft.cc].every(value => EMAIL.test(value)) && draft.body.trim().length > 0;

/** A reply under the message it answers; reviewing it opens what will go out, and nothing is sent before that review's Send. */
export function MailReply({ draft, from, onChange, onReview, onDiscard }: {
  draft: Draft; from: string; onChange: (draft: Draft) => void; onReview: () => void; onDiscard: () => void;
}) {
  const [people, setPeople] = useState(false);
  const to = draft.source !== null && draft.to.length === 1 && draft.to[0] === draft.source.from.email ? display(draft.source.from) : draft.to.join(', ');
  const ready = readyToSend(draft);
  return <form className="gw-under" aria-label={draftTitle[draft.kind]} onSubmit={event => { event.preventDefault(); if (ready) onReview(); }}>
    <ThinComposer destination={<><Mail aria-hidden="true" /><span className="gw-cut">Replies to <b>{to}</b>{draft.cc.length > 0 && <> and <b>{draft.cc.join(', ')}</b></>} from <b>{from}</b></span></>}
      field={<>
        {people && <div className="gw-under__people">
          <People label="To" people={draft.to} onChange={next => onChange({ ...draft, to: next })} />
          <People label="Cc" people={draft.cc} onChange={next => onChange({ ...draft, cc: next })} />
        </div>}
        <textarea className="agt-compose__input" aria-label="Message" rows={1} autoFocus placeholder={`Reply to ${to}`} value={draft.body}
          onChange={event => onChange({ ...draft, body: event.target.value })}
          onKeyDown={event => {
            if (event.key !== 'Enter' || !(event.metaKey || event.ctrlKey)) return;
            event.preventDefault();
            event.currentTarget.form?.requestSubmit();
          }} />
      </>}>
      <Button size="sm" type="submit" title="Shows what will go out; nothing is sent yet (⌘Enter)" disabled={!ready}><Send aria-hidden="true" />Review and send</Button>
      <Button variant="ghost" size="sm" type="button" aria-expanded={people} onClick={() => setPeople(open => !open)}><UsersRound aria-hidden="true" />{people ? 'Hide people' : 'Add people'}</Button>
      <Button variant="ghost" size="sm" type="button" onClick={onDiscard}><Trash2 aria-hidden="true" />Discard</Button>
    </ThinComposer>
  </form>;
}

/** Writing, then reviewing exactly what will go out, then sending. Nothing is sent before Send. */
export default function MailComposer({ draft, from, send, onChange, onReview, onEdit, onSend, onDiscard }: {
  draft: Draft; from: string; send: SendState; onChange: (draft: Draft) => void;
  onReview: () => void; onEdit: () => void; onSend: () => void; onDiscard: () => void;
}) {
  const [cc, setCc] = useState(draft.cc.length > 0);
  const recipients = [...draft.to, ...draft.cc];
  const ready = readyToSend(draft);
  const quotedLine = draft.source && (draft.kind === 'forward'
    ? `${display(draft.source.from)}'s message of ${fullTime(draft.source.date)}, forwarded below${draft.source.attachments.length ? ' with its attachments' : ''}`
    : `${display(draft.source.from)}'s message of ${fullTime(draft.source.date)}, quoted below`);
  if (send.state === 'editing') {
    return <form className="gw-compose" aria-label={draftTitle[draft.kind]} onSubmit={event => { event.preventDefault(); if (ready) onReview(); }}>
      <div className="gw-pane-head">
        <Button variant="ghost" size="icon-sm" type="button" className="gw-quiet" aria-label="Back to the message" onClick={onDiscard}><ArrowLeft aria-hidden="true" /></Button>
        <span>{draftTitle[draft.kind]}</span>
      </div>
      <div className="gw-compose-body">
        <div className="gw-field"><span className="gw-flabel">From</span><span className="gw-cut">{from}</span></div>
        <People label="To" people={draft.to} onChange={to => onChange({ ...draft, to })} />
        {cc ? <People label="Cc" people={draft.cc} onChange={next => onChange({ ...draft, cc: next })} />
          : <button type="button" className="gw-link gw-cc" onClick={() => setCc(true)}>Cc</button>}
        <label className="gw-field"><span className="gw-flabel">Subject</span>
          <input className="gw-bare" aria-label="Subject" value={draft.subject} onChange={event => onChange({ ...draft, subject: event.target.value })} /></label>
        <textarea className="gw-message" aria-label="Message" rows={8} value={draft.body} onChange={event => onChange({ ...draft, body: event.target.value })} />
        {quotedLine && <span className="gw-dots" title={quotedLine} aria-label={quotedLine} role="note"><Ellipsis aria-hidden="true" /></span>}
      </div>
      <div className="gw-pane-foot">
        <span className="gw-grow" />
        <Button variant="ghost" size="sm" type="button" className="gw-quiet" onClick={onDiscard}>Discard</Button>
        <Button size="sm" type="submit" disabled={!ready}>Review</Button>
      </div>
    </form>;
  }
  const busy = send.state === 'sending';
  const count = new Set(recipients).size;
  return <section className="gw-compose" aria-label="Review before sending">
    <div className="gw-pane-head">
      <Button variant="ghost" size="icon-sm" type="button" className="gw-quiet" aria-label="Back to editing" disabled={busy} onClick={onEdit}><ArrowLeft aria-hidden="true" /></Button>
      <span>Review before sending</span>
    </div>
    <div className="gw-compose-body">
      <div className="gw-review">
        <div className="gw-field"><span className="gw-flabel">From</span><span className="gw-cut">{from}</span></div>
        <div className="gw-field"><span className="gw-flabel">To</span><span className="gw-wrap">{draft.to.join(', ')}</span></div>
        {draft.cc.length > 0 && <div className="gw-field"><span className="gw-flabel">Cc</span><span className="gw-wrap">{draft.cc.join(', ')}</span></div>}
        <div className="gw-field"><span className="gw-flabel">Subject</span><span className="gw-wrap">{draft.subject || '(no subject)'}</span></div>
        <div className="gw-rule" />
        <div className="gw-text">{draft.body}</div>
        {quotedLine && <div className="gw-quote-line">{quotedLine}</div>}
      </div>
      {send.state === 'failed' && <div className="gw-sendfail" role="alert">
        <span className="gw-tile is-bad"><XCircle aria-hidden="true" /></span>
        <span className="gw-stack-2"><span>Not sent. Your {draft.kind === 'new' ? 'message' : draft.kind === 'forward' ? 'forward' : 'reply'} is still here.</span>
          <span className="gw-sub gw-wrap">{send.reason}</span></span>
      </div>}
    </div>
    <div className="gw-pane-foot">
      <span className="gw-cap gw-grow">Sends from {from} to {count} {count === 1 ? 'person' : 'people'}</span>
      <Button variant="outline" size="sm" type="button" disabled={busy} onClick={onEdit}>Edit</Button>
      {busy ? <Button size="sm" type="button" disabled><LoaderCircle className="gw-spin" aria-hidden="true" />Sending</Button>
        : <Button size="sm" type="button" onClick={onSend}><Send aria-hidden="true" />{send.state === 'failed' ? 'Try again' : 'Send'}</Button>}
    </div>
  </section>;
}

