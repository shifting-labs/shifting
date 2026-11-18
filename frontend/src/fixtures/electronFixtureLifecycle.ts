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

import type { ChildProcess } from 'node:child_process';

// Each fixture owns its lifetime even if Vitest terminates its worker before cleanup runs.
export function electronFixtureLifecycle(timeoutMs: number): string {
  return `
    // Avoid Dock activation transitions while concurrent fixtures start and exit on macOS.
    if (process.platform === 'darwin') app.setActivationPolicy('accessory');
    process.stdin.on('end', () => app.exit(1));
    process.stdin.resume();
    setTimeout(() => {
      console.error('Electron fixture timed out');
      app.exit(1);
    }, ${timeoutMs}).unref();
  `;
}

type RunningFixture = Promise<{ stdout: string }> & {
  child: Pick<ChildProcess, 'stderr' | 'exitCode' | 'signalCode' | 'killed' | 'kill'>;
};

/** macOS can leave Electron alive in native teardown after its final quit callback. */
export async function reapElectronAfterQuit(running: RunningFixture, exitMarker: string, graceMs: number): Promise<{ stdout: string }> {
  let quitCode: number | undefined;
  let stderr = '';
  let shutdownTimer: NodeJS.Timeout | undefined;
  let reapedAfterQuit = false;
  const { child } = running;
  child.stderr?.on('data', chunk => {
    stderr += chunk;
    for (const quit of stderr.matchAll(new RegExp(`\\n${exitMarker}(-?\\d+)\\n`, 'g'))) {
      const code = Number(quit[1]);
      if (quitCode === undefined || code !== 0) quitCode = code;
    }
    if (quitCode === undefined || shutdownTimer !== undefined) return;
    shutdownTimer = setTimeout(() => {
      if (child.exitCode === null && child.signalCode === null && !child.killed) reapedAfterQuit = child.kill('SIGKILL');
    }, graceMs).unref();
  });
  try {
    const result = await running.catch((error: unknown) => {
      if (reapedAfterQuit && quitCode === 0 && error instanceof Error
        && 'code' in error && error.code === null && 'signal' in error && error.signal === 'SIGKILL'
        && 'stdout' in error && typeof error.stdout === 'string') return { stdout: error.stdout };
      throw error;
    });
    if (quitCode !== undefined && quitCode !== 0) throw new Error(`Electron fixture failed during shutdown:\n${stderr}`);
    return result;
  }
  finally { clearTimeout(shutdownTimer); }
}
