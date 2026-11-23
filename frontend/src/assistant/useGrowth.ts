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
import type { GrowthDto, MedalEarnedDto, MedalKind } from '../types';

export type Growth = {
  growth: GrowthDto | null;
  /** Marks the medals so far as seen. */
  see: () => Promise<void>;
};

const GROWTH_SEED = 'seed:growth';

/** Growth and medals, read on open and focus and after picks change, since a finish can earn a medal. */
export function useGrowth(): Growth {
  const [growth, setGrowth] = useState<GrowthDto | null>(() => getCached<GrowthDto>(GROWTH_SEED) ?? null);
  const request = useRef(0);
  const show = useCallback((ticket: number, value: GrowthDto) => {
    if (ticket !== request.current) return;
    setCached(GROWTH_SEED, value);
    setGrowth(shown => sameJson(shown, value) ? shown : value);
  }, []);
  const load = useCallback(() => {
    const ticket = ++request.current;
    // A failed read keeps what is on screen; a bridge without it, such as a test fixture's, draws no Growth.
    void Promise.resolve().then(() => window.bridge.getGrowth()).then(value => show(ticket, value), () => undefined);
  }, [show]);
  useEffect(() => {
    load();
    window.addEventListener('focus', load);
    window.addEventListener(AGENDA_CHANGED, load);
    return () => {
      request.current += 1;
      window.removeEventListener('focus', load);
      window.removeEventListener(AGENDA_CHANGED, load);
    };
  }, [load]);
  const see = useCallback(async () => {
    const ticket = ++request.current;
    show(ticket, await window.bridge.seeMedals());
  }, [show]);
  return { growth, see };
}

/** The medals earned after the last acknowledgment, the newest first: each kind with the areas it was earned in since then. */
export function newMedals(growth: GrowthDto | null): ({ kind: MedalKind } & MedalEarnedDto)[] {
  if (growth === null) return [];
  const seen = Date.parse(growth.seen);
  return growth.medals.flatMap(medal => medal.earned.filter(earned => Date.parse(earned.at) > seen).map(earned => ({ kind: medal.kind, ...earned })))
    .sort((left, right) => Date.parse(right.at) - Date.parse(left.at));
}
