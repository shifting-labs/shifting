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
import { useEffect, useRef, useState } from 'react';
import { ArrowUp, History, LoaderCircle, MessageSquare, SlidersHorizontal, SquarePen } from 'lucide-react';
import Composer from '../Composer';
import { AskAwayBar } from '../home/askInCard';
import { usePickedDraft } from '../agents/usePickedDraft';
import { useTaskSuggestions } from '../agents/useTaskSuggestions';
import { settingsRoute } from '../settings/routes';
import { IconButton } from '../cards/Card';
import { clockTime } from '../home/today';
import type { AssistantSummaryDto } from '../types';
import { CONVERSATIONS_EVENT, SUGGESTION, localDay, newShortcut, openAssistant, takesSuggestion } from './model';
import TaskPills from './TaskPills';
import '../css/assistant.css';

const ASYNC_KEY = 'bytequay.assistant.async';
const WEEK_MS = 7 * 24 * 60 * 60 * 1000;

function storedAsync(): boolean {
  try { return window.localStorage.getItem(ASYNC_KEY) === 'true'; }
  catch { return false; }
}

/** When a conversation last moved: the time today, the weekday this week, the date before that. */
export function conversationWhen(at: string, now = Date.now()): string {
  const time = Date.parse(at);
  if (localDay(time) === localDay(now)) return clockTime(at);
  return new Date(time).toLocaleDateString('en-US', now - time < WEEK_MS ? { weekday: 'short' } : { month: 'short', day: 'numeric' });
}

/** The Assistant's latest conversations: read once, then as the Assistant reads them. */
function useConversations(): AssistantSummaryDto[] {
  const [conversations, setConversations] = useState<AssistantSummaryDto[]>([]);
  useEffect(() => {
    let current = true;
    void Promise.resolve().then(() => window.bridge.listAssistantConversations()).then(read => { if (current) setConversations(read); }, () => undefined);
    const update = (event: Event) => setConversations((event as CustomEvent<AssistantSummaryDto[]>).detail);
    window.addEventListener(CONVERSATIONS_EVENT, update);
    return () => {
      current = false;
      window.removeEventListener(CONVERSATIONS_EVENT, update);
    };
  }, []);
  return conversations;
}

function ConversationIcon({ conversation }: { conversation: AssistantSummaryDto }) {
  return conversation.running
    ? <LoaderCircle size={13} className="assistant-home__spin" aria-label="Working" />
    : <MessageSquare size={13} className="assistant-home__answered" aria-hidden="true" />;
}

/**
 * The Assistant's composer on Home. Each send starts its own conversation, which opens in a window over Home; with Async on, Send starts
 * the work and the user keeps working here. Under it, today's work as chips that say where each stands.
 */
