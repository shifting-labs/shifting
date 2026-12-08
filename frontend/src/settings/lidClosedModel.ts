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
import type { LidClosedMode, LidClosedStatus } from '../types';

export type { LidClosedMode, LidClosedStatus };

const MODES: readonly LidClosedMode[] = ['SLEEP', 'FINISH_TASKS', 'STAY_AWAKE'];

export function isLidClosedMode(value: unknown): value is LidClosedMode {
  return MODES.includes(value as LidClosedMode);
}

export function parseLidClosedStatus(value: unknown): LidClosedStatus {
  if (value === null || typeof value !== 'object') throw new Error('Invalid lid setting');
  const raw = value as Record<string, unknown>;
  const count = (field: unknown, max: number) => Number.isSafeInteger(field) && (field as number) >= 0 && (field as number) <= max;
  if (!isLidClosedMode(raw.mode) || typeof raw.permitted !== 'boolean' || typeof raw.holding !== 'boolean'
    || !['NONE', 'BATTERY', 'HEAT'].includes(String(raw.stoppedBy)) || raw.batteryPercent !== null && !count(raw.batteryPercent, 100)
    || !count(raw.runningTasks, Number.MAX_SAFE_INTEGER)) throw new Error('Invalid lid setting');
  return { mode: raw.mode, permitted: raw.permitted, holding: raw.holding, stoppedBy: raw.stoppedBy as LidClosedStatus['stoppedBy'],
    batteryPercent: raw.batteryPercent as number | null, runningTasks: raw.runningTasks as number };
}

/** The line under "When you close the lid", or a warning when battery or heat stops the hold. */
export function lidClosedLine(status: LidClosedStatus): { text: string; tone: 'plain' | 'ok' | 'idle' | 'warn' } {
  if (status.mode === 'SLEEP') return { text: 'Tasks pause and iPhones can’t reach this Mac until you open it.', tone: 'plain' };
  if (status.stoppedBy === 'BATTERY') return { text: `Battery at ${status.batteryPercent ?? 20}%, so it sleeps when you close the lid`, tone: 'warn' };
  if (status.stoppedBy === 'HEAT') return { text: 'This Mac is too hot, so it sleeps when you close the lid', tone: 'warn' };
  if (status.mode === 'STAY_AWAKE') return { text: 'Stays awake while Shifting is open, so iPhones can reach it', tone: 'ok' };
  if (status.runningTasks === 0) return { text: 'No task running · sleeps when you close the lid', tone: 'idle' };
  return { text: `${status.runningTasks} ${status.runningTasks === 1 ? 'task' : 'tasks'} running · stays awake until ${status.runningTasks === 1 ? 'it finishes' : 'they finish'}`,
    tone: 'ok' };
}

/** iPhone access shows a Lid closed row while the setting stops phones reaching this Mac. */
export function lidClosedStopsPhones(status: LidClosedStatus): boolean {
  return !status.permitted || status.mode === 'SLEEP' || status.mode === 'FINISH_TASKS' && status.runningTasks === 0;
}
