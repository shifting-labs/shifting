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
import { useCallback, useEffect, useRef, useState } from 'react';
import { getCached, sameJson, setCached } from '../dataCache';
import { AGENDA_CHANGED } from '../home/useTodayAgenda';
import type { LatelyDto } from '../types';

const LATELY_SEED = 'seed:lately';

/** What the user has been doing lately, read on open and focus; it changes slowly, as finished work and the day's naming land. */
export function useLately(): LatelyDto | null {
  const [lately, setLately] = useState<LatelyDto | null>(() => getCached<LatelyDto>(LATELY_SEED) ?? null);
  const request = useRef(0);
  const load = useCallback(async () => {
    const ticket = ++request.current;
    try {
      const value = await window.bridge.getLately();
      if (ticket !== request.current) return;
      setCached(LATELY_SEED, value);
      setLately(shown => sameJson(shown, value) ? shown : value);
    }
    catch {
      // A failed read keeps what is on screen; a bridge without it, such as a test fixture's, draws no Lately.
    }
  }, []);
  useEffect(() => {
    void load();
    const focused = () => { void load(); };
    window.addEventListener('focus', focused);
    window.addEventListener(AGENDA_CHANGED, focused);
    return () => {
      request.current += 1;
      window.removeEventListener('focus', focused);
      window.removeEventListener(AGENDA_CHANGED, focused);
    };
  }, [load]);
  return lately;
}
