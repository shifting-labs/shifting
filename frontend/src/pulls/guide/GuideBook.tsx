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
import { useLayoutEffect, useRef, useState, type CSSProperties, type ReactNode } from 'react';
import { spreadOf } from './pages';

/** A page as its content was laid out for; the whole book scales with the window from there, as print does. */
const PAGE = { width: 620, height: 780, narrow: 640 };
/** Where 14px text becomes 12px. */
const SMALLEST = 0.86;
const LARGEST = 1.4;
/** Under this width one page shows at a time. */
const ONE_PAGE = 1000;
const TURN_MS = 800;
const STAGGER_MS = 70;
const EASE = 'cubic-bezier(.45, .05, .55, .95)';

export type BookSize = { width: number; height: number };

/** The guide's desk, measured. Until then, and with a page in hand, nothing moves. */
export function useDesk() {
  const desk = useRef<HTMLDivElement>(null);
  const [size, setSize] = useState<BookSize | null>(null);
  useLayoutEffect(() => {
    const node = desk.current;
    if (!node) return;
    const measure = () => setSize(now => {
      const next = { width: node.clientWidth, height: node.clientHeight };
      // A hidden tab has no size, and the book keeps the one it had.
      return next.width === 0 || (now?.width === next.width && now.height === next.height) ? now : next;
    });
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(node);
    return () => observer.disconnect();
  }, []);
  return { desk, size, single: size !== null && size.width < ONE_PAGE };
}

function layout({ width, height }: BookSize, single: boolean) {
  const edge = width < 560 ? 0 : 32;
  const fit = single ? Math.min(1, height / (PAGE.height + edge)) : Math.min(LARGEST, (width - 72) / (2 * PAGE.width), (height - edge) / PAGE.height);
  const scale = Math.max(SMALLEST, fit);
  const page = single ? Math.min(width / scale - edge, PAGE.narrow) : Math.min(PAGE.width, Math.floor((width / scale - 72) / 2));
  return { scale, page, height: Math.min(height / scale - edge, PAGE.height), padding: page < 520 ? 20 : 36 };
}

/**
 * A book whose pages turn. Every leaf holds two pages back to back on the spine, so a turn over several pages riffles through them.
 * Only the pages in view take focus and clicks.
 */
