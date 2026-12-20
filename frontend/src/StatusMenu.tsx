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
import { Check, ChevronDown } from 'lucide-react';
import { useCallback, useState, type ReactNode } from 'react';
import { usePopoverDismiss } from '@shifting/ui/usePopoverDismiss';
import './css/status-menu.css';

export type StatusTone = 'open' | 'draft' | 'queued' | 'merged' | 'closed';
/** A step work can be at; its mark takes the color of `tone` in a list and the button's own on the button. */
export type StatusChoice = { id: string; label: string; icon: ReactNode; tone: StatusTone };

/** What a pull request or an issue is at: a filled button whose list changes it. Without choices it only says so. */
export default function StatusMenu({ current, choices, busy = false, onPick, next }: {
  current: StatusChoice;
  choices: readonly StatusChoice[];
  busy?: boolean;
  onPick: (choice: StatusChoice) => void;
  /** What a choice still has to ask, such as which issue a duplicate repeats; it takes the list's place, and `close` puts it away. */
  next?: (choice: StatusChoice, close: () => void) => ReactNode;
}) {
  const [open, setOpen] = useState<'list' | StatusChoice | null>(null);
  const close = useCallback(() => setOpen(null), []);
  const host = usePopoverDismiss<HTMLDivElement>(close, false, open !== null);
  const face = <>{current.icon}<span>{current.label}</span></>;
  if (choices.length === 0) return <span className={`status-menu__button is-${current.tone}`}>{face}</span>;
  return <div className="status-menu" ref={host}>
    <button type="button" className={`status-menu__button is-${current.tone}`} title="Change the status" aria-label={`Status: ${current.label}`} aria-haspopup="menu" aria-expanded={open === 'list'}
      disabled={busy} aria-busy={busy || undefined} onClick={() => setOpen(value => value === null ? 'list' : null)}>{face}<ChevronDown aria-hidden="true" /></button>
    {open === 'list' && <div className="status-menu__list" role="menu" aria-label="Status">{choices.map(choice => <button key={choice.id} type="button" role="menuitemradio"
      className="atn-menu__item" aria-checked={choice.id === current.id} onClick={() => {
        const asks = choice.id === current.id ? null : next?.(choice, close) ?? null;
        setOpen(asks === null ? null : choice);
        if (asks === null && choice.id !== current.id) onPick(choice);
      }}><span className="status-menu__check">{choice.id === current.id && <Check aria-hidden="true" />}</span>
      <span className={`status-menu__mark is-${choice.tone}`}>{choice.icon}</span>{choice.label}</button>)}</div>}
    {open !== null && open !== 'list' && next?.(open, close)}
  </div>;
}
