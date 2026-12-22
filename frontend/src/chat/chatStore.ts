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
import { useCallback, useState, useSyncExternalStore } from 'react';
import { applyChat, NO_CHAT, type ChatAction, type ChatMessage, type ChatState, type ChatUpdate, type ChatWho } from '@shifting/remote/contracts';
import { errorMessage } from '../errorMessage';

// The window's copy of the chat main keeps: main's state as it opened, then each event main applies to its own.
let state = NO_CHAT;
/** The last update held; null until main said where it stands, while `early` keeps what comes meanwhile. */
let held: number | null = null;
let early: ChatUpdate[] = [];
let started = false;
const listeners = new Set<() => void>();

function take(update: ChatUpdate): void {
  if (held === null) early.push(update);
  else if (update.number > held) {
    held = update.number;
    state = update.events.reduce(applyChat, state);
    for (const listener of [...listeners]) listener();
  }
}

function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  if (!started) {
    started = true;
    // A window whose bridge has no chat (a test's, say) shows none.
    Promise.resolve().then(() => {
      window.bridge.onChat(take);
      return window.bridge.getChat();
    }).then(snapshot => {
      held = snapshot.number;
      state = snapshot.state;
      for (const update of early) take(update);
      early = [];
      for (const each of [...listeners]) each();
    }).catch(() => undefined);
  }
  return () => { listeners.delete(listener); };
}

/** One part of the chat, drawn again when it changes; `select` returns what the state holds or a plain value, never a new object. */
export function useChat<T>(select: (state: ChatState) => T): T {
  return useSyncExternalStore(subscribe, () => select(state), () => select(NO_CHAT));
}

/** The message sent under `id` once the server has it; null when it was taken off the outbox instead. */
export function whenSent(id: string): Promise<ChatMessage | null> {
  return new Promise(resolve => {
    let waited = false;
    const look = () => {
      const message = Object.values(state.conversations).flatMap(held => [held, ...Object.values(held.threads)]).flatMap(held => held.messages).find(each => each.id === id);
      const waits = state.outbox.some(waiting => waiting.id === id);
      if (message === undefined && (waits || !waited)) { waited ||= waits; return; }
      stop();
      resolve(message ?? null);
    };
    const stop = subscribe(look);
    look();
  });
}

/** Asks the server for one thing, says whether it went, and keeps why it couldn't; what changed comes back through `useChat`. */
export function useChatAct() {
  const [error, setError] = useState<string | null>(null);
  const act = useCallback((action: ChatAction): Promise<boolean> => window.bridge.chat(action).then(() => { setError(null); return true; }, failure => { setError(errorMessage(failure)); return false; }), []);
  return { act, error };
}

/** Turns chat on; who may message you, once chosen, is said as soon as the server answers, wherever the window is by then. */
export async function turnOnChat(messages: ChatWho | null): Promise<void> {
  await window.bridge.turnChat(true);
  if (messages === null) return;
  const stop = subscribe(() => {
    if (state.people === null) return;
    stop();
    const { privacy, notifications } = state.people;
    void window.bridge.chat({ kind: 'settings', privacy: { ...privacy, messages }, notifications }).catch(failure => console.warn('Unable to say who may message you', failure));
  });
}
