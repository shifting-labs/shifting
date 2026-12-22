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
import { useCallback, useEffect, useMemo, useRef, useState, type RefObject } from 'react';
import type { AgendaDto, AssistantItemDto, ItemStartChoice, HoldUntil } from '../types';
import { rememberTaskStart } from '../agents/taskStartPreferences';
import { reloadHandled } from './attention';
import { useHandled } from './useHandled';
import { withoutSnoozed } from './today';
import { errorMessage } from '../errorMessage';
import { useSeeded } from '../dataCache';
import { pollVisible } from '../ide/pollVisible';

/** Pull request refreshes arrive every few seconds; done states only need a look now and then. */
const ATTENTION_REFRESH_MS = 30_000;

/** Sent when the user comes back from an item or a web page, where a pick may have finished; Today, Lately and Growth read again. */
export const AGENDA_CHANGED = 'shifting:agenda-changed';

export type PickMark = 'DONE' | 'TOMORROW' | 'LESS';

export type TodayAgenda = {
  agenda: AgendaDto | null;
  /** Why the last thing the user asked for failed; background reads stay quiet. */
  error: string | null;
  /** Marks a pick, or takes the user's own mark back with null. */
  mark: (ref: string, mark: PickMark | null) => void;
  /** Closes a pick as seen, with no reward and no penalty, until something newer happens on it. */
  gotIt: (ref: string) => void;
  /** Starts the task a pick suggests; rejects with why it could not, which the pick says. */
  /** `words` are the user's own, added to the task's brief. */
  start: (ref: string, choice: ItemStartChoice, update?: boolean, words?: string) => Promise<void>;
  hold: (ref: string, until: HoldUntil, time?: string, pullRef?: string) => Promise<void>;
  /** Reads the list again, as after a change in "How picks are chosen". */
  reload: () => void;
};

/** Runs `load` on mount, on focus and on {@link AGENDA_CHANGED}; a read still out when the view goes shows nothing. */
export function useReloads(load: () => unknown, request: RefObject<number>): void {
  useEffect(() => {
    const reload = () => { void load(); };
    reload();
    window.addEventListener('focus', reload);
    window.addEventListener(AGENDA_CHANGED, reload);
    return () => {
      request.current += 1;
      window.removeEventListener('focus', reload);
      window.removeEventListener(AGENDA_CHANGED, reload);
    };
  }, [load, request]);
}

/** The lists read marks once at start, and Decide now and then, so what the Assistant put away leaves both when its receipt is in `items`. */
export function usePutAway(items: readonly AssistantItemDto[]): void {
  const marked = items.filter(item => item.receipt?.outcome === 'DONE' && (item.receipt.operation === 'ACKNOWLEDGE' || item.receipt.operation === 'SNOOZE')).length;
  useEffect(() => {
    if (marked === 0) return;
    void reloadHandled().catch(() => {});
    window.dispatchEvent(new Event(AGENDA_CHANGED));
  }, [marked]);
}

/** Today's picks for one Home: read on open and focus, after pull request refreshes, and after every mark. */
export function useTodayAgenda(workspaceId?: string): TodayAgenda {
  // The last picks read draw at once when Home comes back; the read on open brings them up to date.
  const { value: agenda, run, request } = useSeeded<AgendaDto>(`seed:agenda:${workspaceId ?? ''}`);
  const [error, setError] = useState<string | null>(null);
  const loadedAt = useRef(0);
  const show = useCallback(async (step: () => Promise<AgendaDto>) => {
    const shown = await run(step);
    if (shown) loadedAt.current = Date.now();
    return shown;
  }, [run]);

  const load = useCallback(async () => {
    try {
      await show(() => window.bridge.getAgendaToday(workspaceId));
    }
    catch {
      // A failed background read keeps what is on screen and the next read retries; a bridge without Today, such as a test
      // fixture's, draws no Today section.
    }
  }, [workspaceId, show]);

  useReloads(load, request);
  useEffect(() => {
    const refreshed = () => { if (Date.now() - loadedAt.current >= ATTENTION_REFRESH_MS) void load(); };
    window.addEventListener('shifting:pr-attention-updated', refreshed);
    return () => window.removeEventListener('shifting:pr-attention-updated', refreshed);
  }, [load]);

  const waitingOnHoldEvent = agenda?.waitingOnHoldEvent === true;
  useEffect(() => {
    if (!waitingOnHoldEvent) return;
    // A push to a held card's PR may not change the attention list.
    const stop = pollVisible(load, ATTENTION_REFRESH_MS);
    const stopSync = window.bridge.onPullRequestsSynced?.(() => { void load(); });
    return () => { stop(); stopSync?.(); };
  }, [waitingOnHoldEvent, load]);

  const nextHoldAt = agenda?.nextHoldAt;
  useEffect(() => {
    if (nextHoldAt == null) return;
    const until = Date.parse(nextHoldAt);
    if (!Number.isFinite(until)) return;
    let timer: number;
    let stop: (() => void) | undefined;
    const schedule = () => {
      const delay = until - Date.now();
      if (delay <= 0) stop = pollVisible(load, ATTENTION_REFRESH_MS);
      else timer = window.setTimeout(schedule, Math.min(delay, 2_147_483_647));
    };
    schedule();
    return () => { window.clearTimeout(timer); stop?.(); };
  }, [nextHoldAt, load]);

  const send = useCallback((step: () => Promise<unknown>) => {
    setError(null);
    const ticket = ++request.current;
    step().then(() => load()).catch((failure: unknown) => {
      if (ticket === request.current) setError(errorMessage(failure));
    });
  }, [load, request]);
  const mark = useCallback((ref: string, value: PickMark | null) => send(() => window.bridge.markAgendaItem(ref, value)), [send]);
  const gotIt = useCallback((ref: string) => send(() => window.bridge.gotItPick(ref)), [send]);
  const start = useCallback<TodayAgenda['start']>(async (ref, choice, update, words) => {
    const { kind, ...request } = choice;
    await (words === undefined ? window.bridge.startAgendaItem(ref, request, update) : window.bridge.startAgendaItem(ref, request, update, words));
    rememberTaskStart({ kind, ...request });
    await load();
  }, [load]);
  const hold = useCallback<TodayAgenda['hold']>(async (ref, until, time, pullRef) => {
    if (!await show(() => window.bridge.holdAgendaItem(ref, until, time, pullRef))) await load();
  }, [load, show]);
  const reload = useCallback(() => { void load(); }, [load]);

  // A snoozed item leaves Today until its snooze ends, as it leaves Needs attention.
  const handled = useHandled();
  const shown = useMemo(() => agenda === null ? null : withoutSnoozed(agenda, handled, Date.now()), [agenda, handled]);

  return { agenda: shown, error, mark, gotIt, start, hold, reload };
}
