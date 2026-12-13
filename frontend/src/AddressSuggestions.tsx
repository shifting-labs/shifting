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
import { GitPullRequest, Search } from 'lucide-react';
import { PageIcon } from './BrowserTiles';
import { relativeTime } from '@shifting/ui/relativeTime';
import type { Bookmark, InAppBrowserTab, RecentWebPage } from './types';
import { host, typedWebAddress } from './webAddress';

export type Suggestion =
  | { kind: 'pull'; repo: string; number: number; url: string }
  | { kind: 'page'; tab: InAppBrowserTab }
  | { kind: 'mark'; bookmark: Bookmark }
  | { kind: 'visit'; page: RecentWebPage }
  | { kind: 'go'; url: string; search: boolean };

const OPEN_PAGES = 4;
const PULL_SHORTCUT = /^([\w.-]+)\/([\w.-]+)#([1-9]\d*)$/;

/** `owner/repo#123`: a github.com pull request, shown on Shifting's own page. */
export function pullShortcut(text: string): Extract<Suggestion, { kind: 'pull' }> | null {
  const match = PULL_SHORTCUT.exec(text.trim());
  if (!match) return null;
  const repo = `${match[1]}/${match[2]}`;
  return { kind: 'pull', repo, number: Number(match[3]), url: `https://github.com/${repo}/pull/${match[3]}` };
}
const MARKS = 3;
const VISITS = 5;

/** What the address bar offers for typed text: open pages first, then bookmarks, then history, then the search or address itself. */
export function suggest(text: string, tabs: InAppBrowserTab[], history: RecentWebPage[], currentId: string, bookmarks: Bookmark[] = []): Suggestion[] {
  const words = text.trim().toLowerCase();
  if (!words) return [];
  const pull = pullShortcut(text);
  if (pull) return [pull, { kind: 'go', url: `https://www.google.com/search?q=${encodeURIComponent(text.trim())}`, search: true }];
  const matches = (title: string, url: string) => `${title} ${url}`.toLowerCase().includes(words);
  const pages = tabs.filter(tab => tab.id !== currentId && tab.url && matches(tab.name ?? tab.title, tab.url)).slice(0, OPEN_PAGES);
  const seen = new Set(pages.map(tab => tab.url));
  const marks = bookmarks.filter(item => item.url !== undefined && !seen.has(item.url) && matches(item.title, item.url)).slice(0, MARKS);
  for (const item of marks) seen.add(item.url ?? '');
  const visits: RecentWebPage[] = [];
  for (const page of history) {
    if (visits.length === VISITS) break;
    if (seen.has(page.url) || !matches(page.title, page.url)) continue;
    seen.add(page.url);
    visits.push(page);
  }
  let go: Suggestion[] = [];
  try {
    const url = typedWebAddress(text);
    go = [{ kind: 'go', url, search: url.startsWith('https://www.google.com/search?') }];
  }
  catch { /* Text that is neither words nor an address offers only what it matches. */ }
  return [...pages.map(tab => ({ kind: 'page' as const, tab })), ...marks.map(bookmark => ({ kind: 'mark' as const, bookmark })),
    ...visits.map(page => ({ kind: 'visit' as const, page })), ...go];
}

/** The list under the address bar; the field keeps focus and drives it with the arrow keys. */
export function SuggestionList({ id, items, active, text, onPick }: {
  id: string;
  items: Suggestion[];
  active: number;
  text: string;
  onPick: (item: Suggestion) => void;
}) {
  const firstVisit = items.findIndex(item => item.kind === 'visit');
  const firstMark = items.findIndex(item => item.kind === 'mark');
  return <div className="address-suggest" id={id} role="listbox" aria-label="Suggestions">
    {items.map((item, index) => {
      const heading = index === 0 && item.kind === 'pull' ? 'Pull request' : index === 0 && item.kind === 'page' ? 'Open pages'
        : index === firstMark ? 'Bookmarks' : index === firstVisit ? 'History' : null;
      const [icon, title, sub, note] = item.kind === 'pull'
        ? [<GitPullRequest key="icon" size={14} />, `#${item.number} in ${item.repo}`, 'Opens in Shifting', 'Open ↵']
        : item.kind === 'page'
        ? [<PageIcon key="icon" tab={item.tab} />, item.tab.name ?? (item.tab.title || item.tab.url), item.tab.url, 'Go to page']
        : item.kind === 'mark'
        ? [<PageIcon key="icon" tab={{ favicon: item.bookmark.favicon ?? null }} />, item.bookmark.title, item.bookmark.url ?? '', 'Bookmark']
        : item.kind === 'visit'
          ? [<PageIcon key="icon" tab={item.page} />, item.page.title || item.page.url, item.page.url, relativeTime(item.page.visitedAt, { suffix: true })]
          : [<Search key="icon" size={14} />, item.search ? text.trim() : host(item.url, true), item.search ? null : item.url, item.search ? 'Search Google' : 'Go to address'];
      return <div key={`${item.kind} ${index}`}>
        {heading && <div className="address-suggest__heading" role="presentation">{heading}</div>}
        <div id={`${id}-${index}`} role="option" aria-selected={index === active} className={`address-suggest__row${index === active ? ' is-active' : ''}`}
          onMouseDown={event => event.preventDefault()} onClick={() => onPick(item)}>
          <span className="address-suggest__icon" aria-hidden="true">{icon}</span>
          <span className="address-suggest__text"><span className="address-suggest__title">{title}</span>{sub && <span className="address-suggest__sub">{sub}</span>}</span>
          <span className="address-suggest__note">{note}</span>
        </div>
      </div>;
    })}
  </div>;
}
