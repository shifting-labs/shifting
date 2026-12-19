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
import { useEffect, useRef, useState } from 'react';
import { useSeeded } from '../dataCache';
import { pollVisible } from '../ide/pollVisible';
import type { PullDecisionDto } from '../types';

/** A change on screen asks again at once; this only catches up after a read that failed. */
const REFRESH_MS = 120_000;
const NONE: PullDecisionDto[] = [];

export type PullDecisions = {
  /** None until the first read answers, and when it fails: nothing is hidden on a guess, least of all what an agent waits for. */
  decisions: PullDecisionDto[];
  ready: boolean;
  /** When each request was last seen waiting behind an agent at work, by its key. */
  worked: ReadonlyMap<string, number>;
};

/** Which request of each pull request reaches the user, as the backend settles it for the Mac and its phones; read again whenever `seen` changes. */
export function usePullDecisions(seen: string): PullDecisions {
  const { value, run } = useSeeded<PullDecisionDto[]>('seed:pull-decisions');
  const [failed, setFailed] = useState(false);
  const worked = useRef(new Map<string, number>());
  useEffect(() => pollVisible(async () => {
    try {
      await run(async () => {
        const next = await window.bridge.pullDecisions();
        for (const decision of next) if (decision.lead === null) decision.held.forEach(key => worked.current.set(key, Date.now()));
        return next;
      });
    }
    catch { setFailed(true); }
  }, REFRESH_MS), [seen, run]);
  return { decisions: value ?? NONE, ready: value !== null || failed, worked: worked.current };
}
