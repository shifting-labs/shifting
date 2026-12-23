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
import { Button } from '@shifting/ui/slate';
import { createContext, useCallback, useContext, useEffect, useRef, useState, type ReactNode } from 'react';
import { Maximize2, Minimize2, X } from 'lucide-react';
import type { ZoomedReference } from './githubReference';
import './css/zoom.css';

/**
 * Whether another layer, the Assistant, or the embedded browser is drawn above this page or layer. Only the top
 * answers Escape, and a covered page keeps its native modals closed: they paint in the browser's
 * top layer, over anything opened after them.
 */
export const LayerCovered = createContext(false);

/**
 * A layer the work list opened as the page beside it, like a task's page: full size without the card's backdrop or its
 * full-screen toggle, and Escape leaves it alone, as it leaves any page.
 */
export const ZoomAsPage = createContext(false);

/** Draws a page of the app inside another one, such as an issue in a tab beside a task. */
export const PageView = createContext<((target: ZoomedReference, onClose: () => void) => ReactNode) | null>(null);

/** Whether this page is in a tab beside a task's conversation, whose tab closes it. */
export const PageInTab = createContext(false);

/** The window's Back is about to leave the page a work-list row opened. A listener that prevents it runs the event's `detail` itself. */
export const LEAVE_PAGE = 'shifting:leave-page';

/** Asks before Back drops unsaved work; `leave` runs what it is given at once when there is none. A page Back leaves some other way is not `active`. */
export function useLeavePage(leave: (act: () => void) => void, active = true): void {
  const page = useContext(ZoomAsPage) && active;
  const latest = useRef(leave);
  latest.current = leave;
  useEffect(() => {
    if (!page) return;
    const listen = (event: Event) => {
      event.preventDefault();
      latest.current((event as CustomEvent<() => void>).detail);
    };
    window.addEventListener(LEAVE_PAGE, listen);
    return () => window.removeEventListener(LEAVE_PAGE, listen);
  }, [page]);
}

export type ZoomControls = {
  full: boolean;
  toggle: () => void;
  close: () => void;
};

/** Escape closes a card from either size. Both sizes leave the work list usable. */
export function useZoom(onClose: () => void, open = true): ZoomControls & { cardClass: string } {
  const [full, setFull] = useState(false);
  const covered = useContext(LayerCovered);
  const page = useContext(ZoomAsPage);
  const close = useCallback(() => { setFull(false); onClose(); }, [onClose]);
  useEffect(() => {
    // A layer closed from outside, such as by the route, must not reopen full.
    if (!open) { setFull(false); return; }
    if (covered || page) return;
    const leave = (event: KeyboardEvent): void => {
      if (event.defaultPrevented || event.key !== 'Escape') return;
      // An editor or a terminal answers Escape itself.
      if (event.target instanceof Element && event.target.closest('.cm-editor, .xterm') !== null) return;
      event.preventDefault();
      close();
    };
    window.addEventListener('keydown', leave);
    return () => window.removeEventListener('keydown', leave);
  }, [close, covered, open, page]);
  return { full: full || page, close, toggle: () => setFull(value => !value), cardClass: `zoom-card${page ? ' is-full is-page' : full ? ' is-full' : ''}` };
}

/** The backdrop that dims the page under a card; full screen covers that page itself. */
export function ZoomScrim({ onClose }: { onClose: () => void }) {
  return <div className="zoom-scrim" onMouseDown={onClose} />;
}

/** The layer's own controls, wearing the button chrome of whichever header bar draws them. */
export function ZoomActions({ full, toggle, close, label, className }: ZoomControls & {
  /** What the close button says it closes, such as `task`. */
  label: string;
  className: string;
}) {
  const page = useContext(ZoomAsPage);
  return (
    <>
      {!page && <Button variant="ghost" size="icon-sm" className={className} type="button"
        title={full ? 'Exit full screen' : 'Enter full screen'}
        aria-label={full ? 'Exit full screen' : 'Enter full screen'}
        aria-pressed={full} onClick={toggle}>
        {full
          ? <Minimize2 size={16} aria-hidden="true" />
          : <Maximize2 size={16} aria-hidden="true" />}
      </Button>}
      <Button variant="ghost" size="icon-sm" className={className} type="button"
        title={page ? 'Close' : 'Close (Esc)'} aria-label={`Close ${label}`} onClick={close}>
        <X size={16} aria-hidden="true" />
      </Button>
    </>
  );
}
