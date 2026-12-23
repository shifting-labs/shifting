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
import { refreshRunningTasks } from '../agents/RunningTasks';
import { reviewPull } from '../home/TodayList';
import { reviewRunning, reviewStatus } from '../pulls/agent-review/model';
import type { Review } from './model';

type Read = { /** The review at work; null while it starts. */ id: string | null; over: boolean };

/** The reads a run asked the user's reviewer for that have not ended yet, by pull request. They outlive the run, since the user can leave it. */
const reads = new Map<string, Read>();

const stop = (id: string): void => { void window.bridge.stopAgentReview(id).then(refreshRunningTasks, () => { /* It ends by itself then. */ }); };

/** Has the user's reviewer read a pull request ahead of them, and returns its task. */
export async function readAhead({ key, repo, number, at }: Review, workspaceId: string): Promise<string> {
  const read: Read = { id: null, over: false };
  reads.set(key, read);
  try {
    let review = await reviewPull(workspaceId, repo, number);
    const ended = review.runs.at(-1)?.endedAt ?? null;
    // One that was stopped stays so until someone asks again.
    if (reviewStatus(review).status === 'stopped' && at !== null && ended !== null && Date.parse(at) > Date.parse(ended)) review = await window.bridge.updateAgentReview(review.id);
    if (!reviewRunning(review)) reads.delete(key);
    else if (read.over) stop(review.id);
    else read.id = review.id;
    refreshRunningTasks();
    return review.task.id;
  }
  catch (cause) {
    reads.delete(key);
    throw cause;
  }
}

/** The user is done with a review, so a read a run asked for has nothing left to read for: it stops, and never asks for them again. */
export function stopRead({ key, ready }: Review): void {
  const read = reads.get(key);
  if (read === undefined) return;
  reads.delete(key);
  read.over = true;
  if (read.id !== null && ready === null) stop(read.id);
}

/** {@link stopRead}, for a review that leaves without being submitted: what the reviewer found there leaves with it. */
export async function dropReview(review: Review): Promise<void> {
  stopRead(review);
  if (review.result !== null) await window.bridge.removeAppNotice(review.result).catch(() => { /* It stays a card of its own. */ });
}
