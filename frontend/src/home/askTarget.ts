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
import { useLayoutEffect, useSyncExternalStore, type ReactNode } from 'react';
import type { TalkOfferDto } from '../agents/discussions/contracts';
import type { MessageFile } from '../assistant/MessageFiles';
import type { Answerer, CardAgent } from './askInCard';

/** What Home's composer asks about: the card on screen. */
export type AskTarget = {
  /** The card, which its unsent words are kept under. */
  id: string;
  /** What the About tag names, and in full. */
  about: { label: string; tip: string };
  /** Who answers unless one of the agents is picked or named first. */
  answerer: Answerer;
  agents: CardAgent[];
  busy: boolean;
  error: string | null;
  /** Lines over the words, such as how many wait for a reply. */
  header?: ReactNode;
  /** Stops the reply being written. */
  onStop?: () => void;
  /**
   * Where both agents can be asked: what words to each would share of the talk with the other, and whether words to the reviewer would
   * start a new review, which is given none of it.
   */
  sharing?: { offers: readonly TalkOfferDto[]; startsReview: boolean };
  /** Whether the words were taken. `shared` names the messages of the talk with the other agent that go with them. */
  onSend: (text: string, shared: string[], files: readonly MessageFile[]) => Promise<boolean>;
};

/** Words not sent yet: the text, the line of the card they are about, the agent picked for them, whether they share nothing, and their files. */
export type AskDraft = { text: string; line: string; to: CardAgent['mention'] | null; alone: boolean; files: readonly MessageFile[] };

const EMPTY: AskDraft = { text: '', line: '', to: null, alone: false, files: [] };

let target: AskTarget | null = null;
/** The end of the open thread, where its desk draws. */
let deskPlace: HTMLElement | null = null;
// ponytail: files left on a card that was settled wait in main until the app reloads; let go of them with the card if they pile up.
const drafts = new Map<string, AskDraft>();
const listeners = new Set<() => void>();

const changed = () => { for (const listener of [...listeners]) listener(); };

function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}

/**
 * Makes this what the composer asks about for as long as it is on screen. Only the composer draws again, so a card may pass what it has
 * at every draw.
 */
export function useAskTarget(next: AskTarget | null): void {
  const id = next?.id;
  useLayoutEffect(() => id === undefined ? undefined : () => {
    if (target?.id !== id) return;
    target = null;
    changed();
  }, [id]);
  useLayoutEffect(() => {
    if (next === null) return;
    target = next;
    changed();
  });
}

const shownTarget = (): AskTarget | null => target;

export const useShownTarget = (): AskTarget | null => useSyncExternalStore(subscribe, shownTarget, shownTarget);

export const askDraft = (id: string): AskDraft => drafts.get(id) ?? EMPTY;

export const useAskDraft = (id: string): AskDraft => useSyncExternalStore(subscribe, () => askDraft(id), () => askDraft(id));

export function keepDraft(id: string, change: Partial<AskDraft>): void {
  drafts.set(id, { ...askDraft(id), ...change });
  changed();
}

/** Puts back words that were not taken, where they were typed, unless something new was typed there meanwhile; whether it did. */
export function returnWords(id: string, text: string, line = '', alone = false, files: readonly MessageFile[] = []): boolean {
  const now = askDraft(id);
  if (now.text !== '' || now.line !== '' || now.files.length > 0) return false;
  keepDraft(id, { text, line, alone, files });
  return true;
}

/** Puts the caret in Home's composer once its box for what is now on screen is there. */
export function focusComposer(): void {
  window.setTimeout(() => document.querySelector<HTMLTextAreaElement>('.assistant-home textarea')?.focus());
}

export const showThreadDesk = (element: HTMLElement | null): void => {
  deskPlace = element;
  changed();
};

export const useDeskPlace = (): HTMLElement | null => useSyncExternalStore(subscribe, () => deskPlace, () => null);
