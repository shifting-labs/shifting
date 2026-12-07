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
import { describe, expect, it } from 'vitest';
import { attribute, commandLabel, commandPids, innerCommand, parsePs, summarize, type Owner } from './sampler';

const PS = `
    1     0   0.0   9000 /sbin/launchd
  100     1   2.0 200000 /Applications/Shifting.app/Contents/MacOS/Shifting
  101   100   1.0 100000 /Applications/Shifting.app/Contents/Frameworks/Shifting Helper (Renderer).app/Contents/MacOS/Shifting Helper (Renderer)
  102   100   0.5  80000 /Applications/Shifting.app/Contents/Frameworks/Shifting Helper (Renderer).app/Contents/MacOS/Shifting Helper (Renderer)
  103   100   0.4  50000 /Applications/Shifting.app/Contents/Frameworks/Shifting Helper (Renderer).app/Contents/MacOS/Shifting Helper (Renderer)
  200   100   4.0 900000 /Applications/Shifting.app/Contents/Resources/jre/bin/java
  300   200   3.0 400000 /usr/local/bin/claude
  301   300  80.0 2000000 /opt/homebrew/bin/mvn
  302   301  40.0 1000000 /usr/bin/java
  310   200   0.0 120000 /usr/local/bin/node
  311   310   1.0 300000 /usr/local/bin/node
  312   311   2.0 1100000 /usr/bin/java
  400   100   0.0  10000 /bin/zsh
  500     1   9.0 100000 /usr/bin/other
`;

const roots = new Map<number, Owner>([
  [100, { kind: 'app', part: 'windows' }],
  [102, { kind: 'app', part: 'web' }],
  [103, { kind: 'task', taskId: 't1', part: 'editor' }],
  [200, { kind: 'app', part: 'backend' }],
  [300, { kind: 'task', taskId: 't1', part: 'agent' }],
  [310, { kind: 'task', taskId: 't1', part: 'editor' }],
  [400, { kind: 'task', taskId: 't1', part: 'terminal' }],
]);

describe('the resource sampler', () => {
  it('parses ps rows whose command holds spaces', () => {
    const rows = parsePs(PS);
    expect(rows).toHaveLength(14);
    expect(rows[2]).toMatchObject({ pid: 101, ppid: 100, cpu: 1, rssKb: 100000 });
    expect(rows[2].command).toMatch(/Shifting Helper \(Renderer\)$/);
  });

  it('gives each process to its nearest root and leaves out the rest', () => {
    const owners = attribute(parsePs(PS), roots);
    expect(owners.get(302)).toEqual({ kind: 'task', taskId: 't1', part: 'agent' });
    expect(owners.get(312)).toEqual({ kind: 'task', taskId: 't1', part: 'editor' });
    expect(owners.get(101)).toEqual({ kind: 'app', part: 'windows' });
    expect(owners.has(500)).toBe(false);
    expect(owners.has(1)).toBe(false);
    expect(owners.get(300)).toEqual({ kind: 'task', taskId: 't1', part: 'agent' });
  });

  it('sums a task by its agent, commands, editor, language server and terminal', () => {
    const summary = summarize(parsePs(PS), roots, 4, new Map([[301, '/opt/homebrew/bin/mvn -pl core verify']]));
    const task = summary.tasks.t1;
    expect(task.cpu).toBeCloseTo((3 + 80 + 40 + 0.4 + 0 + 1 + 2 + 0) / 4);
    expect(task.processes.map(process => process.name)).toEqual(['mvn -pl core verify', 'Java language server', 'Editor', 'Claude Code', 'Terminal · zsh']);
    expect(task.processes[0]).toMatchObject({ cpu: 30, memoryBytes: 3000000 * 1024 });
    expect(task.processes[2].memoryBytes).toBe((50000 + 120000 + 300000) * 1024);
    expect(summary.app.backend.memoryBytes).toBe(900000 * 1024);
    expect(summary.app.windows.memoryBytes).toBe((200000 + 100000) * 1024);
    expect(summary.app.web.cpu).toBeCloseTo(0.125);
    expect(summary.cpu).toBeCloseTo((2 + 1 + 0.5 + 0.4 + 4 + 3 + 80 + 40 + 0 + 1 + 2 + 0) / 4);
  });

  it('gives parallel agents of a task one row with their count', () => {
    const rows = parsePs(`${PS}  600   200   1.0 300000 /usr/local/bin/claude\n`);
    const withSecond = new Map(roots).set(600, { kind: 'task', taskId: 't1', part: 'agent' });
    const names = summarize(rows, withSecond, 4).tasks.t1.processes.map(process => process.name);
    expect(names).toContain('Claude Code ×2');
    expect(names).toContain('Editor');
  });

  it('asks for command lines only for the commands an agent runs', () => {
    expect(commandPids(parsePs(PS), roots, 't1')).toEqual([301]);
    expect(commandPids(parsePs(PS), roots, 't2')).toEqual([]);
  });

  it('names the command a shell wrapper runs', () => {
    const claude = `/bin/zsh -c source /Users/someone/.claude/shell-snapshots/snapshot-zsh-1.sh 2>/dev/null || true && builtin setopt NO_EQUALS && eval 'cd /w/task && mvn -pl core verify -Dtest='"'"'TestA'"'"'' \\< /dev/null && pwd -P >| /tmp/cwd`;
    expect(innerCommand(claude)).toBe("mvn -pl core verify -Dtest='TestA'");
    expect(innerCommand("bash -lc 'npm test -- invoices'")).toBe('npm test -- invoices');
    expect(innerCommand('/opt/homebrew/bin/mvn verify')).toBe('/opt/homebrew/bin/mvn verify');
    expect(innerCommand('ssh -c aes128-ctr host')).toBe('ssh -c aes128-ctr host');
    const summary = summarize(parsePs(PS), roots, 4, new Map([[301, claude]]));
    expect(summary.tasks.t1.processes[0].name).toBe("mvn -pl core verify -Dtest='TestA'");
  });

  it('labels commands briefly and hides secret-looking values', () => {
    expect(commandLabel('/opt/homebrew/bin/mvn -pl payments-core verify')).toBe('mvn -pl payments-core verify');
    expect(commandLabel('curl --api-key=abc123 https://example.com')).toBe('curl --api-key=••• https://example.com');
    expect(commandLabel('gh --token ghp_x run list')).toBe('gh --token ••• run list');
    expect(commandLabel('tool ghp_1a2B3c4D5e6F7g8H9i0JkLmNoPqRsTuVwXyZ12')).toBe('tool •••');
    expect(commandLabel('mvn -f /Users/someone/projects/acme-payments/pom.xml -pl acme-payments-integration-tests-suite verify'))
      .toBe('mvn -f /Users/someone/projects/acme-payments/pom.xml -pl ac…');
    expect(commandLabel(`npm ${'x'.repeat(80)}`)).toHaveLength(60);
  });
});
