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
import { object } from './contracts';

type Parse = (value: unknown) => unknown;
function text(maximum: number): Parse {
  return value => {
    if (typeof value !== 'string' || Buffer.byteLength(value) > maximum || Buffer.from(value).toString('utf8') !== value) throw new Error('Invalid task display text.');
    return value;
  };
}
const id: Parse = value => {
  const result = text(256)(value) as string;
  if (!result || /[\s\p{Cc}]/u.test(result)) throw new Error('Invalid task display identifier.');
  return result;
};
const time: Parse = value => {
  if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < 0 || value > 253402300799999) throw new Error('Invalid task display time.');
  return value;
};
const taskVersion: Parse = value => {
  if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < 0) throw new Error('Invalid task version.');
  return value;
};
const flag: Parse = value => {
  if (typeof value !== 'boolean') throw new Error('Invalid task display flag.');
  return value;
};
const oneOf = (...choices: string[]): Parse => value => {
  if (typeof value !== 'string' || !choices.includes(value)) throw new Error('Invalid task display state.');
  return value;
};
const nullable = (parse: Parse): Parse => value => value === null ? null : parse(value);
const list = (parse: Parse, maximum: number): Parse => value => {
  if (!Array.isArray(value) || value.length > maximum) throw new Error('Too much task display data.');
  return value.map(parse);
};
const fields = (schema: Record<string, Parse>): Parse => value => {
  const source = object(value);
  return Object.fromEntries(Object.entries(schema).map(([key, parse]) => [key, parse(source[key])]));
};
const version: Parse = value => {
  if (value !== 1) throw new Error('Unsupported task display version.');
  return value;
};
const planStep = fields({ text: text(2000), state: oneOf('PENDING', 'IN_PROGRESS', 'COMPLETED') });
// How the Mac names a request it generated, such as a review or a conflict fix; null for the user's own words.
const requestLabel = fields({ action: text(100), topic: text(512) });
const originalRequest = fields({ turnID: id, text: text(16384), truncated: flag, label: nullable(requestLabel) });
const currentRequest = fields({ kind: oneOf('turn', 'steer'), text: text(16384), truncated: flag });
const currentSubagent = fields({ id, parentID: nullable(id), label: text(2000), state: oneOf('RUNNING', 'COMPLETED', 'FAILED', 'STOPPED', 'UNKNOWN'), observedAt: time });
const count: Parse = value => {
  if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < 0 || value > 2_147_483_647) throw new Error('Invalid task result count.');
  return value;
};
// A step's title only: what the agent read, searched, edited or ran, never its output or a diff.
const activityStep = fields({ kind: oneOf('read', 'list', 'search', 'edit', 'add', 'delete', 'rename', 'run', 'tool'), target: text(300),
  state: oneOf('running', 'done', 'failed'), at: time });
const currentTurn = fields({ turnID: id, state: oneOf('ACCEPTED', 'RUNNING'), createdAt: time, startedAt: nullable(time),
  elapsedMilliseconds: time, cancellationRequested: flag, request: nullable(currentRequest), plan: nullable(list(planStep, 32)), planTruncated: flag,
  subagents: nullable(list(currentSubagent, 32)), subagentsTruncated: flag, activity: list(activityStep, 8), activityCount: count });
const checks = fields({ passed: count, failed: count, total: count });
const lines = fields({ added: count, removed: count });
// What the phone's result card shows instead of the agent's text: the pull request, the turns, and a review's findings by severity.
const pullRequest = fields({ repository: text(256), number: count, title: text(512) });
const findings = fields({ total: count, critical: count, high: count, medium: count, low: count });
const nonEmpty = (maximum: number): Parse => value => {
  const result = text(maximum)(value) as string;
  if (!result) throw new Error('Invalid task display text.');
  return result;
};
// The Assistant's sentence on the turn and what to send next, as the phone shows them; a backend without them relays none.
const summary: Parse = value => value === undefined || value === null ? null : nonEmpty(512)(value);
const suggestions: Parse = value => {
  if (value === undefined) return [];
  const parsed = list(nonEmpty(256), 3)(value) as string[];
  if (new Set(parsed).size !== parsed.length) throw new Error('Invalid task display text.');
  return parsed;
};
const result = fields({ turnID: nullable(id), text: text(16384), readyForDelivery: nullable(flag), updatedAt: time, expiresAt: time, truncated: flag,
  checks: nullable(checks), lines: nullable(lines), commits: nullable(count), pullRequest: nullable(pullRequest), turns: count, findings: nullable(findings),
  summary, suggestions });
