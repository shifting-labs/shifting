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
// Main-process half of the Resources page: one `ps` read, given out to tasks and to Shifting's own parts.

export type PsRow = { pid: number; ppid: number; cpu: number; rssKb: number; command: string };

/** What a process works for: a task's agent, editor or terminal, or one of Shifting's own parts. */
export type Owner =
  | { kind: 'task'; taskId: string; part: 'agent' | 'editor' | 'terminal' }
  | { kind: 'app'; part: 'backend' | 'windows' | 'web' | 'groups' };

export type ProcessUse = { name: string; cpu: number; memoryBytes: number };
export type TaskUse = { cpu: number; memoryBytes: number; processes: ProcessUse[] };
export type AppUse = { backend: ProcessUse; windows: ProcessUse; web: ProcessUse; groups: ProcessUse };
export type ResourceNow = { cores: number; memoryBytes: number; cpu: number; usedBytes: number; tasks: Record<string, TaskUse>; app: AppUse };

/** Parses `ps -A -o pid=,ppid=,%cpu=,rss=,comm=`; the command is last, so it may hold spaces. */
export function parsePs(text: string): PsRow[] {
  const rows: PsRow[] = [];
  for (const line of text.split('\n')) {
    const match = /^\s*(\d+)\s+(\d+)\s+([\d.]+)\s+(\d+)\s+(.+?)\s*$/.exec(line);
    if (match) rows.push({ pid: Number(match[1]), ppid: Number(match[2]), cpu: Number(match[3]), rssKb: Number(match[4]), command: match[5] });
  }
  return rows;
}

/** Gives each process to its nearest ancestor, itself included, that is a root. Processes under no root are left out. */
export function attribute(rows: PsRow[], roots: Map<number, Owner>): Map<number, Owner> {
  const parents = new Map(rows.map(row => [row.pid, row.ppid]));
  const owners = new Map<number, Owner>();
  for (const row of rows) {
    const seen: number[] = [];
    let pid: number | undefined = row.pid;
    let owner: Owner | undefined;
    // A cycle cannot happen in a real process table; the step limit keeps a malformed one from looping.
    while (pid !== undefined && pid > 1 && seen.length < 64) {
      owner = roots.get(pid) ?? owners.get(pid);
      if (owner) break;
      seen.push(pid);
      pid = parents.get(pid);
    }
    if (owner) for (const step of [row.pid, ...seen]) owners.set(step, owner);
  }
  return owners;
}

const SECRET_WORD = /(token|key|secret|passw|auth|credential)/i;
// A long run of token characters with many digits; paths (slashes) and long module names (few digits) stay readable.
const SECRET_VALUE = /^(?=(?:\D*\d){6})[A-Za-z0-9+_=.-]{32,}$/;

/** A command line as a short label: the program's file name and its first arguments, with secret-looking values hidden. */
export function commandLabel(args: string, max = 60): string {
  const words = args.trim().split(/\s+/).filter(Boolean);
  if (words.length === 0) return '';
  const label = words.map((word, index) => {
    if (index === 0) return word.split('/').pop() ?? word;
    const equals = word.indexOf('=');
    if (equals > 0 && SECRET_WORD.test(word.slice(0, equals))) return `${word.slice(0, equals)}=•••`;
    const flag = words[index - 1];
    return SECRET_VALUE.test(word) || index > 1 && /^-[^=]*$/.test(flag) && SECRET_WORD.test(flag) ? '•••' : word;
  }).join(' ');
  return label.length > max ? `${label.slice(0, max - 1)}…` : label;
}

/**
 * The command a shell wrapper runs: Claude Code's Bash tool sends `zsh -c source <snapshot> … && eval '<command>'`, and
 * Codex sends `bash -lc <command>`. A leading `cd <dir> &&` goes too, since the task's worktree is known.
 */
export function innerCommand(args: string): string {
  const shell = /^(?:\S*\/)?(?:ba|z)?sh\s+-l?c\s+([\s\S]*)$/.exec(args.trim());
  if (!shell) return args;
  const evaluated = /&& eval '((?:[^']|'"'"')*)'/.exec(shell[1]);
  const script = evaluated ? evaluated[1].replace(/'"'"'/g, "'") : shell[1].replace(/^(['"])([\s\S]*)\1$/, '$2');
  return script.replace(/^cd\s+\S+\s*&&\s*/, '');
}

