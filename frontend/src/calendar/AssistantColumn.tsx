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

import { useEffect, useId, useLayoutEffect, useRef, useState, type RefObject } from 'react';
import { ArrowUp, ChevronLeft, LoaderCircle, MessageSquare, Sparkles, SquarePen } from 'lucide-react';
import Composer from '../Composer';
import { AboutChip, type About } from '../ContextChip';
import { conversationWhen, takesSuggestion } from '../assistant/model';
import { openReceipt } from '../assistant/openReceipt';
import Transcript from '../assistant/Transcript';
import { openTarget } from '../home/TodayList';
import { settingsRoute } from '../settings/routes';
import { moveTab } from '../tabNavigation';
import type { AssistantSummaryDto, AssistantViewDto } from '../types';
import '../css/calendar.css';

const REACH = 'Calendar, Gmail, your work';

/** The Calendar's conversations of the last week, read each time the history opens. */
function useCalendarConversations(open: boolean): AssistantSummaryDto[] | null {
  const [read, setRead] = useState<AssistantSummaryDto[] | null>(null);
  useEffect(() => {
    if (!open) return;
    let live = true;
    void Promise.resolve().then(() => window.bridge.listCalendarConversations()).then(value => { if (live) setRead(value); }, () => { if (live) setRead([]); });
    return () => { live = false; };
  }, [open]);
  return open ? read : null;
}

/**
 * The Assistant in the Calendar's right column: the conversation begun here, drawn as everywhere else with its cards and receipts, or
 * the history of the conversations begun here this last week.
 */
export function AssistantColumn({ conversation, chat, sending, history, onHistory, onOpen, onBack, onRetry, onRefresh }: {
  /** The conversation shown, until one is begun or picked. */
  conversation: string | null;
  chat: AssistantViewDto | null;
  sending: boolean;
  history: boolean;
  onHistory: (open: boolean) => void;
  /** Shows a conversation from the history, or a new one. */
  onOpen: (conversation: string) => void;
  onBack: () => void;
  onRetry: () => void;
  onRefresh: () => void;
}) {
  const conversations = useCalendarConversations(history);
  const panelId = useId();
  const scroller = useRef<HTMLDivElement>(null);
  const [failure, setFailure] = useState<string | null>(null);
  const items = chat?.items ?? [];
  // The conversation reads from its end, where the reply is written.
  useLayoutEffect(() => {
    const node = scroller.current;
    if (node !== null) node.scrollTop = node.scrollHeight;
  }, [conversation, items.length, chat?.running]);
  const open = (id: string) => {
    onOpen(id);
    onHistory(false);
  };
  const act = (action: Promise<void>, message: string) => {
    setFailure(null);
    void action.catch(() => setFailure(message));
  };
  return (
    <section className="cal-sum cal-talk" aria-label="Assistant">
      <div className="cal-sum__head">
        <button type="button" className="cal-step" title="Back" aria-label="Back" onClick={onBack}><ChevronLeft size={16} aria-hidden="true" /></button>
        <Sparkles size={16} className="cal-ai" aria-hidden="true" />
        <h2 className="cal-talk__title">Assistant</h2>
        <span className="cal-sum__grow" />
        <div className="cal-seg" role="tablist" aria-label="Assistant view" onKeyDown={moveTab}>
          <button type="button" role="tab" id={`${panelId}-chat`} aria-controls={panelId} aria-selected={!history}
            tabIndex={history ? -1 : 0} className="cal-seg__item" onClick={() => onHistory(false)}>Chat</button>
          <button type="button" role="tab" id={`${panelId}-history`} aria-controls={panelId} aria-selected={history}
            tabIndex={history ? 0 : -1} className="cal-seg__item" onClick={() => onHistory(true)}>History</button>
        </div>
        <button type="button" className="cal-step" title="New conversation" aria-label="New conversation" onClick={() => open(crypto.randomUUID())}>
          <SquarePen size={16} aria-hidden="true" />
        </button>
      </div>
      {/* Kept while the history shows, so the conversation keeps its place. */}
      <div className="cal-talk__place" role="tabpanel" id={history ? undefined : panelId} aria-labelledby={`${panelId}-chat`} style={history ? { display: 'none' } : undefined}>
        <div ref={scroller} className="home-chat" role="log" aria-label="Conversation" tabIndex={0}>
          {conversation !== null && items.length > 0 && (
            <Transcript conversation={conversation} chat={chat} notices={[]} chatEnabled turns typing onShow={openTarget} onOpenReceipt={openReceipt}
              onSettings={section => { window.location.hash = settingsRoute(section); }} onRetry={onRetry} onRefresh={onRefresh} onAnswered={onRefresh}
              onOpenNotice={id => act(window.bridge.openAppNotice(id), 'Unable to open this task.')}
              onClearNotice={id => act(window.bridge.removeAppNotice(id), 'Unable to clear this notice.')} onFailure={setFailure} />
          )}
          {items.length === 0 && sending && <span className="assistant-typing" role="status" aria-label="Sending"><span /><span /><span /></span>}
          {failure !== null && <p className="assistant-error" role="alert">{failure}</p>}
        </div>
      </div>
      {history && (
        <div className="cal-history" role="tabpanel" id={panelId} aria-labelledby={`${panelId}-history`}>
          {conversations === null ? null : conversations.length === 0 ? <p className="cal-side__empty">No conversations from the Calendar this last week.</p>
            : conversations.map(each => (
              <button key={each.id} type="button" className="cal-history__row" aria-current={each.id === conversation ? 'true' : undefined}
                onClick={() => open(each.id)}>
                {each.running ? <LoaderCircle size={14} className="cal-history__spin" aria-label="Working" /> : <MessageSquare size={14} aria-hidden="true" />}
                <span className="cal-cut">{each.title}</span>
                <span className="cal-small cal-muted">{conversationWhen(each.updatedAt)}</span>
              </button>
            ))}
          <p className="cal-history__note">Conversations from the Calendar are kept for 7 days.</p>
        </div>
      )}
    </section>
  );
}

/** The composer pinned under the Calendar's right column: a new conversation from the day or a summary, or the next words in the one shown. */
export function CalendarComposer({ draft, about, onLeaveOut, placeholder, suggestion, reach, busy, error, inputRef, onDraft, onSend }: {
  draft: string;
  /** What the message is about, such as an event's Ask about this, as a chip above the words. */
  about: About | null;
  onLeaveOut: () => void;
  placeholder: string;
  /** The words in the placeholder that Tab or → types into an empty composer. */
  suggestion: string | null;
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
        onChange={event => onDraft(event.target.value)} onKeyDown={event => {
          if (suggestion === null || event.defaultPrevented || !takesSuggestion(event, draft)) return;
          event.preventDefault();
          onDraft(suggestion);
        }} onSubmit={() => { if (text !== '') onSend(text); }} submitEnabled={text !== '' && !busy}
        submitLabel="Send to the Assistant" submitTitle="Send (Enter)" submitContent={<ArrowUp size={14} aria-hidden="true" />}
        header={<AboutChip about={about} onRemove={onLeaveOut} />}
        notice={error !== null && <p className="assistant-error" role="alert">{error}</p>}>
        {reach && <span className="cal-small cal-muted cal-ask__reach"><Sparkles size={12} className="cal-ai" aria-hidden="true" />Assistant · {REACH}</span>}
        <span className="cal-ask__grow" />
      </Composer>
    </div>
  );
}
