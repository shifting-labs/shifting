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
import { useEffect, useId, useRef, type ReactNode } from 'react';
import type { LucideIcon } from 'lucide-react';
import { Chevron } from '../Chevron';
import { useFold } from './foldState';

/** The long parts of a card, one row each, under what the card says first. */
export function Folds({ children }: { children: ReactNode }) {
  return <div className="home-folds" role="group" aria-label="More about it">{children}</div>;
}

/**
 * One long part of a card as a row: open, it shows the part in place and the card grows; Home scrolls, never the card. Each item keeps
 * which of its folds are open. A count of zero hides the row.
 */
export function Fold({ item, name, label, icon: Icon, count, hint, children }: {
  /** What the card is about, so every card about it opens the same folds. */
  item: string;
  name: string;
  label: string;
  /** Leads the row; its arrow then ends it. */
  icon?: LucideIcon;
  count?: number;
  hint?: ReactNode;
  /** Drawn only while open, so a closed fold reads nothing. */
  children: () => ReactNode;
}) {
  const [open, setOpen] = useFold(item, name);
  const id = useId();
  const box = useRef<HTMLDivElement>(null);
  // Only a click reveals: a fold that was open when the card came back stays where Home is.
  const reveal = useRef(false);
  useEffect(() => {
    if (open && reveal.current) box.current?.lastElementChild?.scrollIntoView({ block: 'nearest' });
    reveal.current = false;
  }, [open]);
  if (count === 0) return null;
  return (
    <div ref={box} className={`home-fold${open ? ' is-open' : ''}`}>
      <button type="button" className="home-fold__row" aria-expanded={open} aria-controls={id} onClick={() => { reveal.current = !open; setOpen(!open); }}>
        {Icon === undefined ? <Chevron open={open} size={14} /> : <Icon size={16} className="home-fold__icon" aria-hidden="true" />}
        <span className="home-fold__label">{label}{count !== undefined && <span className="home-fold__count">{count}</span>}</span>
        {hint !== undefined && hint !== null && hint !== '' && <span className="home-fold__hint">{hint}</span>}
        {Icon !== undefined && <span className="home-fold__end-chevron"><Chevron open={open} size={14} /></span>}
      </button>
      {open && <div id={id} className="home-fold__body">{children()}</div>}
    </div>
  );
}

/** Closes the fold it ends, from its bottom, so a long part need not be scrolled back to its row. */
export function FoldEnd({ item, name, label }: { item: string; name: string; label: string }) {
  const [, setOpen] = useFold(item, name);
  return (
    <button type="button" className="home-fold__end" onClick={() => setOpen(false)}>
      <Chevron size={14} />{label}
    </button>
  );
}
