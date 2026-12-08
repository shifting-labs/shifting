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
import { expect, it } from 'vitest';
import { lidClosedLine, lidClosedStopsPhones, parseLidClosedStatus, type LidClosedStatus } from './lidClosedModel';

const awake: LidClosedStatus = { mode: 'STAY_AWAKE', permitted: true, holding: true, stoppedBy: 'NONE', batteryPercent: null, runningTasks: 0 };

it('copies only a status the backend can send', () => {
  expect(parseLidClosedStatus({ ...awake, extra: 'path' })).toEqual(awake);
  expect(parseLidClosedStatus({ ...awake, stoppedBy: 'BATTERY', batteryPercent: 18 })).toMatchObject({ batteryPercent: 18 });
  for (const bad of [null, { ...awake, mode: 'NAP' }, { ...awake, holding: 'yes' }, { ...awake, stoppedBy: 'COLD' }, { ...awake, batteryPercent: 140 },
    { ...awake, runningTasks: -1 }, { ...awake, runningTasks: 1.5 }]) {
    expect(() => parseLidClosedStatus(bad)).toThrow('Invalid lid setting');
  }
});

it('says what the lid does in each state, with a warning when battery or heat stops the hold', () => {
  expect(lidClosedLine({ ...awake, mode: 'SLEEP' })).toEqual({ text: 'Tasks pause and iPhones can’t reach this Mac until you open it.', tone: 'plain' });
  expect(lidClosedLine({ ...awake, mode: 'FINISH_TASKS', runningTasks: 2 })).toEqual({ text: '2 tasks running · stays awake until they finish', tone: 'ok' });
  expect(lidClosedLine({ ...awake, mode: 'FINISH_TASKS', runningTasks: 1 }).text).toBe('1 task running · stays awake until it finishes');
  expect(lidClosedLine({ ...awake, mode: 'FINISH_TASKS' })).toEqual({ text: 'No task running · sleeps when you close the lid', tone: 'idle' });
  expect(lidClosedLine(awake)).toEqual({ text: 'Stays awake while Shifting is open, so iPhones can reach it', tone: 'ok' });
  expect(lidClosedLine({ ...awake, holding: false, stoppedBy: 'BATTERY', batteryPercent: 18 }))
    .toEqual({ text: 'Battery at 18%, so it sleeps when you close the lid', tone: 'warn' });
  expect(lidClosedLine({ ...awake, holding: false, stoppedBy: 'HEAT' })).toEqual({ text: 'This Mac is too hot, so it sleeps when you close the lid', tone: 'warn' });
});

it('counts phones as cut off while the lid setting lets the Mac sleep', () => {
  expect(lidClosedStopsPhones(awake)).toBe(false);
  expect(lidClosedStopsPhones({ ...awake, mode: 'FINISH_TASKS', runningTasks: 1 })).toBe(false);
  expect(lidClosedStopsPhones({ ...awake, mode: 'FINISH_TASKS' })).toBe(true);
  expect(lidClosedStopsPhones({ ...awake, mode: 'SLEEP' })).toBe(true);
  expect(lidClosedStopsPhones({ ...awake, permitted: false })).toBe(true);
});
