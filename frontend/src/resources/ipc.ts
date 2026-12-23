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
// Main-process wiring of the Resources page. Monitoring is not core work: every read here is one cheap call while the
// page asks, slow measuring runs at utility priority, and nothing waits on any of it.
import { app, ipcMain, powerMonitor, session, shell, type BrowserWindow } from 'electron';
import { execFile } from 'node:child_process';
import os from 'node:os';
import path from 'node:path';
import { readdir, stat, statfs } from 'node:fs/promises';
import { editorPartition } from '../ide/editorStorage';
import { parseFootprints, parseResourceDisk, parseResourceProcesses, parseResourceTasks, type ResourceDiskDto, type ResourcePeriod } from './contracts';
import { attribute, commandPids, parsePs, summarize, type Owner, type PsRow, type ResourceNow } from './sampler';
import { ScreenTimeTracker, TICK_SECONDS, type Focus } from './screenTime';
import { busiest, cpuSplit, groupApps, memoryOf, parseSysctl, parseVmStat, processLabel, type CpuTimes, type MacNow, type MacSort } from './thisMac';

type ResourceHost = {
  backend: () => string;
  json: (url: string, init?: RequestInit) => Promise<unknown>;
  window: () => BrowserWindow | null;
  editors: { processIds(): Array<{ taskId: string; pid: number }>; visibleTask(): string | null; closeTask(taskId: string): Promise<boolean> };
  terminals: { processes(): Array<{ hostKey: string; pid: number }> };
  /** The browser's pages; `live` only those of groups that read them, which never sleep. */
  pages: { processIds(live?: boolean): number[] };
};

const BROWSER_PARTITION = 'persist:inapp-browser';
const EDITOR_PARTITION_PREFIX = 'shifting-ide-';
const STORAGE_FRESH_MS = 30 * 60_000;
const PERIODS: ResourcePeriod[] = ['TODAY', 'D7', 'D30', 'ALL'];

function run(command: string, args: string[], timeout: number): Promise<string> {
  return new Promise((resolve, reject) => execFile(command, args, { timeout, maxBuffer: 16 * 1024 * 1024 }, (error, stdout) => {
    // du exits 1 when some files are unreadable; what it printed still counts.
    if (error && !stdout) reject(error);
    else resolve(stdout);
  }));
}

/** One `ps` read, with the processes that are Shifting's own parts and its tasks' agents, editors and terminals. */
async function readTable(host: ResourceHost): Promise<{ rows: PsRow[]; roots: Map<number, Owner> }> {
  const [backend, table] = await Promise.all([
    host.json(`${host.backend()}/api/resources/processes`).then(parseResourceProcesses).catch(() => null),
    run('/bin/ps', ['-A', '-o', 'pid=,ppid=,%cpu=,rss=,comm='], 5_000),
  ]);
  const rows = parsePs(table);
  // Later roots win, so the most specific owner of a pid is set last.
  const roots = new Map<number, Owner>([[process.pid, { kind: 'app', part: 'windows' }]]);
  for (const pid of host.pages.processIds()) roots.set(pid, { kind: 'app', part: 'web' });
  for (const pid of host.pages.processIds(true)) roots.set(pid, { kind: 'app', part: 'groups' });
  if (backend && backend.backendPid > 0) {
    roots.set(backend.backendPid, { kind: 'app', part: 'backend' });
    for (const root of backend.roots) roots.set(root.pid, { kind: 'task', taskId: root.taskId, part: root.role === 'EDITOR' ? 'editor' : 'agent' });
  }
  for (const editor of host.editors.processIds()) roots.set(editor.pid, { kind: 'task', taskId: editor.taskId, part: 'editor' });
  for (const terminal of host.terminals.processes()) {
    if (terminal.hostKey.startsWith('task:')) roots.set(terminal.pid, { kind: 'task', taskId: terminal.hostKey.slice('task:'.length), part: 'terminal' });
  }
  return { rows, roots };
}

/** Full command lines of a few processes, read only for rows someone opened. */
async function readArgs(pids: number[]): Promise<Map<number, string>> {
  const args = new Map<number, string>();
  if (pids.length === 0) return args;
  const lines = await run('/bin/ps', ['-o', 'pid=,args=', '-p', pids.join(',')], 5_000).catch(() => '');
  for (const line of lines.split('\n')) {
    const match = /^\s*(\d+)\s+(.+)$/.exec(line);
    if (match) args.set(Number(match[1]), match[2]);
  }
  return args;
}

/** Whether macOS itself says memory is short, as Activity Monitor's pressure graph shows in yellow or red. */
export async function shortOnMemory(): Promise<boolean> {
  const { pressure } = parseSysctl(await run('/usr/sbin/sysctl', ['kern.memorystatus_vm_pressure_level'], 5_000));
  return pressure === 'warning' || pressure === 'critical';
}

