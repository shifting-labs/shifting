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
import { useEffect, useMemo } from 'react';
import type { RunningTask } from '../agents/runningTaskModel';
import { localDay, type WaitingCard } from '../assistant/model';
import { keptMap } from '../home/keptMap';
import type { AgendaDto, PullRequestDto } from '../types';
import { NO_REVIEWS, reminderOf, reviewsOf, type Review, type Reviews } from './model';

/** The reviews asked of the user and the ones nobody asked for, from what is already read: the queue, the reviewer's results and what runs. */
export function useReviews({ agenda, prs, cards, tasks, viewer }: {
  agenda: AgendaDto | null;
  prs: readonly PullRequestDto[] | null;
  cards: readonly WaitingCard[];
  tasks: readonly RunningTask[];
  viewer: string | null;
}): Reviews {
  return useMemo(() => agenda === null ? NO_REVIEWS
    : reviewsOf({ waiting: agenda.waiting ?? [], reads: agenda.reads, prs: prs ?? [], cards, tasks, viewer, now: Date.now() }), [agenda, prs, cards, tasks, viewer]);
}

/** Each day's reminder, by the local day; only the last day's is kept. */
const reminders = keptMap('shifting.review-reminder', 1, (value): value is string => typeof value === 'string');

/** The one late request Decide asks about today, by its review's key. It stays the day's once answered, so the next one waits for tomorrow. */
export function useReminder(asked: readonly Review[]): string | null {
  const now = Date.now();
  const day = localDay(now);
  const kept = reminders.get(day);
  const reminder = reminderOf(asked, now, kept);
  useEffect(() => { if (reminder !== null && kept === undefined) reminders.set(day, reminder); }, [day, kept, reminder]);
  return reminder;
}

/** For tests: forget the day's reminder. */
export function forgetReminder(): void {
  reminders.delete(localDay(Date.now()));
  reminders.reset();
}
