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
import { useEffect, useId, useState, type KeyboardEvent, type RefObject } from 'react';
import { CircleDot, GitPullRequest } from 'lucide-react';
import type { ComposerItemDto } from '../types';

type Item = ComposerItemDto & { pull: boolean };
type Word = { start: number; query: string };

const SHOWN = 8;

/** The `#` the caret's word starts with, and what's typed after it. */
export function itemWord(text: string, caret: number): Word | null {
  const match = /(?:^|[\s([{])#([^\s#]*)$/.exec(text.slice(0, caret));
  return match === null ? null : { start: caret - match[1].length - 1, query: match[1] };
}

/** The pull requests and issues Shifting has stored that match: the one numbered so first, then the newest. */
async function findItems(query: string): Promise<Item[]> {
  const [pulls, issues, workspaces] = await Promise.all([window.bridge.searchComposerItems('PR', query), window.bridge.searchComposerItems('ISSUE', query), window.bridge.listWorkspaces()]);
  // Only github.com's: `owner/repo#12` means that repository there to whoever reads it.
  const elsewhere = new Set(workspaces.filter(each => each.hostingServer.webBaseUrl !== 'https://github.com').map(each => `${each.monitoredOwner}/${each.monitoredRepo}`.toLowerCase()));
  const exact = (item: Item) => Number(item.number === `#${query}`);
  return [...pulls.map(item => ({ ...item, pull: true })), ...issues.map(item => ({ ...item, pull: false }))]
    .filter(item => !elsewhere.has(item.where.toLowerCase())).sort((one, next) => exact(next) - exact(one) || Date.parse(next.at) - Date.parse(one.at)).slice(0, SHOWN);
}

/** Offers pull requests and issues while the caret follows a `#`, and writes the one picked as `owner/repo#12`. */
export function useItemPicker(value: string, onChange: (value: string) => void, input: RefObject<HTMLTextAreaElement | null>) {
  const [word, setWord] = useState<Word | null>(null);
  const [found, setFound] = useState<{ query: string; items: Item[] } | null>(null);
  const [at, setAt] = useState(0);
  const id = useId();
  const query = word?.query;
  useEffect(() => {
    if (query === undefined) return;
    let current = true;
    const timer = window.setTimeout(() => void findItems(query).catch((): Item[] => []).then(items => { if (current) { setFound({ query, items }); setAt(0); } }), query === '' ? 0 : 180);
    return () => { current = false; window.clearTimeout(timer); };
  }, [query]);
  // The last matches stay while the next are looked up, so the list doesn't blink; with none it's gone, and `#` is only a character.
  const items = word === null ? [] : found?.items ?? [];
  const choose = (item: Item) => {
    if (word === null) return;
    const name = `${item.where}${item.number} `;
    onChange(value.slice(0, word.start) + name + value.slice(word.start + word.query.length + 1));
    setWord(null);
    const caret = word.start + name.length;
    requestAnimationFrame(() => { input.current?.focus(); input.current?.setSelectionRange(caret, caret); });
  };
  return {
    follow: (field: HTMLTextAreaElement) => setWord(itemWord(field.value, field.selectionStart)),
    close: () => setWord(null),
    /** Whether the key went to the open list. */
    keyDown: (event: KeyboardEvent<HTMLTextAreaElement>): boolean => {
      if (items.length === 0 || event.nativeEvent.isComposing) return false;
      if (event.key === 'ArrowDown' || event.key === 'ArrowUp') setAt((at + (event.key === 'ArrowDown' ? 1 : -1) + items.length) % items.length);
      else if (event.key === 'Enter' && !event.shiftKey || event.key === 'Tab') {
        // What's listed can still be for the word before; a second press picks from the new list.
        if (found?.query === query) choose(items[at] ?? items[0]);
      }
      else if (event.key === 'Escape') setWord(null);
      else return false;
      event.preventDefault();
      return true;
    },
    inputProps: { 'aria-autocomplete': 'list' as const, 'aria-expanded': items.length > 0, 'aria-controls': items.length > 0 ? id : undefined, 'aria-activedescendant': items.length > 0 ? `${id}-${at}` : undefined },
    list: items.length > 0 && <div className="agt-mentions is-items" id={id} role="listbox" aria-label="Pull requests and issues">
      {items.map((item, index) => <button key={item.ref} type="button" role="option" id={`${id}-${index}`} aria-selected={index === at} tabIndex={-1}
        onMouseDown={event => event.preventDefault()} onClick={() => choose(item)}>
        {item.pull ? <GitPullRequest size={16} aria-hidden="true" /> : <CircleDot size={16} aria-hidden="true" />}
        <span className="agt-mentions__item"><strong>{item.title}</strong><span>{item.where}{item.number}</span></span>
      </button>)}
    </div>,
  };
}
