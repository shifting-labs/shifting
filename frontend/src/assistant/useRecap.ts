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
import type { AgendaDto, RecapDto } from '../types';

export type Recap = {
  recap: RecapDto | null;
  /** The day's optional "Worth it?"; null takes the answer back. */
  rate: (worth: boolean | null) => void;
};

/** The last recap read, which a view drawn again, such as Home when the user comes back to it, shows at once while it reads the recap again. */
export const RECAP_SEED = 'seed:recap';

/** The day's recap and the week's look-back when due, read again whenever today's picks are. */
export function useRecap(agenda: AgendaDto | null): Recap {
  const [recap, setRecap] = useState<RecapDto | null>(() => getCached<RecapDto | null>(RECAP_SEED) ?? null);
  const request = useRef(0);
  const show = useCallback((ticket: number, value: RecapDto) => {
    if (ticket !== request.current) return;
    setCached(RECAP_SEED, value);
    setRecap(shown => sameJson(shown, value) ? shown : value);
  }, []);
  const load = useCallback(() => {
    const ticket = ++request.current;
    // A failed read keeps what is on screen; a bridge without it, such as a test fixture's, draws no recap.
    void Promise.resolve().then(() => window.bridge.getRecap()).then(value => show(ticket, value), () => undefined);
  }, [show]);
  useEffect(() => { if (agenda !== null) load(); }, [agenda, load]);
  const rate = useCallback((worth: boolean | null) => {
    const ticket = ++request.current;
    setRecap(value => value === null || value.day === null ? value : { ...value, day: { ...value.day, worth } });
    window.bridge.rateDay(worth).then(value => show(ticket, value), load);
  }, [load, show]);
  return { recap, rate };
}
