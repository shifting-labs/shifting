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
import { useEffect, useState, useSyncExternalStore } from 'react';
import { HANDLED_CHANGED, loadHandled, type Handled } from './attention';

const subscribe = (changed: () => void) => {
  window.addEventListener(HANDLED_CHANGED, changed);
  return () => window.removeEventListener(HANDLED_CHANGED, changed);
};

/** The attention marks as this window last read or wrote them; change them with saveHandled. */
export function useHandled(): Handled {
  return useSyncExternalStore(subscribe, loadHandled, loadHandled);
}

/** The time, moved on when the next snooze ends, so a snoozed item comes back on time. */
export function useSnoozeClock(handled: Handled): number {
  const [now, setNow] = useState(Date.now);
  useEffect(() => {
    const deadlines = Object.values(handled).flatMap(entry =>
      entry.kind === 'snooze' && entry.until !== null && entry.until > Date.now() ? [entry.until] : []);
    if (deadlines.length === 0) return;
    const timer = window.setTimeout(() => setNow(Date.now()), Math.min(Math.min(...deadlines) - Date.now(), 2_147_483_647));
    return () => window.clearTimeout(timer);
  }, [handled, now]);
  return now;
}
