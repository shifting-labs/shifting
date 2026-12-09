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

import type { RefObject } from 'react';
import { ArrowUp, ChevronLeft, Sparkles } from 'lucide-react';
import Composer from '../Composer';
import { showConversationIn } from '../home/askTarget';
import '../css/calendar.css';

const REACH = 'Calendar, Gmail, your work';

/**
 * The Assistant in the Calendar's right column: its conversation, which the Assistant panel draws into the place below, the same
 * conversation and cards as everywhere.
 */
export function AssistantColumn({ onBack }: { onBack: () => void }) {
  return (
    <section className="cal-sum cal-talk" aria-label="Assistant">
      <div className="cal-sum__head">
        <button type="button" className="cal-step" title="Back" aria-label="Back" onClick={onBack}><ChevronLeft size={15} aria-hidden="true" /></button>
        <Sparkles size={16} className="cal-ai" aria-hidden="true" />
        <h2 className="cal-talk__title">Assistant</h2>
        <span className="cal-small cal-muted">{REACH}</span>
      </div>
      <div className="cal-talk__place" ref={showConversationIn} />
    </section>
  );
}

/** The composer pinned under the Calendar's right column: a new conversation from the day or a summary, or the next words in the one shown. */
export function CalendarComposer({ draft, placeholder, reach, busy, error, inputRef, onDraft, onSend }: {
  draft: string;
  placeholder: string;
  /** Whether to name what the Assistant reaches from here, as the day's column does. */
  reach: boolean;
  busy: boolean;
  error: string | null;
  inputRef: RefObject<HTMLTextAreaElement | null>;
  onDraft: (text: string) => void;
  onSend: (text: string) => void;
}) {
  const text = draft.trim();
  return (
    <div className="cal-ask">
      <Composer inputRef={inputRef} aria-label="Ask the Assistant" placeholder={placeholder} value={draft} rows={2} maxLength={16 * 1024} busy={busy}
        onChange={event => onDraft(event.target.value)} onSubmit={() => { if (text !== '') onSend(text); }} submitEnabled={text !== '' && !busy}
        submitLabel="Send to the Assistant" submitTitle="Send (Enter)" submitContent={<ArrowUp size={14} aria-hidden="true" />}
        notice={error !== null && <p className="assistant-error" role="alert">{error}</p>}>
        {reach && <span className="cal-small cal-muted cal-ask__reach"><Sparkles size={12} className="cal-ai" aria-hidden="true" />Assistant · {REACH}</span>}
      </Composer>
    </div>
  );
}
