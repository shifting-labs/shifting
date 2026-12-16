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
import { useEffect, useRef, useState } from 'react';
import { Plus, Trash2 } from 'lucide-react';
import { Button } from '@shifting/ui/slate';
import AddRepoModal from '../AddRepoModal';
import { getCached, getCachedFresh, setCached } from '../dataCache';
import { pullRequestNeedsReview } from '../pulls/model';
import { relativeTime } from '@shifting/ui/relativeTime';
import RepoAvatar from '../RepoAvatar';
import StarButton, { workspaceCard } from '../starred/StarButton';
import Toast from '../Toast';
import type { CherryPickExecution, PullRequestDto, WorkspaceDto } from '../types';
import DeleteWorkspaceDialog from './DeleteWorkspaceDialog';
import UnwatchWorkspaceDialog from './UnwatchWorkspaceDialog';
import {
  commitsPerDay,
  metadataAgeDays,
  syncStateColor,
  workspaceCodeState,
  workspaceIsUpdating,
  workspaceMetadataState,
  workspaceRoute,
  type SyncState,
} from './model';
import { errorMessage } from '../errorMessage';
import '../css/workspaces.css';

const SPARK_DAYS = 12;
const SPARK_MAX_AGE_MS = 300_000;
/** How long a clone may sit unfinished before the card offers a retry. */
const SLOW_CLONE_MS = 60_000;

// This page unmounts on every tab switch. These hold the last lists purely to
// paint the first frame; every mount still fetches and overwrites them.
const SEED = {
  watched: 'workspaces:watched',
  retired: 'workspaces:retired',
};

function sparkKey(workspace: WorkspaceDto): string {
  return `workspace-spark:${workspace.id}:${workspace.monitoredRepositoryId}:${workspace.upstreamDefaultBranch ?? workspace.defaultBranch}`;
}

type WorkspaceActivity = {
  openPrs: number | null;
  needsYou: number;
  tasks: number;
  /** Commits per day, oldest first; null until the first sync finishes. */
  spark: number[] | null;
  /** Work branch of a cherry-pick still in flight. */
  runningTask: string | null;
};

type WorkspaceFailure = { at: number };

