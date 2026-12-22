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
import { useEffect, useId, useState, type KeyboardEvent, type ReactNode, type RefObject } from 'react';
import { CircleDot, GitPullRequest } from 'lucide-react';
import type { RemoteGitHubUser } from '@shifting/remote/contracts';
import Avatar from '../Avatar';
import type { ComposerItemDto } from '../types';

export type Item = ComposerItemDto & { pull: boolean };
type Word = { start: number; sign: '#' | '@'; query: string };

const SHOWN = 8;

const NOBODY: RemoteGitHubUser[] = [];

/** The `#` or `@` the caret's word starts with, and what's typed after it. */
function pickedWord(text: string, caret: number): Word | null {
  const match = /(?:^|[\s([{])(?:(#)([^\s#]*)|@([A-Za-z0-9-]*))$/.exec(text.slice(0, caret));
  if (match === null) return null;
  const query = match[2] ?? match[3];
  return { start: caret - query.length - 1, sign: match[1] === undefined ? '@' : '#', query };
}

/** The pull requests and issues Shifting has stored that match: the one numbered so first, then the newest. */
export async function findItems(query: string): Promise<Item[]> {
  const [pulls, issues, workspaces] = await Promise.all([window.bridge.searchComposerItems('PR', query), window.bridge.searchComposerItems('ISSUE', query), window.bridge.listWorkspaces()]);
  // Only github.com's: `owner/repo#12` means that repository there to whoever reads it.
  const elsewhere = new Set(workspaces.filter(each => each.hostingServer.webBaseUrl !== 'https://github.com').map(each => `${each.monitoredOwner}/${each.monitoredRepo}`.toLowerCase()));
  const exact = (item: Item) => Number(item.number === `#${query}`);
  return [...pulls.map(item => ({ ...item, pull: true })), ...issues.map(item => ({ ...item, pull: false }))]
    .filter(item => !elsewhere.has(item.where.toLowerCase())).sort((one, next) => exact(next) - exact(one) || Date.parse(next.at) - Date.parse(one.at)).slice(0, SHOWN);
}

export const itemIcon = (item: Item): ReactNode => item.pull ? <GitPullRequest size={16} aria-hidden="true" /> : <CircleDot size={16} aria-hidden="true" />;

/**
 * Offers pull requests and issues while the caret follows a `#`, and writes the one picked as `owner/repo#12`; after an `@` it offers
 * `people`, those in the group.
 */
export function useItemPicker(value: string, onChange: (value: string) => void, input: RefObject<HTMLTextAreaElement | null>, people = NOBODY) {
  const [word, setWord] = useState<Word | null>(null);
  const [found, setFound] = useState<{ query: string; items: Item[] } | null>(null);
  const [at, setAt] = useState(0);
  const id = useId();
  const query = word?.sign === '#' ? word.query : undefined;
  useEffect(() => {
    if (query === undefined) return;
    let current = true;
    const timer = window.setTimeout(() => void findItems(query).catch((): Item[] => []).then(items => { if (current) { setFound({ query, items }); setAt(0); } }), query === '' ? 0 : 180);
    return () => { current = false; window.clearTimeout(timer); };
  }, [query]);
  // The last matches stay while the next are looked up, so the list doesn't blink; with none it's gone, and `#` is only a character.
  const items: { key: string; name: string; icon: ReactNode; title: string; under?: string }[] = word === null ? []
    : word.sign === '#' ? (found?.items ?? []).map(item => ({ key: item.ref, name: `${item.where}${item.number}`, icon: itemIcon(item), title: item.title, under: `${item.where}${item.number}` }))
      : people.filter(({ login }) => login.toLowerCase().includes(word.query.toLowerCase()))
        .sort((one, next) => Number(next.login.toLowerCase().startsWith(word.query.toLowerCase())) - Number(one.login.toLowerCase().startsWith(word.query.toLowerCase()))).slice(0, SHOWN)
        .map(({ id: person, login }) => ({ key: String(person), name: `@${login}`, icon: <Avatar login={login} size={20} />, title: login }));
  const choose = (item: { name: string }) => {
    if (word === null) return;
    const name = `${item.name} `;
    onChange(value.slice(0, word.start) + name + value.slice(word.start + word.query.length + 1));
    setWord(null);
    const caret = word.start + name.length;
    requestAnimationFrame(() => { input.current?.focus(); input.current?.setSelectionRange(caret, caret); });
  };
  return {
    follow: (field: HTMLTextAreaElement) => {
      const next = pickedWord(field.value, field.selectionStart);
      if (next?.sign === '@' && (word?.query !== next.query || word.sign !== '@')) setAt(0);
      setWord(next);
    },
    close: () => setWord(null),
    /** Whether the key went to the open list. */
    keyDown: (event: KeyboardEvent<HTMLTextAreaElement>): boolean => {
      if (items.length === 0 || event.nativeEvent.isComposing) return false;
      if (event.key === 'ArrowDown' || event.key === 'ArrowUp') setAt((at + (event.key === 'ArrowDown' ? 1 : -1) + items.length) % items.length);
      else if (event.key === 'Enter' && !event.shiftKey || event.key === 'Tab') {
        // What's listed can still be for the word before; a second press picks from the new list.
        if (word?.sign === '@' || found?.query === query) choose(items[at] ?? items[0]);
      }
      else if (event.key === 'Escape') setWord(null);
      else return false;
      event.preventDefault();
      return true;
    },
    inputProps: { 'aria-autocomplete': 'list' as const, 'aria-expanded': items.length > 0, 'aria-controls': items.length > 0 ? id : undefined, 'aria-activedescendant': items.length > 0 ? `${id}-${at}` : undefined },
    list: items.length > 0 && <div className="agt-mentions is-items" id={id} role="listbox" aria-label={word?.sign === '@' ? 'People in this group' : 'Pull requests and issues'}>
      {items.map((item, index) => <button key={item.key} type="button" role="option" id={`${id}-${index}`} aria-selected={index === at} tabIndex={-1}
        onMouseDown={event => event.preventDefault()} onClick={() => choose(item)}>
        {item.icon}<span className="agt-mentions__item"><strong>{item.title}</strong>{item.under !== undefined && <span>{item.under}</span>}</span>
      </button>)}
    </div>,
  };
}
