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
import { useLayoutEffect, useRef, type RefObject } from 'react';
import type { AssistantTargetDto } from '../types';
import type { IntentChoice } from './model';

/** What the bar can point at on a page. */
export type PointKind = 'pull' | 'file' | 'lines' | 'check' | 'comment' | 'finding' | 'card' | 'task';

/**
 * One thing on the page the bar can point at: what it is, the item it belongs to (which the message may act on), its name, and what the
 * page shows of it that Shifting does not store, such as a pull request's code or a failing check's log.
 */
export type PointTarget = AssistantTargetDto & { kind: PointKind };

/** The most a target carries of what the page shows; the backend's AssistantTarget.MAXIMUM_EXCERPT. */
export const MAXIMUM_EXCERPT = 8000;

/** What the bar offers to do with a pointed thing: the words it sends, and what they are picked to do. */
export type Verb = { words: string; intent: IntentChoice };

/** A pull request's ref as the bar names it, as `screenRef` does. */
export const pullRef = (repo: string, number: number): string => `pr:${repo.toLowerCase()}#${number}`;

/** The verbs each kind offers first; typed words follow a verb's own. */
export const VERBS: Record<PointKind, Verb[]> = {
  pull: [{ words: 'Explain this pull request', intent: 'ANSWER' }, { words: 'Start a task on this pull request', intent: 'TASK' }],
  file: [{ words: 'Explain this file', intent: 'ANSWER' }, { words: 'Write tests for this file', intent: 'TASK' }],
  lines: [{ words: 'Fix these lines', intent: 'TASK' }, { words: 'Explain these lines', intent: 'ANSWER' }, { words: 'Write a test for these lines', intent: 'TASK' }],
  check: [{ words: 'Fix this failing check', intent: 'TASK' }, { words: 'Explain why this check failed', intent: 'ANSWER' }],
  comment: [{ words: 'Do what this comment asks', intent: 'TASK' }, { words: 'Explain this comment', intent: 'ANSWER' }],
  finding: [{ words: 'Fix this finding', intent: 'TASK' }, { words: 'Explain this finding', intent: 'ANSWER' }],
  card: [{ words: 'Explain this card', intent: 'ANSWER' }, { words: 'Start a task on this card', intent: 'TASK' }],
  task: [{ words: 'Explain where this task stands', intent: 'ANSWER' }],
};

/** A verb's words, then what the user typed after them. */
export const verbText = (verb: Verb, typed: string): string => typed.trim() === '' ? verb.words : `${verb.words}: ${typed.trim()}`;

type Entry = { element: RefObject<HTMLElement | null>; target: PointTarget };

const entries = new Set<Entry>();

/**
 * Lets the bar point at this element while it is on screen, as the target names it at each draw. A null target takes it off, such as a
 * file with no lines picked.
 */
export function usePointTarget(element: RefObject<HTMLElement | null>, target: PointTarget | null): void {
  const entry = useRef<Entry | null>(null);
  const key = target === null ? null : `${target.kind}\n${target.ref}\n${target.label}`;
  useLayoutEffect(() => {
    const mine = entry.current;
    if (key === null || mine === null || mine.element !== element) return;
    entries.add(mine);
    return () => { entries.delete(mine); };
  }, [element, key]);
  // The latest words and code, without registering again at every draw.
  if (target === null) entry.current = null;
  else if (entry.current === null || entry.current.element !== element) entry.current = { element, target };
  else entry.current.target = target;
}

/** A pickable thing in view, with where it is. */
export type Shown = { target: PointTarget; element: HTMLElement; box: DOMRect };

/**
 * The things that can be pointed at and are in view now, top to bottom, then left to right; with `covered`, those under something else
 * too, such as what the user picked by hand under the Assistant's island.
 */
export function pointable(covered = false): Shown[] {
  const shown: Shown[] = [];
  for (const entry of entries) {
    const element = entry.element.current;
    if (element === null || !element.isConnected) continue;
    const box = element.getBoundingClientRect();
    if (box.width === 0 || box.height === 0 || box.bottom < 0 || box.right < 0 || box.top > window.innerHeight || box.left > window.innerWidth) continue;
    // Its corner, where the letter goes, must not be under something else, such as a task open over Home; letters cover nothing.
    const hit = covered ? null : document.elementFromPoint(Math.min(Math.max(box.left + 8, 0), window.innerWidth - 1), Math.min(Math.max(box.top + 8, 0), window.innerHeight - 1));
    if (hit !== null && !element.contains(hit) && hit.closest('.point-overlay') === null) continue;
    shown.push({ target: entry.target, element, box });
  }
  return shown.sort((a, b) => a.box.top - b.box.top || a.box.left - b.box.left);
}

/** The thing that holds a node, such as the lines a selection starts in; the innermost when they nest. */
export function pointableAt(node: Node): Shown | null {
  return pointable(true).filter(each => each.element.contains(node)).sort((a, b) => (a.element.contains(b.element) ? 1 : b.element.contains(a.element) ? -1 : 0))[0] ?? null;
}

// Home row first, so the first few letters are under the fingers.
const LETTERS = 'ASDFGHJKLQWERTYUIOPZXCVBNM';

/** One letter each while 26 are enough, else the last letters lead pairs; no label starts like another. */
export function letters(count: number): string[] {
  if (count <= LETTERS.length) return [...LETTERS.slice(0, count)];
  // Each letter that leads pairs gives up its own place and adds 26.
  const singles = LETTERS.length - Math.ceil((count - LETTERS.length) / (LETTERS.length - 1));
  const labels = [...LETTERS.slice(0, singles)];
  for (const first of LETTERS.slice(singles)) {
    for (const second of LETTERS) {
      if (labels.length === count) return labels;
      labels.push(first + second);
    }
  }
  return labels;
}
