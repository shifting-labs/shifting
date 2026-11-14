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
import { object, UUID } from './contracts';

type Parse = (value: unknown) => unknown;
const text = (maximum: number): Parse => value => {
  if (typeof value !== 'string' || Buffer.byteLength(value) > maximum || Buffer.from(value).toString('utf8') !== value) throw new Error('Invalid work display text.');
  return value;
};
const id: Parse = value => {
  const result = text(256)(value) as string;
  if (!result || /[\s\p{Cc}]/u.test(result)) throw new Error('Invalid work display identifier.');
  return result;
};
const integer = (minimum = 0, maximum = Number.MAX_SAFE_INTEGER): Parse => value => {
  if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < minimum || value > maximum) throw new Error('Invalid work display number.');
  return value;
};
const time = integer(0, 253402300799999);
const flag: Parse = value => {
  if (typeof value !== 'boolean') throw new Error('Invalid work display flag.');
  return value;
};
const oneOf = (...choices: string[]): Parse => value => {
  if (typeof value !== 'string' || !choices.includes(value)) throw new Error('Invalid work display state.');
  return value;
};
const nullable = (parse: Parse): Parse => value => value === null ? null : parse(value);
const list = (parse: Parse, maximum: number): Parse => value => {
  if (!Array.isArray(value) || value.length > maximum) throw new Error('Too much work display data.');
  return value.map(parse);
};
const fields = (schema: Record<string, Parse>): Parse => value => {
  const source = object(value);
  return Object.fromEntries(Object.entries(schema).map(([key, parse]) => [key, parse(source[key])]));
};
const source: Parse = value => {
  const row = object(value);
  switch (row.kind) {
    case 'local': return { kind: 'local' };
    case 'issue': return fields({ kind: oneOf('issue'), issueID: integer(1), number: integer(1, 2147483647), updatedAt: time })(row);
    case 'jira': return fields({ kind: oneOf('jira'), connectionID: id, cloudID: id, issueID: id, updatedAt: time })(row);
    default: throw new Error('Invalid work source.');
  }
};
const taskID: Parse = value => {
  const result = id(value) as string;
  if (!UUID.test(result)) throw new Error('Invalid linked task.');
  return result;
};
const detail = fields({ version: integer(1, 1), generatedAt: time, workspaceID: id, workItemID: id, title: text(2000),
  kind: oneOf('LEARN', 'INVESTIGATE', 'DEVELOP'), state: oneOf('PLANNED', 'WORKING', 'DONE', 'DROPPED'), priority: oneOf('HIGH', 'NORMAL', 'LOW'),
  revision: integer(), updatedAt: time, acceptanceCriteria: text(16384), completionRule: oneOf('MERGED_DELIVERY', 'ACCEPTED_RESULT'), isEpic: flag,
  source: nullable(source), sourceLabel: text(256), sourceTitle: text(2000), sourceBody: text(16384), sourceTruncated: flag,
  author: nullable(text(256)), labels: list(text(256), 16), startAvailability: oneOf('available', 'terminal', 'epic', 'existingTask', 'sourceAttemptEnded', 'sourceUnavailable', 'sourceAmbiguous'),
  taskLinks: list(fields({ taskID, title: text(2000), state: oneOf('OPEN', 'COMPLETED', 'FAILED') }), 32),
  pullRequestLinks: list(fields({ hostingAccountID: integer(1), hostingRepositoryID: integer(1), number: integer(1, 2147483647), title: text(2000) }), 32),
  contextLinks: list(fields({ workItemID: id, title: text(2000) }), 16), epicID: nullable(id), blockedBy: list(id, 16), truncated: flag });

/** Export only the bounded public fields; source authorization remains separate from shortened display text. */
export function parseWorkItemRead(value: unknown): unknown {
  const parsed = object(detail(value));
  if (parsed.startAvailability === 'available' && (parsed.source === null || parsed.isEpic || parsed.state === 'DONE' || parsed.state === 'DROPPED'
    || (parsed.taskLinks as unknown[]).some(link => object(link).state === 'OPEN'))) throw new Error('Work cannot start a new task.');
  if (Buffer.byteLength(JSON.stringify(parsed)) > 128 * 1024) throw new Error('Work display exceeds its limit.');
  return parsed;
}