const queued = fields({ id, state: oneOf('QUEUED', 'STARTING', 'PAUSED', 'UNCERTAIN'), createdAt: time, updatedAt: time });
const subagent = fields({ id, label: text(2000), state: oneOf('COMPLETED', 'FAILED', 'STOPPED', 'UNKNOWN'), startedAt: nullable(time), endedAt: nullable(time) });
const scope = fields({ operation: oneOf('network-access', 'github-read'), hosts: list(text(253), 32), repository: nullable(text(65536)) });
const option = fields({ label: text(65536), description: text(65536) });
const question = fields({ id, text: text(65536), header: text(65536), multiSelect: flag, required: flag, options: list(option, 32) });
const decision = fields({ decisionID: id, taskID: id, turnID: id, kind: oneOf('approval', 'question'), title: text(65536), detail: text(65536),
  requestedPermissions: list(text(65536), 32), scope: nullable(scope), sandboxed: flag, command: nullable(text(65536)),
  availableDecisions: list(oneOf('allowOnce', 'deny'), 2), sourceDeadline: time, questions: list(question, 16) });
const prNumber: Parse = value => {
  if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < 1 || value > 2_147_483_647) throw new Error('Invalid pull request number.');
  return value;
};
// The pull requests the Mac's task panel switcher lists; a started task that has not opened one has no number or state.
const relatedPullRequest = fields({ relation: oneOf('THIS', 'STARTED_FROM_HERE', 'STARTED_THIS', 'MENTIONED', 'LINKED'), repository: text(1600),
  number: nullable(prNumber), title: text(2000), state: nullable(oneOf('open', 'closed', 'merged', 'unknown')), draft: flag,
  taskID: nullable(id), taskWorkspaceID: nullable(id), taskState: nullable(text(32)) });
const detail = fields({ version, generatedAt: time, workspaceID: id, taskID: id, title: text(2000), repository: text(1600), agent: text(64), state: oneOf('OPEN', 'COMPLETED', 'FAILED'),
  taskVersion, interactive: flag, followUpAvailability: oneOf('available', 'nonInteractive', 'terminal', 'running', 'queued', 'automation', 'worktreeBusy'),
  updatedAt: time, originalRequest: nullable(originalRequest), currentTurn: nullable(currentTurn), latestResult: nullable(result),
  queuedInputs: list(queued, 32), queueTruncated: flag, subagents: list(subagent, 32), subagentsTruncated: flag,
  decisions: list(decision, 16), decisionsUnavailable: flag, truncated: flag, relatedPullRequests: list(relatedPullRequest, 30) });

/** Reconstruct the public contract and reject incomplete or differently scoped authorization cards before cloud publication. */
export function parseTaskRead(value: unknown): unknown {
  const parsed = object(detail(value));
  const current = parsed.currentTurn === null ? null : object(parsed.currentTurn);
  if (current !== null && parsed.state !== 'OPEN') throw new Error('A finished task cannot have a current turn.');
  if (current?.planTruncated && (current.plan === null || !parsed.truncated)) throw new Error('Task plan omissions are not disclosed.');
  if (current?.subagentsTruncated && (current.subagents === null || !parsed.truncated)) throw new Error('Task subagent omissions are not disclosed.');
  if (current?.subagents != null) {
    const children = current.subagents as unknown[];
    if (new Set(children.map(item => object(item).id)).size !== children.length
      || children.some(item => object(item).id === object(item).parentID)) throw new Error('Invalid task subagent identity.');
  }
  if ((parsed.originalRequest !== null && object(parsed.originalRequest).truncated || current?.request != null && object(current.request).truncated)
    && !parsed.truncated) throw new Error('Task input shortening is not disclosed.');
  if (parsed.followUpAvailability === 'available' && (parsed.state !== 'OPEN' || parsed.interactive !== true || current !== null
    || (parsed.queuedInputs as unknown[]).length > 0 || parsed.queueTruncated)) throw new Error('Task cannot accept a follow-up.');
  const seen = new Set<string>();
  for (const entry of parsed.decisions as unknown[]) {
    const card = object(entry);
    if (card.taskID !== parsed.taskID || current === null || card.turnID !== current.turnID || (card.sourceDeadline as number) <= (parsed.generatedAt as number)
      || seen.has(card.decisionID as string)) throw new Error('Decision does not belong to the current task turn.');
    seen.add(card.decisionID as string);
    const questions = card.questions as unknown[];
    if ((card.kind === 'question') !== (questions.length > 0) || !(card.availableDecisions as unknown[]).includes('deny')) throw new Error('Incomplete task decision.');
    const questionIDs = questions.map(item => object(item).id);
    if (new Set(questionIDs).size !== questions.length) throw new Error('Duplicate task question.');
  }
  const evidence = parsed.latestResult === null ? null : object(parsed.latestResult).checks;
  if (evidence != null && object(evidence).passed as number + (object(evidence).failed as number) > (object(evidence).total as number)) throw new Error('Invalid task result checks.');
  const found = parsed.latestResult === null ? null : object(parsed.latestResult).findings;
  if (found != null) {
    const counts = object(found);
    if ((counts.critical as number) + (counts.high as number) + (counts.medium as number) + (counts.low as number) > (counts.total as number)) throw new Error('Invalid review findings.');
  }
  if (Buffer.byteLength(JSON.stringify(parsed)) > 128 * 1024) throw new Error('Task display exceeds its limit.');
  return parsed;
}

