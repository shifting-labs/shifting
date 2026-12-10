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
import { useEffect, useState, type RefObject } from 'react';
import { PAGE_MIN_WIDTH } from './AskColumn';
import { DragEdge } from './DragEdge';

/** The app side keeps this much beside a page; a narrower window shows the page over the app. */
export const APP_MIN_WIDTH = 560;
const BESIDE_KEY = 'shifting.browser.beside';
const WIDTH_KEY = 'shifting.browser.besideWidth';

/** Whether pages show beside the app on this Mac, as last chosen. */
export function readBeside(): boolean {
  try { return window.localStorage.getItem(BESIDE_KEY) === '1'; }
  catch { return false; }
}

export function saveBeside(beside: boolean): void {
  try { window.localStorage.setItem(BESIDE_KEY, beside ? '1' : '0'); }
  catch { /* the choice still holds while Shifting runs */ }
}

/** The page side's width as last dragged, or null for half of the room. */
export function readBesideWidth(): number | null {
  try {
    const stored = Number(window.localStorage.getItem(WIDTH_KEY));
    return Number.isFinite(stored) && stored > 0 ? stored : null;
  }
  catch { return null; }
}

function saveBesideWidth(width: number): void {
  try { window.localStorage.setItem(WIDTH_KEY, String(width)); }
  catch { /* the width still holds while Shifting runs */ }
}

/** Both sides fit in the room right of the rail and work list. */
export function besideFits(room: number): boolean {
  return room >= PAGE_MIN_WIDTH + APP_MIN_WIDTH;
}

/** The page side's width in this room: the wanted one, or half, kept within both sides' minimums. */
export function besideWidth(wanted: number | null, room: number): number {
  return Math.round(Math.max(PAGE_MIN_WIDTH, Math.min(room - APP_MIN_WIDTH, wanted ?? room / 2)));
}

export function useWindowWidth(): number {
  const [width, setWidth] = useState(() => window.innerWidth);
  useEffect(() => {
    const resize = () => setWidth(window.innerWidth);
    window.addEventListener('resize', resize);
    return () => window.removeEventListener('resize', resize);
  }, []);
  return width;
}

/** The edge between the app and a page beside it. */
export function BesideEdge({ width, room, onWidth }: { width: number; room: number; onWidth: (width: number) => void }) {
  return <DragEdge label="Resize the page beside the app" className="beside-edge" width={width} min={PAGE_MIN_WIDTH} max={room - APP_MIN_WIDTH}
    onWidth={onWidth} onDone={saveBesideWidth} />;
}

const overlaps = (a: DOMRect, b: DOMRect) => a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom;

/**
 * Whether one of the app's menus, lists or non-modal boxes reaches into the page beside it. macOS draws the page above the
 * app, so the page gives way to its picture while one does.
 */
export function useAppOverPage(active: boolean, slot: RefObject<HTMLElement | null>): boolean {
  const [over, setOver] = useState(false);
  useEffect(() => {
    if (!active) {
      setOver(false);
      return;
    }
    const check = () => {
      const page = slot.current;
      const browser = page?.closest('.inapp-browser-overlay');
      if (!page || !browser) return setOver(false);
      const area = page.getBoundingClientRect();
      setOver([...document.querySelectorAll('[role="menu"], [role="listbox"], [role="dialog"]:not([aria-modal="true"])')]
        .some(element => !browser.contains(element) && element.checkVisibility() && overlaps(element.getBoundingClientRect(), area)));
    };
    check();
    const observer = new MutationObserver(check);
    observer.observe(document.body, { childList: true, subtree: true, attributes: true, attributeFilter: ['class', 'hidden', 'open', 'style'] });
    window.addEventListener('resize', check);
    return () => {
      observer.disconnect();
      window.removeEventListener('resize', check);
    };
  }, [active, slot]);
  return over;
}
