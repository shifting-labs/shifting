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
import { useState, type KeyboardEvent as ReactKeyboardEvent, type PointerEvent as ReactPointerEvent } from 'react';

/**
 * The left edge of a column on the right: dragging it left widens the column, and ← and → move it 10 px. The width stays
 * between min and max; onDone gets the width the drag or key ended on, to keep it.
 */
export function DragEdge({ label, className, width, min, max, onWidth, onDone }: {
  label: string;
  className: string;
  width: number;
  min: number;
  max: number;
  onWidth: (width: number) => void;
  onDone: (width: number) => void;
}) {
  const [dragging, setDragging] = useState(false);
  const clamp = (value: number) => Math.round(Math.max(min, Math.min(max, value)));
  const start = (event: ReactPointerEvent<HTMLDivElement>) => {
    event.preventDefault();
    const edge = event.currentTarget;
    try { edge.setPointerCapture(event.pointerId); } catch { /* a pointer the browser no longer tracks */ }
    const from = event.clientX;
    let last = width;
    setDragging(true);
    const move = (moved: PointerEvent) => {
      last = clamp(width + from - moved.clientX);
      onWidth(last);
    };
    const end = () => {
      edge.removeEventListener('pointermove', move);
      edge.removeEventListener('pointerup', end);
      edge.removeEventListener('pointercancel', end);
      setDragging(false);
      onDone(last);
    };
    edge.addEventListener('pointermove', move);
    edge.addEventListener('pointerup', end);
    edge.addEventListener('pointercancel', end);
  };
  const key = (event: ReactKeyboardEvent<HTMLDivElement>) => {
    if (event.key !== 'ArrowLeft' && event.key !== 'ArrowRight') return;
    event.preventDefault();
    const next = clamp(width + (event.key === 'ArrowLeft' ? 10 : -10));
    onWidth(next);
    onDone(next);
  };
  return <div className={`${className}${dragging ? ' is-dragging' : ''}`} role="separator" aria-orientation="vertical" aria-label={label}
    aria-valuemin={min} aria-valuemax={max} aria-valuenow={width} tabIndex={0} title="Drag to resize" onPointerDown={start} onKeyDown={key}><i /></div>;
}
