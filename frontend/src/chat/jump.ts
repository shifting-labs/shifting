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
import { useSyncExternalStore } from 'react';
import type { ChatHit, ChatMessage } from '@shifting/remote/contracts';
import { createListeners } from '../listeners';

/** A message to go to, in a thread or not, with the words it was found by. Its chat reads it first when it's further back than what's held. */
export type Jump = { conversation: string; id: string; number: number; thread?: { id: string; number: number }; query?: string };

// Asked for from the list, which opens another chat for it, or from inside its own.
let asked: Jump | null = null;
const { subscribe, notify } = createListeners();

export function jumpTo(jump: Jump): void {
  asked = jump;
  notify();
}

/** It's on screen, unless another one was asked for since. */
export function arrived(jump: Jump): void {
  if (asked !== jump) return;
  asked = null;
  notify();
}

export const useJump = (): Jump | null => useSyncExternalStore(subscribe, () => asked, () => asked);

export const jumpToHit = ({ conversation, message: { id, number, thread }, under }: ChatHit, query: string): void =>
  jumpTo({ conversation, id, number, query, ...(thread === undefined || under === undefined ? {} : { thread: { id: thread, number: under } }) });

/** A message its chat holds; `under` is the one whose thread it was picked in. */
export const jumpToMessage = (conversation: string, { id, number }: Pick<ChatMessage, 'id' | 'number'>, under?: ChatMessage): void =>
  jumpTo({ conversation, id, number, ...(under === undefined ? {} : { thread: { id: under.id, number: under.number } }) });
