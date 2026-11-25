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
import type { ComposerItemDto } from '../types';

/**
 * An item picked from a composer's pr:, issue:, jira: or work: list, as the draft keeps it: `[label](ref)`, the Markdown ref link the
 * Assistant writes too. The field shows only the label, in blue. The backend's ComposerItems.PICKED reads the same shape.
 */
const PICK = /\[([^\]\n]+)\]\(((?:pr|issue|jira|work):[^)\s]+)\)/g;

export type ShownPick = { start: number; end: number; ref: string; source: string };

/** What a pick shows: its title, cut to forty characters, and its number or key. */
export function pickLabel(item: Pick<ComposerItemDto, 'title' | 'number'>): string {
  const title = [...item.title.replace(/[[\]]/g, '').replace(/\s+/g, ' ').trim()];
  const shown = title.length > 40 ? title.slice(0, 39).join('') + '…' : title.join('');
  return item.number === null ? shown : `${shown} ${item.number}`;
}

/** The text a field shows for a draft, each pick as its label, and where each label sits. */
export function shownPicks(draft: string): { text: string; picks: ShownPick[] } {
  const picks: ShownPick[] = [];
  let text = '';
  let at = 0;
  for (const match of draft.matchAll(PICK)) {
    text += draft.slice(at, match.index);
    picks.push({ start: text.length, end: text.length + match[1].length, ref: match[2], source: match[0] });
    text += match[1];
    at = match.index + match[0].length;
  }
  return { text: text + draft.slice(at), picks };
}

/** A message as it reads: each pick's label in place of its ref link. */
export function pickedText(draft: string): string {
  return shownPicks(draft).text;
}

/** The draft behind an edit of the shown text. A pick the edit left whole keeps its ref; one it changed becomes the plain text it now shows. */
export function editPicks(draft: string, next: string): string {
  const { text, picks } = shownPicks(draft);
  if (picks.length === 0 || next === text) return picks.length === 0 ? next : draft;
  const longest = Math.min(text.length, next.length);
  let prefix = 0;
  while (prefix < longest && text[prefix] === next[prefix]) prefix++;
  let suffix = 0;
  while (suffix < longest - prefix && text[text.length - 1 - suffix] === next[next.length - 1 - suffix]) suffix++;
  const changed = text.length - suffix;
  const shift = next.length - text.length;
  let draftOut = next;
  for (const pick of [...picks].reverse()) {
    if (pick.end <= prefix) draftOut = draftOut.slice(0, pick.start) + pick.source + draftOut.slice(pick.end);
    else if (pick.start >= changed) draftOut = draftOut.slice(0, pick.start + shift) + pick.source + draftOut.slice(pick.end + shift);
  }
  return draftOut;
}

/** Where a position in the shown text falls in the draft, outside any label. */
function draftIndex(picks: ShownPick[], position: number): number {
  return position + picks.filter(pick => pick.end <= position).reduce((sum, pick) => sum + pick.source.length - (pick.end - pick.start), 0);
}

/** The draft with `[start, end)` of the shown text replaced by a pick and a space, and where the caret goes in the shown text. */
export function insertPick(draft: string, start: number, end: number, item: Pick<ComposerItemDto, 'title' | 'number' | 'ref'>): { draft: string; caret: number } {
  const { picks } = shownPicks(draft);
  const label = pickLabel(item);
  const rest = draft.slice(draftIndex(picks, end)).replace(/^[ \t]+/, '');
  return { draft: `${draft.slice(0, draftIndex(picks, start))}[${label}](${item.ref}) ${rest}`, caret: start + label.length + 1 };
}

/** The draft without the pick whose label ends at `end`, and where its label began, or null when none ends there. */
export function removePickEndingAt(draft: string, end: number): { draft: string; caret: number } | null {
  const { picks } = shownPicks(draft);
  const pick = picks.find(each => each.end === end);
  if (pick === undefined) return null;
  const from = draftIndex(picks, pick.start);
  return { draft: draft.slice(0, from) + draft.slice(from + pick.source.length), caret: pick.start };
}
