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
import { useEffect, useRef } from 'react';

/** Samples a live line keeps: two minutes at one read every 2 seconds. */
export const HISTORY = 60;

function visible(): boolean {
  return document.visibilityState === 'visible';
}

/**
 * Polls `read` while the page is showing; a read that fails leaves the last value, and nothing piles up behind a slow one.
 * A change of `restartOn` reads at once, so what someone just opened does not wait for the next turn.
 */
export function usePoll<T>(read: () => Promise<T>, every: number | null, onValue: (value: T) => void, restartOn?: unknown): void {
  const latest = useRef({ read, onValue });
  latest.current = { read, onValue };
  useEffect(() => {
    if (every === null) return;
    let busy = false;
    let live = true;
    // The first read runs as the page opens; later ones only while the window is showing it.
    const tick = (first = false) => {
      if (busy || !first && !visible()) return;
      busy = true;
      void latest.current.read().then(value => { if (live) latest.current.onValue(value); }, () => undefined).finally(() => { busy = false; });
    };
    tick(true);
    const timer = window.setInterval(tick, every);
    return () => { live = false; window.clearInterval(timer); };
  }, [every, restartOn]);
}

export function Spark({ values, top }: { values: number[]; top: number }) {
  if (values.length < 2) return <svg className="rs-spark" aria-hidden="true" />;
  const points = values.map((value, index) => `${(index * 120 / (HISTORY - 1)).toFixed(1)} ${(34 - Math.min(value, top) / Math.max(top, 1) * 30).toFixed(1)}`);
  const offset = 120 - (values.length - 1) * 120 / (HISTORY - 1);
  const line = `M${points.join('L')}`;
  return (
    <svg className="rs-spark" viewBox="0 0 120 36" preserveAspectRatio="none" aria-hidden="true">
      <g transform={`translate(${offset.toFixed(1)} 0)`}>
        <path className="rs-spark__area" d={`${line}L${((values.length - 1) * 120 / (HISTORY - 1)).toFixed(1)} 36L0 36Z`} />
        <path className="rs-spark__line" d={line} />
      </g>
    </svg>
  );
}
