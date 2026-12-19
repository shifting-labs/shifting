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
import { parseUnifiedDiff, type DiffRow } from '../diffParse';
import type { PullTimelinePayloadDto } from '../types';

const left = (side: string | null | undefined): boolean => side?.toUpperCase() === 'LEFT';
const numberOn = (row: DiffRow, side: string | null | undefined): number | null => left(side) ? row.oldLine : row.newLine;

/** "Lines 141–143", "Removed line 28"; "Old line 28" on the old side of a line the change kept, or of one whose diff is not stored. */
function rangeText(side: string | null | undefined, start: number, end: number, rows: readonly DiffRow[] = []): string {
  const lines = start === end ? `line ${end}` : `lines ${start}–${end}`;
  if (!left(side)) return `${lines[0].toUpperCase()}${lines.slice(1)}`;
  return rows.length > 0 && rows.every(row => row.kind === 'del') ? `Removed ${lines}` : `Old ${lines}`;
}

/**
 * Where a review thread sits, in words, by the diff recorded when it was started, so an outdated one never names newer lines; null for one
 * on a whole file. Its range can start on the other side than it ends on. Where the side it starts on is not stored, only its last line is named.
 */
export function threadRange(payload: PullTimelinePayloadDto): string | null {
  const { side, startSide } = payload;
  // The recorded diff has the lines' original numbers.
  const end = payload.originalLine ?? payload.line;
  if (end === null) return null;
  const start = (payload.originalLine !== null ? payload.originalStartLine : payload.startLine) ?? null;
  const rows = parseUnifiedDiff(payload.diffHunk).flatMap(hunk => hunk.rows);
  const last = rows.findIndex(row => numberOn(row, side) === end);
  const ends = rangeText(side, end, end, last === -1 ? [] : [rows[last]]);
  if (start === null || start === end && (startSide == null || left(startSide) === left(side))) return ends;
  const endsOn = `Ends on ${ends[0].toLowerCase()}${ends.slice(1)}`;
  if (startSide == null) return endsOn;
  if (left(startSide) !== left(side)) {
    const first = rows.findIndex(row => numberOn(row, startSide) === start);
    if (first === -1 || last === -1 || first > last) return endsOn;
    return `${rangeText(startSide, start, start, [rows[first]])} to ${ends[0].toLowerCase()}${ends.slice(1)}`;
  }
  return rangeText(side, start, end, rows.filter(row => {
    const number = numberOn(row, side);
    return number !== null && number >= start && number <= end;
  }));
}