// The conversation's turns: each request, its step rows, the final message and the files changed, bounded as the phone shows them.
const stepKind = oneOf('run', 'edit', 'create', 'delete', 'rename', 'read', 'list', 'search', 'fetch', 'subagent', 'tool', 'retry');
const stepState = oneOf('running', 'done', 'failed', 'rejected', 'waiting');
const sequence: Parse = value => {
  if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < 1) throw new Error('Invalid task step.');
  return value;
};
const turnStep = fields({ id: sequence, kind: stepKind, tool: nullable(text(64)), target: text(300), state: stepState, at: time, durationMs: nullable(time),
  added: nullable(count), removed: nullable(count) });
const fileChange = fields({ path: text(1024), added: count, removed: count });
const turn = fields({ turnID: id, state: oneOf('running', 'completed', 'failed', 'stopped'), startedAt: time, endedAt: nullable(time),
  request: nullable(fields({ text: text(8192), label: nullable(requestLabel) })), steps: list(turnStep, 20), stepCount: count, answer: nullable(text(16384)),
  files: list(fileChange, 20), fileCount: count, truncated: flag, stoppedByYou: flag });
const turns = fields({ version, generatedAt: time, workspaceID: id, taskID: id, turns: list(turn, 5), earlier: flag, truncated: flag });

/** A page of a task's turns; counts never fall below what is shown. */
export function parseTaskTurns(value: unknown): unknown {
  const parsed = object(turns(value));
  for (const entry of parsed.turns as unknown[]) {
    const row = object(entry);
    if ((row.stepCount as number) < (row.steps as unknown[]).length || (row.fileCount as number) < (row.files as unknown[]).length) throw new Error('Invalid task turn counts.');
  }
  if (new Set((parsed.turns as unknown[]).map(entry => object(entry).turnID)).size !== (parsed.turns as unknown[]).length) throw new Error('Duplicate task turn.');
  return parsed;
}

const lineNumber: Parse = value => {
  if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < 0 || value > 10_000_000) throw new Error('Invalid line number.');
  return value;
};
const detailLine = fields({ kind: oneOf('out', 'err', 'add', 'del', 'ctx', 'hunk'), number: nullable(lineNumber), text: text(800) });
const stepDetail = fields({ version, generatedAt: time, workspaceID: id, taskID: id, turnID: id, step: sequence, kind: stepKind, state: stepState, head: text(4096),
  lines: list(detailLine, 40), numbered: flag, earlier: count, later: count, exitCode: nullable(value => {
    if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < -2_147_483_648 || value > 2_147_483_647) throw new Error('Invalid exit code.');
    return value;
  }), durationMs: nullable(time), added: nullable(count), removed: nullable(count), deniedAt: nullable(time), rows: list(turnStep, 20), rowCount: count,
  attempt: nullable(count), attempts: nullable(count), nextAt: nullable(time) });

/** One step's details, fetched when the phone opens its row; a subagent's row count never falls below its rows. */
export function parseTaskStep(value: unknown): unknown {
  const parsed = object(stepDetail(value));
  if ((parsed.rowCount as number) < (parsed.rows as unknown[]).length) throw new Error('Invalid subagent step count.');
  return parsed;
}
