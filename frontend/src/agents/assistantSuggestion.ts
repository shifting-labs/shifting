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
import type { AssistantSuggestionDto } from '../types';

const RETRY_MS = 10_000;
// The Assistant reads a card for up to two minutes after it appears.
const TRIES = 15;

/**
 * What the Assistant would pick for a card or question that waits on the user: a card's approval id, or `question:` and the turn
 * that asked. Asked again while the Assistant may still be reading; null while it has no pick to show.
 */
export function useAssistantSuggestion(id: string | null): AssistantSuggestionDto | null {
  const [suggestion, setSuggestion] = useState<AssistantSuggestionDto | null>(null);
  useEffect(() => {
    setSuggestion(null);
    if (id === null) return;
    // Previews and fixtures hand the task screen its own bridge, so the app's may be missing.
    const read = window.bridge?.getAssistantSuggestion;
    if (read === undefined) return;
    let live = true;
    let tries = 0;
    let timer: ReturnType<typeof setTimeout> | undefined;
    // ponytail: polls a local read, at most 15 times per waiting card; a pushed event would replace it if cards got common.
    const ask = (): void => {
      tries += 1;
      void read(id).then(found => {
        if (!live) return;
        if (found !== null) setSuggestion(found);
        else if (tries < TRIES) timer = setTimeout(ask, RETRY_MS);
      }, () => undefined);
    };
    ask();
    return () => { live = false; clearTimeout(timer); };
  }, [id]);
  return suggestion;
}
