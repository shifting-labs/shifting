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
import type { LinkedWorkspaceWorkDto } from '../../types';

const pr = (number: number, title: string) => ({ number, title, state: 'open', draft: false, checks: null, body: null });

/** A fix split from a task that waits for it: #812 waits on #915. */
export const split: LinkedWorkspaceWorkDto = {
  sourceWorkspaceId: 'ws', sourceRepository: 'owner/repository', sourceTaskId: 'parent', sourceTitle: 'Add date filters to export', sourceTurnId: 'turn',
  targetTaskId: 'fix', targetWorkspaceId: 'ws', targetTitle: 'Fix time-zone parsing', repository: 'owner/repository', kind: 'SAME', purpose: 'FIX',
  question: 'Fix it', revision: 'default branch', commit: null, state: 'FINISHED', turnId: 'fix-turn', result: null, limitation: null, createdAt: '2026-12-07T10:00:00Z',
  archived: false, direction: null, sourcePullRequest: pr(812, 'Add date filters'), pullRequest: pr(915, 'Fix time-zone parsing'), linkId: 'fix',
  waits: true, waiting: true, waitEnd: null,
};
