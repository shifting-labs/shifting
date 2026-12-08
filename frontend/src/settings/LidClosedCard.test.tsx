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
import { renderToStaticMarkup } from 'react-dom/server';
import { expect, it } from 'vitest';
import { LidClosedContents } from './LidClosedCard';
import type { LidClosedStatus } from './lidClosedModel';

const sleep: LidClosedStatus = { mode: 'SLEEP', permitted: false, holding: false, stoppedBy: 'NONE', batteryPercent: null, runningTasks: 0 };
const render = (status: LidClosedStatus) => renderToStaticMarkup(<LidClosedContents status={status} busy={false} pick={() => {}} remove={() => {}} />);

it('starts on Sleep with no permission row and no footer', () => {
  const html = render(sleep);
  expect(html).toContain('Lid closed');
  expect(html).toContain('When you close the lid');
  expect(html).toMatch(/aria-checked="true"[^>]*>Sleep</);
  expect(html).toContain('Tasks pause and iPhones can’t reach this Mac until you open it.');
  expect(html).not.toContain('Sleep permission');
  expect(html).not.toContain('20% battery');
});

it('shows the running tasks, the permission and the safety stops while it keeps the Mac awake', () => {
  const html = render({ ...sleep, mode: 'FINISH_TASKS', permitted: true, holding: true, runningTasks: 2 });
  expect(html).toMatch(/aria-checked="true"[^>]*>Finish tasks</);
  expect(html).toContain('setw-dot is-ok');
  expect(html).toContain('2 tasks running · stays awake until they finish');
  expect(html).toContain('Sleep permission');
  expect(html).toContain('Remove…');
  expect(html).toContain('Shifting lets this Mac sleep at 20% battery or when it gets too hot.');
});

it('warns when low battery lets the Mac sleep', () => {
  const html = render({ ...sleep, mode: 'STAY_AWAKE', permitted: true, stoppedBy: 'BATTERY', batteryPercent: 18 });
  expect(html).toContain('setw-link-note is-warn');
  expect(html).toContain('Battery at 18%, so it sleeps when you close the lid');
});
