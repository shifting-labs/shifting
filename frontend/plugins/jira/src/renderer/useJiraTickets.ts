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
import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { JIRA_CHANGED, notifyJiraChanged, type JiraBoard, type JiraConnection, type JiraIssue, type JiraIssueDetail, type JiraIssuePage, type JiraSite, type JiraSprint } from '../contracts';
import { useJiraHost } from './host';

const message = (error: unknown) => error instanceof Error ? error.message : String(error);
const emptyPage: JiraIssuePage = { issues: [], fetchedAt: null, error: null, nextPageToken: null };
const NO_PAGES = { open: emptyPage, done: emptyPage };

export const ASSIGNMENTS = { assigned: 'Assigned to me', coassigned: 'Co-assigned to me', either: 'Assigned or co-assigned to me', all: 'All assignees' } as const;
export type JiraAssignment = keyof typeof ASSIGNMENTS;
type Filters = { boardId: number | null; sprint: JiraSprint | null; assignment: JiraAssignment };
const DEFAULT_FILTERS: Filters = { boardId: null, sprint: null, assignment: 'assigned' };
const FILTERS_KEY = 'shifting:jira-filters';
const SITE_KEY = 'shifting:jira-site';

function stored(key: string): Record<string, unknown> {
  try { const value: unknown = JSON.parse(localStorage.getItem(key) ?? '{}'); return typeof value === 'object' && value !== null ? value as Record<string, unknown> : {}; }
  catch { return {}; }
}
function store(key: string, value: unknown) {
  try { localStorage.setItem(key, JSON.stringify(value)); } catch { /* Optional view preference. */ }
}
/** The filters last picked on a site; board and sprint ids belong to that site. */
function savedFilters(site: string): Filters {
  const value = stored(FILTERS_KEY)[site];
  if (typeof value !== 'object' || value === null) return DEFAULT_FILTERS;
  const { boardId, sprint, assignment } = value as Partial<Record<keyof Filters, unknown>>;
  const picked = typeof sprint === 'object' && sprint !== null ? sprint as Partial<Record<keyof JiraSprint, unknown>> : {};
  return {
    boardId: typeof boardId === 'number' ? boardId : null,
    sprint: typeof picked.id === 'number' && typeof picked.name === 'string' && typeof picked.state === 'string' ? { id: picked.id, name: picked.name, state: picked.state, startDate: null, endDate: null } : null,
    assignment: typeof assignment === 'string' && assignment in ASSIGNMENTS ? assignment as JiraAssignment : DEFAULT_FILTERS.assignment,
  };
}
const siteKey = (connectionId: string, cloudId: string) => `${connectionId}/${cloudId}`;

/** The connected account and site the tickets come from: the one last picked, else the first that works. */
function pickSite(connections: JiraConnection[], chosen: { connectionId: string; cloudId: string }): { connection: JiraConnection; site: JiraSite } | null {
  const usable = connections.filter(value => value.sites.length > 0);
  const connection = usable.find(value => value.id === chosen.connectionId) ?? usable.find(value => value.state === 'connected') ?? usable.at(0);
  return connection === undefined ? null : { connection, site: connection.sites.find(value => value.id === chosen.cloudId) ?? connection.sites[0] };
}

/**
 * The tickets of one Jira site, by board, sprint and who they are assigned to. Saved ones show at once, then Jira's own answer.
 *
 * @param shown nothing is read while it is false
 * @param finished also reads the scope's whole finished history, which the usual read holds only the newest of
 */
