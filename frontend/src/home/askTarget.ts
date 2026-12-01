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
import type { Answerer, CardAgent } from './askInCard';

/** What Home's one composer asks about: the card on screen, a comment of it, or the conversation shown in its place. */
export type AskTarget = {
  /** The card, the comment or the conversation, which its unsent words are kept under. */
  id: string;
  /** What the About tag names, and in full; null in a conversation, which is about no card. */
  about: { label: string; tip: string } | null;
  /** The comment of the card it asks about, and the way back to the whole card. */
  comment?: { label: string; onLeave: () => void };
  /** Who answers unless one of the agents is picked or named first. */
  answerer: Answerer;
  agents: CardAgent[];
  /** What it offers to ask before anything is typed. */
  quick: string[];
  busy: boolean;
  error: string | null;
  /** Lines over the words, such as how many wait for a reply. */
  header?: ReactNode;
  /** Stops the reply being written. */
  onStop?: () => void;
  /** Whether the words were taken. */
  onSend: (text: string) => Promise<boolean>;
};

/** Words not sent yet: the text, the line of the card they are about, and the agent picked for them. */
export type AskDraft = { text: string; line: string; to: CardAgent['mention'] | null };

const EMPTY: AskDraft = { text: '', line: '', to: null };

/** Keeps the words of a conversation not started yet. */
export const NEW_ASK = 'new';

/** Names a conversation shown as a card. */
export const conversationAsk = (conversation: string): string => `conversation:${conversation}`;

// A comment being asked about comes before its card, which is there again once the comment is not.
const targets: { card: AskTarget | null; comment: AskTarget | null } = { card: null, comment: null };
let place: HTMLElement | null = null;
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
export function useAskTarget(next: AskTarget | null, kind: 'card' | 'comment' = 'card'): void {
  const id = next?.id;
  useLayoutEffect(() => id === undefined ? undefined : () => {
    if (targets[kind]?.id !== id) return;
    targets[kind] = null;
    changed();
  }, [id, kind]);
  useLayoutEffect(() => {
    if (next === null) return;
    targets[kind] = next;
    changed();
  });
}

export const shownTarget = (): AskTarget | null => targets.comment ?? targets.card;

export const useShownTarget = (): AskTarget | null => useSyncExternalStore(subscribe, shownTarget, shownTarget);

export const askDraft = (id: string): AskDraft => drafts.get(id) ?? EMPTY;

export const useAskDraft = (id: string): AskDraft => useSyncExternalStore(subscribe, () => askDraft(id), () => askDraft(id));

export function keepDraft(id: string, change: Partial<AskDraft>): void {
  drafts.set(id, { ...askDraft(id), ...change });
  changed();
}

/** Puts back words that were not taken, where they were typed, unless something new was typed there meanwhile; whether it did. */
export function returnWords(id: string, text: string, line = ''): boolean {
  const now = askDraft(id);
  if (now.text !== '' || now.line !== '') return false;
  keepDraft(id, { text, line });
  return true;
}

/** Puts the caret in Home's composer once its box for what is now on screen is there. */
export function focusComposer(): void {
  window.setTimeout(() => document.querySelector<HTMLTextAreaElement>('.assistant-home textarea')?.focus());
}

/** Where Home shows a conversation as a card, which the Assistant draws it into; null while it shows none. */
export function showConversationIn(element: HTMLElement | null): void {
  place = element;
  changed();
}

const shownPlace = (): HTMLElement | null => place;

export const useConversationPlace = (): HTMLElement | null => useSyncExternalStore(subscribe, shownPlace, shownPlace);
