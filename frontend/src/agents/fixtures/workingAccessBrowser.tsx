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
import { createRoot } from 'react-dom/client';
import { assert, settle } from '../../fixtures/harness';
import { visibleRunningTasks, type RunningTask } from '../runningTaskModel';
import { noteWorkingAccess, rememberWorkingTasks, requestedPullKeys, requestedTaskIds, useWorkingAccess, useWorkingDeadlines } from '../workingAccess';

const visit = Date.parse('2026-10-01T10:00:00Z');
const eightHours = 8 * 3_600_000;
const id = (number: number) => `00000000-0000-4000-8000-${String(number).padStart(12, '0')}`;
const endedAt = new Date(visit - 2 * 24 * 3_600_000).toISOString();
const parent: RunningTask = { id: id(1), targetId: id(1), workspaceId: 'ws', title: 'Parent', kind: 'TASK', status: 'COMPLETED', repository: 'Owner/Repo',
  pullRequestNumber: 7, parentId: null, startedAt: endedAt, endedAt, expiresAt: new Date(Date.parse(endedAt) + eightHours).toISOString(),
  branch: null, model: null, issueNumber: null, jiraKey: null, waiting: false };
const split = { ...parent, id: id(2), targetId: id(2), title: 'Split', parentId: parent.id, pullRequestNumber: 8 };
const review: RunningTask = { ...parent, id: id(3), targetId: 'review-id', title: 'Review', kind: 'REVIEW', pullRequestNumber: 8 };
const other = { ...parent, id: id(4), targetId: id(4), title: 'Other', workspaceId: 'another', repository: 'another/repo' };
const rows = [review, other, parent, split];
const host = document.createElement('div');
const root = createRoot(host);

function Snapshot({ screen, tasks }: { screen: string | null; tasks: RunningTask[] }) {
  useWorkingAccess(screen);
  const adjusted = useWorkingDeadlines(tasks);
  return <span data-deadline={adjusted.find(task => task.id === parent.id)?.expiresAt}>
    {visibleRunningTasks(adjusted, Date.now()).map(task => task.title).join()}
  </span>;
}

async function read(screen: string | null, now: number, tasks = [...rows]) {
  Date.now = () => now;
  rememberWorkingTasks(tasks);
  root.render(<Snapshot screen={screen} tasks={tasks} />);
  await settle();
  return host.textContent;
}

export async function open() {
  await read('pr:owner/repo#7', visit, []);
  assert(requestedPullKeys([]).join() === 'owner/repo#7', 'A quick visit asks for the PR even before its task is known');
  await read(null, visit + 100);
  assert(requestedPullKeys([]).length === 0, 'Once resolved, only the task ID needs to be retained');
  assert(requestedTaskIds([]).join() === parent.id, 'A brief visit before the first task read retains the matching task');
}

export async function resume() {
  Date.now = () => visit + 200;
  assert(requestedTaskIds([]).join() === parent.id, 'The first request after restarting includes the opened task');
  assert(await read(null, visit + eightHours - 1) === 'Parent,Split,Review', 'The visit holds the entire split chain and linked review');
  assert(await read(null, visit + eightHours) === '', 'The original visit expires exactly eight hours later');
  assert(host.firstElementChild?.getAttribute('data-deadline') === new Date(visit + eightHours).toISOString(),
    'Focus can still use the quick visit when Working hands it off');
  const again = visit + eightHours + 1;
  assert(await read('review:review-id', again) === 'Parent,Split,Review', 'Opening the review brings its whole group back');
  await read('review:review-id', again + 20_000);
  assert(await read('review:review-id', again + eightHours) === '', 'A new snapshot of the same screen never restarts the clock');
  assert(await read('pr:owner/repo#7', again + eightHours, [parent, { ...other, repository: parent.repository }]) === '',
    'A global reference shared by two workspaces never extends the wrong task');
  await read(`task:${other.id}`, again + eightHours + 1);
  await read('task:invalid', again + eightHours + 2);
  assert(requestedTaskIds([]).join() === [other.id, review.id, parent.id].join(), 'A task page identifies its own task and a malformed route cannot break the read');
  noteWorkingAccess(parent);
  const pins = Array.from({ length: 199 }, (_, index) => id(10 + index));
  const requested = requestedTaskIds(pins);
  assert(requested.length === 200 && requested.at(-1) === parent.id, 'Pins come first, then the most recent click up to the request limit');
  rememberWorkingTasks([{ ...parent, expiresAt: null }, { ...review, expiresAt: new Date(Date.now() + eightHours).toISOString() }]);
  assert(requestedTaskIds([]).join() === other.id, 'The query skips work the backend returns already');
  Date.now = () => again + eightHours + 2 + 7 * 24 * 3_600_000;
  assert(requestedTaskIds([]).length === 0, 'Visits outside every Focus window are dropped');
  root.unmount();
  return true;
}