export default function GuideBook({ pages, page, still, size, single, beside, fold, open, onTurn }: {
  /** Every page in order; a page that is not near the one in view is never drawn. */
  pages: ((shown: boolean) => ReactNode)[];
  page: number;
  /** Change pages without turning them. */
  still: boolean;
  size: BookSize | null;
  single: boolean;
  /** Lies beside a book that is still shut. */
  beside?: ReactNode;
  /** Folds out of the right-hand page while it is there. */
  fold?: ReactNode;
  /** Whether there are pages to turn to yet. */
  open: boolean;
  onTurn: (direction: -1 | 1) => void;
}) {
  const spread = spreadOf(page);
  const [from, setFrom] = useState({ now: spread, before: spread });
  // The leaves between the last spread and this one are the ones that turn.
  if (from.now !== spread) setFrom({ now: spread, before: from.now });
  const before = from.now === spread ? from.before : from.now;
  const [kept, setKept] = useState<ReactNode>(null);
  const folded = fold !== undefined && fold !== null;
  // What folds back in stays drawn until it is behind its page again.
  if (folded && kept !== fold) setKept(fold);
  const [settled, setSettled] = useState(false);
  const measured = size !== null;
  useLayoutEffect(() => {
    if (!measured) return;
    const timer = window.setTimeout(() => setSettled(true), 150);
    return () => window.clearTimeout(timer);
  }, [measured]);
  if (size === null) return null;

  const { scale, page: width, height, padding } = layout(size, single);
  const moving = settled && !still;
  if (!folded && !moving && kept !== null) setKept(null);
  const leaves = pages.length / 2;
  const left = Math.min(spread, before) - 1;
  const right = Math.max(spread, before);
  const shift = folded ? (single ? -100 : -50) : single ? (page % 2 ? -50 : 0) : beside ? 0 : spread === 0 ? -25 : spread === leaves ? 25 : 0;
  const inView = (number: number) => folded ? !single && number === spread * 2 + 1 : single ? number === page : spreadOf(number) === spread;
  const face = (number: number, side: 'left' | 'right', near: boolean) => <div className={`pg-page is-${side}`} inert={!inView(number)} data-page={number}>
    {near && pages[number - 1](inView(number))}</div>;
  const back = page > 1 && !folded;
  const next = open && !folded && (single ? page < pages.length : spread < leaves);
  return <div className="pg-view" style={{ width: single ? width : width * 2, height, zoom: scale, overflow: single ? 'clip' : undefined, '--pg-pad': padding + 'px' } as CSSProperties}>
    <div className={`pg-book${folded ? ' is-folded' : ''}`} style={{ width: width * 2, height, transform: `translateX(${shift}%)`,
      transition: moving ? `transform ${TURN_MS}ms ${EASE}` : 'none' }}>
      {beside && <div className="pg-beside">{beside}</div>}
      {open && !single && spread > 1 && <span className="pg-edge is-left" aria-hidden="true" />}
      {open && !single && !folded && spread < leaves - 1 && <span className="pg-edge is-right" aria-hidden="true" />}
      {Array.from({ length: leaves }, (_, leaf) => {
        const turned = leaf < spread;
        const order = turned === leaf < before ? 0 : turned ? leaf - before : before - 1 - leaf;
        const near = leaf >= left && leaf <= right;
        const delay = Math.max(0, order) * STAGGER_MS;
        return <div key={leaf} className="pg-leaf" style={{
          transform: `rotateY(${turned ? -180 : 0}deg)`, zIndex: turned ? leaf + 1 : 2 * leaves - leaf, visibility: near ? undefined : 'hidden',
          // A leaf changes piles as it stands upright, halfway through its turn.
          transition: moving ? `transform ${TURN_MS}ms ${EASE} ${delay}ms, z-index 0s linear ${delay + TURN_MS / 2}ms` : 'none',
        }}>{face(2 * leaf + 1, 'right', near)}{face(2 * leaf + 2, 'left', near)}</div>;
      })}
      {kept !== null && <Fold folded={folded} moving={moving} over={3 * leaves} onShut={() => setKept(null)}>{folded ? fold : kept}</Fold>}
      {back && <button type="button" className="pg-corner is-left" aria-label="Previous page" title="Previous page (←)" onClick={() => onTurn(-1)}
        style={{ left: single && page % 2 ? '50%' : spread === 0 ? '50%' : 0 }}><Corner side="left" /></button>}
      {next && <button type="button" className="pg-corner is-right" aria-label="Next page" title="Next page (→)" onClick={() => onTurn(1)}
        style={{ right: single && page % 2 === 0 ? '50%' : 0 }}><Corner side="right" /></button>}
    </div>
  </div>;
}

/** A page that swings out from behind the right-hand one, and back behind it. */
function Fold({ folded, moving, over, onShut, children }: { folded: boolean; moving: boolean; over: number; onShut: () => void; children: ReactNode }) {
  const [swings] = useState(moving);
  return <div className={`pg-fold${swings ? ' is-opening' : ''}`} onTransitionEnd={event => { if (!folded && event.target === event.currentTarget) onShut(); }} style={{
    transform: `rotateY(${folded ? 0 : 180}deg)`, zIndex: folded ? over : 0,
    transition: moving ? `transform ${TURN_MS}ms ${EASE}, z-index 0s linear ${TURN_MS / 2}ms` : 'none',
  }}><div className="pg-page is-right" inert={!folded}>{children}</div><div className="pg-page is-left" /></div>;
}

/** The page's corner, lifted under the pointer. */
function Corner({ side }: { side: 'left' | 'right' }) {
  return <svg viewBox="0 0 44 44" aria-hidden="true">
    <path className="pg-corner__under" d={side === 'left' ? 'M0 0L44 44H0Z' : 'M44 0V44H0Z'} />
    <path className="pg-corner__flap" d={side === 'left' ? 'M0 0H44V44Z' : 'M44 0H0V44Z'} />
  </svg>;
}