function programName(command: string): string {
  return command.split('/').pop() ?? command;
}

/** The name a task's process goes by in its details. Editor servers' Java children are language servers. */
export function processName(part: Owner['part'], command: string, args: string | undefined): string {
  const program = programName(command);
  if (part === 'terminal') return `Terminal · ${program.replace(/^-/, '')}`;
  if (part === 'editor') return program === 'java' ? 'Java language server' : 'Editor';
  if (program === 'claude') return 'Claude Code';
  if (program === 'codex') return 'Codex';
  return args ? commandLabel(innerCommand(args)) : program;
}

type Totals = { cpu: number; memoryBytes: number };
const add = (into: Totals, row: PsRow, cores: number) => { into.cpu += row.cpu / cores; into.memoryBytes += row.rssKb * 1024; };

/**
 * Sums what each task and each of Shifting's parts use. CPU is a share of all cores; memory is resident size, so
 * pages shared between processes count in each. Each agent root and each command it runs, each terminal, and the
 * editor's own processes and language servers get a row of the task's details; `args` names commands where it can.
 */
export function summarize(rows: PsRow[], roots: Map<number, Owner>, cores: number, args: Map<number, string> = new Map()): Pick<ResourceNow, 'tasks' | 'app' | 'cpu' | 'usedBytes'> {
  const owners = attribute(rows, roots);
  const byPid = new Map(rows.map(row => [row.pid, row]));
  const tasks: Record<string, TaskUse> = {};
  const parts = new Map<string, Map<string, ProcessUse & { count: number }>>();
  const app: AppUse = { backend: { name: 'Backend', cpu: 0, memoryBytes: 0 }, windows: { name: 'App windows', cpu: 0, memoryBytes: 0 }, web: { name: 'Web pages', cpu: 0, memoryBytes: 0 },
    groups: { name: 'Group pages', cpu: 0, memoryBytes: 0 } };
  const total: Totals = { cpu: 0, memoryBytes: 0 };
  for (const row of rows) {
    const owner = owners.get(row.pid);
    if (!owner) continue;
    add(total, row, cores);
    if (owner.kind === 'app') {
      add(app[owner.part], row, cores);
      continue;
    }
    const task = tasks[owner.taskId] ??= { cpu: 0, memoryBytes: 0, processes: [] };
    add(task, row, cores);
    // Group by the process the row hangs under: an agent's direct child is a command of its own; an editor's Java
    // process is a language server; everything else joins its root.
    let head = row;
    while (!roots.has(head.pid)) {
      const parent = byPid.get(head.ppid);
      if (!parent) break;
      if (owner.part === 'agent' && roots.has(parent.pid)) break;
      if (owner.part === 'editor' && programName(head.command) === 'java') break;
      head = parent;
    }
    const name = processName(owner.part, head.command, roots.has(head.pid) ? undefined : args.get(head.pid));
    const named = parts.get(owner.taskId) ?? new Map<string, ProcessUse & { count: number }>();
    parts.set(owner.taskId, named);
    // Roots of one kind share a row, such as a review's parallel Claude processes; each command an agent runs keeps its own.
    const key = `${owner.part}:${roots.has(head.pid) ? name : head.pid}`;
    const use = named.get(key) ?? { name, cpu: 0, memoryBytes: 0, count: 0 };
    add(use, row, cores);
    if (head === row && roots.has(row.pid) && owner.part !== 'editor') use.count++;
    named.set(key, use);
  }
  for (const [taskId, named] of parts) {
    tasks[taskId].processes = [...named.values()]
      .map(({ count, ...use }) => count > 1 ? { ...use, name: `${use.name} ×${count}` } : use)
      .sort((a, b) => b.memoryBytes - a.memoryBytes);
  }
  return { tasks, app, cpu: total.cpu, usedBytes: total.memoryBytes };
}

/** The pids whose command lines name rows in a task's details: the direct children of its agent roots. */
export function commandPids(rows: PsRow[], roots: Map<number, Owner>, taskId: string): number[] {
  const agents = new Set([...roots].filter(([, owner]) => owner.kind === 'task' && owner.taskId === taskId && owner.part === 'agent').map(([pid]) => pid));
  return rows.filter(row => agents.has(row.ppid) && !roots.has(row.pid)).map(row => row.pid);
}