export function useJiraTickets(shown: boolean, finished: boolean) {
  const host = useJiraHost();
  const covered = host.useCovered();
  const [connections, setConnections] = useState<JiraConnection[] | null>(null);
  const [chosen, setChosen] = useState(() => {
    const { connectionId, cloudId } = stored(SITE_KEY);
    return { connectionId: typeof connectionId === 'string' ? connectionId : '', cloudId: typeof cloudId === 'string' ? cloudId : '' };
  });
  const [boards, setBoards] = useState<JiraBoard[]>([]);
  const [sprints, setSprints] = useState<JiraSprint[]>([]);
  const [sprintsWanted, setSprintsWanted] = useState(false);
  // Starting from the saved filters spares a first query with the defaults.
  const [filters, setFilters] = useState(() => savedFilters(siteKey(chosen.connectionId, chosen.cloudId)));
  const [pages, setPages] = useState(NO_PAGES);
  const [error, setError] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);
  const generation = useRef(0);
  const siteShown = useRef('');

  const picked = pickSite(connections ?? [], chosen);
  const connection = picked?.connection ?? null;
  const site = picked?.site ?? null;
  const connectionId = connection?.id ?? '';
  const cloudId = site?.id ?? '';
  const state = connection?.state;
  const { boardId, sprint, assignment } = filters;
  const sprintId = sprint?.id ?? null;
  const view = finished ? 'done' : 'open';
  siteShown.current = siteKey(connectionId, cloudId);

  useEffect(() => {
    if (!shown) return;
    let active = true;
    const load = () => { void host.bridge.listJiraConnections().then(value => { if (active) setConnections(value); }).catch(cause => { if (active) setError(message(cause)); }); };
    load();
    window.addEventListener(JIRA_CHANGED, load);
    return () => { active = false; window.removeEventListener(JIRA_CHANGED, load); };
  }, [shown, host.bridge]);
  useEffect(() => {
    if (connectionId === '' || cloudId === '') return;
    store(SITE_KEY, { connectionId, cloudId });
    setFilters(savedFilters(siteKey(connectionId, cloudId)));
    setBoards([]); setSprints([]); setSprintsWanted(false);
  }, [connectionId, cloudId]);
  useEffect(() => {
    if (!shown || connectionId === '' || cloudId === '') return;
    let active = true;
    void (async () => {
      try { const saved = await host.bridge.listJiraBoards(connectionId, cloudId); if (active) setBoards(saved); } catch { /* The read below can fill an empty cache. */ }
      try {
        const fresh = await host.bridge.listJiraBoards(connectionId, cloudId, true);
        if (!active) return;
        setBoards(fresh);
        // A saved board can be deleted or lose access since it was picked.
        setFilters(now => now.boardId !== null && !fresh.some(value => value.id === now.boardId) ? { ...now, boardId: null } : now);
      }
      catch { /* The tickets say why Jira cannot be read. */ }
    })();
    return () => { active = false; };
  }, [shown, connectionId, cloudId, state, host.bridge]);
  useEffect(() => {
    if (!shown || connectionId === '' || cloudId === '' || boardId === null && !sprintsWanted) return;
    let active = true;
    void (async () => {
      for (const refresh of [false, true]) {
        try { const values = await host.bridge.listJiraSprints(connectionId, cloudId, boardId, refresh); if (active) setSprints(values); } catch { /* The sprint picked stays, and the next read can fill the rest. */ }
      }
    })();
    return () => { active = false; };
  }, [shown, connectionId, cloudId, boardId, sprintsWanted, host.bridge]);

  const reload = useCallback(async (refresh = true, nextPageToken?: string) => {
    if (connectionId === '' || cloudId === '') return;
    const request = ++generation.current;
    const read = (fresh: boolean) => host.bridge.listJiraIssues({ connectionId, cloudId, boardId, sprintId, mine: assignment === 'assigned' || assignment === 'either',
      coassigned: assignment === 'coassigned' || assignment === 'either', completed: view === 'done', nextPageToken }, fresh);
    const show = (page: JiraIssuePage) => setPages(now => ({ ...now, [view]: page }));
    setLoading(true);
    setError(null);
    if (refresh && nextPageToken === undefined) {
      try {
        const saved = await read(false);
        if (request === generation.current && saved.fetchedAt !== null) show(saved);
      }
      catch { /* Keep any displayed snapshot if its cache read fails. */ }
    }
    if (request !== generation.current) return;
    try {
      const page = await read(refresh);
      if (request !== generation.current) return;
      show(page); setError(page.error); notifyJiraChanged();
    }
    catch (cause) { if (request === generation.current) setError(message(cause)); }
    finally { if (request === generation.current) setLoading(false); }
  }, [connectionId, cloudId, boardId, sprintId, assignment, view, host.bridge]);
  const activeReload = useRef<typeof reload | null>(reload);
  useLayoutEffect(() => { activeReload.current = reload; return () => { activeReload.current = null; }; }, [reload]);
  useEffect(() => { setPages(NO_PAGES); }, [connectionId, cloudId, boardId, sprintId, assignment]);
  useEffect(() => {
    if (!shown) return;
    void reload();
    return () => { generation.current += 1; };
  }, [shown, reload, state]);
  // A ticket opened over the page may have changed there; what is saved already says so.
  const wasCovered = useRef(covered);
  useEffect(() => {
    if (wasCovered.current && !covered && shown) void reload(false);
    wasCovered.current = covered;
  }, [covered, reload, shown]);

  const update = useCallback((detail: JiraIssueDetail, refresh = true) => {
    notifyJiraChanged();
    // A change can finish after the scope did, and still hold the old scope's reload.
    if (activeReload.current !== reload) return;
    const patch = (page: JiraIssuePage) => ({ ...page, issues: page.issues.map(issue => issue.id === detail.issue.id && issue.cloudId === detail.issue.cloudId ? detail.issue : issue) });
    setPages(now => ({ open: patch(now.open), done: patch(now.done) }));
    void reload(refresh);
  }, [reload]);
  const filter = useCallback((change: Partial<Filters>) => {
    const next = { ...filters, ...change };
    store(FILTERS_KEY, { ...stored(FILTERS_KEY), [siteKey(connectionId, cloudId)]: next });
    setFilters(next);
  }, [filters, connectionId, cloudId]);
  const chooseSite = useCallback((connection: string, cloud: string) => setChosen({ connectionId: connection, cloudId: cloud }), []);
  const wantSprints = useCallback(() => setSprintsWanted(true), []);
  /** The ticket a key names on this site, wherever it is; null when the site changed before Jira answered. */
  const find = useCallback(async (key: string): Promise<JiraIssue | null> => {
    const issue = await host.bridge.refreshJiraIssueByKey(connectionId, cloudId, key);
    return siteShown.current === siteKey(connectionId, cloudId) ? issue : null;
  }, [connectionId, cloudId, host.bridge]);

  const issues = useMemo(() => {
    const open = new Set(pages.open.issues.map(issue => `${issue.cloudId}/${issue.id}`));
    return [...pages.open.issues, ...pages.done.issues.filter(issue => !open.has(`${issue.cloudId}/${issue.id}`))];
  }, [pages]);
  const page = pages[view];
  return { connections, connection, site, boards, sprints, board: boards.find(value => value.id === boardId) ?? null, ...filters, issues, fetchedAt: page.fetchedAt, more: page.nextPageToken, error, loading,
    reload, update, filter, chooseSite, wantSprints, find };
}

export type JiraTickets = ReturnType<typeof useJiraTickets>;
