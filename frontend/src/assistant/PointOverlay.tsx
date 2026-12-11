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
import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { letters, pointable, type PointTarget, type Shown } from './pointTargets';
import '../css/assistant.css';

type Hint = Shown & { letter: string };

/**
 * A letter over each thing in view the bar can point at, drawn again as the page scrolls. A letter or a click picks one; Esc, or a click on
 * anything else, leaves without picking.
 */
export default function PointOverlay({ onPick, onLeave }: { onPick: (target: PointTarget) => void; onLeave: () => void }) {
  const [hints, setHints] = useState<Hint[]>([]);
  const typed = useRef('');

  useLayoutEffect(() => {
    let frame = 0;
    const draw = () => {
      cancelAnimationFrame(frame);
      frame = requestAnimationFrame(() => {
        const shown = pointable();
        const labels = letters(shown.length);
        setHints(shown.map((each, index) => ({ ...each, letter: labels[index] })));
      });
    };
    draw();
    window.addEventListener('scroll', draw, true);
    window.addEventListener('resize', draw);
    return () => {
      cancelAnimationFrame(frame);
      window.removeEventListener('scroll', draw, true);
      window.removeEventListener('resize', draw);
    };
  }, []);

  useEffect(() => {
    // Before the page and the bar's field see them: letters pick, and nothing else under the overlay is pressed.
    const key = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        event.preventDefault();
        event.stopPropagation();
        onLeave();
        return;
      }
      if (event.metaKey || event.ctrlKey || event.altKey || !/^[a-z]$/i.test(event.key)) return;
      event.preventDefault();
      event.stopPropagation();
      const sofar = typed.current + event.key.toUpperCase();
      const matching = hints.filter(hint => hint.letter.startsWith(sofar));
      const exact = matching.find(hint => hint.letter === sofar);
      typed.current = exact === undefined && matching.length > 0 ? sofar : '';
      if (exact !== undefined) onPick(exact.target);
    };
    const press = (event: PointerEvent) => {
      const node = event.target instanceof Node ? event.target : null;
      const letter = node instanceof Element ? node.closest('.point-hint')?.getAttribute('data-letter') : null;
      // A letter, or the innermost thing under the pointer, such as the lines rather than their file.
      const hit = letter != null ? hints.find(hint => hint.letter === letter)
        : node === null ? undefined : hints.filter(hint => hint.element.contains(node)).sort((a, b) => (a.element.contains(b.element) ? 1 : -1))[0];
      event.preventDefault();
      event.stopPropagation();
      if (hit === undefined) onLeave();
      else onPick(hit.target);
    };
    window.addEventListener('keydown', key, true);
    window.addEventListener('pointerdown', press, true);
    return () => {
      window.removeEventListener('keydown', key, true);
      window.removeEventListener('pointerdown', press, true);
    };
  }, [hints, onLeave, onPick]);

  // Under the bar's field, which keeps the caret while keys go to the letters, so it says where they go.
  return (<>
    <div className="ask-bar__pointing" role="status">
      <span>{hints.length === 0 ? 'Nothing here to point at'
        : <>Press {hints.slice(0, 3).map(hint => <kbd key={hint.letter}>{hint.letter}</kbd>)}{hints.length > 3 && '…'} to ask about what it marks</>}</span>
      <span><kbd>esc</kbd> to type</span>
    </div>
    {createPortal(
      <div className="point-overlay" aria-hidden="true">
        {hints.map(hint => (
          <span key={`${hint.target.kind}:${hint.target.ref}:${hint.target.label}`} className="point-hint" data-letter={hint.letter} title={hint.target.label}
            style={{ top: Math.max(4, hint.box.top - 6), left: Math.max(4, hint.box.left - 6) }}>{hint.letter}</span>
        ))}
      </div>,
      document.body)}
  </>);
}
