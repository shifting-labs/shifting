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
import { fields, nullable, object, readChecks, type Parse } from './contracts';

const { text, id, integer, time, flag, oneOf, list, uuid: taskID } = readChecks('work display');
const source: Parse = value => {
  const row = object(value);
  switch (row.kind) {
    case 'local': return { kind: 'local' };
    case 'issue': return fields({ kind: oneOf('issue'), issueID: integer(1), number: integer(1, 2147483647), updatedAt: time })(row);
    case 'jira': return fields({ kind: oneOf('jira'), connectionID: id, cloudID: id, issueID: id, updatedAt: time })(row);
    default: throw new Error('Invalid work source.');
  }
};
const detail = fields({ version: integer(1, 1), generatedAt: time, workspaceID: id, workItemID: id, title: text(2000),
  kind: oneOf('LEARN', 'INVESTIGATE', 'DEVELOP'), state: oneOf('PLANNED', 'WORKING', 'DONE', 'DROPPED'), priority: oneOf('HIGH', 'NORMAL', 'LOW'),
  revision: integer(), updatedAt: time, acceptanceCriteria: text(16384), completionRule: oneOf('MERGED_DELIVERY', 'ACCEPTED_RESULT'), isEpic: flag,
  source: nullable(source), sourceLabel: text(256), sourceTitle: text(2000), sourceBody: text(16384), sourceTruncated: flag,
  author: nullable(text(256)), labels: list(text(256), 16), startAvailability: oneOf('available', 'terminal', 'epic', 'existingTask', 'sourceAttemptEnded', 'sourceUnavailable', 'sourceAmbiguous'),
  taskLinks: list(fields({ taskID, title: text(2000), state: oneOf('OPEN', 'COMPLETED', 'FAILED') }), 32),
  pullRequestLinks: list(fields({ hostingAccountID: integer(1), hostingRepositoryID: integer(1), number: integer(1, 2147483647), title: text(2000) }), 32),
  contextLinks: list(fields({ workItemID: id, title: text(2000) }), 16), epicID: nullable(id), blockedBy: list(id, 16), truncated: flag,
  links: list(fields({ kind: oneOf('PULL_REQUEST', 'TASK'), key: text(512), title: text(2000), state: oneOf('WORKING', 'MERGED', 'IDLE', 'ENDED', 'UNKNOWN'),
    status: text(256) }), 32),
  closing: nullable(fields({ mode: oneOf('ASK', 'AUTO'), status: nullable(text(256)), comment: flag, source: text(256),
    stage: oneOf('WAITING', 'READY', 'CLOSED', 'FAILED'), detail: text(2000), dismissed: flag })) });

/** Export only the bounded public fields; source authorization remains separate from shortened display text. */
export function parseWorkItemRead(value: unknown): unknown {
  const parsed = object(detail(value));
  if (parsed.startAvailability === 'available' && (parsed.source === null || parsed.isEpic || parsed.state === 'DONE' || parsed.state === 'DROPPED'
    || (parsed.taskLinks as unknown[]).some(link => object(link).state === 'OPEN'))) throw new Error('Work cannot start a new task.');
  if (Buffer.byteLength(JSON.stringify(parsed)) > 128 * 1024) throw new Error('Work display exceeds its limit.');
  return parsed;
}
