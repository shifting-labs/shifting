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
import { createContext, useCallback, useContext, useEffect, useRef, useState, type ReactNode } from 'react';
import type { LucideIcon } from 'lucide-react';
import type { CardAsk } from './askInCard';
import type { PinnedRequest } from './DecisionTimeline';
import type { DecisionNow } from './HomeCard';
import type { RefItem } from './RefChips';
import type { PointTarget } from '../assistant/pointTargets';
import type { DecisionEventDto, PullDecisionDto } from '../types';

/** Every action from Home's Up front window waits this long, with Undo, before it does anything. */
export const HOLD_MS = 5000;
/** A done action's row stays this long in the past tense, then fades out. */
export const LINGER_MS = 10000;
/** A new decision while Today is open waits this long before Decide takes over. */
export const BACK_MS = 10000;

/** What a held action says: while held ("Approving"), once done ("Approved"), and its icon. */
export type HoldWords = { pending: string; done: string; icon: LucideIcon; tone?: 'success' | 'muted' | 'link'; returns?: boolean };

/** What the card was, kept so its row reads the same after its notice or pick is gone. */
export type HoldSubject = {
  event?: DecisionEventDto;
  reply?: string;
  resolutionId?: string;
  verdict: string;
  /** The short key of what it is about, such as "repo#34". */
  itemKey: string;
  /** Who or what raised it, such as "Claude · task title". */
  by: string;
  /** The options a question offered, the one sent, and the recommended one, for the row's expanded view. */
  options?: string[];
  chosen?: number;
  recommended?: number;
  /** The linked items, drawn as chips when the row opens. */
  refs?: RefItem[];
  /** The events of the requests its card stood for, which its action settles too. */
  covers?: string[];
};

export type Held = HoldWords & HoldSubject & {
  key: string;
  at: number;
  phase: 'held' | 'running' | 'done' | 'failed';
  doneAt: number | null;
  error: string | null;
  /** The action stopped itself before it did anything, so nothing was decided and `error` says all of it. */
  stopped?: boolean;
  /** The row is open, so it stays until folded again. */
  open: boolean;
};

/** What an action throws when it stops itself before it does anything, with the whole of what to tell the user. */
export class Stopped extends Error {}

/** Where a held action stands at `now`: still undoable, lingering in the past tense, or gone from the window. */
export function holdState(held: Held, now: number): 'held' | 'running' | 'lingering' | 'gone' {
  if (held.phase === 'held') return 'held';
  if (held.phase === 'running') return 'running';
  if (held.open) return 'lingering';
  return held.doneAt !== null && now - held.doneAt <= LINGER_MS ? 'lingering' : 'gone';
}

/** Whole seconds of the hold left, as Undo counts them down: 5 to 1. */
export const undoSeconds = (held: Pick<Held, 'at'>, now: number): number =>
  Math.min(HOLD_MS / 1000, Math.max(1, Math.ceil((held.at + HOLD_MS - now) / 1000)));

/** A held or running action as its card shows it. */
export const actingOf = (held: Held, now: number, undo: (key: string) => void): Acting =>
  ({ label: held.pending, left: held.phase === 'held' ? undoSeconds(held, now) : null, onUndo: () => undo(held.key) });

/** Once done, an action stands for its work this long at most: by then what it did shows, or the work still needs it. */
const SETTLES_MS = 60_000;

/** Whether a done action no longer says where its work stands, which last changed at `at`. */
export const holdOver = ({ phase, doneAt }: Held, at: string): boolean =>
  phase === 'done' && (Date.now() - (doneAt ?? 0) > SETTLES_MS || Date.parse(at) > (doneAt ?? 0));

/** Actions shown as rows. A held action shows inside its own card instead. */
export function shownHolds(holds: readonly Held[], now: number): Held[] {
  return holds.filter(held => { const state = holdState(held, now); return state === 'running' || state === 'lingering'; });
}

const kept = new Map<string, unknown>();

/**
 * A card's own state, such as a picked answer, under a key that starts with the card's. The user can step past a card while its action
 * waits, so Undo or a failure must bring it back as the user left it.
 */
export function useKept<T>(card: string, name: string, initial: T): [T, (value: T) => void] {
  const key = `${card}\n${name}`;
  const [value, setValue] = useState<T>(() => kept.has(key) ? kept.get(key) as T : initial);
  const keep = useCallback((next: T) => {
    kept.set(key, next);
    setValue(next);
  }, [key]);
  return [value, keep];
}

/** Lets go of what a card kept, once its action is done. */
export function forgetKept(card: string): void {
  for (const key of [...kept.keys()]) if (key.startsWith(`${card}\n`)) kept.delete(key);
}

