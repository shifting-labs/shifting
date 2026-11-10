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
  if (typeof value !== 'string' || Buffer.byteLength(value) > maximum || Buffer.from(value).toString('utf8') !== value) throw new Error('Invalid Assistant display text.');
  return value;
};
const id: Parse = value => {
  const result = text(256)(value) as string;
  if (!result || /[\s\p{Cc}]/u.test(result)) throw new Error('Invalid Assistant display identifier.');
  return result;
};
const integer = (minimum = 0, maximum = Number.MAX_SAFE_INTEGER): Parse => value => {
  if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < minimum || value > maximum) throw new Error('Invalid Assistant display number.');
  return value;
};
const time = integer(0, 253402300799999);
const flag: Parse = value => {
  if (typeof value !== 'boolean') throw new Error('Invalid Assistant display flag.');
  return value;
};
const oneOf = (...choices: string[]): Parse => value => {
  if (typeof value !== 'string' || !choices.includes(value)) throw new Error('Invalid Assistant display state.');
  return value;
};
const nullable = (parse: Parse): Parse => value => value === null ? null : parse(value);
const absent: Parse = value => {
  if (value !== null) throw new Error('Unexpected Assistant reference field.');
  return null;
};
const list = (parse: Parse, maximum: number): Parse => value => {
  if (!Array.isArray(value) || value.length > maximum) throw new Error('Too much Assistant display data.');
  return value.map(parse);
};
const fields = (schema: Record<string, Parse>): Parse => value => {
  const source = object(value);
  return Object.fromEntries(Object.entries(schema).map(([key, parse]) => [key, parse(source[key])]));
};
const taskID: Parse = value => {
  const result = id(value) as string;
  if (!UUID.test(result)) throw new Error('Invalid Assistant task reference.');
  return result;
};
const reference: Parse = value => {
  const source = object(value);
  const base = { kind: oneOf('task', 'workItem', 'pullRequest'), workspaceID: id, hostingAccountID: nullable(integer(1)), hostingRepositoryID: nullable(integer(1)),
    taskID: absent, workItemID: absent, number: absent, title: text(2000), state: nullable(text(256)) };
  let parsed: Record<string, unknown>;
  switch (source.kind) {
    case 'task': parsed = object(fields({ ...base, taskID })(source)); break;
    case 'workItem': parsed = object(fields({ ...base, workItemID: id })(source)); break;
    case 'pullRequest': parsed = object(fields({ ...base, hostingAccountID: integer(1), hostingRepositoryID: integer(1), number: integer(1, 2147483647) })(source)); break;
    default: throw new Error('Unsupported Assistant reference.');
  }
  if ((parsed.hostingAccountID === null) !== (parsed.hostingRepositoryID === null)) throw new Error('Incomplete Assistant hosting scope.');
  return parsed;
};
const reportState = oneOf('APPROVAL_REQUIRED', 'ANSWER_REQUIRED', 'PROPOSAL', 'RESULT_READY', 'COMPLETED', 'ATTENTION', 'PROGRESS');
const proposal = fields({ kind: oneOf('DRAFT', 'RULE'), body: text(8192), repository: nullable(text(1600)), workspaceID: nullable(id), workItemID: nullable(id), truncated: flag });
const result = fields({ operation: oneOf('START_TASK', 'ANSWER_APPROVAL', 'ANSWER_QUESTION', 'REPLY_TO_TASK', 'OPEN', 'MARK_EPIC', 'ADD_TO_EPIC', 'CREATE_WORK_ITEM',
  'CREATE_EPIC', 'ACKNOWLEDGE', 'SNOOZE', 'MAKE_AGENDA', 'SAVE_RULE', 'CLOSE_PULL_REQUEST', 'MARK_READY', 'RERUN_CHECKS', 'REQUEST_REVIEW', 'SET_LABELS', 'COMMENT',
  'APPROVE', 'EDIT_PULL_REQUEST', 'MERGE', 'REOPEN_PULL_REQUEST', 'MARK_DRAFT', 'UPDATE_BRANCH', 'RENAME_BRANCH', 'POST_FINDINGS', 'FIX_FINDINGS', 'DISMISS_FINDINGS'),
  outcome: oneOf('DONE', 'REFUSED', 'FAILED'), detail: nullable(text(2000)) });
const report = fields({ state: reportState, assessment: nullable(text(4000)), outcome: nullable(text(2000)), offer: nullable(oneOf('PUSH', 'CLOSE')), sourceTurnID: nullable(id) });
const details = fields({ references: list(reference, 10), proposal: nullable(proposal), result: nullable(result), report: nullable(report) });

/** Structured display data carries no executable operation, prompt, approval token, or tool history. */
export function parseAssistantDetails(value: unknown): Record<string, unknown> {
  const source = object(value);
  const parsed = object(details(value));
  if (parsed.proposal !== null && object(parsed.proposal).kind !== source.kind
    || parsed.result !== null && source.kind !== 'RECEIPT'
    || parsed.report !== null && source.kind !== 'REPORT') throw new Error('Assistant content does not match its message kind.');
  return parsed;
}

const day: Parse = value => {
  const result = text(10)(value) as string;
  if (!/^\d{4}-\d{2}-\d{2}$/.test(result)) throw new Error('Invalid Assistant day.');
  return result;
};
const today = fields({ version: integer(1, 1), generatedAt: time, day, state: oneOf('NONE', 'RUNNING', 'READY', 'FAILED'), enabled: flag,
  agendaGeneratedAt: nullable(time), summary: nullable(text(8192)), failure: nullable(text(2000)),
  items: list(fields({ id, title: text(2000), action: text(256), reason: text(2000), status: oneOf('open', 'done', 'dismissed'), doneText: nullable(text(2000)),
    reference: nullable(reference), truncated: flag }), 20),
  attention: list(fields({ id, title: text(2000), message: text(4000), state: reportState, occurredAt: time, expiresAt: nullable(time), reference: nullable(reference), truncated: flag }), 20),
  truncated: flag });

export function parseAssistantToday(value: unknown): unknown {
  return today(value);
}
