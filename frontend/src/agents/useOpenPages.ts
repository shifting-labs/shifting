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
import { useEffect, useState } from 'react';
import type { ZoomedReference } from '../githubReference';
import type { PanelTab } from './TaskSidePanel';

/** A page open in a tab beside a task's conversation, besides the task's own pull request. */
export type OpenPage = {
  key: string;
  label: string;
  title?: string;
  target: Extract<ZoomedReference, { kind: 'pull' | 'issue' }>;
};

export const pullPage = (repo: string, number: number, title?: string): OpenPage =>
  ({ key: `${repo.toLowerCase()}#${number}`, label: `#${number}`, title, target: { kind: 'pull', repo, number } });

export const issuePage = (target: Extract<ZoomedReference, { kind: 'issue' }>, title?: string): OpenPage =>
  ({ key: `issue:${target.repo.toLowerCase()}#${target.number}`, label: `#${target.number}`, title, target });

/**
 * The pages open beside a conversation. A page shows over the view it was opened on, so moving to another of the task's own views, from
 * anywhere, leaves the page in its tab. `source` is the issue the task was started from.
 */
export function useOpenPages(taskId: string | undefined, view: PanelTab, source: OpenPage | null) {
  const [state, setState] = useState<{ pages: OpenPage[]; shown: { key: string; over: PanelTab } | null; own: boolean }>({ pages: [], shown: null, own: true });
  useEffect(() => setState({ pages: [], shown: null, own: true }), [taskId]);
  const shown = state.shown?.over === view ? state.pages.find(page => page.key === state.shown?.key) ?? null : null;
  return {
    pages: state.pages,
    /** The issue the task was started from, whose tab comes first. */
    source,
    /** The page in front; null while one of the task's own views is. */
    shown,
    /** Whether the task's own pull request still has its tab. */
    own: state.own,
    show: (page: OpenPage, over: PanelTab = view) => setState(current => ({ ...current,
      pages: current.pages.some(open => open.key === page.key) ? current.pages : [...current.pages, page], shown: { key: page.key, over } })),
    showOwn: () => setState(current => ({ ...current, shown: null, own: true })),
    close: (key: string) => setState(current => {
      const pages = current.pages.filter(page => page.key !== key);
      const next = current.own ? undefined : pages.at(-1);
      return { ...current, pages, shown: current.shown?.key !== key ? current.shown : next === undefined ? null : { key: next.key, over: current.shown.over } };
    }),
    closeOwn: () => setState(current => {
      const next = current.pages.at(-1);
      return { ...current, own: false, shown: next === undefined ? null : { key: next.key, over: view } };
    }),
  };
}