/** Holds of one window: each action waits HOLD_MS, then runs; Undo inside the hold cancels it with no side effect. */
export function useHolds(): {
  holds: Held[];
  hold: (key: string, words: HoldWords, subject: HoldSubject, run: () => Promise<void>) => void;
  undo: (key: string) => void;
  toggle: (key: string) => void;
  /** A card's own action while it waits out its hold: the card stays at the head of its queue and says so. */
  heldOf: (key: string) => Held | null;
  /** Whether a card's action is running or finished it for good. Deferred cards follow their saved hold once the action runs. */
  ran: (key: string) => boolean;
} {
  const [holds, setHolds] = useState<Held[]>([]);
  // The action of each hold still waiting; it leaves when it runs or is undone.
  const runs = useRef(new Map<string, () => Promise<void>>());
  const patch = useCallback((key: string, change: (held: Held) => Held | null) => setHolds(current => current.flatMap(held => {
    if (held.key !== key) return [held];
    const next = change(held);
    return next === null ? [] : [next];
  })), []);
  // Leaving the page is not Undo: what waits there still runs at its time.
  const left = useRef(false);
  useEffect(() => {
    left.current = false;
    return () => { left.current = true; };
  }, []);
  // Timers follow the holds rather than the clicks: a hot reload re-runs this effect but keeps the holds, and must not strand one.
  useEffect(() => {
    const timers = holds.filter(held => held.phase === 'held').map(({ key, at }) => setTimeout(() => {
      const run = runs.current.get(key);
      if (run === undefined) return;
      runs.current.delete(key);
      patch(key, held => ({ ...held, phase: 'running' }));
      void run().then(
        () => { forgetKept(key); patch(key, held => ({ ...held, phase: 'done', doneAt: Date.now() })); },
        (cause: unknown) => patch(key, held => ({ ...held, phase: 'failed', doneAt: Date.now(), error: cause instanceof Error ? cause.message : String(cause),
          stopped: cause instanceof Stopped })));
    }, at + HOLD_MS - Date.now()));
    return () => { if (!left.current) timers.forEach(timer => clearTimeout(timer)); };
  }, [holds, patch]);
  const hold = useCallback((key: string, words: HoldWords, subject: HoldSubject, run: () => Promise<void>) => {
    runs.current.set(key, run);
    setHolds(current => [...current.filter(held => held.key !== key),
      { ...words, ...subject, key, at: Date.now(), phase: 'held', doneAt: null, error: null, open: false }]);
  }, []);
  const undo = useCallback((key: string) => {
    if (!runs.current.delete(key)) return;
    patch(key, () => null);
  }, [patch]);
  // Folding an open row starts its linger again, so it does not vanish the moment it closes.
  const toggle = useCallback((key: string) => patch(key, held => held.open ? { ...held, open: false, doneAt: held.doneAt === null ? null : Date.now() } : { ...held, open: true }), [patch]);
  const heldOf = useCallback((key: string) => holds.find(held => held.key === key && held.phase === 'held') ?? null, [holds]);
  const ran = useCallback((key: string) => holds.some(held => held.key === key && (held.phase === 'running' || held.phase === 'done' && held.returns !== true)), [holds]);
  return { holds, hold, undo, toggle, heldOf, ran };
}

/** An action on one part of a card, such as posting one of its comments. It waits with Undo like any other, and its card stays. */
export type PartHold = {
  hold: (words: HoldWords, subject: Partial<HoldSubject>, run: () => Promise<void>) => void;
  undo: () => void;
  /** Where the action is; null once it is done or undone. */
  phase: 'held' | 'running' | 'failed' | null;
  /** Why it failed. */
  failed?: string;
};

/** A held pick as Today's card shows it, in place of the card's footer: what it is about to do, the seconds left, and Undo. */
export type Holding = { label: string; left: number; onUndo: () => void };

/** A Decide card's own action while it waits or runs, ahead of the card's buttons, which stay off until it ends; `left` is null once it runs. */
export type Acting = { label: string; left: number | null; onUndo: () => void };

/**
 * A card drawn in the Up front window: its actions go through the window's hold, and the window adds what the card shows of its own,
 * such as its linked items. Outside the window there is no scope and actions run at once.
 */
export type HoldScope = {
  hold: (words: HoldWords, run: () => Promise<void>, subject?: Partial<HoldSubject>) => void;
  /**
   * Drawn small, with one question and its answer and none of its history: in the details beside My work, or in the card of a task beside the
   * Assistant's bar, whose own arrow opens the task.
   */
  small?: 'panel' | 'corner';
  /** Puts the card away for good, in place of a result's own Dismiss, which waits for Undo a second time. */
  clear?: () => void;
  /** The facts of the pull request a question's card is about, whose number opens it. */
  pullFacts?: ReactNode;
  /** An FYI card uses Mark read instead of Dismiss. */
  fyi?: boolean;
  holdButton?: ReactNode;
  /** Its conversation with Home's composer. */
  ask?: CardAsk;
  /** The card's history; a decision card hands it the item that waits on the user, and a request card its request, which the history ends in. */
  timeline?: (now?: DecisionNow, request?: PinnedRequest) => ReactNode;
  part?: (name: string) => PartHold;
  /** Why the card's last action failed, which brought the card back. */
  failed?: string;
  /** The card's own action while it waits or runs. */
  acting?: Acting;
  /** What the bar points at when this card is picked. */
  point?: PointTarget;
  /** What the card stands for on its pull request. */
  merged?: PullDecisionDto;
};

export const HoldContext = createContext<HoldScope | null>(null);

export const useHoldScope = (): HoldScope | null => useContext(HoldContext);
