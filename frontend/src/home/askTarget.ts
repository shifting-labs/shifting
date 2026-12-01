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
import type { Answerer, CardAgent } from './askInCard';

/** What Home's one composer asks about: the card on screen, a comment of it, or the conversation shown in its place. */
export type AskTarget = {
  /** The card, the comment or the conversation, which its unsent words are kept under. */
  id: string;
  /** What the About tag names, and in full; null in a conversation, which is about no card. */
  about: { label: string; tip: string } | null;
  /** The comment of the card it asks about, which is open in the window. Its talk is private, and nothing else can be started from it. */
  comment?: { label: string };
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
  /**
   * Where both agents can be asked: what words to each would share of the talk with the other, and whether words to the reviewer would
   * start a new review, which is given none of it.
   */
  sharing?: { offers: readonly TalkOfferDto[]; startsReview: boolean };
  /** Whether the words were taken. `shared` names the messages of the talk with the other agent that go with them. */
  onSend: (text: string, shared: string[]) => Promise<boolean>;
};

/** Words not sent yet: the text, the line of the card they are about, the agent picked for them, and whether they share nothing. */
export type AskDraft = { text: string; line: string; to: CardAgent['mention'] | null; alone: boolean };

const EMPTY: AskDraft = { text: '', line: '', to: null, alone: false };

/** Keeps the words of a conversation not started yet. */
export const NEW_ASK = 'new';

/** Names a conversation shown as a card. */
export const conversationAsk = (conversation: string): string => `conversation:${conversation}`;

// A comment being asked about comes before its card, which is there again once the comment is not.
const targets: { card: AskTarget | null; comment: AskTarget | null } = { card: null, comment: null };
/** Where Home shows a conversation, or an open comment, in place of its cards; whoever has it draws it there. */
export type ShownPart = 'conversation' | 'comment';
const places: Record<ShownPart, HTMLElement | null> = { conversation: null, comment: null };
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

const openComment = (): string | null => targets.comment?.id ?? null;

/** The comment that is open, for as long as its card has it. */
export const useOpenComment = (): string | null => useSyncExternalStore(subscribe, openComment, openComment);

export const askDraft = (id: string): AskDraft => drafts.get(id) ?? EMPTY;

export const useAskDraft = (id: string): AskDraft => useSyncExternalStore(subscribe, () => askDraft(id), () => askDraft(id));

export function keepDraft(id: string, change: Partial<AskDraft>): void {
  drafts.set(id, { ...askDraft(id), ...change });
  changed();
}

/** Puts back words that were not taken, where they were typed, unless something new was typed there meanwhile; whether it did. */
export function returnWords(id: string, text: string, line = '', alone = false): boolean {
  const now = askDraft(id);
  if (now.text !== '' || now.line !== '') return false;
  keepDraft(id, { text, line, alone });
  return true;
}

/** Puts the caret in Home's composer once its box for what is now on screen is there. */
export function focusComposer(): void {
  window.setTimeout(() => document.querySelector<HTMLTextAreaElement>('.assistant-home textarea')?.focus());
}

const shower = (part: ShownPart) => (element: HTMLElement | null): void => {
  places[part] = element;
  changed();
};

export const showConversationIn = shower('conversation');
export const showCommentIn = shower('comment');

export const useShownPlace = (part: ShownPart): HTMLElement | null => useSyncExternalStore(subscribe, () => places[part], () => null);
