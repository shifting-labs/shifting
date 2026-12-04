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
import { findingLines, type ReviewFindingDto } from './agent-review/contracts';

/** One row of the diff a comment is about, and whether the comment covers it. */
export type CommentDiffRow = DiffRow & { covered: boolean };

/** Where a comment sits, in words, and the diff around it. No rows means its diff is not stored; none is made up. */
export type CommentDiff = { path: string | null; range: string; rows: CommentDiffRow[] };

const UNCHANGED_AROUND = 3;
/** Past three unchanged lines, or this many rows of any kind: a new file has no unchanged ones. */
const ROWS_AROUND = 8;

const left = (side: string | null | undefined): boolean => side?.toUpperCase() === 'LEFT';
const numberOn = (row: DiffRow, side: string | null | undefined): number | null => left(side) ? row.oldLine : row.newLine;

/** "Lines 141–143", "Removed line 28"; "Old line 28" on the old side of a line the change kept, or of one whose diff is not stored. */
function rangeText(side: string | null | undefined, start: number, end: number, rows: readonly DiffRow[] = []): string {
  const lines = start === end ? `line ${end}` : `lines ${start}–${end}`;
  if (!left(side)) return `${lines[0].toUpperCase()}${lines.slice(1)}`;
  return rows.length > 0 && rows.every(row => row.kind === 'del') ? `Removed ${lines}` : `Old ${lines}`;
}

/** The comment's rows, and around them up to three unchanged lines on each side. */
function around(rows: readonly DiffRow[], covered: ReadonlySet<number>): CommentDiffRow[] {
  if (covered.size === 0) return [];
  const reach = (from: number, step: 1 | -1): number => {
    let at = from;
    let unchanged = 0;
    for (let next = from + step, taken = 0; next >= 0 && next < rows.length && taken < ROWS_AROUND && unchanged < UNCHANGED_AROUND; next += step, taken++) {
      if (rows[next].kind === 'context') unchanged++;
      at = next;
    }
    return at;
  };
  const first = reach(Math.min(...covered), -1);
  const last = reach(Math.max(...covered), 1);
  return rows.slice(first, last + 1).map((row, index) => ({ ...row, covered: covered.has(first + index) }));
}

/** A private comment in the diff it was validated against; null for one about the whole change. */
export function findingDiff(finding: ReviewFindingDto): CommentDiff | null {
  const lines = findingLines(finding);
  if (lines === null) return null;
  const rows = finding.rows ?? [];
  const { side, startLine, endLine } = lines;
  const covered = new Set(rows.flatMap((row, index) => {
    const number = numberOn(row, side);
    return number !== null && number >= startLine && number <= endLine ? [index] : [];
  }));
  return { path: lines.path, range: rangeText(side, startLine, endLine, rows.filter((_, index) => covered.has(index))), rows: around(rows, covered) };
}

/**
 * A review thread in the diff recorded when it was started, so an outdated one never shows newer code; null for one on a whole file.
 * Its range can start on the other side than it ends on. Where the side it starts on is not stored, only its last line is marked.
 */
export function threadDiff(payload: PullTimelinePayloadDto): CommentDiff | null {
  const { path, side, startSide } = payload;
  // The recorded diff has the lines' original numbers.
  const end = payload.originalLine ?? payload.line;
  if (end === null) return null;
  const start = (payload.originalLine !== null ? payload.originalStartLine : payload.startLine) ?? null;
  const rows = parseUnifiedDiff(payload.diffHunk).flatMap(hunk => hunk.rows);
  const last = rows.findIndex(row => numberOn(row, side) === end);
  const only = (range: string): CommentDiff => ({ path, range, rows: around(rows, new Set(last === -1 ? [] : [last])) });

  if (start === null || start === end && (startSide == null || left(startSide) === left(side))) return only(rangeText(side, end, end, last === -1 ? [] : [rows[last]]));
  const ends = rangeText(side, end, end, last === -1 ? [] : [rows[last]]);
  const endsOn = `Ends on ${ends[0].toLowerCase()}${ends.slice(1)}`;
  if (startSide == null) return only(endsOn);
  const first = rows.findIndex(row => numberOn(row, startSide) === start);
  if (left(startSide) !== left(side)) {
    if (first === -1 || last === -1 || first > last) return only(endsOn);
    const starts = rangeText(startSide, start, start, [rows[first]]);
    const covered = new Set(Array.from({ length: last - first + 1 }, (_, index) => first + index));
    return { path, range: `${starts} to ${ends[0].toLowerCase()}${ends.slice(1)}`, rows: around(rows, covered) };
  }
  const covered = new Set(rows.flatMap((row, index) => {
    const number = numberOn(row, side);
    return number !== null && number >= start && number <= end ? [index] : [];
  }));
  return { path, range: rangeText(side, start, end, rows.filter((_, index) => covered.has(index))), rows: around(rows, covered) };
}
