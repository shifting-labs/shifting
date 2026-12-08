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
// The This Mac tab: system load, free memory and disk, and every process counted under the app that started it.
import { commandLabel, innerCommand, type PsRow } from './sampler';

export type AppKind = 'shifting' | 'macos' | 'app' | 'program';
export type MacApp = { name: string; kind: AppKind; cpu: number; memoryBytes: number; processes: number; sub: string };
export type MacProcess = { pid: number; name: string; cpu: number; memoryBytes: number };
export type MacSort = 'cpu' | 'count' | 'memory';
export type MacMemory = {
  totalBytes: number; appBytes: number; wiredBytes: number; compressedBytes: number; cachedBytes: number; freeBytes: number; availableBytes: number;
};
export type Pressure = 'normal' | 'warning' | 'critical';
export type MacNow = {
  cores: number;
  load: [number, number, number];
  /** Percent of all cores since the last read; null on a first read. */
  cpu: { apps: number; system: number; idle: number } | null;
  memory: MacMemory | null;
  pressure: Pressure | null;
  swapUsedBytes: number;
  disk: { freeBytes: number; totalBytes: number } | null;
  processCount: number;
  apps: MacApp[];
  open: { name: string; processes: MacProcess[] } | null;
};

export const SHIFTING = 'Shifting';
// Apple's own daemons. /bin and /usr/bin are left out: a shell there whose parent quit is left over from some other
// app's work, and is shown by its own name.
const SYSTEM = /^\/(System|usr\/libexec|usr\/sbin|sbin|Library\/Apple|private\/var\/db)\//;

function programName(command: string): string {
  return (command.split('/').pop() ?? command).replace(/^-/, '');
}

/** The app a process that launchd started belongs to, by where its program lives. */
export function appOf(command: string, pid: number): { name: string; kind: AppKind } {
  if (pid <= 1) return { name: 'macOS', kind: 'macos' };
  if (/\/CoreSimulator[/.]|\/Simulator\.app\//.test(command) || programName(command) === 'launchd_sim') return { name: 'Simulator', kind: 'app' };
  // The outermost bundle names the app, so helpers inside Google Chrome.app count as Google Chrome. Terminal and Safari
  // live under /System, but in an Applications folder.
  const bundle = /^(.*?)\/([^/]+)\.app(?:\/|$)/.exec(command);
  if (bundle && (!SYSTEM.test(command) || bundle[1].includes('/Applications'))) return { name: bundle[2], kind: 'app' };
  if (SYSTEM.test(command)) return { name: 'macOS', kind: 'macos' };
  return { name: programName(command), kind: 'program' };
}

/**
 * A process's memory: its footprint, as Activity Monitor counts it, where the backend could read one. Resident size,
 * the fallback for other users' daemons, counts pages processes share once per process.
 */
export function memoryOf(row: PsRow, footprints: ReadonlyMap<number, number>): number {
  return footprints.get(row.pid) ?? row.rssKb * 1024;
}

/**
 * Groups processes by the app that started them: each walks up to the process launchd started. Shifting's own
 * processes, its tasks' agents and editors included, count under Shifting wherever they hang.
 */
export function groupApps(rows: PsRow[], shifting: ReadonlySet<number>, cores: number, footprints: ReadonlyMap<number, number>): { apps: MacApp[]; appOf: Map<number, string> } {
  const byPid = new Map(rows.map(row => [row.pid, row]));
  const names = new Map<number, string>();
  const kinds = new Map<string, AppKind>([[SHIFTING, 'shifting']]);
  const nameOf = (row: PsRow): string => {
    const path: PsRow[] = [];
    let current = row;
    let name: string | undefined;
    // A malformed table could loop; the step limit stops it.
    while (name === undefined) {
      name = shifting.has(current.pid) ? SHIFTING : names.get(current.pid);
      if (name !== undefined) break;
      path.push(current);
      const parent = byPid.get(current.ppid);
      if (!parent || current.ppid <= 1 || path.length >= 64) {
        const app = appOf(current.command, current.pid);
        name = app.name;
        if (!kinds.has(name)) kinds.set(name, app.kind);
      } else {
        current = parent;
      }
    }
    for (const step of path) names.set(step.pid, name);
    return name;
  };
  const totals = new Map<string, { cpu: number; memoryBytes: number; processes: number; programs: Map<string, { count: number; memoryBytes: number }> }>();
  for (const row of rows) {
    const name = nameOf(row);
    const total = totals.get(name) ?? { cpu: 0, memoryBytes: 0, processes: 0, programs: new Map() };
    totals.set(name, total);
    const memory = memoryOf(row, footprints);
    total.cpu += row.cpu / cores;
    total.memoryBytes += memory;
    total.processes++;
    // Helper variants such as "Claude Helper (Renderer)" and "(GPU)" share one name in the summary.
    const program = programName(row.command).replace(/ \([^)]*\)$/, '');
    const tally = total.programs.get(program) ?? { count: 0, memoryBytes: 0 };
    tally.count++;
    tally.memoryBytes += memory;
    total.programs.set(program, tally);
  }
  const apps = [...totals].map(([name, total]): MacApp => ({
    name, kind: kinds.get(name) ?? 'program', cpu: total.cpu, memoryBytes: total.memoryBytes, processes: total.processes,
    // By memory, which changes slowly, so the line does not jump between reads.
    sub: [...total.programs].sort((a, b) => b[1].memoryBytes - a[1].memoryBytes).slice(0, 4)
      .map(([program, tally]) => tally.count > 1 ? `${program} ×${tally.count}` : program).join(' · '),
  }));
  return { apps, appOf: names };
}

