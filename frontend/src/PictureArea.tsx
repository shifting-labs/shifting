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
import { ArrowRight, Info, ScanLine } from 'lucide-react';
import { useEffect, useRef, useState, type PointerEvent } from 'react';

export type Area = { x: number; y: number; width: number; height: number };
/** A still picture of the page, up to 3 screens tall from where it was scrolled, in the page's CSS pixels. */
export type HeldPicture = { picture: string; width: number; height: number; screen: number };

const EDGE = 28;
const STEP = 14;
const SMALLEST = 12;

/**
 * The page held still under a dimmed layer while the user drags over the part to attach. Dragging past the bottom edge scrolls the
 * still picture, which runs out at 3 screens; Return takes what is on screen, Esc cancels.
 */
export default function PictureArea({ held, target, onAttach, onCancel, onText }: {
  held: HeldPicture;
  /** Where the picture goes, as the Attach button names it. */
  target: string;
  onAttach: (area: Area) => void;
  onCancel: () => void;
  /** Attach the page's text instead, offered when the box reaches the picture's end. */
  onText: () => void;
}) {
  const scroller = useRef<HTMLDivElement>(null);
  const page = useRef<HTMLDivElement>(null);
  const [box, setBox] = useState<Area | null>(null);
  const [dragging, setDragging] = useState(false);
  const drag = useRef<{ x: number; y: number; clientX: number; clientY: number } | null>(null);

  const visible = (): Area => {
    const top = scroller.current?.scrollTop ?? 0;
    return { x: 0, y: top, width: held.width, height: Math.min(held.screen, held.height - top) };
  };
  const latest = useRef({ box, visible, onAttach, onCancel });
  latest.current = { box, visible, onAttach, onCancel };

  useEffect(() => {
    // Capture runs before the browser's own Esc, which would leave the page.
    const onKey = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        event.preventDefault();
        event.stopPropagation();
        latest.current.onCancel();
      }
      else if (event.key === 'Enter' && !event.isComposing) {
        event.preventDefault();
        const { box: current } = latest.current;
        if (current === null) setBox(latest.current.visible());
        else latest.current.onAttach(current);
      }
    };
    window.addEventListener('keydown', onKey, true);
    return () => window.removeEventListener('keydown', onKey, true);
  }, []);

  const point = (clientX: number, clientY: number) => {
    const rect = page.current?.getBoundingClientRect();
    if (!rect) return { x: 0, y: 0 };
    return { x: Math.min(Math.max(clientX - rect.left, 0), held.width), y: Math.min(Math.max(clientY - rect.top, 0), held.height) };
  };
  const stretch = (clientX: number, clientY: number) => {
    const start = drag.current;
    const view = scroller.current;
    if (!start || !view) return;
    const end = point(clientX, clientY);
    // Held at the bottom edge with nothing left to scroll, the box runs to the picture's end.
    if (clientY > view.getBoundingClientRect().bottom - EDGE && view.scrollTop + view.clientHeight >= view.scrollHeight - 1) end.y = held.height;
    setBox({ x: Math.min(start.x, end.x), y: Math.min(start.y, end.y), width: Math.abs(end.x - start.x), height: Math.abs(end.y - start.y) });
  };

  const grow = useRef(stretch);
  grow.current = stretch;
  // Held near the top or bottom edge, the picture keeps scrolling and the box keeps growing.
  useEffect(() => {
    if (!dragging) return;
    let frame = 0;
    const tick = () => {
      const view = scroller.current;
      const at = drag.current;
      if (view && at) {
        const rect = view.getBoundingClientRect();
        const step = at.clientY > rect.bottom - EDGE ? STEP : at.clientY < rect.top + EDGE ? -STEP : 0;
        if (step !== 0) {
          const before = view.scrollTop;
          view.scrollTop += step;
          if (view.scrollTop !== before) grow.current(at.clientX, at.clientY);
        }
      }
      frame = requestAnimationFrame(tick);
    };
    frame = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(frame);
  }, [dragging]);

  const down = (event: PointerEvent<HTMLDivElement>) => {
    if (event.button !== 0) return;
    try { event.currentTarget.setPointerCapture(event.pointerId); } catch { /* a pointer the browser no longer tracks */ }
    drag.current = { ...point(event.clientX, event.clientY), clientX: event.clientX, clientY: event.clientY };
    setBox(null);
    setDragging(true);
  };
  const move = (event: PointerEvent<HTMLDivElement>) => {
    if (!drag.current) return;
    drag.current = { ...drag.current, clientX: event.clientX, clientY: event.clientY };
    stretch(event.clientX, event.clientY);
  };
  const up = () => {
    if (!drag.current) return;
    drag.current = null;
    setDragging(false);
    // A click, not a drag, takes what is on screen.
    setBox(current => current === null || current.width < SMALLEST || current.height < SMALLEST ? visible() : current);
  };

  const atCap = box !== null && held.height >= held.screen * 3 - 1 && box.y + box.height >= held.height - 1;
  const barTop = box === null ? 0 : Math.min(box.y + box.height + 10, held.height - 48);
  return (
    <div className="picture-area" role="dialog" aria-label="Pick part of the page">
      <div className="picture-area__scroll" ref={scroller}>
        <div className={`picture-area__page${box === null ? ' is-dim' : ''}`} ref={page} style={{ width: held.width, height: held.height }}
          onPointerDown={down} onPointerMove={move} onPointerUp={up} onPointerCancel={up}>
          <img src={held.picture} alt="" draggable={false} width={held.width} height={held.height} />
          {box !== null && <div className="picture-area__box" style={{ left: box.x, top: box.y, width: box.width, height: box.height }}>
            <span className="picture-area__size">{Math.round(box.width)} × {Math.round(box.height)}{atCap ? ' · 3 screens, the most' : ''}</span>
          </div>}
          {box !== null && !dragging && <div className="picture-area__bar" style={{ left: Math.min(box.x, Math.max(held.width - 420, 0)), top: barTop }}
            onPointerDown={event => event.stopPropagation()}>
            <button type="button" className="picture-area__attach" onClick={() => onAttach(box)}>
              <ScanLine size={14} aria-hidden="true" /><span>Attach to {target}</span>
            </button>
            <button type="button" className="picture-area__ghost" onClick={() => setBox(null)}>Redo</button>
            <button type="button" className="picture-area__ghost" onClick={onCancel}>Cancel <kbd>esc</kbd></button>
          </div>}
        </div>
      </div>
      {box === null && <div className="picture-area__hint" role="status">
        <span>Drag over the part you mean</span>
        <span className="picture-area__to"><ArrowRight size={14} aria-hidden="true" /><span>{target}</span></span>
        <button type="button" className="picture-area__ghost" onClick={() => setBox(visible())}>Visible part <kbd>↵</kbd></button>
        <button type="button" className="picture-area__ghost" onClick={onCancel}>Cancel <kbd>esc</kbd></button>
      </div>}
      {atCap && !dragging && <div className="picture-area__cap" role="status">
        <Info size={14} aria-hidden="true" />
        <span>3 screens is the most one picture can hold, or the agent can't read it. For the whole page, attach its text.</span>
        <button type="button" className="picture-area__ghost" onClick={onText}>Attach page text</button>
      </div>}
    </div>
  );
}
