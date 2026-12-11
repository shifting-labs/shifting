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

import { useCallback, useEffect, useRef, useState } from 'react';
import { errorMessage } from '../errorMessage';
import type { IssueFilter, RepositoryIssueSnapshotDto } from '../types';
import type { HostingProviderName, IssueCard, IssueCardPage } from './contracts';

export const ISSUE_PAGE = 50;
const REREAD_MS = 30_000;

/** Where one provider's open issues come from: a workspace's own repository, or every watched repository it hosts. */
export type IssueSource = { provider: HostingProviderName; read: (page: number, filter: IssueFilter) => Promise<IssueCardPage> };
export type IssuePages = Partial<Record<HostingProviderName, IssueCardPage>>;

/** A workspace's stored page as cards that name their workspace and repository. */
export const cardsOf = (workspaceId: string, snapshot: RepositoryIssueSnapshotDto): IssueCardPage => ({
  issues: snapshot.issues.map(issue => ({ ...issue, workspaceId, repository: `${snapshot.repository.owner}/${snapshot.repository.repo}` })),
  page: snapshot.page, totalIssues: snapshot.totalIssues, hasMore: snapshot.hasMore, syncedAt: snapshot.syncedAt,
});

/** A next page's rows after the loaded ones, without those already loaded. */
export function appendNew<T extends { id: string | number }>(loaded: T[], next: T[]): T[] {
  const ids = new Set(loaded.map(item => item.id));
  return [...loaded, ...next.filter(item => !ids.has(item.id))];
}

/** Whether a paged list is scrolled close enough to its end to read the next page. */
export const nearListEnd = (list: HTMLElement): boolean => list.scrollHeight - list.scrollTop - list.clientHeight < 240;

/** A reread replaces the loaded rows, but the issue being read keeps its row even after the store dropped it. */
export function keepReading(current: IssueCardPage, fresh: IssueCardPage, reading: (issue: IssueCard) => boolean): IssueCardPage {
  const index = current.issues.findIndex(reading);
  if (index < 0 || fresh.issues.some(reading)) return fresh;
  return { ...fresh, issues: [...fresh.issues.slice(0, index), current.issues[index], ...fresh.issues.slice(index)] };
}

/**
 * The loaded pages of each source's open issues that match the filter. While the page is shown they are reread, so the
 * list follows the backend's sync, and the issue being read stays in its row until the reader moves on.
 */
export function useIssuePages(scope: string, sources: IssueSource[], filter: IssueFilter, reading: (issue: IssueCard) => boolean) {
  const [pages, setPages] = useState<IssuePages>({});
  const [error, setError] = useState<string | null>(null);
  const live = useRef({ pages, sources, filter, reading });
  live.current = { pages, sources, filter, reading };
  // Each new scope or filter starts a generation; answers to an older one are dropped.
  const generation = useRef(0);
  const loadingMore = useRef(new Set<HostingProviderName>());
  const shownScope = useRef(scope);
  const filterKey = JSON.stringify(filter);
  const sourceKey = `${scope}|${sources.map(source => source.provider).join()}`;

  useEffect(() => {
    const run = ++generation.current;
    // A new filter keeps the rows on screen until its answer arrives; another scope never shows the last one's.
    if (shownScope.current !== sourceKey) { shownScope.current = sourceKey; setPages({}); }
    setError(null);
    for (const source of live.current.sources) {
      void source.read(0, live.current.filter).then(
        first => { if (run === generation.current) setPages(current => ({ ...current, [source.provider]: first })); },
        cause => { if (run === generation.current) setError(errorMessage(cause)); });
    }
  }, [sourceKey, filterKey]);

  const reread = useCallback(async () => {
    const run = generation.current;
    const { pages: loaded, sources: current } = live.current;
    await Promise.all(current.map(async source => {
      const have = loaded[source.provider];
      if (have === undefined) return;
      const read = await Promise.all(Array.from({ length: have.page + 1 }, (_, page) => source.read(page, live.current.filter)));
      const fresh = read.reduce((all, next) => ({ ...next, issues: appendNew(all.issues, next.issues) }));
      if (run === generation.current) {
        setPages(shown => shown[source.provider] !== have ? shown : { ...shown, [source.provider]: keepReading(have, fresh, live.current.reading) });
      }
    })).catch(() => {});
  }, []);

  useEffect(() => {
    const quietly = () => { if (!document.hidden && loadingMore.current.size === 0) void reread(); };
    const timer = window.setInterval(quietly, REREAD_MS);
    document.addEventListener('visibilitychange', quietly);
    return () => { window.clearInterval(timer); document.removeEventListener('visibilitychange', quietly); };
  }, [reread]);

  const loadMore = useCallback((provider: HostingProviderName) => {
    const have = live.current.pages[provider];
    const source = live.current.sources.find(candidate => candidate.provider === provider);
    if (!have?.hasMore || source === undefined || loadingMore.current.has(provider)) return;
    const run = generation.current;
    loadingMore.current.add(provider);
    void source.read(have.page + 1, live.current.filter).then(
      next => {
        if (run === generation.current) {
          setPages(shown => shown[provider] !== have ? shown : { ...shown, [provider]: { ...next, issues: appendNew(have.issues, next.issues) } });
        }
      },
      cause => setError(errorMessage(cause)))
      .finally(() => loadingMore.current.delete(provider));
  }, []);

  /** Changes one loaded card in place, such as after marking it an Epic. */
  const patch = useCallback((id: number, change: Partial<IssueCard>) => {
    setPages(shown => Object.fromEntries(Object.entries(shown).map(([provider, page]) => [provider,
      { ...page, issues: page.issues.map(issue => issue.id === id ? { ...issue, ...change } : issue) }])) as IssuePages);
  }, []);

  return { pages, error, reread, loadMore, patch };
}
