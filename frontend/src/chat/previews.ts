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
import { useEffect, useRef, useSyncExternalStore, type RefObject } from 'react';
import type { GitHubReference, GitHubReferencePreview } from '../githubReference';
import { pollVisible } from '../ide/pollVisible';
import { loadPreview } from '../pulls/MarkdownBody';
import { itemKey } from './links';
import { createListeners } from '../listeners';

/** What a chat links is read again this often, and only while it's on screen. */
const REFRESH_MS = 2 * 60_000;
/** What can't be read, such as a repository you can't see, is asked for again only this often. */
const RETRY_MS = 20 * 60_000;
// ponytail: whole details, the last shown gone first; keep only what a card draws if they ever weigh.
const MOST_HELD = 60;

// Shared, so a card and its row in the side panel read once and always say the same. Null is what can't be read.
const held = new Map<string, GitHubReferencePreview | null>();
const asked = new Map<string, number>();
const { subscribe, notify } = createListeners();
let changes = 0;

function hold(key: string, preview: GitHubReferencePreview | null): void {
  // A read that fails later, such as offline, keeps what's shown.
  const next = preview ?? held.get(key) ?? null;
  held.delete(key);
  held.set(key, next);
  const [oldest] = held.keys();
  if (held.size > MOST_HELD) held.delete(oldest);
  changes++;
  notify();
}

/** Reads what Shifting has stored, then what changed on GitHub since; `comments` also brings review comments up to date. */
async function read(reference: GitHubReference, comments: boolean): Promise<void> {
  const key = itemKey(reference);
  const ask = comments ? `${key} comments` : key;
  const last = held.has(key) ? asked.get(ask) : undefined;
  if (last !== undefined && Date.now() - last < (held.get(key) === null ? RETRY_MS : REFRESH_MS)) return;
  asked.set(ask, Date.now());
  const stored = await loadPreview(reference);
  hold(key, stored);
  if (stored?.kind !== 'pull') return;
  await window.bridge.refreshPullRequestDetailByRef(`${reference.owner}/${reference.repo}`, reference.number, false, comments);
  hold(key, await loadPreview(reference));
}

/** Keeps what's linked up to date while `element` is on screen. */
export function useReads(references: GitHubReference[], element: RefObject<HTMLElement | null>, comments = false): void {
  const latest = useRef(references);
  latest.current = references;
  const keys = references.map(itemKey).join(' ');
  useEffect(() => element.current === null || keys === '' ? undefined
    : pollVisible(async () => { await Promise.all(latest.current.map(reference => read(reference, comments).catch(() => undefined))); }, REFRESH_MS / 4, element.current),
  [keys, comments, element]);
}

/** A linked pull request or issue, read while `element` is on screen: undefined until then, and null where it can't be. */
export function usePreview(reference: GitHubReference, element: RefObject<HTMLElement | null>, comments = false): GitHubReferencePreview | null | undefined {
  useReads([reference], element, comments);
  const get = () => held.get(itemKey(reference));
  return useSyncExternalStore(subscribe, get, get);
}

/** Draws again as any of them is read, for what depends on several. */
export function usePreviews(): (reference: GitHubReference) => GitHubReferencePreview | null | undefined {
  const get = () => changes;
  useSyncExternalStore(subscribe, get, get);
  return reference => held.get(itemKey(reference));
}
