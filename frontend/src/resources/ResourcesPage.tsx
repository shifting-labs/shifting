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
import { Fragment, useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import {
  Braces, ChevronDown, ChevronRight, CircleAlert, CircleCheck, CircleDot, CirclePause, Clock, Code, Cpu, Eye, Folder, FolderOpen, Globe, HardDrive,
  LoaderCircle, MemoryStick, Server, Square, SquareTerminal, Trash2, TriangleAlert, AppWindow, Bot, Terminal,
} from 'lucide-react';
import { Button } from '@shifting/ui/slate';
import { ConfirmDialog } from '../ConfirmDialog';
import type { OldWorkspaceFolderDto } from '../types';
import type { ResourceDiskDto, ResourcePeriod, ResourceTaskDto, ResourceTasksDto } from './contracts';
import {
  bytes, cleanups, cost, diskSegments, groupRows, minutes, percent, PERIODS, share, tokens, type Cleanup, type GroupId, type Row, type Sort, type SortKey,
} from './model';
import type { ResourceNow } from './sampler';
import './resources.css';

const NOW_EVERY_MS = 2_000;
const TASKS_EVERY_MS = 15_000;
const DISK_MEASURING_EVERY_MS = 10_000;
const HISTORY = 60;

type Dialog =
  | { kind: 'worktrees'; items: TrashItem[] }
  | { kind: 'old'; items: TrashItem[] }
  | { kind: 'stop'; taskId: string; workspaceId: string; generation: string; title: string };
type TrashItem = { id: string; name: string; bytes: number; warning: string | null; checked: boolean };

const COLUMNS: Array<{ key: SortKey; label: string; title: string; group: 'now' | 'period' }> = [
  { key: 'cpu', label: 'CPU', title: 'Share of all processor cores, now', group: 'now' },
  { key: 'memory', label: 'Memory', title: 'Memory its processes hold now', group: 'now' },
  { key: 'disk', label: 'Disk', title: 'Worktree, editor data and agent files', group: 'now' },
  { key: 'worked', label: 'Worked', title: 'Time the agent spent on turns', group: 'period' },
  { key: 'yourTime', label: 'Your time', title: 'Time its page, editor or terminal was in front while you used Shifting', group: 'period' },
  { key: 'tokens', label: 'Tokens', title: 'Tokens in and out', group: 'period' },
  { key: 'cost', label: 'Cost', title: 'At API prices, as the provider reports; your plan may cost less', group: 'period' },
];

function visible(): boolean {
  return document.visibilityState === 'visible';
}

/** Polls `read` while the page is showing; a read that fails leaves the last value, and nothing piles up behind a slow one. */
function usePoll<T>(read: () => Promise<T>, every: number | null, onValue: (value: T) => void): void {
  const latest = useRef({ read, onValue });
  latest.current = { read, onValue };
  useEffect(() => {
    if (every === null) return;
    let busy = false;
    let live = true;
    // The first read runs as the page opens; later ones only while the window is showing it.
    const tick = (first = false) => {
      if (busy || !first && !visible()) return;
      busy = true;
      void latest.current.read().then(value => { if (live) latest.current.onValue(value); }, () => undefined).finally(() => { busy = false; });
    };
    tick(true);
    const timer = window.setInterval(tick, every);
    return () => { live = false; window.clearInterval(timer); };
  }, [every]);
}

export default function ResourcesPage() {
  const [now, setNow] = useState<ResourceNow | null>(null);
  const [cpuHistory, setCpuHistory] = useState<number[]>([]);
  const [memoryHistory, setMemoryHistory] = useState<number[]>([]);
  const [disk, setDisk] = useState<ResourceDiskDto | null>(null);
  const [tasks, setTasks] = useState<ResourceTasksDto | null>(null);
  const [period, setPeriod] = useState<ResourcePeriod>('D7');
  const [sort, setSort] = useState<Sort>(null);
  const [folded, setFolded] = useState<Set<GroupId>>(() => new Set(['finished']));
  const [open, setOpen] = useState<string | null>(null);
  const [dialog, setDialog] = useState<Dialog | null>(null);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const zone = useMemo(() => Intl.DateTimeFormat().resolvedOptions().timeZone, []);

  usePoll(() => window.bridge.getResourcesNow(open), NOW_EVERY_MS, value => {
    setNow(value);
    setCpuHistory(history => [...history, value.cpu].slice(-HISTORY));
    setMemoryHistory(history => [...history, value.usedBytes].slice(-HISTORY));
  });
  const readTasks = useCallback(() => window.bridge.getResourceTasks(zone, period), [period, zone]);
  const [tasksTick, setTasksTick] = useState(0);
  useEffect(() => { setTasks(null); }, [period]);
  usePoll(readTasks, TASKS_EVERY_MS, setTasks);
  useEffect(() => { void readTasks().then(setTasks, () => undefined); }, [readTasks, tasksTick]);
  usePoll(() => window.bridge.getResourceDisk(), disk === null || disk.measuring ? DISK_MEASURING_EVERY_MS : null, setDisk);
  const refresh = useCallback(() => {
    setTasksTick(tick => tick + 1);
    void window.bridge.refreshResourceDisk().catch(() => undefined).then(() => window.bridge.getResourceDisk()).then(setDisk, () => undefined);
  }, []);

  const groups = useMemo(() => groupRows(tasks, now, disk, sort), [disk, now, sort, tasks]);
  const offered = useMemo(() => cleanups(tasks, disk), [disk, tasks]);
  const segments = useMemo(() => diskSegments(tasks, disk), [disk, tasks]);
  const largest = useMemo(() => {
    const rows = groups.flatMap(group => group.rows);
    return { cpu: Math.max(0, ...rows.map(row => row.cpu ?? 0)), memory: Math.max(0, ...rows.map(row => row.memory ?? 0)), disk: Math.max(0, ...rows.map(row => row.diskBytes ?? 0)) };
  }, [groups]);
  const periodLabel = PERIODS.find(item => item.value === period)?.label ?? '';

  const act = async (work: () => Promise<void>) => {
    setBusy(true);
    try {
      await work();
    } catch (error) {
      setNotice(error instanceof Error ? error.message : String(error));
    } finally {
      setBusy(false);
    }
  };

  const openWorktrees = (only?: string) => {
    const items = (tasks?.tasks ?? []).filter(task => task.state === 'FINISHED' && task.worktree !== null && (only === undefined || task.id === only)).map(task => {
      const warning = task.unpushed > 0 ? `${task.unpushed} ${task.unpushed === 1 ? 'commit' : 'commits'} not pushed` : task.uncommitted ? 'Files changed, not committed' : null;
      return { id: task.id, name: task.title, bytes: disk?.tasks.find(item => item.taskId === task.id)?.worktreeBytes ?? 0, warning, checked: only !== undefined || warning === null };
    });
    setDialog({ kind: 'worktrees', items });
  };
  const openOldFolders = () => act(async () => {
    const folders: OldWorkspaceFolderDto[] = await window.bridge.listOldWorkspaceFolders();
    setDialog({ kind: 'old', items: folders.map(folder => ({ id: folder.id, name: folder.repository ?? folder.path.split('/').pop() ?? folder.id, bytes: folder.sizeBytes, warning: null, checked: true })) });
  });
  const clean = (item: Cleanup) => {
    if (item.id === 'finished') openWorktrees();
    else if (item.id === 'old') void openOldFolders();
    else void act(async () => {
      if (item.id === 'web') await window.bridge.clearWebCache();
      else await window.bridge.clearEditorData();
      refresh();
    });
  };
  const stop = (row: Row) => {
    const task = row.task;
    if (!task) return;
    void act(async () => {
      const impact = await window.bridge.getAgentRuntimeStopImpact(task.id, task.workspaceId);
      setDialog({ kind: 'stop', taskId: task.id, workspaceId: task.workspaceId, generation: impact.generation, title: task.title });
    });
  };
  const closeEditor = (taskId: string) => act(async () => {
    if (!await window.bridge.closeTaskEditor(taskId)) setNotice('The editor has unsaved work. Save or discard it in the editor first.');
  });
  const confirm = () => {
    const current = dialog;
    if (!current) return;
    void act(async () => {
      if (current.kind === 'stop') {
        await window.bridge.stopAgentRuntime(current.taskId, current.workspaceId, current.generation);
      } else {
        for (const item of current.items.filter(entry => entry.checked)) {
          if (current.kind === 'old') await window.bridge.trashOldWorkspaceFolder(item.id);
          else await window.bridge.trashTaskWorktree(item.id);
        }
      }
      setDialog(null);
      refresh();
    });
  };
  const toggleSort = (key: SortKey) => setSort(current => current?.key !== key ? { key, descending: true } : current.descending ? { key, descending: false } : null);
  const total = (key: 'cpu' | 'memory') => key === 'cpu' ? percent(now?.cpu ?? null) || '—' : bytes(now?.usedBytes ?? null) || '—';
  const freeable = offered.reduce((sum, item) => sum + item.bytes, 0);
  const days = tasks?.days ?? [];
  const today = days.at(-1)?.seconds ?? 0;
  const dayMax = Math.max(1, ...days.map(day => day.seconds));

  return (
    <div className="rs-page">
      <header className="rs-head">
        <h1>Resources</h1>
        <span className="rs-live" title="Updates every 2 seconds while this page is open"><i />Live</span>
      </header>

      <section className="rs-tiles" aria-label="This Mac now">
        <div className="rs-card rs-tile" title="Shifting's share of all of this Mac's processor cores">
          <div className="rs-tile__head"><Cpu size={14} aria-hidden="true" />CPU</div>
          <div className="rs-tile__value"><b>{total('cpu')}</b><span className="rs-sub">of this Mac</span></div>
          <Spark values={cpuHistory} top={Math.max(60, ...cpuHistory)} />
        </div>
        <div className="rs-card rs-tile" title="Memory Shifting's processes hold; pages they share count in each">
          <div className="rs-tile__head"><MemoryStick size={14} aria-hidden="true" />Memory</div>
          <div className="rs-tile__value"><b>{total('memory')}</b>{now && <span className="rs-sub">of {bytes(now.memoryBytes)}</span>}</div>
          <Spark values={memoryHistory} top={now?.memoryBytes ?? 1} />
        </div>
        <div className="rs-card rs-tile rs-tile--wide">
          <div className="rs-tile__head"><HardDrive size={14} aria-hidden="true" />Disk{disk?.measuring && <span className="rs-measuring">Measuring…</span>}</div>
          <div className="rs-tile__value">
            <b>{disk ? bytes(segments.reduce((sum, segment) => sum + segment.bytes, 0)) || '—' : '—'}</b>
            {disk && disk.freeBytes > 0 && <span className="rs-sub">{bytes(disk.freeBytes)} free on this Mac</span>}
          </div>
          <div className="rs-dbar" role="img" aria-label={segments.map(segment => `${segment.name} ${bytes(segment.bytes) || 'nothing'}`).join(', ')}>
            {segments.filter(segment => segment.bytes > 0).map(segment => <i key={segment.id} className={`rs-k-${segment.id}`} style={{ flex: segment.bytes }} title={`${segment.name} · ${bytes(segment.bytes)}`} />)}
          </div>
          <div className="rs-dkey">
            {segments.map(segment => <span key={segment.id}><i className={`rs-k-${segment.id}`} /><span className="rs-cut">{segment.name}</span><span className="rs-num rs-muted">{bytes(segment.bytes) || '—'}</span></span>)}
          </div>
        </div>
        <div className="rs-card rs-tile" title="Time a task's page, editor or terminal was in front while you used Shifting">
          <div className="rs-tile__head"><Eye size={14} aria-hidden="true" />Your time on tasks</div>
          <div className="rs-tile__value"><b>{minutes(today * 1000) || '0m'}</b><span className="rs-sub">today</span></div>
          <div className="rs-days" aria-hidden="true">
            {days.map((day, index) => {
              const date = new Date(`${day.day}T12:00:00`);
              return (
                <span key={day.day} className={`rs-day${index === days.length - 1 ? ' is-today' : ''}`}
                  title={`${date.toLocaleDateString(undefined, { weekday: 'long' })} · ${minutes(day.seconds * 1000) || '0m'}`}>
                  <i style={{ height: `${Math.max(2, Math.round(day.seconds / dayMax * 28))}px` }} />
                  <span>{date.toLocaleDateString(undefined, { weekday: 'narrow' })}</span>
                </span>
              );
            })}
          </div>
        </div>
      </section>

      <section className="rs-card" aria-label="Tasks">
        <div className="rs-chead">
          <h2>Tasks</h2>
          <div className="rs-seg" role="group" aria-label="Time worked, your time, tokens and cost over">
            {PERIODS.map(item => (
              <button key={item.value} type="button" className={`rs-seg__button${period === item.value ? ' is-on' : ''}`} aria-pressed={period === item.value}
                onClick={() => setPeriod(item.value)}>{item.label}</button>
            ))}
          </div>
        </div>
        <div className="rs-scroll">
          <div className="rs-table" role="table" aria-label="Tasks and what they use">
            <div className="rs-tr rs-th1" role="row">
              <span className="rs-grp" role="columnheader" style={{ gridColumn: '4 / span 3' }}>Now</span>
              <span className="rs-grp" role="columnheader" style={{ gridColumn: '8 / span 4' }}>{periodLabel}</span>
            </div>
            <div className="rs-tr rs-th2" role="row">
              <span role="columnheader" style={{ gridColumn: '1 / span 3', paddingLeft: 64 }}>Task</span>
              {COLUMNS.map((column, index) => {
                const on = sort?.key === column.key;
                return (
                  <span key={column.key} role="columnheader" aria-sort={on ? (sort?.descending ? 'descending' : 'ascending') : 'none'}
                    style={{ gridColumn: index < 3 ? index + 4 : index + 5 }}>
                    <button type="button" className={`rs-sort${on ? ' is-on' : ''}${on && !sort?.descending ? ' is-asc' : ''}`} title={column.title}
                      onClick={() => toggleSort(column.key)}>{column.label}<ChevronDown size={12} aria-hidden="true" /></button>
                  </span>
                );
              })}
            </div>
            {tasks === null && <div className="rs-empty">Reading tasks…</div>}
            {groups.map(group => {
              const shown = !folded.has(group.id);
              return (
                <div key={group.id} role="rowgroup">
                  <div className="rs-tr rs-ghead" role="row">
                    <button type="button" className="rs-gbtn" style={{ gridColumn: '1 / span 3' }} aria-expanded={shown}
                      onClick={() => setFolded(current => { const next = new Set(current); if (shown) next.add(group.id); else next.delete(group.id); return next; })}>
                      <ChevronRight size={14} className={`rs-chev${shown ? ' is-on' : ''}`} aria-hidden="true" />
                      <span>{group.name}</span><span className="rs-muted rs-num">{group.rows.length}</span>
                    </button>
                    <span className="rs-gsum" role="cell">{percent(group.cpu)}</span>
                    <span className="rs-gsum" role="cell">{bytes(group.memory)}</span>
                    <span className="rs-gsum" role="cell">{bytes(group.disk)}</span>
                    <span className="rs-gsum" role="cell" style={{ gridColumn: 8 }}>{minutes(group.worked)}</span>
                    <span className="rs-gsum" role="cell">{minutes(group.yourTime * 1000)}</span>
                    <span className="rs-gsum" role="cell">{tokens(group.tokens)}</span>
                    <span className="rs-gsum" role="cell">{group.cost > 0 ? `$${group.cost.toFixed(2)}` : ''}</span>
                  </div>
                  {shown && group.rows.map(row => (
                    <Fragment key={row.id}>
                      <TaskRow row={row} open={open === row.id} largest={largest} busy={busy}
                        onToggle={() => setOpen(current => current === row.id ? null : row.id)} onStop={() => stop(row)} onTrash={() => openWorktrees(row.id)} />
                      {open === row.id && row.task && (
                        <Detail row={row} task={row.task} periodLabel={periodLabel} busy={busy} onCloseEditor={() => void closeEditor(row.id)} />
                      )}
                    </Fragment>
                  ))}
                </div>
              );
            })}
          </div>
        </div>
      </section>

      <section className="rs-card" aria-label="Free up disk space">
        <div className="rs-chead"><h2>Free up disk space</h2>{freeable > 0 && <span className="rs-sub rs-num">{bytes(freeable)} can go</span>}</div>
        {offered.map(item => (
          <div key={item.id} className="rs-crow">
            <span className="rs-tile-icon is-idle">{cleanupIcon(item.id)}</span>
            <div className="rs-name"><span className="rs-cut">{item.name}</span><span className="rs-sub rs-cut">{item.sub}</span></div>
            <span className="rs-csize rs-num">{bytes(item.bytes)}</span>
            <Button variant="outline" size="sm" disabled={busy} onClick={() => clean(item)}>{item.action === 'trash' ? 'Move to Trash' : 'Clear'}</Button>
          </div>
        ))}
        {disk !== null && offered.length === 0 && <p className="rs-sub rs-empty">Nothing to free right now.</p>}
      </section>

      {notice && <div className="rs-notice" role="status"><CircleAlert size={14} aria-hidden="true" /><span>{notice}</span>
        <Button variant="ghost" size="sm" onClick={() => setNotice(null)}>Dismiss</Button></div>}

      {dialog?.kind === 'stop' && (
        <ConfirmDialog title="Stop this task?" confirmLabel="Stop" destructive busy={busy} onConfirm={confirm} onCancel={() => setDialog(null)}>
          <p>“{dialog.title}” stops its running turn. Its worktree, editor and terminals stay.</p>
        </ConfirmDialog>
      )}
      {(dialog?.kind === 'worktrees' || dialog?.kind === 'old') && (
        <TrashDialog dialog={dialog} busy={busy} onChange={items => setDialog({ ...dialog, items })} onConfirm={confirm} onCancel={() => setDialog(null)} />
      )}
    </div>
  );
}

function cleanupIcon(id: Cleanup['id']): ReactNode {
  switch (id) {
    case 'finished': return <Trash2 size={14} aria-hidden="true" />;
    case 'old': return <Folder size={14} aria-hidden="true" />;
    case 'editor': return <Code size={14} aria-hidden="true" />;
    case 'web': return <Globe size={14} aria-hidden="true" />;
  }
}

function Spark({ values, top }: { values: number[]; top: number }) {
  if (values.length < 2) return <svg className="rs-spark" aria-hidden="true" />;
  const points = values.map((value, index) => `${(index * 120 / (HISTORY - 1)).toFixed(1)} ${(34 - Math.min(value, top) / Math.max(top, 1) * 30).toFixed(1)}`);
  const offset = 120 - (values.length - 1) * 120 / (HISTORY - 1);
  const line = `M${points.join('L')}`;
  return (
    <svg className="rs-spark" viewBox="0 0 120 36" preserveAspectRatio="none" aria-hidden="true">
      <g transform={`translate(${offset.toFixed(1)} 0)`}>
        <path className="rs-spark__area" d={`${line}L${((values.length - 1) * 120 / (HISTORY - 1)).toFixed(1)} 36L0 36Z`} />
        <path className="rs-spark__line" d={line} />
      </g>
    </svg>
  );
}

function stateIcon(row: Row): { className: string; label: string; icon: ReactNode } {
  switch (row.state) {
    case 'RUNNING': return { className: 'is-run', label: 'Running', icon: <LoaderCircle size={14} aria-hidden="true" /> };
    case 'WAITING': return { className: 'is-wait', label: 'Waiting for you', icon: <CircleAlert size={14} aria-hidden="true" /> };
    case 'BLOCKED': return { className: 'is-wait', label: 'Blocked until recovery', icon: <TriangleAlert size={14} aria-hidden="true" /> };
    case 'OPEN': return { className: 'is-idle', label: 'Open, not running', icon: <CirclePause size={14} aria-hidden="true" /> };
    case 'FINISHED': return { className: 'is-done', label: 'Finished', icon: <CircleCheck size={14} aria-hidden="true" /> };
    default: {
      const icons = { backend: <Server size={14} aria-hidden="true" />, windows: <AppWindow size={14} aria-hidden="true" />, web: <Globe size={14} aria-hidden="true" />, repositories: <Folder size={14} aria-hidden="true" /> };
      return { className: 'is-app', label: row.title, icon: row.appPart ? icons[row.appPart] : <CircleDot size={14} aria-hidden="true" /> };
    }
  }
}

function TaskRow({ row, open, largest, busy, onToggle, onStop, onTrash }: {
  row: Row; open: boolean; largest: { cpu: number; memory: number; disk: number }; busy: boolean; onToggle: () => void; onStop: () => void; onTrash: () => void;
}) {
  const state = stateIcon(row);
  const task = row.task;
  const live = row.state === 'RUNNING' || row.state === 'WAITING';
  return (
    <div className={`rs-tr rs-row${open ? ' is-open' : ''}`} role="row">
      <span role="cell">{task && (
        <button type="button" className="rs-rchev" aria-label={`${open ? 'Hide' : 'Show'} details of ${row.title}`} aria-expanded={open} onClick={onToggle}>
          <ChevronRight size={14} className={`rs-chev${open ? ' is-on' : ''}`} aria-hidden="true" />
        </button>
      )}</span>
      <span role="cell"><span className={`rs-tile-icon ${state.className}`} title={state.label} role="img" aria-label={state.label}>{state.icon}</span></span>
      <span role="cell" className="rs-name"><span className="rs-title rs-cut" title={row.title}>{row.title}</span><span className="rs-sub rs-cut" title={row.sub}>{row.sub}</span></span>
      <Measure value={percent(row.cpu)} width={share(row.cpu, largest.cpu)} />
      <Measure value={bytes(row.memory)} width={share(row.memory, largest.memory)} />
      <Measure value={bytes(row.diskBytes)} width={share(row.diskBytes, largest.disk)} title={task?.worktreeOwnerId ? 'Its worktree belongs to the task it reviews' : undefined} />
      <span role="cell" className="rs-c" style={{ gridColumn: 8 }}>{minutes(row.worked)}</span>
      <span role="cell" className="rs-c">{minutes(row.yourTime * 1000)}</span>
      <span role="cell" className="rs-c">{tokens(row.tokens)}</span>
      <span role="cell" className="rs-c" title={task?.unpriced ? `${task.agent} reports no price for some turns` : 'At API prices, as the provider reports; your plan may cost less'}>
        {task ? cost(row.cost, task.unpriced, row.tokens > 0) : ''}
      </span>
      <span role="cell" className="rs-act">
        {live && <Button variant="ghost" size="icon-sm" aria-label="Stop this task" title="Stop this task" disabled={busy} onClick={onStop}><Square size={14} aria-hidden="true" /></Button>}
        {row.state === 'FINISHED' && task?.worktree && (
          <Button variant="ghost" size="icon-sm" aria-label="Move its worktree to the Trash" title="Move its worktree to the Trash" disabled={busy} onClick={onTrash}><Trash2 size={16} aria-hidden="true" /></Button>
        )}
      </span>
    </div>
  );
}

function Measure({ value, width, title }: { value: string; width: string; title?: string }) {
  return <span role="cell" className="rs-c" title={title}>{value}<i className="rs-mini" style={{ width }} /></span>;
}

function processIcon(name: string): ReactNode {
  if (/^(Claude Code|Codex)( ×\d+)?$/.test(name)) return <Bot size={14} aria-hidden="true" />;
  if (name.startsWith('Editor')) return <Code size={14} aria-hidden="true" />;
  if (name.endsWith('language server')) return <Braces size={14} aria-hidden="true" />;
  if (name.startsWith('Terminal')) return <SquareTerminal size={14} aria-hidden="true" />;
  return <Terminal size={14} aria-hidden="true" />;
}

function Detail({ row, task, periodLabel, busy, onCloseEditor }: { row: Row; task: ResourceTaskDto; periodLabel: string; busy: boolean; onCloseEditor: () => void }) {
  const disk = row.disk;
  const surfaces = [
    { className: 'rs-y1', name: 'Task page', seconds: task.pageSeconds },
    { className: 'rs-y2', name: 'Editor', seconds: task.editorSeconds },
    { className: 'rs-y3', name: 'Terminal', seconds: task.terminalSeconds },
  ].filter(surface => surface.seconds > 0);
  const deletes = task.state === 'FINISHED' && task.deleteAfter ? Math.max(0, Math.ceil((Date.parse(task.deleteAfter) - Date.now()) / 86_400_000)) : null;
  return (
    <div className="rs-detail" role="row">
      <div className="rs-dgrid" role="cell">
        <div className="rs-dcol">
          <span className="rs-label">Processes</span>
          {row.processes.map(process => (
            <div key={process.name} className="rs-prow">{processIcon(process.name)}<span className="rs-cut" title={process.name}>{process.name}</span>
              <span className="rs-num rs-muted">{percent(process.cpu) || '0%'}</span><span className="rs-num">{bytes(process.memoryBytes)}</span></div>
          ))}
          {row.processes.length === 0 && <span className="rs-sub">Nothing running</span>}
          {row.processes.some(process => process.name.startsWith('Editor')) && (
            <div className="rs-dacts"><Button variant="outline" size="sm" disabled={busy} onClick={onCloseEditor}>Close editor</Button></div>
          )}
        </div>
        <div className="rs-dcol">
          <span className="rs-label">Disk</span>
          {task.worktreeOwnerId ? <span className="rs-sub">Reviews another task's worktree, which counts on that task</span> : <>
            <div className="rs-kv"><span>Worktree</span><span className="rs-num">{bytes(disk?.worktreeBytes ?? null) || '—'}</span></div>
            {(disk?.buildBytes ?? 0) > 0 && <div className="rs-kv is-in"><span>Build output</span><span className="rs-num">{bytes(disk?.buildBytes ?? null)}</span></div>}
          </>}
          <div className="rs-kv"><span>Editor data</span><span className="rs-num">{bytes((disk?.editorBytes ?? 0) + (disk?.staleEditorBytes ?? 0)) || '—'}</span></div>
          <div className="rs-kv"><span>Transcript and files</span><span className="rs-num">{bytes(disk?.runtimeBytes ?? null) || '—'}</span></div>
          {task.worktree && (
            <div className="rs-path"><code className="rs-cut" title={task.worktree}>{task.worktree.replace(/^\/Users\/[^/]+/, '~')}</code>
              <Button variant="ghost" size="icon-sm" aria-label="Show in Finder" title="Show in Finder" onClick={() => void window.bridge.showWorktree(task.worktree ?? '').catch(() => undefined)}>
                <FolderOpen size={16} aria-hidden="true" />
              </Button>
            </div>
          )}
          {deletes !== null && <span className="rs-sub rs-dl"><Clock size={12} aria-hidden="true" />Deletes by itself in {deletes} {deletes === 1 ? 'day' : 'days'}</span>}
        </div>
        <div className="rs-dcol">
          <span className="rs-label">{periodLabel}</span>
          <div className="rs-kv"><span>Worked</span><span className="rs-num">{minutes(task.workedMillis) || '—'}</span></div>
          <div className="rs-kv"><span>Your time</span><span className="rs-num">{minutes(row.yourTime * 1000) || '—'}</span></div>
          {surfaces.length > 0 && <>
            <div className="rs-ybar" aria-hidden="true">{surfaces.map(surface => <i key={surface.name} className={surface.className} style={{ flex: surface.seconds }} />)}</div>
            <div className="rs-ykey">{surfaces.map(surface => <span key={surface.name}><i className={surface.className} />{surface.name} {minutes(surface.seconds * 1000) || '<1m'}</span>)}</div>
          </>}
          <div className="rs-kv"><span>Tokens</span><span className="rs-num">
            {row.tokens > 0 ? `${tokens(task.inputTokens)} in · ${tokens(task.cachedInputTokens) || '0'} cached · ${tokens(task.outputTokens) || '0'} out` : '—'}</span></div>
          <div className="rs-kv"><span>Cost</span><span className="rs-num">{task.cost !== null && task.cost > 0 ? `$${task.cost.toFixed(2)}` : task.unpriced ? 'Not reported' : '—'}</span></div>
        </div>
      </div>
    </div>
  );
}

function TrashDialog({ dialog, busy, onChange, onConfirm, onCancel }: {
  dialog: Extract<Dialog, { kind: 'worktrees' | 'old' }>; busy: boolean; onChange: (items: TrashItem[]) => void; onConfirm: () => void; onCancel: () => void;
}) {
  const picked = dialog.items.filter(item => item.checked);
  const count = picked.length || dialog.items.length;
  const noun = dialog.kind === 'old' ? (count === 1 ? 'old folder' : 'old folders') : (count === 1 ? 'worktree' : 'worktrees');
  return (
    <ConfirmDialog title={`Move ${count} ${noun} to the Trash?`} confirmLabel="Move to Trash" busy={busy} confirmDisabled={picked.length === 0} onConfirm={onConfirm} onCancel={onCancel}>
      <p className="rs-muted">{dialog.kind === 'old'
        ? 'An older Shifting database made these folders. Nothing in Shifting uses them now.'
        : 'Each task keeps its transcript and history. Its editor and terminals can’t open again.'}</p>
      <div className="rs-dlist">
        {dialog.items.map(item => (
          <label key={item.id} className="rs-ditem">
            <input type="checkbox" checked={item.checked} onChange={event => onChange(dialog.items.map(entry => entry.id === item.id ? { ...entry, checked: event.target.checked } : entry))} />
            <span className="rs-name"><span className="rs-cut" title={item.name}>{item.name}</span>
              {item.warning && <span className="rs-warn"><TriangleAlert size={12} aria-hidden="true" />{item.warning}</span>}</span>
            <span className="rs-num">{bytes(item.bytes)}</span>
          </label>
        ))}
      </div>
      <p className="rs-sub rs-num">{picked.length ? `Frees ${bytes(picked.reduce((sum, item) => sum + item.bytes, 0))} once you empty the Trash` : 'Nothing selected'}</p>
    </ConfirmDialog>
  );
}

