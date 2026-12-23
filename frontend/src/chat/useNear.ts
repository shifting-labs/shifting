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
import { useEffect, useRef, type RefObject } from 'react';

/** Runs once `edge` comes within a screen's part of what `view` shows, and again for each new `key`; a null one has nothing left to run for. */
export function useNear(edge: RefObject<HTMLElement | null>, view: RefObject<HTMLElement | null>, key: string | null, run: () => void): void {
  const latest = useRef(run);
  latest.current = run;
  useEffect(() => {
    if (edge.current === null || key === null) return;
    const watch = new IntersectionObserver(entries => { if (entries.some(entry => entry.isIntersecting)) latest.current(); }, { root: view.current, rootMargin: '400px 0px' });
    watch.observe(edge.current);
    return () => watch.disconnect();
  }, [edge, view, key]);
}
