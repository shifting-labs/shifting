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
import { useLayoutEffect, useRef, type KeyboardEvent, type RefObject } from 'react';
import type { InlineHighlight } from '@bytequay/ui/Composer';
import type { ComposerItemDto } from '../types';
import { editPicks, insertPick, removePickEndingAt, shownPicks } from './composerPicks';

/**
 * A draft whose picks show as blue labels in its field while the draft keeps their ref links. `text` is what the field shows, and edits
 * of it come back through `change`.
 */
export function usePickedDraft(draft: string, onDraftChange: (draft: string) => void, inputRef: RefObject<HTMLTextAreaElement | null>) {
  const caret = useRef<number | null>(null);
  const { text, picks } = shownPicks(draft);
  useLayoutEffect(() => {
    if (caret.current === null || inputRef.current === null) return;
    inputRef.current.setSelectionRange(caret.current, caret.current);
    caret.current = null;
  });
  const highlights: InlineHighlight[] = picks.map(pick => ({ start: pick.start, end: pick.end, className: 'agt-compose__reference' }));
  return {
    text,
    highlights,
    change: (next: string) => onDraftChange(editPicks(draft, next)),
    /** Puts the item in place of `[start, end)` of the shown text; the caret after it in the shown text. */
    pick: (start: number, end: number, item: ComposerItemDto): number => {
      const inserted = insertPick(draft, start, end, item);
      onDraftChange(inserted.draft);
      return inserted.caret;
    },
    /** Backspace right after a pick takes the whole pick; whether it did. */
    keyDown: (event: KeyboardEvent<HTMLTextAreaElement>): boolean => {
      const input = event.currentTarget;
      if (event.key !== 'Backspace' || event.nativeEvent.isComposing || input.selectionStart !== input.selectionEnd) return false;
      const removed = removePickEndingAt(draft, input.selectionStart);
      if (removed === null) return false;
      event.preventDefault();
      caret.current = removed.caret;
      onDraftChange(removed.draft);
      return true;
    },
  };
}
