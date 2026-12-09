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
import { useEffect, useState } from 'react';
import type { SlackCardDto } from '../types';
import { HANDLED_CHANGED } from './attention';

const NO_CARDS: SlackCardDto[] = [];
// The reader checks Slack every five minutes; reading what it keeps is local, so a minute's wait is all a new card costs.
const RELOAD_MS = 60_000;
// A hand-off's status is read from its task, so the cards are read as often as Home reads running tasks while one works.
const WORKING_MS = 5_000;

/** Sent when a card's hand-off may have started or changed, so the cards are read again. */
export const SLACK_CARDS_CHANGED = 'shifting:slack-cards-changed';

/**
 * Home's Slack cards as the backend keeps them, read again every minute, every five seconds while a hand-off works, on focus, and after
 * Done, Later or a hand-off. A failed read keeps the last.
 */
export function useSlackCards(): SlackCardDto[] {
  const [cards, setCards] = useState<SlackCardDto[]>(NO_CARDS);
  const working = cards.some(card => card.handoff !== null && ['STARTING', 'RUNNING', 'NEEDS_YOU'].includes(card.handoff.status));
  useEffect(() => {
    const reload = () => {
      // A bridge without Slack, as in a window that has none, answers with nothing to list.
      void window.bridge.getSlackCards?.().then(next => setCards(Array.isArray(next) ? next : NO_CARDS), () => {});
    };
    reload();
    const timer = setInterval(reload, working ? WORKING_MS : RELOAD_MS);
    window.addEventListener('focus', reload);
    window.addEventListener(HANDLED_CHANGED, reload);
    window.addEventListener(SLACK_CARDS_CHANGED, reload);
    return () => {
      clearInterval(timer);
      window.removeEventListener('focus', reload);
      window.removeEventListener(HANDLED_CHANGED, reload);
      window.removeEventListener(SLACK_CARDS_CHANGED, reload);
    };
  }, [working]);
  return cards;
}
