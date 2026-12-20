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
import { useEffect, useId, useRef, useState, type RefObject } from 'react';
import { Paperclip, Plus } from 'lucide-react';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import { PICKS } from './useTaskSuggestions';

/** ⌘U adds files while the caret is in the composer that has `button`. */
function useAttachKey(button: RefObject<HTMLButtonElement | null>, attach: (() => void) | undefined): void {
  const latest = useRef(attach);
  useEffect(() => { latest.current = attach; });
  const on = attach !== undefined;
  useEffect(() => {
    if (!on) return;
    const press = (event: KeyboardEvent) => {
      if (event.key.toLowerCase() !== 'u' || !event.metaKey || event.shiftKey || event.altKey || event.ctrlKey || event.defaultPrevented
        || button.current?.closest('.agt-compose')?.contains(document.activeElement) !== true) return;
      event.preventDefault();
      if (!event.repeat) latest.current?.();
    };
    window.addEventListener('keydown', press);
    return () => window.removeEventListener('keydown', press);
  }, [button, on]);
}

/** The + of a composer that only takes files: it opens the picker at once. */
export function AttachButton({ title, enabled, onAttach }: { title: string; enabled: boolean; onAttach?: () => void }) {
  const button = useRef<HTMLButtonElement>(null);
  useAttachKey(button, enabled ? onAttach : undefined);
  return <button ref={button} type="button" className="agt-compose__chip is-icon agt-attach" aria-label="Add files or photos" title={title}
    disabled={!enabled || onAttach === undefined} onClick={onAttach}><Plus size={16} aria-hidden="true" /></button>;
}

/** Adds files, where the composer's agent takes them, or work to a message: each kind writes the word that opens its list in the composer, where one is picked. */
export default function AddWork({ draft, inputRef, onDraftChange, onAttach, disabled = false }: {
  /** The words as the field shows them. */
  draft: string;
  inputRef: RefObject<HTMLTextAreaElement | null>;
  onDraftChange: (draft: string) => void;
  onAttach?: () => void;
  disabled?: boolean;
}) {
  const [open, setOpen] = useState(false);
  const trigger = useRef<HTMLButtonElement>(null);
  useAttachKey(trigger, disabled ? undefined : onAttach);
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
  const name = onAttach === undefined ? 'Add work' : 'Add files or work';
  return <div className="agt-picker">
    <button ref={trigger} type="button" className="agt-compose__chip is-icon" aria-label={name} aria-haspopup="menu"
      title={`Add ${onAttach === undefined ? '' : 'files, photos, '}a pull request, issue, ticket or work item`} aria-expanded={open} aria-controls={open ? id : undefined}
      disabled={disabled} onClick={() => setOpen(now => !now)}><Plus size={16} aria-hidden="true" /></button>
    {open && <div ref={ref} id={id} className="agt-picker__card agt-add-card" role="menu" aria-label={name}>
      {onAttach !== undefined && <button type="button" role="menuitem" className="agt-picker__row" onClick={() => { setOpen(false); onAttach(); }}>
        <Paperclip size={16} aria-hidden="true" /><span>Add files or photos</span><span className="agt-picker__value">⌘U</span></button>}
      {Object.entries(PICKS).map(([word, pick]) => <button key={word} type="button" role="menuitem" className="agt-picker__row" onClick={() => add(word)}>
        {pick.icon}<span>{pick.label}</span><span className="agt-picker__value">{word}:</span></button>)}
    </div>}
  </div>;
}