async function readNow(host: ResourceHost, detailTaskId: string | null): Promise<ResourceNow> {
  const { rows, roots } = await readTable(host);
  const args = await readArgs(detailTaskId ? commandPids(rows, roots, detailTaskId) : []);
  const cores = os.cpus().length;
  return { cores, memoryBytes: os.totalmem(), ...summarize(rows, roots, cores, args) };
}

type MacOpen = { app: string; sort: MacSort };
type CpuSample = { at: number; times: CpuTimes[] };
// A sample older than this would average over minutes, so the first read after it shows no split.
const CPU_SAMPLE_FRESH_MS = 10_000;

async function readMac(host: ResourceHost, open: MacOpen | null, last: CpuSample | null): Promise<{ now: MacNow; sample: CpuSample }> {
  const [{ rows, roots }, footprints, vmStat, sysctl, volume] = await Promise.all([
    readTable(host),
    host.json(`${host.backend()}/api/resources/footprints`).then(parseFootprints).catch(() => new Map<number, number>()),
    run('/usr/bin/vm_stat', [], 5_000).catch(() => ''),
    run('/usr/sbin/sysctl', ['kern.memorystatus_vm_pressure_level', 'vm.swapusage'], 5_000).catch(() => ''),
    statfs(os.homedir()).catch(() => null),
  ]);
  const sample = { at: Date.now(), times: os.cpus().map(cpu => cpu.times) };
  const cores = sample.times.length;
  const grouped = groupApps(rows, new Set(attribute(rows, roots).keys()), cores, footprints);
  const members = open ? busiest(rows, grouped.appOf, footprints, open.app, open.sort) : [];
  const args = await readArgs(members.map(row => row.pid));
  const [one, five, fifteen] = os.loadavg();
  return {
    sample,
    now: {
      cores,
      load: [one, five, fifteen],
      cpu: last && sample.at - last.at < CPU_SAMPLE_FRESH_MS ? cpuSplit(last.times, sample.times) : null,
      memory: parseVmStat(vmStat, os.totalmem()),
      ...parseSysctl(sysctl),
      disk: volume ? { freeBytes: volume.bavail * volume.bsize, totalBytes: volume.blocks * volume.bsize } : null,
      processCount: rows.length,
      apps: grouped.apps,
      open: open ? {
        name: open.app,
        processes: members.map(row => ({ pid: row.pid, name: processLabel(row.command, args.get(row.pid)), cpu: row.cpu / cores, memoryBytes: memoryOf(row, footprints) })),
      } : null,
    },
  };
}

function parseMacOpen(value: unknown): MacOpen | null {
  const source = value !== null && typeof value === 'object' ? value as Record<string, unknown> : {};
  return typeof source.app === 'string' && source.app !== '' && (source.sort === 'cpu' || source.sort === 'count' || source.sort === 'memory')
    ? { app: source.app, sort: source.sort } : null;
}

/** Sizes of each task's editor window storage, measured at utility priority and kept for half an hour. */
class EditorStorage {
  private sizes: Record<string, number> = {};
  private measuredAt = 0;
  private measuring: Promise<void> | null = null;

  current(): Record<string, number> {
    if (!this.measuring && Date.now() - this.measuredAt > STORAGE_FRESH_MS) {
      this.measuring = this.measure().finally(() => { this.measuring = null; });
    }
    return this.sizes;
  }

  private async measure(): Promise<void> {
    const partitions = path.join(app.getPath('userData'), 'Partitions');
    const names = (await readdir(partitions).catch(() => [] as string[])).filter(name => name.startsWith(EDITOR_PARTITION_PREFIX));
    const sizes: Record<string, number> = {};
    for (const name of names) {
      const output = await run('/usr/sbin/taskpolicy', ['-c', 'utility', '/usr/bin/du', '-sk', path.join(partitions, name)], 120_000).catch(() => '');
      const kilobytes = Number(/^(\d+)/.exec(output)?.[1] ?? NaN);
      if (Number.isFinite(kilobytes)) sizes[name.slice(EDITOR_PARTITION_PREFIX.length)] = kilobytes * 1024;
    }
    this.sizes = sizes;
    this.measuredAt = Date.now();
  }
}

function parseFocus(value: unknown): Focus {
  const source = value !== null && typeof value === 'object' ? value as Record<string, unknown> : {};
  return typeof source.taskId === 'string' && source.taskId !== '' && (source.surface === 'PAGE' || source.surface === 'TERMINAL')
    ? { taskId: source.taskId, surface: source.surface } : null;
}

