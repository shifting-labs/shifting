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
import { History, LoaderCircle, SlidersHorizontal, SquarePen } from 'lucide-react';
import Composer from '../Composer';
import { useTaskSuggestions } from '../agents/useTaskSuggestions';
import { settingsRoute } from '../settings/routes';
import { IconButton } from '../cards/Card';
import { REPLIED_EVENT, SUGGESTION, openAssistant, takesSuggestion } from './model';
import '../css/assistant.css';

const ASYNC_KEY = 'bytequay.assistant.async';

function storedAsync(): boolean {
  try { return window.localStorage.getItem(ASYNC_KEY) === 'true'; }
  catch { return false; }
}

/**
 * The Assistant's composer on Home. Send answers in the Assistant, docked beside Home; with Async on, Send leaves the user where they
 * are, and the answer waits in the Assistant with a dot here until they look.
 */
export default function HomeComposer() {
  const [draft, setDraft] = useState('');
  const [async, setAsync] = useState(storedAsync);
  const [background, setBackground] = useState<{ text: string; ready: boolean } | null>(null);
  const input = useRef<HTMLTextAreaElement>(null);
  const suggestions = useTaskSuggestions({ draft, onDraftChange: setDraft, inputRef: input, disabled: false, backport: false, artifacts: false,
    repository: { preferred: null } });
  useEffect(() => {
    if (background === null || background.ready) return;
    const ready = () => setBackground(current => current === null ? null : { ...current, ready: true });
    window.addEventListener(REPLIED_EVENT, ready);
    return () => window.removeEventListener(REPLIED_EVENT, ready);
  }, [background]);
  const submit = () => {
    const text = draft.trim();
    if (text === '') return;
    // The Assistant keeps a message it could not send in its own composer, so nothing typed here is lost.
    openAssistant({ message: text, quiet: async });
    setBackground(async ? { text, ready: false } : null);
    setDraft('');
  };
  const toggleAsync = () => {
    setAsync(value => {
      try { window.localStorage.setItem(ASYNC_KEY, String(!value)); }
      catch { /* The switch still works for this visit. */ }
      return !value;
    });
  };
  const view = () => {
    setBackground(null);
    openAssistant({});
  };
  return (
    <div className="assistant-home">
      {/* Home unmounts when left, so this takes focus on every return to Home. */}
      <Composer {...suggestions.inputProps} inputRef={input} aria-label="Message the Assistant" placeholder={SUGGESTION} value={draft} maxLength={16 * 1024}
        autoFocus onSubmit={submit} submitEnabled={draft.trim() !== ''} header={suggestions.list}
        onKeyDown={event => {
          suggestions.inputProps.onKeyDown?.(event);
          if (event.defaultPrevented || !takesSuggestion(event, draft)) return;
          event.preventDefault();
          setDraft(SUGGESTION);
        }}
        submitLabel="Send to the Assistant" submitTitle="Send (Enter)">
        <button type="button" role="switch" aria-checked={async} className="assistant-async" onClick={toggleAsync}
          title="Async: Send starts the work and you keep working here; the answer waits in the Assistant.">
          <span className="assistant-async__track" aria-hidden="true"><span /></span>Async
        </button>
        <span className="assistant-spacer" />
        <IconButton label="Rules" title="Rules" onClick={() => { window.location.hash = settingsRoute('rules'); }}><SlidersHorizontal size={15} aria-hidden="true" /></IconButton>
        <IconButton label="New conversation" title="New conversation" onClick={() => openAssistant({ fresh: true })}><SquarePen size={15} aria-hidden="true" /></IconButton>
        <IconButton label="Conversations" title="History" onClick={() => openAssistant({ history: true })}><History size={15} aria-hidden="true" /></IconButton>
      </Composer>
      {background !== null && (
        <div className="assistant-background" role="status">
          {background.ready
            ? <span className="assistant-background__dot" aria-hidden="true" />
            : <LoaderCircle size={14} className="assistant-background__spin" aria-hidden="true" />}
          <span className="assistant-background__lead">{background.ready ? 'Answer ready' : 'Working in the background'}</span>
          <span className="assistant-background__text">{background.text}</span>
          <span className="assistant-spacer" />
          <button type="button" className="assistant-text-button" onClick={view}>View</button>
        </div>
      )}
    </div>
  );
}