export default function WorkspacesPage({ onOpen, defaultProvider = 'GITHUB' }: { onOpen: (workspaceId: string) => void; defaultProvider?: 'GITHUB' | 'GITLAB' }) {
  const [workspaces, setWorkspaces] = useState<WorkspaceDto[]>(() => getCached<WorkspaceDto[]>(SEED.watched) ?? []);
  const [retired, setRetired] = useState<WorkspaceDto[]>(() => getCached<WorkspaceDto[]>(SEED.retired) ?? []);
  const [tab, setTab] = useState<'watched' | 'retired'>('watched');
  const [refresh, setRefresh] = useState(0);
  const [loading, setLoading] = useState(() => getCached(SEED.watched) === undefined);
  const [error, setError] = useState<string | null>(null);
  const [prs, setPrs] = useState<Record<string, PullRequestDto[]>>({});
  const [executions, setExecutions] = useState<CherryPickExecution[]>([]);
  const [sparks, setSparks] = useState<Record<string, number[]>>({});
  const [failures, setFailures] = useState<Record<string, WorkspaceFailure>>({});
  const [retrying, setRetrying] = useState<string[]>([]);
  const [showModal, setShowModal] = useState(false);
  const [watchTarget, setWatchTarget] = useState<WorkspaceDto>();
  const [watchRepositoryId, setWatchRepositoryId] = useState<number | undefined>();
  const [deleting, setDeleting] = useState<WorkspaceDto | null>(null);
  const [unwatching, setUnwatching] = useState<string[]>([]);
  const [unwatchTarget, setUnwatchTarget] = useState<WorkspaceDto | null>(null);
  const [toast, setToast] = useState<{ id: number; text: string } | null>(null);
  const firstSeen = useRef<Record<string, number>>({});
  const toastId = useRef(0);

  useEffect(() => {
    let cancelled = false;
    Promise.all([window.bridge.listWorkspaces(), window.bridge.listRetiredWorkspaces()])
      .then(([watchedRows, retiredRows]) => {
        if (cancelled) return;
        setWorkspaces(watchedRows);
        setRetired(retiredRows);
      })
      .catch(failure => {
        if (!cancelled) setError(errorMessage(failure));
      })
      .finally(() => { if (!cancelled) setLoading(false); });
    return () => { cancelled = true; };
  }, [refresh]);

  // A failed first load leaves empty lists, which must not seed the next visit.
  useEffect(() => {
    if (loading || error !== null) return;
    setCached(SEED.watched, workspaces);
    setCached(SEED.retired, retired);
  }, [error, loading, retired, workspaces]);

  useEffect(() => {
    let cancelled = false;
    window.bridge.listCherryPickExecutions(30)
      .then(rows => { if (!cancelled) setExecutions(rows); })
      .catch(() => { /* Cards fall back to no running task. */ });
    return () => { cancelled = true; };
  }, []);

  useEffect(() => {
    if (tab === 'retired' || !workspaces.some(workspaceIsUpdating) || unwatchTarget !== null || deleting !== null) return;
    let cancelled = false;
    const timer = window.setTimeout(() => {
      void window.bridge.listWorkspaces()
        .then(rows => { if (!cancelled) setWorkspaces(rows); })
        .catch(() => {});
    }, 1500);
    return () => { cancelled = true; window.clearTimeout(timer); };
  }, [deleting, tab, unwatchTarget, workspaces]);

  const workspaceIds = workspaces.map(workspace => workspace.id).join(',');
  useEffect(() => {
    let cancelled = false;
    const reload = () => {
      if (workspaceIds === '') return;
      for (const id of workspaceIds.split(',')) {
        void window.bridge.fetchWorkspaceHostingAttention(id).then(snapshot => {
          if (!cancelled) setPrs(previous => ({ ...previous, [id]: snapshot.pullRequests }));
        }).catch(() => {});
      }
    };
    reload();
    const stop = window.bridge.onPullRequestsSynced(reload);
    return () => { cancelled = true; stop(); };
  }, [workspaceIds]);

  // Commit history is a local read, so it only runs once the clone exists.
  useEffect(() => {
    let cancelled = false;
    for (const workspace of workspaces) {
      if (firstSeen.current[workspace.id] === undefined) {
        firstSeen.current[workspace.id] = Date.now();
      }
      const key = sparkKey(workspace);
      if (workspace.lastCodeSyncAt === null || sparks[key] !== undefined) continue;
      const source = workspace.upstreamRepositoryId === null ? 'WORKSPACE' : 'UPSTREAM';
      const branch = workspace.upstreamDefaultBranch ?? workspace.defaultBranch;
      const cached = getCachedFresh<number[]>(key, SPARK_MAX_AGE_MS);
      if (cached) {
        setSparks(previous => ({ ...previous, [key]: cached }));
        continue;
      }
      window.bridge.gitLog(workspace.id, source, branch, 200)
        .then(snapshot => {
          const bars = commitsPerDay(
            snapshot.commits.map(commit => commit.committedAt),
            SPARK_DAYS,
          );
          setCached(key, bars);
          if (!cancelled) setSparks(previous => ({ ...previous, [key]: bars }));
        })
        .catch(() => { /* Card keeps the flat "activity after first sync" bars. */ });
    }
    return () => { cancelled = true; };
    // sparks is deliberately omitted: the `!== undefined` guard already stops
    // the loop from refiring, and depending on it would restart it per arrival.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [workspaces]);

  function flash(text: string) {
    toastId.current += 1;
    setToast({ id: toastId.current, text });
  }

  function openWatch(repositoryId?: number, target?: WorkspaceDto) {
    setWatchTarget(target);
    setWatchRepositoryId(repositoryId);
    setShowModal(true);
  }

  async function unwatch(workspace: WorkspaceDto) {
    if (unwatching.includes(workspace.id)) return;
    setUnwatching(previous => [...previous, workspace.id]);
    setError(null);
    try {
      await window.bridge.removeWorkspace(workspace.id);
      setUnwatchTarget(null);
      setWorkspaces(previous => previous.filter(row => row.id !== workspace.id));
      setRetired(previous => [workspace, ...previous.filter(row => row.id !== workspace.id)]);
      setRefresh(previous => previous + 1);
      flash(`Moved ${workspace.monitoredOwner}/${workspace.monitoredRepo} to Retired. Local data kept.`);
    }
    catch (failure) {
      setError(errorMessage(failure));
    }
    finally {
      setUnwatching(previous => previous.filter(id => id !== workspace.id));
    }
  }

  async function retrySync(workspace: WorkspaceDto) {
    setRetrying(previous => [...previous, workspace.id]);
    try {
      const updated = await window.bridge.syncWorkspace(workspace.id);
      setWorkspaces(previous => previous.map(row => row.id === workspace.id ? updated : row));
      setFailures(previous => {
        const next = { ...previous };
        delete next[workspace.id];
        return next;
      });
    }
    catch {
      setFailures(previous => ({
        ...previous,
        [workspace.id]: {
          at: Date.now(),
        },
      }));
    }
    finally {
      setRetrying(previous => previous.filter(id => id !== workspace.id));
    }
  }

  const activity: Record<string, WorkspaceActivity> = {};
  for (const workspace of workspaces) {
    const monitored = `${workspace.monitoredOwner}/${workspace.monitoredRepo}`;
    const running = executions.find(execution =>
      execution.workspaceId === workspace.id && execution.status !== 'FINISHED');
    activity[workspace.id] = {
      openPrs: prs[workspace.id]?.filter(pr => pr.repo === monitored && pr.state === 'open').length ?? null,
      needsYou: (prs[workspace.id] ?? []).filter(pr => pr.repo === monitored && pr.state === 'open' && pullRequestNeedsReview(pr)).length,
      tasks: executions.filter(execution =>
        execution.workspaceId === workspace.id && execution.status !== 'FINISHED').length,
      spark: sparks[sparkKey(workspace)] ?? null,
      runningTask: running?.workBranch ?? null,
    };
  }

  const slow: Record<string, boolean> = {};
  for (const workspace of workspaces) {
    slow[workspace.id] = workspace.lastCodeSyncAt === null
      && Date.now() - (firstSeen.current[workspace.id] ?? Date.now()) > SLOW_CLONE_MS;
  }

  return (
    <div className="ws-page">
      <div className="ws-head">
        <h1>Workspaces</h1>
      </div>
      <div className="ws-tabs" aria-label="Workspace views">
        <button type="button" aria-pressed={tab === 'watched'} onClick={() => setTab('watched')}>
          Watched {!loading && <span>{workspaces.length}</span>}
        </button>
        <button type="button" aria-pressed={tab === 'retired'} onClick={() => setTab('retired')}>
          Retired {!loading && <span>{retired.length}</span>}
        </button>
        {tab === 'watched' && !loading &&
          <Button type="button" className="ws-watch" onClick={() => openWatch()}>
            <Plus aria-hidden="true" />Watch a repository
          </Button>}
      </div>
      <div className="ws-page__body">
      {!loading && tab === 'watched' && workspaces.length === 0 && (
        <p className="ws-lede">No watched repositories.</p>
      )}
      {error && <div className="ws-error" role="alert">{error}</div>}
      {loading && <div className="ws-empty">Loading workspaces…</div>}

      {!loading && (tab === 'watched' ? <WorkspaceCards
        workspaces={workspaces}
        onOpen={onOpen}
        activity={activity}
        failures={failures}
        retrying={retrying}
        slow={slow}
        onRetry={workspace => { void retrySync(workspace); }}
        onUnwatch={workspace => { setError(null); setUnwatchTarget(workspace); }}
        onDelete={setDeleting}
        unwatching={unwatching}
      /> : <RetiredWorkspaceCards
        workspaces={retired}
        onOpen={onOpen}
        onWatch={workspace => openWatch(workspace.hostingServer.provider === 'GITLAB' ? undefined : workspace.selectedRepositoryId, workspace)}
        onDelete={setDeleting}
      />)}
      </div>

      {showModal && (
        <AddRepoModal
          defaultProvider={defaultProvider}
          initialRepositoryId={watchRepositoryId}
          initialWorkspace={watchTarget}
          onAdded={dto => {
            setWorkspaces(previous => [dto, ...previous.filter(row => row.id !== dto.id)]
              .sort((left, right) => left.displayOrder - right.displayOrder));
            setRetired(previous => previous.filter(row => row.id !== dto.id));
            setRefresh(previous => previous + 1);
            setTab('watched');
            flash(`Watching ${dto.monitoredOwner}/${dto.monitoredRepo} — syncing in the background`);
          }}
          onOpenWorkspace={onOpen}
          onClose={() => setShowModal(false)}
        />
      )}

      {unwatchTarget && <UnwatchWorkspaceDialog
        workspace={unwatchTarget}
        busy={unwatching.includes(unwatchTarget.id)}
        error={error}
        onConfirm={() => { void unwatch(unwatchTarget); }}
        onCancel={() => setUnwatchTarget(null)}
      />}

      {deleting && <DeleteWorkspaceDialog
        workspace={deleting}
        onDeleted={() => {
          setWorkspaces(previous => previous.filter(row => row.id !== deleting.id));
          setRetired(previous => previous.filter(row => row.id !== deleting.id));
          setRefresh(previous => previous + 1);
          flash(`Deleted local data for ${deleting.selectedOwner}/${deleting.selectedRepo}.`);
          setDeleting(null);
        }}
        onCancel={() => setDeleting(null)}
      />}

      {toast && <Toast key={toast.id} text={toast.text} onDismiss={() => setToast(null)} />}
    </div>
  );
}

export function RetiredWorkspaceCards({ workspaces, onOpen, onWatch, onDelete }: {
  workspaces: WorkspaceDto[];
  onOpen: (workspaceId: string) => void;
  onWatch: (workspace: WorkspaceDto) => void;
  onDelete: (workspace: WorkspaceDto) => void;
}) {
  if (workspaces.length === 0) {
    return <div className="ws-empty">No retired workspaces. Unwatching keeps your local data.</div>;
  }
  return (
    <div className="ws-grid">
      {workspaces.map(workspace => {
        const repository = `${workspace.monitoredOwner}/${workspace.monitoredRepo}`;
        return <article className="ws-card is-retired" key={workspace.id} data-workspace-id={workspace.id}>
          <div className="ws-card-title">
            <RepoAvatar github={workspace.hostingServer.provider !== 'GITLAB'} owner={workspace.monitoredOwner} repo={workspace.monitoredRepo} size={20} />
            <span className="ws-card-name">{workspace.name}</span>
          </div>
          <div className="ws-card-path" title={repository}>{repository} · {workspace.upstreamDefaultBranch ?? workspace.defaultBranch}</div>
          <p className="ws-retired-note">Local tasks and files kept</p>
          <div className="ws-card-actions">
            <button type="button" aria-label={`Open ${repository}`} onClick={() => onOpen(workspace.id)}>Open</button>
            <button type="button" aria-label={`Watch ${repository} again`} onClick={() => onWatch(workspace)}>Watch again</button>
            <button type="button" className="is-danger" aria-label={`Delete ${workspace.selectedOwner}/${workspace.selectedRepo} local data`} title="Delete local data…" onClick={() => onDelete(workspace)}><Trash2 size={15} aria-hidden="true" /></button>
          </div>
        </article>;
      })}
    </div>
  );
}

function Sparkline({ bars }: { bars: number[] }) {
  const max = Math.max(1, ...bars);
  return (
    <div className="ws-spark" aria-hidden="true">
      {bars.map((value, index) => (
        <span
          key={index}
          className={index >= bars.length - 3 ? 'is-recent' : ''}
          style={{ height: Math.max(2, Math.round((value / max) * 20)) }}
        />
      ))}
    </div>
  );
}

type CardsProps = {
  workspaces: WorkspaceDto[];
  onOpen: (workspaceId: string) => void;
  activity?: Record<string, WorkspaceActivity>;
  failures?: Record<string, WorkspaceFailure>;
  retrying?: string[];
  slow?: Record<string, boolean>;
  onRetry?: (workspace: WorkspaceDto) => void;
  onUnwatch?: (workspace: WorkspaceDto) => void;
  onDelete?: (workspace: WorkspaceDto) => void;
  unwatching?: string[];
};

export function WorkspaceCards({
  workspaces, onOpen, activity = {}, failures = {}, retrying = [], slow = {}, onRetry, onUnwatch, onDelete, unwatching = [],
}: CardsProps) {
  const now = Date.now();
  return (
    <div className="ws-grid">
      {workspaces.map(workspace => {
        const name = `${workspace.monitoredOwner}/${workspace.monitoredRepo}`;
        const defaultBranch = workspace.upstreamDefaultBranch ?? workspace.defaultBranch;
        const fork = workspace.topology === 'FORK';
        const failure = failures[workspace.id];
        const busy = retrying.includes(workspace.id);
        const stats = activity[workspace.id];
        const codeState: SyncState = busy ? 'syncing' : failure ? 'failed' : workspaceCodeState(workspace);
        const metaState = workspaceMetadataState(workspace, now);
        const status = codeState === 'ready' ? metaState : codeState;
        const weekly = (stats?.spark ?? []).slice(-7).reduce((total, value) => total + value, 0);
        const foot = busy ? 'Retrying sync…' : footLine(workspace, codeState, metaState, failure, now);
        const retryable = onRetry !== undefined && (failure !== undefined || slow[workspace.id] === true);
        return (
          <article
            key={workspace.id}
            data-workspace-id={workspace.id}
            className={`ws-card${failure ? ' is-failed' : ''}`}
          >
            <a
              className="ws-card__hit"
              href={workspaceRoute(workspace.id)}
              aria-label={`Open ${name}`}
              title={`${name} · ${defaultBranch}`}
              onClick={event => { event.preventDefault(); onOpen(workspace.id); }}
            />
            <div className="ws-card-title">
              <RepoAvatar github={workspace.hostingServer.provider !== 'GITLAB'}
                owner={workspace.monitoredOwner}
                repo={workspace.monitoredRepo}
                size={20}
              />
              <span className="ws-card-name">{workspace.name}</span>
              {fork && <span className="ws-topo">Fork</span>}
              <StarButton card={workspaceCard(workspace)} visits={false} />
            </div>
            <div className="ws-card-path">
              {fork ? `${defaultBranch} · follows ${name}` : name + ' · ' + defaultBranch}
            </div>

            {stats?.openPrs != null && <div className="ws-stats">
              <span>{stats.openPrs === 0 ? 'No open PRs' : `${stats.openPrs} open ${stats.openPrs === 1 ? 'PR' : 'PRs'}`}</span>
              {stats.needsYou > 0 && <strong>{stats.needsYou} to review</strong>}
            </div>}

            {stats?.spark != null && <div className="ws-card-spark">
              {stats.spark.some(value => value > 0) && <Sparkline bars={stats.spark} />}
              <span className="ws-card-spark__label">{weekly} {weekly === 1 ? 'commit' : 'commits'} in 7 days</span>
            </div>}
            {stats?.runningTask && <div className="ws-card-path is-running" title={stats.runningTask}>
              {stats.tasks > 1 ? `${stats.tasks} active cherry-picks · ${stats.runningTask}` : `Cherry-picking ${stats.runningTask}`}
            </div>}

            <div className="ws-card-foot">
              <span
                className="ws-card-foot__dot"
                style={{ background: syncStateColor(status) }}
                aria-hidden="true"
              />
              <span className="ws-card-foot__text" title={foot}>{foot}</span>
              <div className="ws-spacer" />
              {retryable && (
                <button
                  className="ws-card__retry"
                  type="button"
                  disabled={busy}
                  onClick={() => onRetry?.(workspace)}
                >
                  {busy ? 'Retrying…' : workspace.lastCodeSyncAt === null ? 'Retry clone' : 'Retry sync'}
                </button>
              )}
            </div>
            {(onUnwatch || onDelete) && <div className="ws-card-actions">
              {onUnwatch && <button
                type="button"
                disabled={unwatching.includes(workspace.id)}
                title="Move to Retired and keep all local data"
                aria-label={`Unwatch ${name}`}
                onClick={() => onUnwatch(workspace)}
              >{unwatching.includes(workspace.id) ? 'Unwatching…' : 'Unwatch'}</button>}
              {onDelete && <button
                type="button"
                className="is-danger"
                disabled={unwatching.includes(workspace.id)}
                aria-label={`Delete ${workspace.selectedOwner}/${workspace.selectedRepo} local data`}
                onClick={() => onDelete(workspace)}
                title="Delete local data…"
              ><Trash2 size={15} aria-hidden="true" /></button>}
            </div>}
          </article>
        );
      })}
    </div>
  );
}

function footLine(
  workspace: WorkspaceDto,
  codeState: SyncState,
  metaState: SyncState,
  failure: WorkspaceFailure | undefined,
  now: number,
): string {
  if (failure) {
    const when = relativeTime(failure.at);
    return `Sync failed ${when === 'now' ? 'just now' : when}`;
  }
  if (codeState === 'queued') return 'Queued for sync';
  if (codeState === 'syncing') return 'Cloning repository…';
  if (metaState === 'syncing') return 'Syncing labels and people…';
  if (metaState === 'stale') {
    const days = metadataAgeDays(workspace, now);
    return 'Contributor data is ' + days + (days === 1 ? ' day old' : ' days old');
  }
  return `Synced ${relativeTime(workspace.lastCodeSyncAt)}`;
}