/** `away` is set while the composer sits in a card on Home: a dashed bar holds its place and brings it back, and its draft waits here. */
export default function HomeComposer({ away }: { away?: () => void } = {}) {
  const [draft, setDraft] = useState('');
  const [async, setAsync] = useState(storedAsync);
  const [history, setHistory] = useState(false);
  const conversations = useConversations();
  const input = useRef<HTMLTextAreaElement>(null);
  const picks = usePickedDraft(draft, setDraft, input);
  const suggestions = useTaskSuggestions({ draft: picks.text, onDraftChange: picks.change, onPick: picks.pick, inputRef: input, disabled: false, backport: false,
    artifacts: false, repository: { preferred: null } });
  const submit = () => {
    const text = draft.trim();
    if (text === '') return;
    const id = crypto.randomUUID();
    // The Assistant keeps a message it could not send in its own composer, so nothing typed here is lost.
    openAssistant({ message: text, conversation: id, quiet: async });
    setDraft('');
  };
  const toggleAsync = () => {
    setAsync(value => {
      try { window.localStorage.setItem(ASYNC_KEY, String(!value)); }
      catch { /* The switch still works for this visit. */ }
      return !value;
    });
  };
  const fresh = () => {
    setHistory(false);
    setDraft('');
    input.current?.focus();
  };
  const show = (id: string) => {
    setHistory(false);
    openAssistant({ conversation: id });
  };
  const today = localDay(Date.now());
  const groups = [
    { label: 'Today', items: conversations.filter(each => localDay(each.updatedAt) === today) },
    { label: 'Earlier', items: conversations.filter(each => localDay(each.updatedAt) !== today) },
  ].filter(group => group.items.length > 0);
  return (
    <div className="assistant-home"
      onKeyDown={event => {
        if (event.defaultPrevented) return;
        if (event.key === 'Escape' && history) {
          event.preventDefault();
          setHistory(false);
        }
        else if (newShortcut(event)) {
          event.preventDefault();
          fresh();
        }
      }}>
      {away !== undefined && <AskAwayBar onBack={away} />}
      <div className="assistant-home__box" hidden={away !== undefined}
        onMouseDown={event => {
          // Anywhere in the box but its own controls puts the caret in the draft.
          if (!(event.target instanceof Element) || event.target.closest('button, a, textarea, input, [role="dialog"]') !== null) return;
          event.preventDefault();
          input.current?.focus();
        }}>
        {/* Home unmounts when left, so this takes focus on every return to Home. */}
        <Composer {...suggestions.inputProps} inputRef={input} aria-label="Message the Assistant" placeholder={async ? 'Describe work to run in the background…' : SUGGESTION}
          value={picks.text} inlineHighlights={picks.highlights} maxLength={16 * 1024} rows={3} autoFocus onSubmit={submit} submitEnabled={draft.trim() !== ''}
          header={suggestions.list}
          onKeyDown={event => {
            if (picks.keyDown(event)) return;
            suggestions.inputProps.onKeyDown?.(event);
            if (event.defaultPrevented || async || !takesSuggestion(event, draft)) return;
            event.preventDefault();
            setDraft(SUGGESTION);
          }}
          submitLabel="Send to the Assistant" submitTitle="Send (Enter)" submitContent={<ArrowUp size={16} aria-hidden="true" />}>
          <button type="button" role="switch" aria-checked={async} className="assistant-async" onClick={toggleAsync}
            title="Async: Send starts the work in the background. Follow it in Running; questions arrive in Decision, finished work in Results.">
            <span className="assistant-async__track" aria-hidden="true"><span /></span>Async
          </button>
          {/* Shown while the draft is typed into (assistant.css). */}
          {draft.trim() !== '' && <span className="assistant-home__hint">⏎ Send · ⇧⏎ New line</span>}
          <span className="assistant-spacer" />
          <IconButton label="Rules" title="Rules" onClick={() => { window.location.hash = settingsRoute('rules'); }}><SlidersHorizontal size={15} aria-hidden="true" /></IconButton>
          <IconButton label="New conversation" title="New conversation (⌘N)" onClick={fresh}><SquarePen size={15} aria-hidden="true" /></IconButton>
          <IconButton label="Conversations" title="Continue a conversation" tone={history ? 'selected' : undefined} pressed={history} onClick={() => setHistory(shown => !shown)}>
            <History size={15} aria-hidden="true" />
          </IconButton>
        </Composer>
        {history && <>
          <button type="button" className="assistant-home__away" tabIndex={-1} aria-label="Close" onClick={() => setHistory(false)} />
          <div className="assistant-home__history" role="dialog" aria-label="Conversations">
            <button type="button" className="assistant-home__item" onClick={fresh}>
              <SquarePen size={13} className="assistant-home__answered" aria-hidden="true" />
              <span className="assistant-home__item-title">New conversation</span><span className="assistant-home__when">⌘N</span>
            </button>
            {groups.map(group => (
              <div key={group.label} role="group" aria-label={group.label}>
                <div className="assistant-home__group">{group.label}</div>
                {group.items.map(each => (
                  <button key={each.id} type="button" className="assistant-home__item" title={each.title} onClick={() => show(each.id)}>
                    <ConversationIcon conversation={each} />
                    <span className="assistant-home__item-title">{each.title}</span>
                    <span className="assistant-home__when">{conversationWhen(each.updatedAt)}</span>
                  </button>
                ))}
              </div>
            ))}
          </div>
        </>}
      </div>
      <TaskPills />
    </div>
  );
}
