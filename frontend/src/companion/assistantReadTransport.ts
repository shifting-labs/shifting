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
import { fields, nullable, object, UUID, type Parse } from './contracts';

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
const absent: Parse = value => {
  if (value !== null) throw new Error('Unexpected Assistant reference field.');
  return null;
};
const list = (parse: Parse, maximum: number): Parse => value => {
  if (!Array.isArray(value) || value.length > maximum) throw new Error('Too much Assistant display data.');
  return value.map(parse);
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
  'CREATE_EPIC', 'ACKNOWLEDGE', 'SNOOZE', 'MAKE_AGENDA', 'SAVE_RULE', 'SAVE_PREFERENCE', 'CLOSE_PULL_REQUEST', 'MARK_READY', 'RERUN_CHECKS', 'REQUEST_REVIEW', 'SET_LABELS', 'COMMENT',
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
const optionID: Parse = value => {
  const result = text(64)(value) as string;
  if (!/^[a-zA-Z0-9_.:-]+$/.test(result)) throw new Error('Invalid Assistant option.');
  return result;
};
const option = fields({ id: optionID, label: text(200), done: text(200), confirm: nullable(fields({ question: text(600), button: text(80) })), opens: flag });
/** An https page the phone may open in the browser. Any other address, or none, as from an older backend, is left out: it never costs the phone its Home. */
const page: Parse = value => {
  if (typeof value !== 'string' || Buffer.byteLength(value) > 1024 || /[\s\p{Cc}\\]/u.test(value) || !URL.canParse(value)) return null;
  const url = new URL(value);
  return url.protocol === 'https:' && url.host !== '' && url.username === '' && url.password === '' && url.search === '' && url.hash === '' ? value : null;
};
const subject = fields({ kind: oneOf('pullRequest', 'issue', 'task', 'jira', 'note'),
  state: oneOf('open', 'draft', 'merged', 'closed', 'running', 'waiting', 'failed', 'done', 'planned', 'working', 'dropped'), ref: text(512), title: nullable(text(400)),
  author: nullable(text(200)), workspaceID: nullable(id), number: nullable(integer(1, 2147483647)), taskID: nullable(taskID), workItemID: nullable(id),
  ticket: nullable(fields({ cloudID: id, issueID: id })), url: page });
const links = list(subject, 6);
const path: Parse = value => {
  const result = text(2048)(value) as string;
  if (!result || /\p{Cc}/u.test(result)) throw new Error('Invalid Assistant file path.');
  return result;
};
const head: Parse = value => {
  const result = text(64)(value) as string;
  if (!/^(?:[0-9a-fA-F]{40}|[0-9a-fA-F]{64})$/.test(result)) throw new Error('Invalid Assistant revision.');
  return result;
};
const finding = fields({ id, label: text(40), severity: nullable(text(40)), title: text(600), body: text(4000), place: nullable(text(300)),
  anchor: nullable(fields({ path, side: oneOf('LEFT', 'RIGHT'), line: integer(1), head })), suggestion: nullable(text(4000)),
  revision: integer(), version: integer(), resolved: flag, postable: flag, messages: list(fields({ mine: flag, text: text(4000), at: time }), 6), replying: flag });
/** A GitHub or GitLab login, whose face the phone draws. */
const login: Parse = value => {
  const result = text(100)(value) as string;
  if (!/^[A-Za-z0-9][A-Za-z0-9_.-]{0,99}$/.test(result)) throw new Error('Invalid Assistant login.');
  return result;
};
const later = fields({ id: optionID, label: text(200), hint: text(200), done: text(200) });
const part = fields({ kind: oneOf('summary', 'row', 'quote', 'commit', 'check'), label: nullable(text(200)), text: text(1000), people: list(login, 6),
  place: nullable(text(300)) });
const card = fields({ id, kind: oneOf('question', 'approval', 'mention', 'reply', 'failed', 'stuck', 'review', 'outdated', 'draft', 'delivered', 'fyi',
  'reviewRequest', 'reviewAgain', 'changesRequested', 'checkFailed', 'markReady', 'readyToMerge', 'yourPull', 'assigned'), subject, links,
  taskID: nullable(taskID), deadline: nullable(time), since: nullable(time), verdict: text(400), command: nullable(text(4096)),
  facts: list(fields({ icon: text(40), text: text(300), tone: oneOf('risk', 'warn', 'neutral', 'ok'), mono: flag }), 3),
  options: list(option, 3), dismiss: nullable(option), context: list(text(1000), 6), asked: nullable(text(200)), draft: nullable(text(4000)), reviewID: nullable(id),
  findings: list(finding, 10), thread: nullable(id),
  pull: nullable(fields({ commits: nullable(integer()), files: nullable(integer()), additions: integer(), deletions: integer() })),
  group: nullable(oneOf('people', 'work')), size: nullable(oneOf('S', 'M', 'L', 'XL')), by: nullable(login), later: list(later, 5), parts: list(part, 12) });
const pick = fields({ id, reason: oneOf('asked', 'unfinished', 'focus', 'explore'), upNext: flag, subject, links, size: nullable(oneOf('S', 'M', 'L', 'XL')),
  since: nullable(time), title: text(2000), why: text(600), primary: option, less: flag, thread: nullable(id) });
const row = fields({ id, taskID, workspaceID: id, title: text(2000), step: nullable(text(300)), startedAt: time, stuck: nullable(fields({ since: time, action: nullable(option) })),
  links });
const dayLine = fields({ kind: oneOf('shipped', 'unblocked', 'learned', 'closed', 'tomorrow'), text: text(300), key: nullable(text(512)) });
const yourDay = fields({ id, day, verdict: text(400), finished: list(dayLine, 6), open: list(dayLine, 6), worth: nullable(flag) });
const handled = fields({ id, kind: oneOf('done', 'tomorrow', 'less'), outcome: text(200), subject, title: text(2000), at: nullable(time), where: nullable(oneOf('mac', 'phone')) });
const decided = fields({ id, card: text(512), outcome: text(400), option: nullable(optionID), tone: oneOf('success', 'danger', 'neutral', 'info'), verdict: text(600),
  key: text(512), options: list(text(200), 4), chosen: nullable(integer(0, 3)), where: oneOf('mac', 'phone'), at: time, failed: nullable(text(600)) });
const home = fields({ version: integer(2, 2), generatedAt: time, day, cards: list(card, 100), picks: list(pick, 12), done: integer(), tomorrow: integer(),
  yourDay: nullable(yourDay), rows: list(row, 20), work: list(handled, 20), decisions: list(decided, 40) });

/** Home's cards carry each option's label and receipt words; what an option does stays on the Mac. */
export function parseAssistantHome(value: unknown): unknown {
  return home(value);
}
