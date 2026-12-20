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
import { ChevronRight, CircleAlert, X } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import { AttachButton } from '../../agents/AddWork';
import RoleModel from '../../agents/RoleModel';
import { dropFiles, useMessageFiles, type MessageFile } from '../../assistant/MessageFiles';
import Composer, { StopButton } from '../../Composer';
import { forgetCached, getCached, setCached } from '../../dataCache';
import type { GuideExchange } from './contracts';

const SUGGESTIONS = ['Why this approach?', 'Show a smaller example', 'Replay this step'];

export type Question = { text: string; draftKey: string; files: readonly MessageFile[] };

/** Asks the guide about what is selected, over the page it is on; the answer stays with the book's questions. */
export default function GuideAsk({ place, draftKey, workspaceId, asking, held, stoppable, answer, failure, answerPage, onAsk, onStop, onShowAnswer, onClose }: {
  /** What the question is about, such as "Page 7, Statistics cache" or "line 8 of limit.ts". */
  place: string;
  draftKey: string;
  workspaceId: string;
  /** The question being answered. */
  asking: string | null;
  /** Why a question can't be sent just now. */
  held: string | null;
  stoppable: boolean;
  answer?: GuideExchange;
  failure: string | null;
  answerPage: number;
  onAsk: (question: Question) => void;
  onStop: () => void;
  onShowAnswer: () => void;
  onClose: () => void;
}) {
  const input = useRef<HTMLTextAreaElement>(null);
  const [draft, setDraft] = useState(() => getCached<string>(draftKey) ?? '');
  const [files, setFiles] = useState<readonly MessageFile[]>([]);
  const added = useMessageFiles({ files, change: setFiles, inputRef: input });
  // Files not sent go with the box; the words wait for it to open again.
  const unsent = useRef(files);
  useEffect(() => { unsent.current = files; });
  useEffect(() => () => dropFiles(unsent.current), []);
  useEffect(() => input.current?.focus({ preventScroll: true }), []);
  const change = (next: string) => {
    setDraft(next);
    if (next) setCached(draftKey, next);
    else forgetCached(draftKey);
  };
  const busy = asking !== null;
  const ready = !busy && held === null && draft.trim() !== '';
  return <section className="pg-ask" role="dialog" aria-label="Ask the guide" onKeyDown={event => {
    if (event.key !== 'Escape' || event.defaultPrevented) return;
    event.stopPropagation();
    onClose();
  }}>
    <div className="pg-between"><span className="pg-quiet pg-clip">Ask about {place[0].toLowerCase() + place.slice(1)}</span>
      <button type="button" className="pg-icon" aria-label="Close" title="Close (Esc)" onClick={onClose}><X /></button></div>
    {busy ? <><p className="pg-asked">{asking}</p><p role="status"><span className="slate-shimmer">Working through your question</span></p></>
      : answer && !failure && <div className="pg-answer"><p className="pg-asked">{answer.question}</p><p className="pg-words">{answer.answer}</p>
        <button type="button" className="pg-link" onClick={onShowAnswer}>Kept on page {answerPage}<ChevronRight /></button></div>}
    {failure !== null && !busy && <div className="pg-alert" role="alert"><CircleAlert /><p>The guide couldn’t answer. <span className="pg-quiet">{failure}</span></p></div>}
    {!busy && !answer && draft === '' && <div className="pg-chips">{SUGGESTIONS.map(text =>
      <button type="button" key={text} onClick={() => { change(text); input.current?.focus({ preventScroll: true }); }}>{text}</button>)}</div>}
    <Composer variant="thin" inputRef={input} aria-label="Question" placeholder={busy ? 'Ask the next one when this is done' : answer ? 'Ask a follow-up…' : 'What would you like me to explain?'}
      value={busy ? '' : draft} readOnly={busy} maxLength={3000} onChange={event => change(event.target.value)}
      add={<AttachButton title="Add files or photos (⌘U)" enabled={!busy} onAttach={added.attach} />} header={!busy && added.chips} onPaste={added.paste}
      notice={(added.error ?? held) !== null && <p className="pg-quiet pg-note" role="status">{added.error ?? held}</p>}
      submitLabel="Send question" submitTitle="Send (Enter)" showSubmit={!busy} submitEnabled={ready} onSubmit={() => onAsk({ text: draft.trim(), draftKey, files })}
      trailingActions={busy && <StopButton variant="thin" label="Stop this answer" disabled={!stoppable} onStop={onStop} />}
      end={<RoleModel type="DEVELOPMENT" workspaceId={workspaceId} />} />
  </section>;
}
