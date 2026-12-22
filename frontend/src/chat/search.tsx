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
import { useEffect, useRef, type KeyboardEvent, type ReactNode, type RefObject } from 'react';
import { Search, X } from 'lucide-react';
import { MOST_SEARCH, type ChatHit } from '@shifting/remote/contracts';
import { Button } from '@shifting/ui/slate';
import { isFindShortcut } from '../FindBar';
import { useChat, useChatAct } from './chatStore';
import { cleaned, wordsOf } from './model';

/** The words of a search, the longest first, so a word is marked whole where a shorter one is part of it. */
const wordsIn = (query: string): string[] => query.toLowerCase().split(/\s+/).filter(word => word !== '').sort((one, next) => next.length - one.length);
const patternOf = (query: string): RegExp => new RegExp(wordsIn(query).map(word => word.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('|'), 'gi');

/** A text with the words of a search marked. */
export function Marked({ text, query }: { text: string; query: string }): ReactNode {
  if (query.trim() === '') return text;
  const parts: ReactNode[] = [];
  let from = 0;
  for (const { 0: word, index } of text.matchAll(patternOf(query))) {
    parts.push(text.slice(from, index), <mark key={index}>{word}</mark>);
    from = index + word.length;
  }
  return <>{parts}{text.slice(from)}</>;
}

/** What a message says from a little before the first word found, for a line too short for all of it. */
export function excerpt(message: ChatHit['message'], query: string, lead: number): string {
  const words = wordsOf(message);
  // A word found in a link's address alone shows only in what was written.
  const text = words.search(patternOf(query)) < 0 ? message.text.replace(/\s+/g, ' ') : words;
  const at = Math.max(0, text.search(patternOf(query)));
  const start = text.indexOf(' ', at - lead) + 1;
  return at <= lead ? text : `…${text.slice(start === 0 || start > at ? at : start)}`;
}

/** Marks the words of a search in a message that's drawn already, until the function it gives back is called. */
export function markIn(message: Element, query: string): () => void {
  const body = message.querySelector('.markdown-body');
  const found: Range[] = [];
  for (const walk = document.createTreeWalker(body ?? message, NodeFilter.SHOW_TEXT); body !== null && walk.nextNode();) {
    for (const { 0: word, index } of (walk.currentNode.textContent ?? '').matchAll(patternOf(query))) {
      const range = new Range();
      range.setStart(walk.currentNode, index);
      range.setEnd(walk.currentNode, index + word.length);
      found.push(range);
    }
  }
  CSS.highlights.set('chat-found', new Highlight(...found));
  return () => { CSS.highlights.delete('chat-found'); };
}

const RESTS_MS = 200;

/**
 * The messages that hold every word typed, in every chat or `within` a conversation or a whole group, asked for once the typing rests.
 * Until they come, the ones held that have the new words too stay.
 */
export function useSearch(typed: string, within?: string) {
  const query = cleaned(typed.replace(/\s+/g, ' ')).slice(0, MOST_SEARCH).trim();
  const last = useChat(state => within === undefined ? state.searched.everywhere : state.searched.within);
  const ready = useChat(state => state.link === 'connected' && !state.catching);
  const { act, error } = useChatAct();
  const held = last?.in === within ? last : null;
  const answered = held?.query === query;
  const ask = (page: number) => act({ kind: 'search', query, ...(within === undefined ? {} : { in: within }), page });
  const latest = useRef(ask);
  latest.current = ask;
  useEffect(() => {
    if (query === '' || !ready) return;
    const timer = setTimeout(() => void latest.current(0), RESTS_MS);
    return () => clearTimeout(timer);
  }, [query, within, ready]);
  const hits = query === '' || held === null ? [] : answered ? held.hits : held.hits.filter(({ message }) => wordsIn(query).every(word => message.text.toLowerCase().includes(word)));
  return { query, hits, waiting: query !== '' && !answered && error === null && ready, trouble: query === '' ? null : !ready ? 'Messages can’t be searched until you’re connected.' : error,
    /** Changes with each page there's more after. */ more: answered && held.more ? `${query}:${held.page}` : null, next: () => void ask((held?.page ?? 0) + 1) };
}

/** A search field: Enter opens the first row under it, and the arrow keys go through them. An input method's own Enter does neither. */
export function FindField({ input, label, placeholder, value, onChange, onEscape }: { input: RefObject<HTMLInputElement | null>; label: string; placeholder: string; value: string;
  onChange: (value: string) => void; onEscape: () => void }) {
  return <div className="chat-find">
    <Search size={16} aria-hidden="true" />
    <input ref={input} type="search" className="sh-input" aria-label={label} placeholder={placeholder} spellCheck={false} value={value} onChange={event => onChange(event.target.value)}
      onKeyDown={event => { if (event.key === 'Escape') { event.stopPropagation(); onEscape(); } }} />
    {value !== '' && <Button type="button" variant="ghost" size="icon-xs" aria-label="Clear" title="Clear" onClick={() => { onChange(''); input.current?.focus(); }}><X size={16} aria-hidden="true" /></Button>}
  </div>;
}

/** The keys of a search field and the rows under it, for what holds both. */
export function rowKeys(event: KeyboardEvent<HTMLElement>, rows: string): void {
  if (event.nativeEvent.isComposing || event.defaultPrevented || !['ArrowDown', 'ArrowUp', 'Enter'].includes(event.key)) return;
  const field = event.currentTarget.querySelector('input');
  const all = [...event.currentTarget.querySelectorAll<HTMLElement>(rows)];
  const at = all.indexOf(document.activeElement as HTMLElement);
  if (event.key === 'Enter') {
    if (document.activeElement !== field || field?.value.trim() === '' || all.length === 0) return;
    all[0].click();
  }
  else if (at < 0 && document.activeElement !== field) return;
  else (all[at + (event.key === 'ArrowDown' ? 1 : -1)] ?? (event.key === 'ArrowUp' ? field : null))?.focus();
  event.preventDefault();
}

/** ⌘F looks in the chat that's open, which has more than the page shows. */
export function useFindHere(open: () => void): void {
  const latest = useRef(open);
  latest.current = open;
  useEffect(() => {
    const find = (event: globalThis.KeyboardEvent) => {
      if (!isFindShortcut(event) || document.querySelector('dialog:modal') !== null) return;
      event.preventDefault();
      latest.current();
    };
    // Before the page's own Find, which leaves a key that's taken.
    window.addEventListener('keydown', find, true);
    return () => window.removeEventListener('keydown', find, true);
  }, []);
}
