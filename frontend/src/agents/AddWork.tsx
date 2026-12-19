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
import { useId, useRef, useState, type RefObject } from 'react';
import { Plus } from 'lucide-react';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import { PICKS } from './useTaskSuggestions';

/** Adds work to a message: each kind writes the word that opens its list in the composer, where one is picked. */
export default function AddWork({ draft, inputRef, onDraftChange, disabled = false }: {
  /** The words as the field shows them. */
  draft: string;
  inputRef: RefObject<HTMLTextAreaElement | null>;
  onDraftChange: (draft: string) => void;
  disabled?: boolean;
}) {
  const [open, setOpen] = useState(false);
  const trigger = useRef<HTMLButtonElement>(null);
  const ref = usePopoverDismiss(event => {
    setOpen(false);
    if (event.type === 'keydown') trigger.current?.focus();
  }, true, open);
  const id = useId();
  const add = (word: string) => {
    setOpen(false);
    const next = `${draft}${draft === '' || /\s$/.test(draft) ? '' : ' '}${word}:`;
    onDraftChange(next);
    requestAnimationFrame(() => {
      const input = inputRef.current;
      input?.focus();
      input?.setSelectionRange(next.length, next.length);
      // The list follows the caret, which may not have moved.
      input?.dispatchEvent(new FocusEvent('focusin', { bubbles: true }));
    });
  };
  return <div className="agt-picker">
    <button ref={trigger} type="button" className="agt-compose__chip is-icon" aria-label="Add work" title="Add a pull request, issue, ticket or work item" aria-haspopup="menu"
      aria-expanded={open} aria-controls={open ? id : undefined} disabled={disabled} onClick={() => setOpen(now => !now)}><Plus size={16} aria-hidden="true" /></button>
    {open && <div ref={ref} id={id} className="agt-picker__card agt-add-card" role="menu" aria-label="Add work">
      {Object.entries(PICKS).map(([word, pick]) => <button key={word} type="button" role="menuitem" className="agt-picker__row" onClick={() => add(word)}>
        {pick.icon}<span>{pick.label}</span><span className="agt-picker__value">{word}:</span></button>)}
    </div>}
  </div>;
}
