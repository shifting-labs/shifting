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
import { useState, useSyncExternalStore } from 'react';

/** One wording of a comment, and whose it is: the user's, or the agent's that wrote it. */
export type Wording = { by: string; text: string };

/**
 * Every wording of a comment and the one in its box. While the user's review does not have an edit yet, `base` is what the review had when
 * the edit began: if the review has something else by then, the edit must not replace it unseen. It is null once the review has the words.
 */
export type CommentWords = { versions: Wording[]; at: number; base: string | null };

export const YOU = 'You';
/** Whose the words are that Better words wrote. */
export const AI_DRAFT = 'AI draft';

/** Whose words are in the box, as it says it. */
export const whoseWords = (by: string): string => by === YOU ? 'Your words' : by === AI_DRAFT ? by : `${by}’s words`;

const KEY = 'shifting.comment-words';
/** The comments edited last keep their words on this Mac; older ones are let go. */
const MAX_COMMENTS = 100;

const words = (value: unknown): value is CommentWords => {
  if (typeof value !== 'object' || value === null) return false;
  const { versions, at, base } = value as Partial<CommentWords>;
  return Array.isArray(versions) && versions.length > 0 && versions.every(each => typeof each?.by === 'string' && typeof each.text === 'string')
    && typeof at === 'number' && Number.isInteger(at) && at >= 0 && at < versions.length && (base === null || typeof base === 'string');
};

/** Reads what is kept; anything malformed is left out on its own. */
export function parseWords(stored: string | null): Map<string, CommentWords> {
  try {
    const entries: unknown = JSON.parse(stored ?? '[]');
    return new Map((Array.isArray(entries) ? entries : []).filter((entry): entry is [string, CommentWords] =>
      Array.isArray(entry) && typeof entry[0] === 'string' && words(entry[1])));
  }
  catch { return new Map(); }
}

let kept: Map<string, CommentWords> | null = null;
let revision = 0;
const listeners = new Set<() => void>();

function all(): Map<string, CommentWords> {
  if (kept === null) {
    try { kept = parseWords(window.localStorage.getItem(KEY)); }
    catch { kept = new Map(); }
  }
  return kept;
}

function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
}

export const keptWords = (key: string): CommentWords | null => all().get(key) ?? null;

export const useKeptWords = (key: string): CommentWords | null => useSyncExternalStore(subscribe, () => keptWords(key), () => null);

/** Goes up each time any comment's words change. */
export const useWordsRevision = (): number => useSyncExternalStore(subscribe, () => revision, () => 0);

function store(map: Map<string, CommentWords>): void {
  revision += 1;
  try { window.localStorage.setItem(KEY, JSON.stringify([...map])); }
  catch { /* They still hold while the app is open. */ }
  for (const listener of [...listeners]) listener();
}

export function keepWords(key: string, next: CommentWords): void {
  const map = all();
  // Written last, kept longest.
  map.delete(key);
  map.set(key, next);
  for (const oldest of [...map.keys()].slice(0, Math.max(0, map.size - MAX_COMMENTS))) map.delete(oldest);
  store(map);
}

/** Lets go of words that were sent. */
export function dropWords(key: string): void {
  if (all().delete(key)) store(all());
}

/** The comment's words with one more wording in its box. Typing goes on in the user's newest one instead of adding one a keystroke. */
export function withWording({ versions, at }: CommentWords, next: Wording, base: string | null): CommentWords {
  const typing = next.by === YOU && versions[at].by === YOU && at === versions.length - 1;
  const changed = typing ? [...versions.slice(0, -1), next] : [...versions, next];
  return { versions: changed, at: changed.length - 1, base };
}

/** The comment's words with a wording the user picked in its box: the same version again when it is one already. */
export function pickedWording(current: CommentWords, next: Wording, base: string | null): CommentWords {
  const at = current.versions.findIndex(each => each.text === next.text);
  return at >= 0 ? { ...current, at, base } : withWording(current, next, base);
}

/**
 * The words an agent suggests for the comment, each in a fenced block it marked "comment", and what it said besides them. Any other
 * block is part of what it said.
 */
export function suggestedWords(answer: string): { said: string; words: string[] } {
  const words: string[] = [];
  const said = answer.replace(/^[ \t]*(`{3,}|~{3,})[ \t]*comment[ \t]*\n([\s\S]*?)\n[ \t]*\1[`~]*[ \t]*$/gm, (block, _fence: string, text: string) => {
    if (text.trim() === '') return block;
    words.push(text.trim());
    return '';
  });
  return { said: words.length === 0 ? answer : said.trim(), words };
}

const BLOCK = /^[ \t]*(`{3,}|~{3,})[^\n]*\n[\s\S]*?^[ \t]*\1[`~]*[ \t]*$/gm;

/** Suggested words for the comment in the box. Words alone replace only its words, so its code blocks, such as a suggestion, stay under them. */
export function withCodeKept(words: string, now: string): string {
  const kept = [...now.matchAll(BLOCK)].map(block => block[0]);
  return kept.length === 0 || words.search(BLOCK) >= 0 ? words : [words, ...kept].join('\n');
}

/** A question led by the words in the box, unless the talk has them already: an agent can only reword what it was given. */
export function withWordsNow(question: string, now: string, known: readonly string[]): string {
  const words = now.trim();
  return words === '' || known.some(text => text.replace(/^> ?/gm, '').includes(words)) ? question
    : `${`My words now: ${words}`.split('\n').map(line => `> ${line}`).join('\n')}\n\n${question}`;
}

/** A wording that came from elsewhere joins the others without changing the one in the box. */
export const alsoWorded = (current: CommentWords, wording: Wording): CommentWords =>
  wording.text.trim() === '' || current.versions.some(each => each.text === wording.text) ? current : { ...current, versions: [...current.versions, wording] };

/**
 * The words in an open comment's box. They start as the user left them, or as `source`, and after that only the user changes them: what
 * the agent rewords while the comment is open joins its versions. Mount it once for each comment.
 *
 * @param saved the wording in the user's review, which the box shows unless it holds an edit the review does not have yet
 * @param following the box follows `source` until the user changes it, as a reply drafted again for newer words does
 */
export function useCommentWords(key: string, source: Wording, saved: string | null, following = false): CommentWords {
  const [opened] = useState(source);
  const own = useKeptWords(key) ?? { versions: [following ? source : opened], at: 0, base: null };
  const known = alsoWorded(own, source);
  // An edit began from the base, which is its own last save or a wording it had already.
  if (saved === null || saved === known.base) return known;
  if (known.base !== null) return alsoWorded(known, { by: YOU, text: saved });
  // What is in the review is what posts, so the box never shows anything else in its place. It is saved without the spaces around it.
  if (known.versions[known.at].text.trim() === saved) return known;
  const at = known.versions.findIndex(each => each.text.trim() === saved);
  return at >= 0 ? { ...known, at } : { ...known, versions: [...known.versions, { by: YOU, text: saved }], at: known.versions.length };
}