export function registerResourceIpc(host: ResourceHost): { stop(): Promise<void> } {
  let reading: Promise<ResourceNow> | null = null;
  let macReading: Promise<MacNow> | null = null;
  let cpuSample: CpuSample | null = null;
  const storage = new EditorStorage();
  const tracker = new ScreenTimeTracker({
    now: () => new Date(),
    idleSeconds: () => powerMonitor.getSystemIdleTime(),
    windowFocused: () => host.window()?.isFocused() === true,
    visibleEditorTask: () => host.editors.visibleTask(),
    send: async entries => {
      await host.json(`${host.backend()}/api/resources/screen-time`, {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(entries.map(entry => ({ taskId: entry.taskId, day: entry.day, surface: entry.surface, seconds: entry.seconds }))),
      });
    },
  });
  const ticks = setInterval(() => tracker.tick(), TICK_SECONDS * 1000);
  const flushes = setInterval(() => { void tracker.flush(); }, 60_000);

  // A read still on its way is shared rather than started again, so a slow Mac never piles reads up.
  ipcMain.handle('resources:now', (_event, detailTaskId: unknown) => {
    reading ??= readNow(host, typeof detailTaskId === 'string' ? detailTaskId : null).finally(() => { reading = null; });
    return reading;
  });
  ipcMain.handle('resources:mac', (_event, open: unknown) => {
    macReading ??= readMac(host, parseMacOpen(open), cpuSample).then(read => { cpuSample = read.sample; return read.now; }).finally(() => { macReading = null; });
    return macReading;
  });
  ipcMain.handle('resources:disk', async (): Promise<ResourceDiskDto> => {
    const [disk, webCacheBytes] = await Promise.all([
      host.json(`${host.backend()}/api/resources/disk`).then(parseResourceDisk),
      session.fromPartition(BROWSER_PARTITION).getCacheSize().catch(() => 0),
    ]);
    return { ...disk, webCacheBytes, editorStorageBytes: storage.current() };
  });
  ipcMain.handle('resources:tasks', (_event, zone: unknown, period: unknown) => {
    if (typeof zone !== 'string' || !/^[A-Za-z0-9_+\-/]{1,64}$/.test(zone)) throw new Error('Invalid time zone');
    if (!PERIODS.includes(period as ResourcePeriod)) throw new Error('Invalid period');
    return host.json(`${host.backend()}/api/resources/tasks?zone=${encodeURIComponent(zone)}&period=${period as ResourcePeriod}`).then(parseResourceTasks);
  });
  ipcMain.handle('resources:focus', (_event, focus: unknown) => { tracker.setFocus(parseFocus(focus)); });
  ipcMain.handle('resources:refresh-disk', () => host.json(`${host.backend()}/api/resources/disk/refresh`, { method: 'POST' }).then(() => undefined));
  ipcMain.handle('resources:close-editor', (_event, taskId: unknown) => {
    if (typeof taskId !== 'string' || taskId === '') throw new Error('Invalid task');
    return host.editors.closeTask(taskId);
  });
  ipcMain.handle('resources:clear-web-cache', () => session.fromPartition(BROWSER_PARTITION).clearCache());
  // Reveals only: the path must be an existing task worktree folder, whatever the renderer sends.
  ipcMain.handle('resources:show-worktree', async (_event, folder: unknown) => {
    if (typeof folder !== 'string' || !path.isAbsolute(folder) || !folder.includes(`${path.sep}worktrees${path.sep}`)) throw new Error('Invalid worktree');
    if (!(await stat(folder).then(found => found.isDirectory(), () => false))) throw new Error('The worktree is gone');
    shell.showItemInFolder(folder);
  });
  ipcMain.handle('resources:trash-worktree', async (_event, taskId: unknown) => {
    if (typeof taskId !== 'string' || !/^[0-9a-f-]{36}$/.test(taskId)) throw new Error('Invalid task');
    const prepared = await host.json(`${host.backend()}/api/resources/tasks/${taskId}/worktree/trash`, { method: 'POST' }) as { path?: unknown };
    if (typeof prepared.path !== 'string' || prepared.path === '') throw new Error('The backend named no worktree');
    await shell.trashItem(prepared.path);
    await host.json(`${host.backend()}/api/resources/tasks/${taskId}/worktree/trashed`, { method: 'POST' });
  });
  ipcMain.handle('resources:clear-editor-data', async () => {
    const cleared = await host.json(`${host.backend()}/api/resources/editor-data/clear`, { method: 'POST' }) as { taskIds?: unknown };
    const taskIds = Array.isArray(cleared.taskIds) ? cleared.taskIds.filter((id): id is string => typeof id === 'string') : [];
    // Caches only: an editor's local storage keeps its unsaved-edit recovery.
    for (const taskId of taskIds) {
      const editor = session.fromPartition(editorPartition(taskId));
      await Promise.all([editor.clearCache(), editor.clearCodeCaches({}), editor.clearStorageData({ storages: ['serviceworkers', 'cachestorage', 'shadercache'] })]).catch(() => undefined);
    }
    return taskIds.length;
  });

  return {
    async stop() {
      clearInterval(ticks);
      clearInterval(flushes);
      await tracker.flush();
    },
  };
}