/** The busiest processes of an app, by the column the table sorts on. */
export function busiest(rows: PsRow[], appOf: Map<number, string>, footprints: ReadonlyMap<number, number>, app: string, sort: MacSort, limit = 5): PsRow[] {
  const key = (row: PsRow) => sort === 'memory' ? memoryOf(row, footprints) : row.cpu;
  return rows.filter(row => appOf.get(row.pid) === app).sort((a, b) => key(b) - key(a) || memoryOf(b, footprints) - memoryOf(a, footprints)).slice(0, limit);
}

const JAVA_VALUE_FLAGS = new Set(['-cp', '-classpath', '--class-path', '-p', '--module-path', '--add-opens', '--add-exports', '--add-reads', '--add-modules']);

/** A java command line as its main class or jar and its arguments; Maven's launcher reads as mvn. */
function javaLabel(words: string[]): string {
  let index = 1;
  while (index < words.length && words[index].startsWith('-') && words[index] !== '-jar') index += JAVA_VALUE_FLAGS.has(words[index]) ? 2 : 1;
  if (words[index] === '-jar') index++;
  const main = words[index];
  if (main === undefined) return 'java';
  const name = main === 'org.codehaus.plexus.classworlds.launcher.Launcher' ? 'mvn' : main.endsWith('.jar') ? programName(main) : main.split('.').pop() ?? main;
  return `java · ${commandLabel([name, ...words.slice(index + 1)].join(' '))}`;
}

/** A process's name in an app's list: an app's own processes by name, commands by what they run. */
export function processLabel(command: string, args: string | undefined): string {
  if (args === undefined || command.includes('.app/')) return programName(command);
  const inner = innerCommand(args);
  const words = inner.trim().split(/\s+/);
  return programName(words[0] ?? command) === 'java' ? javaLabel(words) : commandLabel(inner);
}

/** Parses `vm_stat`. Cached is file-backed plus purgeable memory, which macOS hands back at once. */
export function parseVmStat(text: string, totalBytes: number): MacMemory | null {
  const page = Number(/page size of (\d+) bytes/.exec(text)?.[1] ?? NaN);
  const pages = (label: string) => Number(new RegExp(`^${label}:\\s+(\\d+)`, 'm').exec(text)?.[1] ?? NaN) * page;
  const free = pages('Pages free');
  const wired = pages('Pages wired down');
  const purgeable = pages('Pages purgeable');
  const fileBacked = pages('File-backed pages');
  const anonymous = pages('Anonymous pages');
  const compressed = pages('Pages occupied by compressor');
  if (![free, wired, purgeable, fileBacked, anonymous, compressed].every(Number.isFinite)) return null;
  const cached = fileBacked + purgeable;
  return { totalBytes, appBytes: Math.max(0, anonymous - purgeable), wiredBytes: wired, compressedBytes: compressed, cachedBytes: cached, freeBytes: free, availableBytes: free + cached };
}

/** Parses `sysctl kern.memorystatus_vm_pressure_level vm.swapusage`. */
export function parseSysctl(text: string): { pressure: Pressure | null; swapUsedBytes: number } {
  const level = /kern\.memorystatus_vm_pressure_level:\s*(\d+)/.exec(text)?.[1];
  const pressure = level === '1' ? 'normal' : level === '2' ? 'warning' : level === '4' ? 'critical' : null;
  const swap = /used = ([\d.]+)([KMG])/.exec(text);
  return { pressure, swapUsedBytes: swap ? Number(swap[1]) * 1024 ** (' KMG'.indexOf(swap[2])) : 0 };
}

export type CpuTimes = { user: number; nice: number; sys: number; idle: number; irq: number };

/** Percent of all cores spent in apps, in the kernel and idle between two `os.cpus()` reads. */
export function cpuSplit(before: CpuTimes[], after: CpuTimes[]): MacNow['cpu'] {
  let apps = 0;
  let system = 0;
  let idle = 0;
  after.forEach((now, index) => {
    const then = before[index];
    if (!then) return;
    apps += now.user - then.user + now.nice - then.nice;
    system += now.sys - then.sys + now.irq - then.irq;
    idle += now.idle - then.idle;
  });
  const total = apps + system + idle;
  return total > 0 ? { apps: apps / total * 100, system: system / total * 100, idle: idle / total * 100 } : null;
}

/** How hard the Mac is working, from the one-minute load against its cores and the share of cores idle now. */
export function loadVerdict(load: number, cores: number, idlePercent: number | null): { tone: 'ok' | 'warn' | 'bad'; label: string } {
  const perCore = load / Math.max(1, cores);
  if (perCore < 0.7) return { tone: 'ok', label: 'Calm' };
  // The load trails bursts by a minute; with half the cores idle now, the Mac is not overloaded.
  return perCore < 1.5 || (idlePercent ?? 0) >= 50 ? { tone: 'warn', label: 'Busy' } : { tone: 'bad', label: 'Overloaded' };
}
