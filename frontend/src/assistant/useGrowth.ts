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
import { useCallback } from 'react';
import { useSeeded } from '../dataCache';
import { useReloads } from '../home/useTodayAgenda';
import type { GrowthDto, MedalEarnedDto, MedalKind } from '../types';

export type Growth = {
  growth: GrowthDto | null;
  /** Marks the medals so far as seen. */
  see: () => Promise<void>;
};

const GROWTH_SEED = 'seed:growth';

/** Growth and medals, read on open and focus and after picks change, since a finish can earn a medal. */
export function useGrowth(): Growth {
  const { value: growth, run, request } = useSeeded<GrowthDto>(GROWTH_SEED);
  // A failed read keeps what is on screen; a bridge without it, such as a test fixture's, draws no Growth.
  const load = useCallback(() => run(() => window.bridge.getGrowth()).catch(() => undefined), [run]);
  useReloads(load, request);
  const see = useCallback(async () => { await run(() => window.bridge.seeMedals()); }, [run]);
  return { growth, see };
}

/** The medals earned after the last acknowledgment, the newest first: each kind with the areas it was earned in since then. */
export function newMedals(growth: GrowthDto | null): ({ kind: MedalKind } & MedalEarnedDto)[] {
  if (growth === null) return [];
  const seen = Date.parse(growth.seen);
  return growth.medals.flatMap(medal => medal.earned.filter(earned => Date.parse(earned.at) > seen).map(earned => ({ kind: medal.kind, ...earned })))
    .sort((left, right) => Date.parse(right.at) - Date.parse(left.at));
}
