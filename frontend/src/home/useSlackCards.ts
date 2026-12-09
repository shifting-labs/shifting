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
import { useCallback, useEffect, useState } from 'react';
import type { SlackCardDto } from '../types';
import { HANDLED_CHANGED } from './attention';

const NO_CARDS: SlackCardDto[] = [];
// The reader checks Slack every five minutes; reading what it keeps is local, so a minute's wait is all a new card costs.
const RELOAD_MS = 60_000;

/** Home's Slack cards as the backend keeps them, read again every minute, on focus, and after Done or Later. A failed read keeps the last. */
export function useSlackCards(): SlackCardDto[] {
  const [cards, setCards] = useState<SlackCardDto[]>(NO_CARDS);
  const reload = useCallback(() => {
    // A bridge without Slack, as in a window that has none, answers with nothing to list.
    void window.bridge.getSlackCards?.().then(next => setCards(Array.isArray(next) ? next : NO_CARDS), () => {});
  }, []);
  useEffect(() => {
    reload();
    const timer = setInterval(reload, RELOAD_MS);
    window.addEventListener('focus', reload);
    window.addEventListener(HANDLED_CHANGED, reload);
    return () => {
      clearInterval(timer);
      window.removeEventListener('focus', reload);
      window.removeEventListener(HANDLED_CHANGED, reload);
    };
  }, [reload]);
  return cards;
}
