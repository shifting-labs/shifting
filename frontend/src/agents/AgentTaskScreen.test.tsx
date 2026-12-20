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

import { readFileSync } from 'node:fs';
import type { ComponentProps } from 'react';
import { resolve } from 'node:path';
import { renderToStaticMarkup } from 'react-dom/server';
import { describe, expect, it } from 'vitest';
import { AgentTaskList, creationBlocker } from './AgentTasksView';
import { cherryPickItem, ciFixItem, reviewItem } from './taskList';
import { CI_RUN } from './fixtures/ciAutofix';
import { runningReviewFixture } from '../pulls/agent-review/fixtures/review';
import type { TaskDiscussions } from './discussions/useTaskDiscussions';
import type { LocalReviewThreadDto } from '../pulls/local-review/types';
import { providerStatusFromUnavailable } from './AgentTaskScreen';
import { PlanSteps, type AttachmentPreview } from './AgentConversation';
import fixture from './fixtures/agent-events-v2.json';
import { parseAgentEventSequence, type AgentEventEnvelope } from './events';
import { initialAgentTaskState, type AgentTaskState } from './model';
import { samePullRequest, taskPullRequest, type TaskPullRequestChanges } from './TaskPullRequestPanel';
import { displayModelName } from '../settings/model';
import { projectTranscript, turnKey } from './transcript';
import { pr, prDetail } from '../pulls/fixtures/pullRequest';
import { lifecycle } from '../commits/fixtures/lifecycle';
import { EMPTY_TIMELINE_PAYLOAD } from '../pulls/model';
import { agentTurn as turn, previewTask } from './fixtures/previewBridge';
import { renderTaskBody, type TaskBodyProps, type TaskBodyState } from './fixtures/taskBody';
import { NO_AGENT_CAPABILITIES } from './capabilities';
import type {
  AgentCapabilitiesDto,
  PullRequestDetailDto,
  AgentProviderReadiness,
  AgentProviderStatus,
  AgentProviderUnavailableDto,
  AgentTaskDto,
  AgentTurnDto,
  CherryPickExecution,
  ModelOptionDto,
  ModelSettingsDto,
  PullRequestDto,
} from '../types';

const events = parseAgentEventSequence(fixture.events);

const CAPABILITIES: AgentCapabilitiesDto = {
  ...NO_AGENT_CAPABILITIES,
  structuredPlans: true,
  nestedAgentActivity: true,
  steering: true,
  attachmentMediaTypes: ['image/png', 'image/jpeg', 'image/gif'],
};

function providerStatus(readiness: AgentProviderReadiness, extra: Partial<AgentProviderStatus> = {}): AgentProviderStatus {
  return {
    laneId: 'claude',
    readiness,
    version: '2.1.259',
    diagnostic: 'provider readiness diagnostic',
    capabilities: CAPABILITIES,
    signInCommand: readiness === 'AUTHENTICATION_REQUIRED' ? 'CLAUDE_CONFIG_DIR="/provider-home" claude auth login' : null,
    ...extra,
  };
}

/** A catalog shaped like a probed, ready Codex lane. */
function readyCatalog(models: ModelOptionDto[]): ModelSettingsDto {
  return {
    agents: [
      { type: 'DEVELOPMENT', explicit: true, configId: 'codex', label: 'Codex', model: models[0]?.id ?? '', modelLabel: 'Model', effort: 'high' },
      { type: 'REVIEW', explicit: false, configId: 'codex', label: 'Codex', model: models[0]?.id ?? '', modelLabel: 'Model', effort: 'high' },
    ],
    providers: [{
      id: 'codex',
      label: 'Codex',
      readiness: 'READY',
      version: '0.152.1',
      diagnostic: '',
      models,
      selectedModel: models[0]?.id ?? '',
      selectedEffort: 'high',
      capabilities: CAPABILITIES,
    }],
    apiKeys: [],
    keyProviders: [],
  };
}

const MODELS: ModelOptionDto[] = [
  { id: 'gpt-5.6-codex', name: '5.6 Terra', description: 'Balanced', efforts: ['medium', 'high'], defaultEffort: 'high', inputModalities: ['text', 'image'] },
  { id: 'text-only', name: 'Text only', description: '', efforts: ['high'], defaultEffort: 'high', inputModalities: ['text'] },
];

/** Everything the list needs beyond its rows, so each test states only what it varies. */
const listProps = {
  laneId: 'codex',
  providers: readyCatalog(MODELS).providers,
  models: MODELS,
  selection: { model: 'gpt-5.6-codex', effort: 'high' as string | null },
  draft: 'Fix the flaky preview test',
  blocker: null as string | null,
  onDraftChange: () => {},
  onSelectModel: () => {},
  onSelectProvider: () => {},
  onCreate: () => {},
  onOpenTask: () => {},
  onOpenSettings: () => {},
};

function renderList(tasks: AgentTaskDto[], props: Partial<ComponentProps<typeof AgentTaskList>> = {}): string {
  return renderToStaticMarkup(<AgentTaskList {...listProps} tasks={tasks} loading={false} error={null} {...props} />);
}

function task(id: string, state: string, title: string): AgentTaskDto {
  return { ...previewTask('workspace-1', id), state, title };
}


/** Explicit open choices for tests inspecting a finished turn's log. */
function allTurnsOpen(state: Partial<AgentTaskState>): Record<string, boolean> {
  return Object.fromEntries(projectTranscript(state.events ?? []).map((turn) => [turnKey(turn.turnId), true]));
}

function body(
  state: Partial<TaskBodyState>,
  activityChoice: Record<string, boolean> = {},
  turnChoice: Record<string, boolean> = allTurnsOpen(state),
  previews: Record<string, AttachmentPreview> = {},
): string {
  return renderBody({ capabilities: CAPABILITIES, ...state }, { activityChoice, turnChoice, previews });
}

function renderBody(state: Partial<TaskBodyState>, props: TaskBodyProps = {}): string {
  return renderTaskBody(state, { models: MODELS, ...props });
}

const css = readFileSync(resolve(process.cwd(), 'src/css/agents.css'), 'utf8');

/** The declarations of one exact selector, as `property: value` strings. */
function declarations(selector: string): string[] {
  const start = css.indexOf(`${selector} {`);
  expect(start, `${selector} is missing from agents.css`).toBeGreaterThan(-1);
  return css.slice(css.indexOf('{', start) + 1, css.indexOf('}', start))
    .split(';')
    .map(declaration => declaration.replace(/\/\*[^]*?\*\//g, '').trim())
    .filter(declaration => declaration !== '');
}

describe('issue development conversation', () => {
  const opening = events[0];
  if (opening.type !== 'user_message') throw new Error('Fixture must start with a user message');
  const rawPrompt = 'INTERNAL GENERATED PROVIDER PROMPT';
  const message = { ...opening, payload: { ...opening.payload, text: rawPrompt } };
  const source = {
    host: 'github.com', issueId: 23, number: 7, repo: 'upstream/app', url: 'https://github.com/upstream/app/issues/7',
    title: 'Fix upload timeout', body: '## Expected behavior\n\nPreserve the upload API.', updatedAt: '2026-09-17T00:00:00Z',
    initialTurnId: opening.turnId, instructions: 'Keep the **public API** stable.',
  };

  it.each([source.instructions, ''])('shows a compact source request over its prompt without the source instructions (%s)', instructions => {
    const markup = body({ task: { ...task('t-1', 'OPEN', 'Issue development'), issueSource: { ...source, instructions } },
      connection: 'open', events: [message] });
    expect(markup).toContain('Start development');
    expect(markup).toContain('aria-label="Start development: upstream/app#7"');
    expect(markup).toContain('Fix upload timeout');
    expect(markup.match(new RegExp(rawPrompt, 'g'))).toEqual([rawPrompt]);
    expect(markup).toContain(`<pre>${rawPrompt}</pre>`);
    expect(markup).toContain('flow.png');
    expect(markup.indexOf('agt-issue-attachment')).toBeGreaterThan(markup.indexOf('agt-transcript'));
    expect(markup.indexOf('agt-issue-attachment')).toBeLessThan(markup.indexOf('agt-compose-dock is-task'));
    expect(markup).not.toContain('public API');
  });

  it('uses the same compact request and composer attachment for Jira while preserving later input', () => {
    const jiraSource = { connectionId: 'connection', cloudId: 'site', issueId: '1007', key: 'ENG-1007',
      title: 'Fix upload timeout', body: 'Keep the public API stable.', url: 'https://example.atlassian.net/browse/ENG-1007',
      updatedAt: source.updatedAt, initialTurnId: opening.turnId, instructions: 'Internal source instructions' };
    const jiraTask = { ...task('t-1', 'OPEN', 'Jira development'), jiraSource };
    const markup = body({ task: jiraTask, connection: 'open', events: [message] });
    expect(markup).toContain('Start development');
    expect(markup).toContain('aria-label="Start development: ENG-1007"');
    expect(markup).toContain('flow.png');
    expect(markup).toContain(`<pre>${rawPrompt}</pre>`);
    expect(markup).not.toContain('Internal source instructions');
    expect(markup.indexOf('agt-issue-attachment')).toBeGreaterThan(markup.indexOf('agt-transcript'));
    expect(markup.indexOf('agt-issue-attachment')).toBeLessThan(markup.indexOf('agt-compose-dock is-task'));
    expect(body({ task: { ...jiraTask, jiraSource: { ...jiraSource, initialTurnId: 'other-turn' } }, connection: 'open', events: [message] })).toContain(rawPrompt);
  });

  it('recognizes an old source response only from the confirmed first root turn', () => {
    const legacyTask: AgentTaskDto = { ...task('t-1', 'OPEN', 'Legacy issue development'), issueSource: { ...source, initialTurnId: null, instructions: '' } };
    const later = { ...message, eventId: 'later-request', sequence: message.sequence + 1, turnId: 'later-turn',
      payload: { ...message.payload, text: 'Keep this follow-up visible.' } };
    const firstPage: AgentTaskState['historyPages'][number] = { events: [message, later], firstSequence: message.sequence, lastSequence: later.sequence, beforeCursor: null, afterCursor: null, latestSequence: later.sequence };
    const markup = body({ task: legacyTask, connection: 'open', events: firstPage.events, historyPages: [firstPage] });
    expect(markup.match(/class="agt-instruction"/g)).toHaveLength(1);
    expect(markup).toContain(`<pre>${rawPrompt}</pre>`);
    expect(markup).toContain('Keep this follow-up visible.');

    const partialPage = { ...firstPage, events: [later], beforeCursor: 'earlier-history' };
    const partial = body({ task: legacyTask, connection: 'open', events: partialPage.events, historyPages: [partialPage] });
    expect(partial).not.toContain('class="agt-instruction"');
    expect(partial).toContain('Keep this follow-up visible.');
  });

  it('keeps ordinary input and other turns unchanged instead of guessing which text was generated', () => {
    expect(body({ task: task('t-1', 'OPEN', 'Normal task'), connection: 'open', events: [message] })).toContain(rawPrompt);
    const markup = body({ task: { ...task('t-1', 'OPEN', 'Other turn'), issueSource: { ...source, initialTurnId: 'different-turn' } },
      connection: 'open', events: [message] });
    expect(markup).toContain(rawPrompt);
    expect(markup).not.toContain('Start development');
  });
});

describe('agent task layout', () => {
  it('offers scrollable history without newer-activity navigation buttons', () => {
    const markup = body({
      task: task('t-1', 'OPEN', 'x'),
      connection: 'open',
      historyPages: [{ events: [], firstSequence: null, lastSequence: null, beforeCursor: 'older', afterCursor: 'newer', latestSequence: 10 }],
    });
    expect(markup).not.toContain('Scroll up');
    expect(markup).not.toContain('Loading earlier activity');
    expect(markup).toContain('aria-label="Task transcript" tabindex="0"');
    expect(markup).not.toContain('Load newer activity');
    expect(markup).not.toContain('Jump to latest');
  });

  it('puts what acts on a new task\'s message in its box, and where the task runs under it', () => {
    const markup = renderList([]);
    expect(markup).toContain('class="agt-compose is-fat is-new-task"');
    const box = markup.slice(markup.indexOf('class="agt-compose__box"'), markup.indexOf('class="agt-compose__under"'));
    const under = markup.slice(markup.indexOf('class="agt-compose__under"'));
    expect(box).toContain('aria-label="Attach an image"');
    expect(box).toContain('Add /contribute to the composer');
    expect(box).toContain('class="agt-send"');
    expect(box).not.toContain('agt-picker__chip');
    expect(under).toContain('aria-label="Provider: ');
    expect(under).toContain('agt-picker__chip');
    expect(markup).not.toContain('Branch the task starts from');
    expect(markup).toContain('placeholder="Describe a task…"');
  });

  it('puts a task\'s buttons under its one line of words, with only the + in it', () => {
    const markup = body({ connection: 'open' });
    expect(markup).toContain('class="agt-compose is-thin"');
    const box = markup.slice(markup.indexOf('class="agt-compose__box"'), markup.indexOf('class="agt-compose__row"'));
    expect(box).toContain('<textarea');
    expect(box.match(/<button/g)).toHaveLength(1);
    expect(box.indexOf('aria-label="Attach an image"')).toBeLessThan(box.indexOf('<textarea'));
    // What the agent runs on stands at the row's right end.
    const row = markup.slice(markup.indexOf('class="agt-compose__row"'));
    expect(row.indexOf('aria-label="Send message"')).toBeLessThan(row.indexOf('class="agt-compose__end"'));
    expect(row.indexOf('class="agt-compose__end"')).toBeLessThan(row.indexOf('agt-picker__chip'));
  });

  it('reads a held checkout as loading, not recovery, until the history has arrived', () => {
    const held = {
      ...task('t-1', 'OPEN', 'x'),
      mutationClaim: { kind: 'TURN', ownerId: 'turn-1', acquiredAt: '2026-08-20T10:00:00Z' },
    };
    const connecting = body({ task: held, connection: 'connecting' });
    expect(connecting).toContain('>Connecting<');
    expect(connecting).toContain('Connecting — loading task history…');
    expect(connecting).not.toContain('Could not verify shutdown');
    // Once the history is in and shows no live turn, the claim really does mean recovery.
    expect(body({ task: held, connection: 'open' })).toContain('Could not verify shutdown');
  });

  it('says a task that could not be opened cannot open, rather than Connecting forever', () => {
    const missing = body({ task: null, connection: 'failed', notice: 'agent task not found: t-9' });
    expect(missing).toContain('>Couldn’t open<');
    expect(missing).toContain('agent task not found: t-9');
    expect(missing).not.toContain('Connecting');
  });

  it('settles the final displayed turn when a terminal task lacks its old turn-end event', () => {
    const completed = {
      ...task('t-1', 'COMPLETED', 'Finished work'),
      terminalAt: '2026-08-20T10:00:12Z',
    };
    const withoutTurnEnd = events.filter((event) => event.type !== 'lifecycle' || event.payload.phase !== 'TURN_COMPLETED');
    const markup = body({ task: completed, events: withoutTurnEnd, connection: 'open' }, {}, {});

    expect(markup).toContain('Turn 1 · Worked for 11s');
    expect(markup).not.toContain('Working for');
    expect(markup).not.toContain('agt-meta');
  });

  it('positions the composer picker by surface, and names models the short way', () => {
    expect(declarations('.agt-picker__card')).toContain('bottom: calc(100% + var(--space-2))');
    expect(declarations('.agt-picker__card')).toContain('border-radius: var(--radius-xl)');
    // Every page docks its composer at the bottom, so the pickers open upward everywhere.
    expect(declarations('.agt-dock')).toEqual(expect.arrayContaining(['position: sticky', 'bottom: 0']));
    expect(displayModelName('GPT-5.6-Sol')).toBe('5.6 Sol');
    expect(displayModelName('GPT-5.3-Codex-Spark')).toBe('5.3 Codex Spark');
    expect(displayModelName('Claude Opus 4.1')).toBe('Claude Opus 4.1');
    const codex = { ...task('t-1', 'OPEN', 'x'), defaults: { model: 'gpt-5.6-sol', effort: 'low', permissionPolicy: 'AUTO' } };
    const models: ModelOptionDto[] = [{ id: 'gpt-5.6-sol', name: 'GPT-5.6-Sol', description: 'Reliable.', efforts: ['low'], defaultEffort: 'low', inputModalities: ['text'] }];
    const markup = renderBody({ task: codex, connection: 'open' }, { models });
    expect(markup).toContain('5.6 Sol');
    expect(markup).not.toContain('GPT-5.6-Sol');
  });
});

describe('agent task list', () => {
  it('separates open from finished and names a reserved checkout', () => {
    const reserved = {
      ...task('t-3', 'OPEN', 'Stuck work'),
      mutationClaim: { kind: 'RECOVERY', ownerId: 'launch-1', acquiredAt: '2026-08-20T10:00:00Z' },
    };
    const markup = renderList([task('t-1', 'OPEN', 'Rename the widget'), task('t-2', 'COMPLETED', 'Old work'), reserved]);

    // Asserting the separator too: a JSX text node does not interpret \\u escapes, so a
    // hand-written one renders literally and only an exact match catches it.
    // The design labels the section and lists the rows; it counts nothing.
    expect(markup).not.toContain('finished');
    expect(markup).toContain('Rename the widget');
    expect(markup).toContain('Describe a task');
    // Wire enums never reach the user; a checkout that could not be shown stopped waits on them.
    expect(markup).toContain('>Idle<');
    expect(markup).toContain('>Completed<');
    expect(markup).toContain('>Needs you<');
    expect(markup).not.toContain('OPEN');
    // The list reads live data now; nothing may call it fixture data.
    expect(markup).not.toContain('Fixture data');
  });

  it('offers the ready provider and catalog model as real controls', () => {
    const markup = renderList([]);

    // Creation selects a real ready lane.
    expect(markup).toContain('Codex');
    expect(markup).toMatch(/<button[^>]*class="agt-compose__chip"[^>]*aria-label="Provider: Codex"/);
    expect(markup).toContain('5.6 Terra');
    expect(markup).toContain('High');
    // The one real choice, the model, is live.
    expect(markup).not.toMatch(/class="agt-picker__chip"[^>]*disabled/);
    expect(markup).not.toMatch(/class="agt-send is-label"[^>]*disabled/);
  });

  it('refuses to offer creation when the provider has no model to run', () => {
    // The backend rejects a blank model, so an empty catalog must block the button, not the POST.
    const markup = renderList([], { models: [], selection: null, blocker: creationBlocker(readyCatalog([]), 'codex', null) });

    expect(markup).toMatch(/<button[^>]*class="agt-send"[^>]*disabled/);
    expect(markup).toContain('No Codex model is available yet');
    // The catalog is only fetched by a readiness check, so the copy must send them there.
    expect(markup).toContain('Workspace settings');
    expect(markup).toContain('also fetches its models');
    expect(markup).toContain('Open workspace settings');
  });

  it('offers provider choice without putting authentication commands in the composer', () => {
    const catalog: ModelSettingsDto = {
      ...readyCatalog(MODELS),
      providers: [{ ...readyCatalog(MODELS).providers[0], readiness: 'AUTHENTICATION_REQUIRED' }],
    };

    const blocker = creationBlocker(catalog, 'codex', { model: 'gpt-5.6-codex', effort: 'high' });

    expect(blocker).toContain('Choose an available provider');
    expect(blocker).not.toContain('Sign in');
    expect(blocker).not.toContain('codex login');
    const ownHome: ModelSettingsDto = {
      ...catalog,
      providers: [{ ...catalog.providers[0], signInCommand: 'CODEX_HOME="/x/codex-home" codex login' }],
    };
    expect(creationBlocker(ownHome, 'codex', { model: 'gpt-5.6-codex', effort: 'high' }))
      .toEqual(blocker);

    // Detailed diagnostics belong to provider settings.
    const unavailable: ModelSettingsDto = {
      ...catalog,
      providers: [{
        ...catalog.providers[0],
        readiness: 'TEMPORARILY_UNAVAILABLE',
        diagnostic: 'exec-policy rules at ~/.codex/rules would be inherited',
      }],
    };
    expect(creationBlocker(unavailable, 'codex', { model: 'gpt-5.6-codex', effort: 'high' }))
      .toEqual(blocker);
    // A catalog that has not arrived yet is loading, not an unchecked provider.
    expect(creationBlocker(null, 'codex', null)).toBeNull();
    expect(creationBlocker(readyCatalog(MODELS), 'codex', { model: 'gpt-5.6-codex', effort: 'high' })).toBeNull();
  });

  it('uses a saved-key remedy when a DeepSeek key is invalid or removed', () => {
    const laneId = 'deepseek-key-123';
    const catalog: ModelSettingsDto = {
      ...readyCatalog(MODELS),
      providers: [{ ...readyCatalog(MODELS).providers[0], id: laneId, label: 'DeepSeek · personal', readiness: 'AUTHENTICATION_REQUIRED',
        diagnostic: 'DeepSeek rejected this API key' }],
    };
    const blocked = creationBlocker(catalog, laneId, { model: 'deepseek-flash', effort: null });
    expect(blocked).toContain('Choose an available provider');
    expect(blocked).not.toContain('DeepSeek rejected this API key');
    expect(blocked).not.toContain('codex login');
    expect(creationBlocker({ ...catalog, providers: [] }, laneId, null)).toContain('DeepSeek key removed');
  });

  it('shows loading, empty and error states rather than an unexplained blank list', () => {
    expect(renderList([], { loading: true }))
      .toContain('Loading agent tasks\u2026');
    expect(renderList([]))
      .toContain('No tasks yet.');
    // A live list must not promise fixture behaviour.
    expect(renderList([]))
      .not.toContain('never runs an agent');
    expect(renderList([], { error: 'backend refused' }))
      .toContain('backend refused');
  });
});

/** A pull request whose diff already carries one review thread, for the panel's Changes tab. */
function reviewedDetail(): PullRequestDetailDto {
  return prDetail({
    id: 482,
    repo: 'shifting/shifting',
    number: 482,
    title: 'Fix preview output limit',
    htmlUrl: 'https://github.com/shifting/shifting/pull/482',
    author: 'alice',
    createdAt: '2026-08-20T10:00:00Z',
    updatedAt: '2026-08-20T10:00:00Z',
    headRef: 'fix-preview-output-limit',
    recentActivity: [{
      actor: 'bob',
      eventType: 'review_thread',
      timestamp: '2026-08-20T10:30:00Z',
      body: null,
      remoteId: 9,
      payload: { ...EMPTY_TIMELINE_PAYLOAD, path: 'src/Example.java', line: 2, side: 'RIGHT' },
    }],
  });
}

function pullRequest(number: number, title: string, state = 'open', draft = false): PullRequestDto {
  return pr({
    id: number,
    repo: 'shifting/shifting',
    number,
    title,
    author: 'alice',
    htmlUrl: `https://github.com/shifting/shifting/pull/${number}`,
    createdAt: '2026-08-20T10:00:00Z',
    updatedAt: '2026-08-20T10:00:00Z',
    draft,
    ciStatus: null,
    additions: 0,
    state,
    mergeable: null,
    mergeableState: null,
    headRef: 'shifting/task/t-1',
  });
}

describe('one arrow', () => {
  it('draws folds, rows and menu carets with the same chevron, turned when open', () => {
    const state = { task: task('t-1', 'OPEN', 'x'), events, connection: 'open' as const };
    const folded = body(state);
    // The activity fold and the turn head carry the arrow pointing right until opened.
    expect(folded).toMatch(/class="agt-act__fold"[^>]*>\s*<svg[^>]*class="[^"]*chev"/);
    const opened = body(state, Object.fromEntries(projectTranscript(events).flatMap((turn) => turn.blocks)
      .filter((block) => block.kind === 'activity').map((block) => [block.id, true])));
    expect(opened).toMatch(/class="agt-act__fold"[^>]*>\s*<svg[^>]*class="[^"]*chev is-open"/);
    // Menu carets are the same arrow, already turned down; nothing draws a text glyph.
    expect(folded).toContain('<button type="button" class="agt-compose__chip agt-picker__chip"');
    expect(folded).toMatch(/agt-picker__chip[^>]*>[^]*?<svg[^>]*class="[^"]*chev is-open"/);
    expect(folded).not.toMatch(/[›⌄]/);
    expect(renderList([task('t-1', 'OPEN', 'x')]))
      .not.toMatch(/[›⌄]/);
  });
});

describe('agent prose', () => {
  it('renders an answer as the Markdown the agent wrote it in', () => {
    const answered = events.map((event) => (event.type === 'assistant_message' && event.payload.messageKind === 'ANSWER' && event.payload.phase === 'FINAL'
      ? { ...event, payload: { ...event.payload, text: 'The project has **109 Maven modules** in [pom.xml](/w/pom.xml:30).\n\n- 3 client\n- 8 core' } }
      : event));
    const markup = body({ task: task('t-1', 'OPEN', 'x'), events: answered, connection: 'open' });
    expect(markup).toContain('<strong>109 Maven modules</strong>');
    expect(markup).toContain('<code title="/w/pom.xml:30">pom.xml</code>');
    expect(markup).toContain('<ul><li>3 client</li><li>8 core</li></ul>');
    expect(markup).not.toContain('**109');
  });
});

describe('truthful task controls', () => {
  it('shows no permission chip in either composer', () => {
    const list = renderList([]);
    const drafting = body({ task: task('t-1', 'OPEN', 'x'), turn: turn('RUNNING'), connection: 'open', composer: 'x' });
    expect(list).toContain('aria-label="Provider: Codex"');
    expect(list).not.toContain('>Auto<');
    expect(drafting).toContain('aria-label="Message the agent"');
    expect(drafting).not.toContain('>Auto<');
  });
});

describe('agent task side panel', () => {
  const state = {
    ...initialAgentTaskState(),
    task: task('t-1', 'OPEN', 'x'),
    connection: 'open' as const,
    capabilities: CAPABILITIES,
  };

  it('offers Tears of time for any task with a worktree, before or after a pull request exists', () => {
    const render = (extra: Partial<AgentTaskDto>, pulls: PullRequestDto[] = []) => renderBody({
      ...state, task: { ...state.task, interactive: true, checkoutRemovedAt: null, ...extra },
    }, {
      panelOpen: true, panelTab: 'review',
      pullRequests: pulls,
    });
    expect(render({})).toMatch(/aria-selected="false" aria-label="Code" aria-disabled="false"/);
    expect(render({}, [pullRequest(482, 'Fix preview output limit')])).toContain('title="Explore code in Tears of time"');
    expect(render({ checkoutRemovedAt: '2026-08-21T10:00:00Z' })).toMatch(/aria-label="Code" aria-disabled="true" title="The task’s worktree is unavailable"/);
    expect(render({ interactive: false })).toContain('title="Explore code in Tears of time"');
  });

  it('lists the task’s private comments under the review on its Summary, with a question once asked on a summary card', () => {
    const pull = pullRequest(482, 'Fix preview output limit');
    const thread = (id: string, headSha: string): LocalReviewThreadDto => ({ id, taskId: 't-1', taskVersion: 1, laneId: 'codex', workspaceId: 'w', repo: pull.repo, number: pull.number,
      path: 'src/Main.java', side: 'RIGHT' as const, startLine: null, line: 3, baseSha: null, headSha, code: 'x', resolved: false, version: 1,
      createdAt: `2026-10-0${id}T00:00:00Z`, updatedAt: '2026-10-09T00:00:00Z', messages: [] });
    // A released version let the user ask about a card of the agent's own summary; such a question belongs to no pull request.
    const asked: LocalReviewThreadDto = { ...thread('4', '2'.repeat(40)), repo: '', number: 0, path: '', line: 0, code: '',
      learningAnchor: { turnId: 'turn-1', cardId: 'purpose', title: 'Change intention', body: 'Keep the preview within its limit.' } };
    const localReview = { threads: [thread('1', '1'.repeat(40)), thread('2', '1'.repeat(40)), thread('3', '2'.repeat(40)), asked],
      onReply: async () => {}, onResolve: async () => {}, onRetry: async () => {} };
    const markup = renderBody({ ...state, task: { ...state.task, interactive: true } }, {
      panelOpen: true, panelTab: 'review',
      pullRequests: [pull], localReview,
    });
    expect(markup).toContain('<span class="sm-label">Local review comments</span><span class="sm-dim sm-small">4 private</span>');
    expect(markup.match(/data-local-review-thread="/g)).toHaveLength(4);
    expect(markup).toContain('Keep the preview within its limit.');
    expect(markup).not.toContain('<h2>Findings</h2>');
    expect(markup).not.toContain('aria-label="What changed"');
  });

  it('keeps an opened Discussions tab beside PR and WorkBench, with or without a pull request', () => {
    const discussions: TaskDiscussions = {
      discussions: [],
      commentThreads: [],
      busy: false,
      error: null,
      disabledReason: null,
      refresh: async () => undefined,
      open: () => Promise.reject(new Error('This test never opens a discussion')),
      ask: async () => undefined,
      resolve: async () => undefined,
      retry: async () => undefined,
      askComment: () => Promise.reject(new Error('This test never asks about a comment')),
      draftReply: () => Promise.reject(new Error('This test never drafts a reply')),
    };
    // The panel header is replaced when a task has a pull request, so a tab registered in that
    // header's own list would vanish here. This asserts it lives in the shared top-level slot instead.
    const destinations = (markup: string) => markup.match(/aria-label="Side panel">([^]*?)<\/div>/)?.[1] ?? '';
    const withPullRequest = renderBody(state, {
      panelOpen: true, panelTab: 'review', discussions, utilityTabs: ['discussions'],
      pullRequests: [pullRequest(482, 'Fix preview output limit')],
    });
    expect(destinations(withPullRequest)).toContain('aria-selected="false" aria-label="Discussions"');
    expect(destinations(withPullRequest)).toContain('aria-label="Close Discussions"');

    const withoutPullRequest = renderBody(state, { panelOpen: true, panelTab: 'review', discussions, utilityTabs: ['discussions'], pullRequests: [] });
    expect(destinations(withoutPullRequest)).toContain('aria-selected="false" aria-label="Discussions"');

    // Until the conversation opens it there is no tab, and no hook means none can be opened.
    expect(renderBody(state, { panelOpen: true, discussions, pullRequests: [] }))
      .not.toContain('Discussions');
    expect(renderBody(state, { panelOpen: true, utilityTabs: ['discussions'], pullRequests: [] }))
      .not.toContain('Discussions');
  });

  it('switches the panel from the top bar and keeps the PR view its own row', () => {
    const markup = renderBody(state, {
      panelOpen: true,
      pullRequests: [{ ...pullRequest(482, 'Fix preview output limit'), additions: 12, deletions: 3 }],
      onOpenPullRequest: () => {},
    });
    expect(markup).toContain('aria-label="Hide side panel"');
    // Four labeled views; WorkBench and Developer are gone from the task screen.
    expect(markup).toContain('aria-selected="true" aria-label="Pull request #482"');
    for (const view of ['Changes', 'Summary', 'Code']) expect(markup).toContain(`aria-selected="false" aria-label="${view}"`);
    expect(markup).not.toContain('WorkBench');
    expect(markup).not.toContain('Developer');
    expect(markup).not.toContain('Files changed');
    expect(markup).not.toContain('Subagents');
    // The PR view's own row names the PR and keeps Refresh and Open larger.
    expect(markup).toContain('<span class="tb-pr is-open" title="Fix preview output limit">');
    expect(markup).toContain('aria-label="Open the pull request larger"');
    expect(markup).toContain('aria-label="Refresh pull request"');
    expect(markup).not.toContain('Agent review');
    expect(markup).toContain('title="Drag to resize the panel"');
    expect(markup).toContain('style="width:960px"');
    expect(markup).toContain('class="pull-detail__body"');
    // The tabs stay pinned while only the panel body scrolls, as in the approved design.
    expect(declarations('.agt-panel')).toContain('display: flex');
    expect(declarations('.agt-panel')).toContain('flex-direction: column');
    expect(declarations('.agt-panel__scroll')).toContain('overflow-y: auto');
    // The diff fills the frame instead of nesting inside a second scroller with its own padding.
    expect(declarations('.agt-panel__flush')).toContain('min-height: 0');
    const column = markup.match(/<section class="agt-task-column"[^>]*>([^]*?)<\/section>/)?.[1];
    expect(column).toContain('class="agt-screen-head is-topbar"');
    // The open panel's half of the bar holds the toggle; the task's half shows it only while the panel is hidden.
    expect(column).not.toContain('aria-label="Show or hide the side panel"');
    expect(renderBody(state, { panelOpen: false })).toContain('aria-label="Show or hide the side panel"');
    expect(column).not.toContain('class="agt-panel"');
    expect(declarations('.agt-task-column')).toContain('min-width: 0');
  });

  it('opens the task pull request from one chip above the composer', () => {
    const draft = [pullRequest(42, 'Clean up sample code', 'open', true)];
    const chip = (extra: object = {}) => renderBody(state, { pullRequests: draft, ...extra });
    // Both task composers show the state mark and number, with the title only on hover.
    const closed = chip();
    expect(closed).toMatch(/<button type="button" class="agt-pr-chip" aria-pressed="false" title="#42 Clean up sample code">/);
    expect(closed).toContain('agt-pr-icon is-draft');
    expect(closed).toContain('class="agt-pr-chip__number">#42<');
    expect(closed).toMatch(/class="agt-pr-chip__number">#42<\/span><\/button>/);
    expect(closed.indexOf('agt-pr-chip')).toBeLessThan(closed.indexOf('agt-compose__input'));
    expect(closed).not.toContain('Last checked');
    // It reads as pressed only where clicking it folds the panel away again.
    expect(chip({ panelOpen: true })).toContain('class="agt-pr-chip" aria-pressed="true"');
    expect(chip({ panelOpen: true, panelTab: 'changes' })).toContain('class="agt-pr-chip" aria-pressed="false"');
    // A branch without a pull request has nothing to open.
    expect(renderBody(state)).not.toContain('agt-pr-chip');
    // The tag keeps its own width and ring; the dock's flex column would otherwise stretch it.
    expect(declarations('.agt-pr-chip')).toContain('align-self: flex-start');
    expect(declarations('.agt-pr-chip')).toContain('border-radius: var(--radius-sm)');
    expect(declarations('.agt-pr-chip:focus-visible')).toContain('outline: 2px solid var(--ring)');
  });

  it('draws no frame on a review card a link jumped to', () => {
    // The group's last selector carries the declarations for all three.
    expect(declarations('[data-finding-id]:focus')).toEqual(['outline: none']);
    expect(css).toContain('[data-review-card]:focus,\n[data-local-review-thread]:focus,\n[data-finding-id]:focus {');
  });

  it('keeps the subagent list unchanged under its own tab', () => {
    const markup = renderBody(state, { panelOpen: true, panelTab: 'agents', utilityTabs: ['agents'], pullRequests: [] });
    expect(markup).toContain('aria-label="Subagents"');
    expect(markup).toContain('aria-selected="true" aria-label="Subagents"');
    expect(markup).toContain('aria-label="Close Subagents"');
    // Subagents is a view of its own, so the four panel views step back.
    expect(markup).toContain('aria-selected="false" aria-label="Changes"');
    expect(markup).toContain('No active subagents');
    // The PR view has no number until a pull request exists.
    expect(markup).toContain('aria-selected="false" aria-label="Pull request"');
    expect(markup).not.toContain('No pull requests from this task yet');
  });

  it('keeps a background pull-request failure out of the transcript and subagents', () => {
    const pullRequestError = 'Could not refresh the branch pull request.';
    for (const panel of [{ panelOpen: false }, { panelOpen: true, panelTab: 'agents' as const }]) {
      const markup = renderBody(state, { pullRequestError, ...panel });
      expect(markup).not.toContain(pullRequestError);
      expect(markup).not.toContain('class="agt-notice"');
    }
  });

  it.each(['pr', 'files'] as const)('retains the cached pull request and task error after a failed lookup on %s', (panelTab) => {
    const pullRequestError = 'Could not refresh the branch pull request.';
    const markup = renderBody({ ...state, notice: 'The message could not be sent.' }, {
      panelOpen: true, panelTab,
      pullRequests: [pullRequest(482, 'Fix preview output limit')],
      pullRequestError,
      onRefreshPullRequests: () => {},
    });
    expect(markup).toContain('aria-label="Pull request #482"');
    expect(markup).toContain(pullRequestError);
    expect(markup).toContain('>Retry</button>');
    expect(markup).toContain('<div class="agt-notice" role="alert">The message could not be sent.</div>');
    expect(markup).not.toContain('No pull request yet');
    expect(markup).not.toContain('this task&#x27;s branch has no pull request');
  });

  it.each(['pr', 'files'] as const)('does not report an empty branch when the lookup failed on %s', (panelTab) => {
    const pullRequestError = 'Could not refresh the branch pull request.';
    const markup = renderBody(state, {
      panelOpen: true, panelTab, pullRequests: [],
      pullRequestError, pullRequestLoading: true,
      onRefreshPullRequests: () => {},
    });
    expect(markup).toContain(pullRequestError);
    expect(markup).toMatch(/<button[^>]*disabled=""[^>]*>Retrying…<\/button>/);
    expect(markup).not.toContain('No pull request yet');
    expect(markup).not.toContain('this task&#x27;s branch has no pull request');
    expect(markup).not.toContain('Check again');
    expect(markup).not.toContain('class="agt-notice"');
  });

  it('waits for the first pull-request lookup before reporting an empty branch', () => {
    const markup = renderBody(state, { panelOpen: true, pullRequests: [], pullRequestLoading: true });
    expect(markup).toContain('Checking for a pull request…');
    expect(markup).not.toContain('No pull request yet');
    // A later lookup refreshes underneath the answer the panel already shows.
    const rechecking = renderBody(state, { panelOpen: true, pullRequests: [], pullRequestLoading: true, pullRequestChecked: true });
    expect(rechecking).not.toContain('Checking for a pull request…');
    expect(rechecking).toContain('No pull request yet');
  });

  it('hides the subagents tab when the lane does not advertise nested activity', () => {
    const claudeState = {
      ...state,
      capabilities: { ...CAPABILITIES, nestedAgentActivity: false },
    };
    const markup = renderBody(claudeState, { panelOpen: true, panelTab: 'agents', utilityTabs: ['agents'], pullRequests: [] });

    expect(markup).toContain('aria-label="Pull request"');
    expect(markup).not.toContain('Subagents');
    expect(markup).not.toContain('No active subagents');
    expect(markup).toContain('aria-selected="true" aria-label="Pull request"');
  });

  it('reads the task pull request in the panel instead of a list that navigates away', () => {
    const markup = renderBody(state, {
      panelOpen: true,
      pullRequests: [pullRequest(482, 'Fix preview output limit'), pullRequest(480, 'Earlier attempt', 'merged')],
      onOpenPullRequest: () => {},
    });
    // One pull request, the one the branch still has open, and no row that leaves the task.
    expect(markup).toContain('#482 Fix preview output limit');
    expect(markup).not.toContain('Earlier attempt');
    expect(markup).not.toContain('title="Open this pull request"');
    expect(markup).not.toContain('on this task&#x27;s branch');
    // Changes reads the same pull request's diff; findings still open on the full-width surface.
    const changes = renderBody(state, { panelOpen: true, panelTab: 'files', pullRequests: [] });
    expect(changes).toContain('aria-label="Changes"');
    expect(changes).toContain('this task&#x27;s branch has no pull request');
  });

  it.each(['files', 'changes'] as const)('shows the published review diff for a linked task on %s', panelTab => {
    const pr = pullRequest(482, 'Fix preview output limit');
    const changes: TaskPullRequestChanges = {
      selectCommit: () => {},
      files: [{
        filename: 'src/Example.java',
        status: 'modified',
        additions: 1,
        deletions: 0,
        patch: '@@ -1,1 +1,2 @@\n line one\n+line two',
      }],
      commits: [],
      loading: false,
      error: null,
    };
    const withoutDetail = renderBody(state, {
      panelOpen: true, panelTab, pullRequests: [pr],
      onAskAgent: async () => {},
      pullRequestChanges: changes,
    });
    const withDetail = renderBody(state, {
      panelOpen: true, panelTab, pullRequests: [pr],
      onAskAgent: async () => {},
      pullRequestChanges: changes,
      pullRequestDetail: {
        detail: reviewedDetail(),
        loading: false,
        error: null,
        refresh: async () => {},
        update: () => {},
        replace: () => {},
      },
    });
    // Both render the diff; only the one holding a detail can place the thread that is on it.
    expect(withoutDetail).toContain('src/Example.java');
    expect(withDetail).not.toContain('Changes source');
    expect(withDetail).not.toContain('Change scope or commit');
    expect(withoutDetail).not.toContain('pr-inline-thread');
    expect(withDetail).toContain('class="is-review-thread is-add"');
    expect(withDetail).toContain('Comment on line <strong>R2</strong>');
    expect(withoutDetail).toContain('aria-label="Add a comment on new line 2"');
    expect(withDetail).toContain('aria-label="Add a comment on new line 2"');
  });

  it('keeps commit selection available after a comparison fails', () => {
    const markup = renderBody(state, {
      panelOpen: true, panelTab: 'files',
      pullRequests: [pullRequest(482, 'Fix preview output limit')],
      pullRequestChanges: {
        files: [], selectCommit: () => {}, loading: false, error: 'Comparison failed',
        commits: [{ sha: 'abcdef1', parentSha: 'abcdef0', message: 'Fix output', author: 'alice', authoredAt: null }],
      },
      pullRequestCommitRange: { start: 0, end: 0 },
    });
    expect(markup).toContain('role="alert">Comparison failed');
    expect(markup).toContain('All commits');
    expect(markup).toContain('aria-label="Deselect abcdef1: Fix output"');
  });

  it('does not offer private code comments on a completed task', () => {
    const markup = renderBody({ ...state, task: { ...state.task, state: 'COMPLETED' } }, {
      onAskAgent: async () => {},
      panelOpen: true, panelTab: 'files',
      pullRequests: [pullRequest(482, 'Fix preview output limit')],
      pullRequestChanges: { files: [{
        filename: 'src/Example.java', status: 'modified', additions: 1, deletions: 0,
        patch: '@@ -1,1 +1,2 @@\n line one\n+line two',
      }], selectCommit: () => {}, commits: [], loading: false, error: null },
    });
    expect(markup).toContain('src/Example.java');
    expect(markup).not.toContain('aria-label="Add a comment on new line 2"');
  });

  it('shows the no-pull-request state with the branch, the repository and the draft action', () => {
    const branched: AgentTaskState = {
      ...state,
      task: {
        ...task('t-1', 'OPEN', 'x'),
        summary: {
          finalResponse: null,
          resultBranch: 'reuse-resolved-field-index',
          resultHead: null,
          metrics: { inputTokens: 0, cachedInputTokens: 0, outputTokens: 0, cost: null, elapsed: 'PT1S' },
          notes: null,
          children: [],
        },
      },
    };
    const markup = renderBody(branched, {
      panelOpen: true,
      pullRequests: [],
      repository: 'owner/repository',
    });
    expect(markup).toContain('No pull request yet');
    expect(markup).toContain('<span class="agt-nopr__branch" title="reuse-resolved-field-index">reuse-resolved-field-index</span>');
  });

  it('offers a re-check only while the branch has no pull request of its own', () => {
    const check = { panelOpen: true, onRefreshPullRequests: () => {} };
    const idle = renderBody(state, { pullRequests: [], ...check });
    expect(idle).toMatch(/<button type="button" class="agt-nopr__check" title="[^"]*">Check again<\/button>/);
    // Without a re-check to run — a busy task, or a static render — the button says so.
    const busy = renderBody(state, { panelOpen: true, pullRequests: [] });
    expect(busy).toMatch(/class="agt-nopr__check" disabled=""/);
    const checking = renderBody(state, { pullRequests: [], pullRequestLoading: true, pullRequestChecked: true, ...check });
    expect(checking).toMatch(/class="agt-nopr__check" disabled=""[^>]*>Checking…<\/button>/);
    // An open pull request replaces the empty state entirely.
    const opened = renderBody(state, { pullRequests: [pullRequest(482, 'Fix preview output limit', 'open', true)], ...check });
    expect(opened).not.toContain('Check again');
    // A merged one is what the task delivered, so it replaces the empty state as well.
    const merged = renderBody(state, { pullRequests: [pullRequest(480, 'Earlier attempt', 'merged')], ...check });
    expect(merged).not.toContain('Check again');
    // A closed, unmerged one leaves the branch without one.
    const closed = renderBody(state, { pullRequests: [pullRequest(480, 'Earlier attempt', 'closed')], ...check });
    expect(closed).toMatch(/<button type="button" class="agt-nopr__check" title="/);
  });

  it('reads the branch pull request the task is working on, then the one it delivered', () => {
    const merged = pullRequest(480, 'Earlier attempt', 'merged');
    const open = pullRequest(482, 'Fix preview output limit');
    const later = pullRequest(486, 'Second attempt');
    const closed = pullRequest(488, 'Abandoned attempt', 'closed');
    expect(taskPullRequest([])).toBeNull();
    expect(taskPullRequest([merged, open])?.number).toBe(482);
    expect(taskPullRequest([open, later])?.number).toBe(486);
    // Without an open pull request the task stays linked to the newest one that merged.
    expect(taskPullRequest([merged, closed])?.number).toBe(480);
    expect(taskPullRequest([merged, pullRequest(490, 'Second delivery', 'merged')])?.number).toBe(490);
    // A closed, unmerged row leaves the branch without a pull request.
    expect(taskPullRequest([closed])).toBeNull();
    expect(taskPullRequest([closed], closed.number)).toBe(closed);
  });

  it('treats a transcript link to the task pull request as that panel tab', () => {
    const pr = pullRequest(482, 'Fix preview output limit');
    expect(samePullRequest('https://github.com/shifting/shifting/pull/482', pr)).toBe(true);
    // GitHub's own anchors and query strings still address the same row.
    expect(samePullRequest('https://github.com/shifting/shifting/pull/482#issuecomment-9', pr)).toBe(true);
    expect(samePullRequest('https://github.com/shifting/shifting/pull/482/?utm=1', pr)).toBe(true);
    // Another pull request, another repository, or the diff of a file is somebody else's link.
    expect(samePullRequest('https://github.com/shifting/shifting/pull/4820', pr)).toBe(false);
    expect(samePullRequest('https://github.com/owner/repository/pull/482', pr)).toBe(false);
    expect(samePullRequest('https://github.com/shifting/shifting/issues/482', pr)).toBe(false);
    expect(samePullRequest(null, pr)).toBe(false);
    const mergeRequest = { ...pr, htmlUrl: 'https://gitlab.example.com/group/project/-/merge_requests/482' };
    expect(samePullRequest(`${mergeRequest.htmlUrl}#note_9`, mergeRequest)).toBe(true);
    expect(samePullRequest('https://gitlab.com/group/project/-/merge_requests/482', mergeRequest)).toBe(false);

  });

});

describe('agent task detail', () => {
  it('offers the header title as the rename control while a short name is generated', () => {
    const provisional = { ...task('t-1', 'OPEN', 'Investigate the flaky preview'), titleSource: 'PROVISIONAL' };
    const renamable = renderBody({ task: provisional }, { onRename: () => {} });
    expect(renamable).toMatch(/<button[^>]*class="tb-title is-provisional"[^>]*><span>Investigate the flaky preview</);
    expect(renamable).toContain('title="Double-click the title to rename too">Rename</button>');
    expect(renamable).toContain('while a short name is generated');

    // Without a rename handler the menu has no Rename; an agent-named task is not provisional.
    const named = body({ task: { ...task('t-1', 'OPEN', 'Trim the preview to the selection'), titleSource: 'AGENT' } });
    expect(named).toMatch(/class="tb-title"[^>]*><span>Trim the preview to the selection</);
    expect(named).not.toContain('>Rename</button>');
  });

  it('never leaks a raw escape sequence into rendered text', () => {
    // A JSX text node does not interpret \\u escapes; one written there renders literally.
    // This has slipped through twice, so it is asserted over every state the body can be in.
    const states: Array<Partial<AgentTaskState>> = [
      { events, connection: 'open', task: task('t-1', 'OPEN', 'x') },
      { connection: 'connecting' },
      { connection: 'reconnecting', lastSequence: 7 },
      { connection: 'failed', connectionDetail: 'gone' },
      { connection: 'open', gap: true },
    ];
    for (const state of states) {
      expect(body(state)).not.toMatch(/\\u[0-9a-f]{4}|u00b7|u2014|u2026/);
    }
  });


  it('prints the whole fixture transcript', () => {
    const folded = body({ task: task('t-1', 'OPEN', 'Rename the widget'), events, connection: 'open' });
    // The fixture's activity group folds to its sentence until it is opened.
    expect(folded.replace(/<[^>]*>/g, '')).not.toContain('$ npm test');
    const markup = body({ task: task('t-1', 'OPEN', 'Rename the widget'), events, connection: 'open' }, { '00000000-0000-4000-8000-000000000005': true });

    expect(markup).toContain('Rename the widget');
    expect(markup).toContain('Review the authentication change');
    expect(markup).toContain('Plan');
    expect(markup.replace(/<[^>]*>/g, '')).toContain('$ npm test');
    expect(markup).toContain('Approval');
    // A finished group folds to a sentence derived from its typed members.
    expect(markup).toContain('Ran 1 command, edited 1 file, and used 1 tool');
  });

  it('keeps the running root plan after its event leaves the loaded history window', () => {
    const plan = [{ text: 'Inspect planner', state: 'COMPLETED' as const }, { text: 'Verify fix', state: 'IN_PROGRESS' as const }];
    const recent: AgentEventEnvelope = { ...events[0], type: 'assistant_message', sequence: 4000, turnId: 'turn-1',
      payload: { messageKind: 'COMMENTARY', phase: 'FINAL', text: 'Tests are running.' } };
    const state: Partial<AgentTaskState> = { task: task('t-1', 'OPEN', 'Fix planner'), turn: turn('RUNNING', { plan }),
      latestTurnId: 'turn-1', latestTurnSettled: false, events: [recent], connection: 'open',
      historyPages: [{ events: [recent], firstSequence: recent.sequence, lastSequence: recent.sequence, beforeCursor: '3000', afterCursor: null, latestSequence: 4000 }] };
    const markup = body(state);
    expect(markup).toContain('aria-label="Plan: 1 of 2 done. Verify fix"');
    expect(markup).toContain('class="agt-plan-line is-running"');
    expect(body({ ...state, turn: turn('RUNNING', { plan: [] }) })).not.toContain('agt-plan-chip');
    expect(body({ ...state, latestTurnId: 'next-turn' })).not.toContain('agt-plan-chip');
    expect(body({ ...state, capabilities: { ...CAPABILITIES, structuredPlans: false } })).not.toContain('agt-plan-chip');
  });

  it('keeps the plan above the composer until the next message, and says how its turn ended', () => {
    const plan = [{ text: 'Inspect planner', state: 'COMPLETED' as const }, { text: 'Verify fix', state: 'IN_PROGRESS' as const }];
    const line = (last: AgentTurnDto, more: Partial<AgentTaskState> = {}) => body({ task: task('t-1', 'OPEN', 'Fix planner'), connection: 'open',
      events: [], turn: last, latestTurnId: last.id, latestTurnSettled: true, ...more }).match(/class="agt-plan-line ([^"]*)"/)?.[1];
    expect(line(turn('COMPLETED', { plan }))).toBe('is-still');
    expect(line(turn('FAILED', { plan }))).toBe('is-failed');
    expect(line(turn('COMPLETED', { plan, developmentResult: { readyForDelivery: false, message: 'Which branch?', asks: true } }))).toBe('is-waiting');
    // An approval the running turn waits for, which the shared events hold open.
    expect(line(turn('RUNNING', { plan }), { events, latestTurnSettled: false })).toBe('is-waiting');
    // The turn that commits the work is automation's, not a message of the person's.
    const commit = turn('RUNNING', { id: 'commit', developmentOrigin: { kind: 'AUTO_COMMIT', parentUserTurnId: 'turn-1' } });
    expect(line(commit, { latestTurnSettled: false, turns: { 'turn-1': turn('COMPLETED', { plan }) } })).toBe('is-still');
    expect(line(turn('RUNNING', { id: 'next' }), { latestTurnSettled: false, turns: { 'turn-1': turn('COMPLETED', { plan }) } })).toBeUndefined();
  });

  it('draws a not-started plan step unlike the running one', () => {
    const markup = renderToStaticMarkup(<PlanSteps steps={[{ text: 'Run', state: 'IN_PROGRESS' }, { text: 'Next', state: 'PENDING' }]} />);
    expect(markup).toContain('lucide-loader-circle');
    expect(markup).toContain('lucide-circle-dashed');
    expect(markup).not.toMatch(/lucide-circle[\s"]/);
    const stopped = renderToStaticMarkup(<PlanSteps historical steps={[{ text: 'Run', state: 'IN_PROGRESS' }]} />);
    expect(stopped).toContain('lucide-circle-ellipsis');
    expect(stopped).not.toContain('lucide-loader-circle');
  });

  it('links structured plan references using the task repository', () => {
    const markup = renderToStaticMarkup(<PlanSteps repository="owner/repo" steps={[{ text: 'Resolve #42 then other/project#42', state: 'PENDING' }]} />);
    expect(markup).toContain('href="https://github.com/owner/repo/issues/42"><svg');
    expect(markup).toContain('</svg>#42</a>');
    expect(markup).toContain('href="https://github.com/other/project/issues/42"><svg');
    expect(markup).toContain('</svg>other/project#42</a>');
  });

  it('uses semantic Lucide icons for activity and keeps state icons for outcomes', () => {
    const openActivity = { '00000000-0000-4000-8000-000000000005': true };
    const markup = body({ task: task('t-1', 'OPEN', 'Rename the widget'), events, connection: 'open' }, openActivity);

    expect(markup).toContain('lucide-square-terminal');
    expect(markup).toContain('lucide-file-pen-line');
    expect(markup).toContain('lucide-wrench');
    expect(markup).toContain('lucide-shield-check');
    expect(markup).toContain('lucide-circle-check');
    expect(markup).not.toMatch(/[✓✕○]/);

    const parsed = events.map((event) => event.type !== 'command' ? event : ({
      ...event,
      payload: {
        ...event.payload,
        actions: [
          { kind: 'READ' as const, path: 'src/auth.ts', query: null as string | null },
          { kind: 'LIST_FILES' as const, path: 'src', query: null as string | null },
          { kind: 'SEARCH' as const, path: 'src', query: 'token' },
        ],
      },
    }));
    const parsedMarkup = body({ task: task('t-1', 'OPEN', 'Rename the widget'), events: parsed, connection: 'open' }, openActivity);
    expect(parsedMarkup).toContain('lucide-book-open');
    expect(parsedMarkup).toContain('lucide-folder-open');
    expect(parsedMarkup).toContain('lucide-search');
    // All actions belong to one command, so the result gets one disclosure.
    expect(parsedMarkup.match(/<summary class="agt-act__row is-command">/g)).toHaveLength(1);
    expect(parsedMarkup).toMatch(/<summary class="agt-act__row is-command">[^]*?Read src\/auth.ts[^]*?Listed src[^]*?Searched token in src[^]*?<\/summary>/);

    const toolIcons = [
      ['Web search', 'lucide-globe'],
      ['Image view', 'lucide-image'],
      ['Context compaction', 'lucide-chevrons-down-up'],
      ['Automatic approval', 'lucide-shield-check'],
    ] as const;
    for (const [name, icon] of toolIcons) {
      const named = events.map((event) => event.type === 'tool' ? { ...event, payload: { ...event.payload, name } } : event);
      expect(body({ task: task('t-1', 'OPEN', 'Rename the widget'), events: named, connection: 'open' }, openActivity)).toContain(icon);
    }
  });

  it('lets running and failed state override an activity type icon', () => {
    const openActivity = { '00000000-0000-4000-8000-000000000005': true };
    const commandState = (state: 'STARTED' | 'FAILED', exitCode: number | null) => events.map((event) => event.type !== 'command' ? event : ({
      ...event,
      payload: { ...event.payload, state, exitCode },
    }));

    // Without the plan, only the command itself can draw the spinner.
    const liveTurn = commandState('STARTED', null).filter((event) => event.type !== 'plan_updated' && (event.type !== 'lifecycle' || event.payload.phase !== 'TURN_COMPLETED'));
    const running = body({ task: task('t-1', 'OPEN', 'Rename the widget'), events: liveTurn, connection: 'open' }, openActivity);
    expect(running).toContain('lucide-loader-circle');

    const failed = body({ task: task('t-1', 'OPEN', 'Rename the widget'), events: commandState('FAILED', 1), connection: 'open' }, openActivity);
    expect(failed).toContain('lucide-circle-x');
  });

  it('turns off transcript motion when reduced motion is requested', () => {
    expect(css).toContain('@media (prefers-reduced-motion: reduce)');
    expect(css).toContain('.agt-icon.is-outcome > svg');
    expect(readFileSync(resolve(process.cwd(), 'src/css/base.css'), 'utf8'))
      .toMatch(/@media \(prefers-reduced-motion: reduce\)[^]*?\.sh-spinner\.is-spinning[^]*?animation: none/);
  });

  it('fills one button under the words, Send while idle and Steer beside Stop while a turn runs', () => {
    const vision = { ...task('t-1', 'OPEN', 'x'), defaults: { model: 'gpt-5.6-codex', effort: 'high', permissionPolicy: 'AUTO' } };
    const idle = body({ task: vision, connection: 'open', composer: 'go' });

    expect(idle).toContain('Message the agent');
    expect(idle).toMatch(/<button[^>]*class="agt-send is-label"[^>]*aria-label="Send message"/);
    expect(idle).not.toMatch(/class="agt-send is-label"[^>]*disabled/);
    expect(idle).not.toContain('is-stop');
    // Complete is live while idle, and the header names the state.
    expect(idle).toContain('role="menuitem" aria-disabled="false" title="Mark it complete">Mark complete</button>');
    expect(idle).toContain('>Idle<');
    // The bounded status line is what assistive technology hears; it names the state, not tokens.
    expect(idle).toContain('aria-live="polite"');
    expect(idle.match(/role="status"/g)).toHaveLength(1);
    // The settings the next turn runs with are the chips, in prose rather than enum names.
    expect(idle).toContain('5.6 Terra');
    expect(idle).not.toContain('AUTO');
    // A disabled Complete has to say why it is disabled.
    expect(body({ connection: 'open' })).toContain('Available when the task is idle');

    const running = body({ task: vision, turn: turn('RUNNING'), connection: 'open' });
    expect(running).toMatch(/<button[^>]*class="agt-compose__chip is-stop"[^>]*aria-label="Stop this turn"/);
    expect(running).not.toMatch(/class="agt-compose__chip is-stop"[^>]*disabled/);
    expect(body({ task: vision, turn: turn('ACCEPTED'), connection: 'open', sending: true })).toMatch(/<button[^>]*class="agt-compose__chip is-stop"[^>]*disabled/);
    expect(running).not.toContain('aria-label="Send message"');
    expect(running).toContain('>Running<');
    // The last-resort server stop lives on the recovery card, not beside a running turn.
    expect(running).not.toContain('Stop server');
    expect(running).not.toContain('CP10');

    // CP10 has replaced both placeholders with real, capability-gated controls.
    const drafting = body({ task: vision, turn: turn('RUNNING'), connection: 'open', composer: 'also check the tests', capabilities: CAPABILITIES });
    expect(drafting).toMatch(/<button[^>]*class="agt-send is-label agt-steer"(?![^>]*disabled)[^>]*><svg[^]*?<\/svg>Steer<\/button>/);
    expect(drafting).toMatch(/<button[^>]*class="agt-compose__chip"(?![^>]*disabled)[^>]*><svg[^]*?<\/svg><span[^>]*>Run next<\/span><\/button>/);
    expect(drafting).not.toContain('CP10');
  });

  it('requires a post-failure readiness probe before offering an explicit authentication retry', () => {
    const user = events.find((event) => event.type === 'user_message');
    const authTurn = turn('FAILED', {
      id: user?.turnId ?? '',
      endedAt: '2026-08-20T10:00:12Z',
      failureKind: 'AUTHENTICATION_REQUIRED',
    });
    const ready: AgentProviderStatus = {
      laneId: 'codex',
      readiness: 'READY',
      version: '0.152.1',
      diagnostic: 'signed in',
      capabilities: CAPABILITIES,
      signInCommand: null,
    };
    const renderAuth = (fresh: boolean, failed = authTurn) => renderBody({
      task: task('t-1', 'OPEN', 'Authentication'),
      turn: failed,
      events,
      connection: 'open',
      capabilities: CAPABILITIES,
    }, {
      provider: 'Codex',
      providerStatus: ready,
      providerStatusFresh: fresh,
    });

    const stale = renderAuth(false);
    expect(stale).toContain('Codex sign-in required');
    expect(stale).toContain('Message to resend');
    expect(stale).toContain('Review the authentication change');
    expect(stale).toContain('1 attachment');
    expect(stale).toContain('flow.png (image/png)');
    expect(stale).toMatch(/<button[^>]* disabled=""[^>]*>Retry last message…<\/button>/);

    const refreshed = renderAuth(true);
    expect(refreshed).toContain('Codex sign-in required');
    expect(refreshed).toContain('Login status is ready');
    expect(refreshed).toMatch(/<button(?![^>]* disabled="")[^>]*>Retry last message…<\/button>/);

    const uncertain = renderAuth(true, { ...authTurn, delivered: false, knownUnsent: false });
    expect(uncertain).toContain('delivery may be uncertain');
    expect(uncertain).not.toContain('Retry last message…');
  });

  it('keeps a removed DeepSeek key task readable and blocks another turn', () => {
    const oldTask = { ...task('t-1', 'OPEN', 'Saved work'), laneId: 'deepseek-key-old' };
    const markup = renderBody({ task: oldTask, events, connection: 'open', capabilities: NO_AGENT_CAPABILITIES }, {
      models: [], provider: 'DeepSeek', keyRemoved: true, onOpenSettings: () => {},
    });

    expect(markup).toContain('DeepSeek key removed');
    expect(markup).toContain('Its transcript and checkout remain available');
    expect(markup).toContain('Open Models settings');
    expect(markup).toContain('Review the authentication change');
    expect(markup).not.toContain('Codex sign-in');
    expect(markup).not.toContain('aria-label="Send message"');
  });

  it('shows a key remedy for an invalid DeepSeek key without offering CLI sign-in', () => {
    const invalid = providerStatus('AUTHENTICATION_REQUIRED', {
      laneId: 'deepseek-key-123', diagnostic: 'DeepSeek rejected this API key', signInCommand: null,
    });
    const markup = renderBody({
      task: { ...task('t-1', 'OPEN', 'Key issue'), laneId: invalid.laneId }, connection: 'open', capabilities: NO_AGENT_CAPABILITIES,
    }, {
      models: [], provider: 'DeepSeek · personal', providerStatus: invalid, onOpenSettings: () => {},
    });

    expect(markup).toContain('DeepSeek key needs attention');
    expect(markup).toContain('Open Models settings');
    expect(markup).toContain('DeepSeek rejected this API key');
    expect(markup).not.toContain('>Sign in<');
    expect(markup).not.toContain('codex login');
  });

  it('offers sign-in only where a lane is unauthenticated and a terminal can be opened', () => {
    const render = (readiness: AgentProviderReadiness, onSignIn?: () => void) => renderBody({
      task: task('t-1', 'OPEN', 'Provider blocked'), connection: 'open', capabilities: CAPABILITIES,
    }, {
      provider: 'Claude',
      providerStatus: providerStatus(readiness),
      onSignInProvider: onSignIn,
      onOpenSettings: () => {},
    });

    const offered = render('AUTHENTICATION_REQUIRED', () => {});
    expect(offered).toContain('>Sign in<');
    // The command stays visible for anyone who would rather run it themselves.
    expect(offered).toContain('CLAUDE_CONFIG_DIR');
    expect(offered).toContain('Refresh login status');

    // A lane that is merely unavailable cannot be fixed by signing in.
    expect(render('TEMPORARILY_UNAVAILABLE', () => {})).not.toContain('>Sign in<');
    expect(render('CLI_MISSING', () => {})).not.toContain('>Sign in<');
    // Server-rendered surfaces pass no handler, so they show the command alone.
    expect(render('AUTHENTICATION_REQUIRED')).not.toContain('>Sign in<');
  });

  it.each([
    ['CLI_MISSING', 'Claude CLI not installed', 'Install the CLI', 'npm install -g @anthropic-ai/claude-code', 'Check again'],
    ['AUTHENTICATION_REQUIRED', 'Claude sign-in required', 'Sign in', 'CLAUDE_CONFIG_DIR=&quot;/provider-home&quot; claude auth login', 'Refresh login status'],
    ['UNSUPPORTED', 'Claude is unsupported', 'Report an issue', 'Detected CLI version: 2.1.259', 'Check again'],
    ['TEMPORARILY_UNAVAILABLE', 'Claude is unavailable', 'Check again', 'provider readiness diagnostic', 'Check again'],
  ] as const)('blocks a new turn and shows the typed %s remedy', (readiness, heading, remedy, detail, checkAction) => {
    const markup = renderBody({
      task: task('t-1', 'OPEN', 'Provider blocked'),
      connection: 'open',
      composer: 'keep this draft',
      capabilities: CAPABILITIES,
    }, {
      provider: 'Claude',
      providerStatus: providerStatus(readiness),
      onOpenSettings: () => {},
    });

    expect(markup).toContain(heading);
    expect(markup).toContain(remedy);
    expect(markup).toContain(detail);
    expect(markup).toContain(checkAction);
    expect(markup).toContain('Open workspace settings');
    expect(markup).not.toContain('agt-compose-dock');
    expect(markup).not.toContain('aria-label="Send message"');
  });

  it('replaces a stale ready status with the typed turn-preflight refusal', () => {
    const unavailable: AgentProviderUnavailableDto = {
      timestamp: '2026-09-04T10:00:00Z',
      status: 503,
      code: 'AGENT_PROVIDER_UNAVAILABLE',
      laneId: 'claude',
      readiness: 'UNSUPPORTED',
      diagnostic: 'required stream-json capability is unavailable',
      signInCommand: null,
      path: '/agent/tasks/t-1/turns',
    };

    expect(providerStatusFromUnavailable(unavailable, providerStatus('READY'), NO_AGENT_CAPABILITIES))
      .toEqual({
        laneId: 'claude',
        readiness: 'UNSUPPORTED',
        version: '2.1.259',
        diagnostic: 'required stream-json capability is unavailable',
        capabilities: CAPABILITIES,
        signInCommand: null,
      });
  });

  it('replaces the mutation controls with the recovery card while the checkout is reserved', () => {
    const held = {
      ...task('t-1', 'OPEN', 'x'),
      mutationClaim: { kind: 'TURN', ownerId: 'turn-1', acquiredAt: '2026-08-20T10:00:00Z' },
    };
    const markup = body({
      task: held,
      turn: turn('FAILED', { terminalReason: 'Codex CLI 0.152.1 finished the turn but proc-1 could not be shown stopped' }),
      connection: 'open',
      composer: 'go',
    });

    expect(markup).toContain('Could not verify shutdown');
    expect(markup).toContain('could not verify that its agent and tools stopped');
    // The diagnostic is bounded to what the backend recorded, and the way out is named.
    expect(markup).toContain('proc-1 could not be shown stopped');
    expect(markup).toContain('Mark task failed');
    expect(markup).toContain('Only this task');
    expect(markup).not.toMatch(/<button[^>]* disabled=""[^>]*>Stop this task/);
    // Nothing may send, retry or complete until the process is verified gone: the card replaces the composer.
    expect(markup).not.toContain('agt-compose');
    expect(markup).not.toContain('Retry last message');
    expect(markup).toMatch(/role="menuitem" aria-disabled="true"[^>]*>Mark complete</);
    expect(markup).toContain('Available after agent shutdown is verified');
    expect(markup).toContain('>Shutdown blocked<');
    expect(markup).not.toContain('agt-spin');
    expect(markup).not.toContain('agt-state__dot');
  });

  it('offers a shutdown check without inventing a remedy for a recovered process', () => {
    const reserved = {
      ...task('t-1', 'OPEN', 'x'),
      mutationClaim: { kind: 'RECOVERY', ownerId: 'launch-9', acquiredAt: '2026-08-20T10:00:00Z' },
    };
    const markup = body({ task: reserved, connection: 'open' });

    expect(markup).toContain('from before the restart');
    expect(markup).not.toMatch(/<button[^>]* disabled=""[^>]*>Stop this task/);
    expect(markup).toContain('Use Stop to check again');
    expect(markup).toContain('follow the reported diagnostic');
    expect(markup).not.toContain('restart Shifting');
    expect(markup).not.toContain('Restart your Mac');
  });

  it.each(['FAILED', 'INTERRUPTED'])('keeps a %s turn inspectable and restores its composer only after shutdown', state => {
    const open = task('t-1', 'OPEN', 'Kept task');
    const ended = turn(state, { terminalReason: 'The request stopped before completion' });
    const reason = 'Automation stopped. Your task and files are retained; send a message to continue.';
    const preserved = { task: open, turn: ended, connection: 'open' as const, composer: 'Continue with the smaller change',
      developmentProgress: { sequence: 12, message: reason } };
    const blocked = body({ ...preserved, task: { ...open, developmentContinuationUnfinished: true,
      mutationClaim: { kind: 'TURN', ownerId: ended.id, acquiredAt: ended.createdAt } } });
    expect(blocked).toContain('Could not verify shutdown');
    expect(blocked).toContain('Stop automation…');
    expect(blocked).not.toContain('agt-compose');
    expect(blocked).not.toContain('agt-spin');
    expect(blocked).not.toContain('Retry last message');

    const released = body(preserved);
    expect(released).not.toContain(reason);
    expect(released).toContain('Continue with the smaller change</textarea>');
    expect(released).toMatch(/<button(?![^>]* disabled="")[^>]*aria-label="Send message"/);
    expect(released).not.toContain('Could not verify shutdown');
    expect(released).not.toContain('Stop automation');
    expect(released).not.toContain('Delete task');
  });

  it('shows the kept result instead of a composer once the task is closed', () => {
    const completed: AgentTaskDto = {
      ...task('t-1', 'COMPLETED', 'Shipped'),
      terminalAt: '2026-08-20T10:05:00Z',
      checkoutRemovedAt: '2026-08-20T10:05:01Z',
      summary: {
        finalResponse: 'All done.',
        resultBranch: 'shifting/task/t-1',
        resultHead: 'abc123',
        metrics: { inputTokens: 0, cachedInputTokens: 0, outputTokens: 0, cost: null, elapsed: 'PT1S' },
        notes: null,
        children: [],
      },
    };
    const markup = body({ task: completed, connection: 'open' });

    expect(markup).toContain('shifting/task/t-1');
    expect(markup).toContain('abc123');
    expect(markup).toContain('the branch remains');
    expect(markup).not.toContain('Retry checkout cleanup');
    expect(markup).not.toContain('Message the agent');
    expect(markup).not.toContain('>Mark complete</button>');

    const failed = body({
      task: { ...task('t-1', 'FAILED', 'Gave up'), terminalReason: 'Marked failed by the user during recovery' },
      connection: 'open',
    });
    expect(failed).toContain('Marked failed by the user');
    expect(failed).toContain('Cleanup required — kept for inspection');
    expect(failed).toContain('Retry checkout cleanup');
  });

  it('shows every message steered into the same turn', () => {
    const first = events.find((event) => event.type === 'user_message');
    if (first === undefined) throw new Error('fixture has no user message');
    const steered = {
      ...first,
      eventId: '00000000-0000-4000-8000-000000000099',
      sequence: first.sequence + 1,
      occurredAt: '2026-08-20T10:00:02Z',
      payload: { text: 'Also check the tests', attachments: [], deliveryKind: 'STEER' },
    } as AgentEventEnvelope;
    const markup = body({ task: task('t-1', 'OPEN', 'x'), events: [first, steered], connection: 'open' });

    expect(markup.indexOf('Review the authentication change')).toBeLessThan(markup.indexOf('Also check the tests'));
    expect(markup).toContain('Steered into the running turn');
  });

  it('shows the settings each message actually ran with, from its durable turn', () => {
    const firstTurn = events[0].turnId ?? '';
    const ran = turn('COMPLETED', {
      id: firstTurn,
      settings: {
        model: 'gpt-5.6-codex',
        effort: 'medium',
        permissionPolicy: 'AUTO',
        maximumRuntimeMillis: 3600000,
        attachments: [],
      },
    });
    const markup = body({ task: task('t-1', 'OPEN', 'x'), events, connection: 'open', turns: { [firstTurn]: ran } });

    // The snapshot the turn recorded, not the defaults: a later change must not rewrite history.
    expect(markup).toContain('5.6 Terra medium \u00b7 Approve for me');
    expect(body({ task: task('t-1', 'OPEN', 'x'), events, connection: 'open' })).not.toContain('5.6 Terra medium');
    // The repository guideline files that went with the turn's input are counted; a turn without any says nothing.
    expect(markup).not.toContain('Guidelines');
    const guided = body({ task: task('t-1', 'OPEN', 'x'), events, connection: 'open', turns: { [firstTurn]: { ...ran, guidelines: ['CONTRIBUTING.md', '.github/DEVELOPMENT.md'] } } });
    expect(guided).toContain('Guidelines 2');
    // Memories delivered at turn start are counted beside them, and their lines stay folded until asked for.
    const remembered = body({ task: task('t-1', 'OPEN', 'x'), events, connection: 'open', turns: { [firstTurn]: { ...ran, guidelines: ['CONTRIBUTING.md'],
      memories: [{ id: 'm12', line: 'Document every new table property. (PR #31201 @alice)' }] } } });
    expect(remembered).toContain('aria-expanded="false">Memory 1 · Guidelines 1</button>');
    expect(remembered).not.toContain('Document every new table property.');
  });

  it('lights the turn label only while working, without a header spinner', () => {
    const header = (shown: AgentEventEnvelope[]) => body({ task: task('t-1', 'OPEN', 'x'), events: shown, connection: 'open' })
      .match(/<button[^>]*class="agt-turn__head"[^]*?<\/button>/)?.[0];
    const running = header(events.slice(0, 2));
    expect(running).toContain('Working for');
    expect(running).toContain('is-working');
    expect(running).not.toContain('sh-spinner');
    const waiting = header(events.slice(0, -1));
    expect(waiting).toContain('Waiting on you');
    expect(waiting).not.toContain('is-working');
    const finished = header(events);
    expect(finished).toContain('Worked for');
    expect(finished).not.toContain('is-working');
  });

  it('folds a finished turn to its final answer, its plan on the button, and keeps the totals under the composer', () => {
    const markup = body({ task: task('t-1', 'OPEN', 'x'), events, connection: 'open' }, {}, {});

    expect(markup).not.toContain('agt-turn__sum');
    expect(markup).not.toContain('Ran 1 command, edited 1 file, and used 1 tool');
    expect(markup).toMatch(/class="agt-turn__head" aria-expanded="false"/);
    expect(markup).toContain('Turn 1 · Worked for 11s');
    expect(markup).not.toContain('class="agt-plan"');
    expect(markup).toContain('aria-label="Plan: 1 of 3 done"');
    expect(markup).not.toContain('lucide-loader-circle');
    expect(markup).toContain('class="agt-answer"');
    expect(markup).toContain('I found one authentication regression.');
    expect(markup).not.toContain('agt-usage__tokens');
  });

  it('folds each completed turn independently while keeping the current turn open', () => {
    const secondTurn = events.map((event): AgentEventEnvelope => ({
      ...event, eventId: `second-${event.eventId}`, turnId: 'second', sequence: event.sequence + events.length,
    }));
    const state = { task: task('t-1', 'OPEN', 'x'), events: [...events, ...secondTurn], connection: 'open' as const };
    const finished = body(state, {}, {});
    expect(finished.match(/class="agt-turn__head" aria-expanded="false"/g)).toHaveLength(2);
    expect(finished.match(/I found one authentication regression\./g)).toHaveLength(2);
    expect(finished).not.toContain('class="agt-plan"');

    const running = body({ ...state, events: [...events, ...secondTurn.slice(0, -1)] }, {}, {});
    expect(running.match(/class="agt-turn__head" aria-expanded="false"/g)).toHaveLength(1);
    expect(running.match(/class="agt-turn__head" aria-expanded="true"/g)).toHaveLength(1);

    const reopened = body(state, {}, { second: true });
    expect(reopened.match(/class="agt-turn__head" aria-expanded="true"/g)).toHaveLength(1);
    expect(reopened).toContain('Ran 1 command, edited 1 file, and used 1 tool');
    expect(reopened).not.toContain('class="agt-plan"');
    // An earlier turn's plan is history: it stays in that turn's log, where the newest one is on the button.
    const [first] = projectTranscript(events);
    expect(body(state, {}, { [first.turnId ?? '']: true }).match(/class="agt-plan"/g)).toHaveLength(1);
  });

  it('keeps commentary visible when a finished turn has no final answer and respects explicit folding', () => {
    const withoutAnswer = events.map((event): AgentEventEnvelope => event.type === 'assistant_message'
      ? { ...event, payload: { ...event.payload, messageKind: 'COMMENTARY' } } : event);
    const state = { task: task('t-1', 'OPEN', 'x'), events: withoutAnswer, connection: 'open' as const };
    expect(body(state, {}, {})).toMatch(/class="agt-turn__head" aria-expanded="true"/);
    expect(body(state, {}, {})).toContain('class="agt-text"');
    const closed = Object.fromEntries(projectTranscript(events).map((turn) => [turnKey(turn.turnId), false]));
    expect(body(state, {}, closed)).not.toContain('class="agt-text"');
    expect(body({ ...state, events }, {}, closed)).toContain('I found one authentication regression.');
  });

  it('shows a walking turtle during work without repeating the activity above it', () => {
    const start = events.slice(0, 2);
    const state = { task: task('t-1', 'OPEN', 'x'), turn: turn('RUNNING', { id: start[0].turnId ?? 'turn-1' }), connection: 'open' as const };
    const liveLine = (shown: AgentEventEnvelope[]) => body({ ...state, events: shown }).match(/<div class="agt-live"[^]*?<\/div>/)?.[0];
    expect(liveLine(start)).toContain('aria-label="Agent working"');
    expect(liveLine(start)).toContain('agt-critter is-moving');
    expect(liveLine(start)).not.toContain('agt-live__label');
    const command = events.find((event) => event.type === 'command');
    if (command?.type !== 'command') throw new Error('Missing command fixture');
    const running: AgentEventEnvelope = { ...command, payload: { ...command.payload, state: 'STARTED', exitCode: null, output: null } };
    const working = body({ ...state, events: [...start, running] });
    expect(working.match(/>Running npm test<\/span>/g)).toHaveLength(1);
    expect(liveLine([...start, running])).toContain('agt-critter is-moving');
    expect(liveLine([...start, running])).not.toContain('Running npm test');
    expect(liveLine([...start, command])).toContain('agt-critter is-moving');
    const read: AgentEventEnvelope = { ...running, payload: { ...running.payload, actions: [{ kind: 'READ', name: 'DEVELOPMENT.md', path: 'DEVELOPMENT.md', query: null }] } };
    expect(body({ ...state, events: [...start, read] })).toContain('Reading DEVELOPMENT.md');
    expect(liveLine([...start, read])).not.toContain('DEVELOPMENT.md');
    expect(body({ ...state, events: start, turn: turn('ACCEPTED') })).toContain('>Starting…</span>');
    expect(body({ ...state, events: start, turn: turn('RUNNING', { cancellationRequestedAt: '2026-08-20T10:00:02Z' }) })).toContain('>Stopping…</span>');
    expect(body({ ...state, events: start, connection: 'reconnecting' })).toContain('>Reconnecting…</span>');
    expect(body({ ...state, events: start, connection: 'reconnecting' })).not.toContain('agt-critter is-moving');
    expect(body({ ...state, events: start, gap: true })).toContain('>Reconnecting…</span>');
    expect(body({ ...state, events: start, gap: true })).not.toContain('agt-critter is-moving');
    expect(body({ ...state, events, turn: turn('COMPLETED', { endedAt: '2026-08-20T10:00:12Z' }) })).not.toContain('class="agt-live"');
    expect(body({ ...state, events: start, historyPages: [{ events: start, firstSequence: start[0]?.sequence ?? null, lastSequence: start.at(-1)?.sequence ?? null, beforeCursor: null, afterCursor: 'newer', latestSequence: 20 }] })).not.toContain('class="agt-live"');
  });

  it('keeps the turtle still while waiting for approval', () => {
    const markup = body({ task: task('t-1', 'OPEN', 'x'), turn: turn('RUNNING'), events, connection: 'open' });
    expect(markup).toContain('>Waiting for approval</span>');
    expect(markup).toContain('class="agt-critter"');
    expect(markup).not.toContain('agt-critter is-moving');
  });

  it('folds command output behind a keyboard-operable disclosure', () => {
    const markup = body({ task: task('t-1', 'OPEN', 'x'), events, connection: 'open' }, { '00000000-0000-4000-8000-000000000005': true });

    expect(markup).toContain('<details class="agt-out">');
    // The disclosure carries the app's one arrow, not the browser's marker.
    // The command row is the disclosure, its chevron on the row; the output box hangs under it.
    expect(markup).toMatch(/<summary class="agt-act__row is-command">[^]*?<svg[^>]*class="[^"]*chev"/);
    expect(markup).toMatch(/<summary class="agt-act__row is-command">[^]*?Ran command[^]*?<\/summary><pre class="agt-pre is-shell">[^]*?Shell[^]*?<span class="agt-out__cmd">\$ <code class="hljs">/);
    // The command is printed whole and read as shell; only its output is windowed.
    expect(markup.replace(/<[^>]*>/g, '')).toContain('$ npm test');
    expect(markup).toMatch(/class="agt-out__cmd"[^]*?class="hljs-[^]*?<\/code><\/span><span class="agt-out__stream">/);
    expect(markup).not.toContain('<summary>Output');
    // Approval buttons carry the request they answer, not just "Allow once".
    expect(markup).toContain('aria-label="Allow once: ');
  });

  it('keeps a running group to one folded line that names what is running', () => {
    // A log that opens itself moved the page under the reader on every command.
    const between = events.filter((event) => (event.type !== 'lifecycle' || event.payload.phase !== 'TURN_COMPLETED')
      && !event.type.startsWith('approval') && event.type !== 'error');
    const live = between.map((event): AgentEventEnvelope => event.type !== 'command' ? event
      : { ...event, payload: { ...event.payload, state: 'STARTED', exitCode: null, output: null } });
    const running = body({ task: task('t-1', 'OPEN', 'x'), events: live, connection: 'open' });

    expect(running).toContain('<span>Running npm test</span>');
    expect(running).not.toContain('agt-act__body');
    expect(running).not.toContain('<details class="agt-out"');
    // The provider's description takes precedence over the shell command.
    const named = live.map((event): AgentEventEnvelope => event.type !== 'command' ? event
      : { ...event, payload: { ...event.payload, description: 'Run the focused tests' } });
    expect(body({ task: task('t-1', 'OPEN', 'x'), events: named, connection: 'open' })).toContain('<span>Run the focused tests</span>');
    // With nothing running the same line is the sentence its members add up to.
    expect(body({ task: task('t-1', 'OPEN', 'x'), events: between, connection: 'open' }))
      .toContain('<span>Ran 1 command, edited 1 file, and used 1 tool</span>');
  });

  it('keeps command and background-task descriptions visible through generic Bash heartbeats', () => {
    const start = events.slice(0, 2);
    const command = events.find((event) => event.type === 'command');
    if (command?.type !== 'command') throw new Error('Missing command fixture');
    const observation = (name: string, summary: string, id: string): AgentEventEnvelope => ({
      ...command, eventId: id, type: 'tool', source: { ...command.source, providerItemId: id },
      payload: { name, state: 'PROGRESS', summary, durationMs: null, description: null },
    });
    const running: AgentEventEnvelope = { ...command, payload: { ...command.payload, state: 'STARTED', exitCode: null,
      output: null, description: 'Run the focused tests' } };
    const background = observation('Task', 'Run the tests with production changes reverted', 'background');
    const heartbeats = [30, 60, 90].map(seconds => observation('Bash', `Running for ${seconds}.0 seconds`, `heartbeat-${seconds}`));
    const state = { task: task('t-1', 'OPEN', 'x'), turn: turn('RUNNING', { id: start[0].turnId ?? 'turn-1' }), connection: 'open' as const };
    const scenarios: [AgentEventEnvelope[], string][] = [
      [[running, ...heartbeats], 'Run the focused tests'],
      [[command, background, ...heartbeats], 'Run the tests with production changes reverted'],
      [[command, ...heartbeats], 'Running command'],
      [[...heartbeats], 'Running command'],
      [[running, ...heartbeats, observation('WebSearch', 'test documentation', 'search')], 'WebSearch'],
    ];
    for (const [activity, label] of scenarios) {
      const shown = { ...state, events: [...start, ...activity] };
      const markup = body(shown);
      const fold = markup.match(/<button type="button" class="agt-act__fold"[^]*?<\/button>/)?.[0];
      const live = markup.match(/<div class="agt-live"[^]*?<\/div>/)?.[0];
      expect(fold).toContain(`<span>${label}</span>`);
      expect(fold).toContain(`title="${label}"`);
      expect(live).toContain('agt-critter is-moving');
      expect(live).not.toContain(label);
      expect(markup).not.toContain('agt-act__body');
      const block = projectTranscript(shown.events)[0].blocks.find(block => block.kind === 'activity');
      if (block === undefined) throw new Error('Missing activity block');
      const expanded = body(shown, { [block.id]: true });
      expect(expanded).toContain('Running for 90.0 seconds');
    }
  });

  it('expands a read from its supplied name and keeps skill loading as a plain row', () => {
    const named = events.map((event): AgentEventEnvelope => {
      if (event.type === 'command') return {
        ...event,
        payload: {
          ...event.payload,
          actions: [{ kind: 'READ' as const, name: 'OpenAI Docs skill', path: null, query: null }],
          output: 'Skill documentation content',
          durationMs: 0,
          truncated: true,
        },
      };
      if (event.type === 'tool') return {
        ...event, payload: { ...event.payload, name: 'Loaded a tool', summary: '', durationMs: 0 },
      };
      return event;
    });
    const markup = body({ task: task('t-1', 'OPEN', 'x'), events: named, connection: 'open' }, { '00000000-0000-4000-8000-000000000005': true });

    expect(markup).toMatch(/<summary class="agt-act__row is-command">[^]*?Read OpenAI Docs skill[^]*?<\/summary><pre class="agt-pre is-shell">[^]*?Skill documentation content[^]*?truncated/);
    expect(markup.match(/Skill documentation content/g)).toHaveLength(1);
    expect(markup).not.toMatch(/<summary[^>]*>[^<]*Output/);
    expect(markup).not.toContain('>0s<');
    expect(markup).toMatch(/<div class="agt-act__row">[^]*?<span class="agt-muted">Loaded a tool<\/span><\/div>/);
    expect(markup).not.toMatch(/<summary[^>]*>(?:(?!<\/summary>)[^])*Loaded a tool/);
  });

  it('names an MCP tool without its server prefix and folds a JSON result', () => {
    const result = JSON.stringify({ step: 2, kind: 'VALIDATE', sealed: false, changeMap: 'Single commit abcdef1 on the review branch' });
    const called = events.map((event): AgentEventEnvelope => event.type !== 'tool' ? event : ({
      ...event,
      payload: { ...event.payload, name: 'mcp__shifting__review_get_context', summary: result },
    }));
    const markup = body({ task: task('t-1', 'OPEN', 'x'), events: called, connection: 'open' }, { '00000000-0000-4000-8000-000000000005': true });

    expect(markup).not.toContain('mcp__shifting__');
    expect(markup).toMatch(/<summary class="agt-act__row">[^]*?review_get_context[^]*?<\/summary><pre class="agt-pre">/);
    // The payload reads as an indented document instead of one clipped line.
    expect(markup).toContain('&quot;kind&quot;: &quot;VALIDATE&quot;');

    const short = events.map((event): AgentEventEnvelope => event.type !== 'tool' ? event : ({
      ...event,
      payload: { ...event.payload, name: 'mcp__shifting__review_get_context', summary: 'ok' },
    }));
    const inline = body({ task: task('t-1', 'OPEN', 'x'), events: short, connection: 'open' }, { '00000000-0000-4000-8000-000000000005': true });
    expect(inline).toMatch(/<div class="agt-act__row">[^]*?review_get_context[^]*?<span class="agt-mono">ok<\/span><\/div>/);
  });

  it('keeps what the agent remembered in sight with Undo while its activity is folded', () => {
    const remembered = events.map((event): AgentEventEnvelope => event.type !== 'tool' ? event : ({
      ...event,
      payload: { ...event.payload, name: 'mcp__shifting__repository_memory', summary: '{"id":"m23","created":true}',
        description: 'Remembered m23 · Keep refactors in their own commits.' },
    }));
    const folded = body({ task: task('t-1', 'OPEN', 'x'), events: remembered, connection: 'open' });
    expect(folded).toContain('Remembered: Keep refactors in their own commits.');
    expect(folded).toContain('>Undo</button>');
    const opened = body({ task: task('t-1', 'OPEN', 'x'), events: remembered, connection: 'open' }, { '00000000-0000-4000-8000-000000000005': true });
    expect(opened.match(/Remembered: Keep refactors/g)).toHaveLength(1);
  });

  it('keeps unnamed reads truthful and a running result folded, without activity clocks', () => {
    const reading = events.filter((event) => event.type !== 'lifecycle' || event.payload.phase !== 'TURN_COMPLETED')
      .map((event): AgentEventEnvelope => event.type !== 'command' ? event : ({
      ...event,
      payload: {
        ...event.payload,
        state: 'PROGRESS' as const,
        actions: [{ kind: 'READ' as const, path: null, query: null }],
        durationMs: 0,
        exitCode: null,
      },
    }));
    const markup = body({ task: task('t-1', 'OPEN', 'x'), events: reading, connection: 'open' });
    // An action the provider left unnamed says what it did, never "Read .".
    expect(markup).toContain('<span>Reading file</span>');
    expect(markup).not.toContain('Read .');
    // Its output is there to open, not opened for the reader, and the line carries no clock.
    expect(markup).not.toContain('<details class="agt-out" open="">');
    expect(markup).not.toMatch(/class="agt-act__fold"(?:(?!<\/button>)[^])*\d+s/);
    const opened = body({ task: task('t-1', 'OPEN', 'x'), events: reading, connection: 'open' },
      { '00000000-0000-4000-8000-000000000005': true });
    expect(opened).toMatch(/<details class="agt-out"><summary[^>]*>[^]*?Read file[^]*?<\/summary>/);
  });

  it('keeps approval outcomes without inserting a timestamp into the log', () => {
    const markup = body({ task: task('t-1', 'OPEN', 'x'), events, connection: 'open' });
    const approval = markup.match(/<div class="agt-appr-done"[^]*?<\/div>/)?.[0];
    expect(approval).toBeDefined();
    expect(approval).toContain('Allowed once');
    expect(approval).not.toMatch(/\d+:\d{2}|<span>·/);
    expect(markup).toContain('Turn 1 · Worked for 11s');
  });

  it('attributes rule-authorized permission without offering another decision', () => {
    const authorized = events.map((event): AgentEventEnvelope => event.type === 'approval_resolved'
      ? { ...event, payload: { ...event.payload, authorization: { ruleId: 'network', ruleName: 'Build access', ruleVersion: 3 } } } : event);
    const markup = body({ task: task('t-1', 'OPEN', 'x'), events: authorized, connection: 'open' });
    expect(markup).toContain('Allowed under Build access');
    expect(markup).not.toContain('Approved once');
  });

  it('names a card the Assistant decided for you, with its reason', () => {
    const decided = events.map((event): AgentEventEnvelope => event.type === 'approval_resolved'
      ? { ...event, payload: { ...event.payload, authorization: { ruleId: 'decide-for-me', ruleName: 'Decide for me', ruleVersion: 1,
        reason: 'You asked to rebase onto the merged fix.' } } } : event);
    const markup = body({ task: task('t-1', 'OPEN', 'x'), events: decided, connection: 'open' });
    expect(markup).toContain('Decided for you · You asked to rebase onto the merged fix.');
    expect(markup).not.toContain('Allowed under');
    expect(markup).toMatch(/<button type="button" class="agt-wrong" title="The Assistant should not have decided this; it asks you next time">Wrong<\/button>/);
    // Only the Assistant's own answers can be wrong; the user's and a rule's are theirs.
    expect(body({ task: task('t-1', 'OPEN', 'x'), events, connection: 'open' })).not.toContain('agt-wrong');
  });

  it('offers the task-wide allow the design draws, and shows an allow that covered the task', () => {
    const decisions: Array<'ALLOW_ONCE' | 'ALLOW_FOR_TASK' | 'DENY'> = ['ALLOW_ONCE', 'ALLOW_FOR_TASK', 'DENY'];
    const offered = events.map((event) => {
      if (event.type === 'approval_requested' && event.payload.approvalId === 'approval-2') {
        return { ...event, payload: { ...event.payload, availableDecisions: decisions } };
      }
      return event.type === 'approval_resolved' ? { ...event, payload: { ...event.payload, forTask: true } } : event;
    });
    const markup = body({ task: task('t-1', 'OPEN', 'x'), events: offered, connection: 'open' });

    // Drawn between Allow once and Deny as a plain button, the way the design draws it.
    expect(markup).toMatch(/Allow once<\/button><button type="button" class="agt-decision" aria-label="Allow for this task: Run a command in this workspace">Allow for this task<\/button><button type="button" class="agt-decision is-deny"/);
    expect(markup).toContain('Allowed for this task —');
  });

  it('answers a question tool in place of allowing its raw input', () => {
    const questions = JSON.stringify({
      questions: [{
        question: 'Which issue should I work on?',
        header: 'Issue',
        multiSelect: false,
        options: [
          { label: 'Both (Recommended)', description: 'Fix them together.' },
          { label: 'Neither', description: 'Just the links.' },
        ],
      }],
    });
    const asked = events
      .filter((event) => event.type !== 'approval_resolved')
      .map((event) => event.type === 'approval_requested' && event.payload.approvalId === 'approval-1'
        ? { ...event, payload: { ...event.payload, title: 'Allow Claude AskUserQuestion', scope: ['AskUserQuestion'], detail: questions } }
        : event.type === 'assistant_message' && event.sequence === 3
          ? { ...event, source: { ...event.source, providerItemId: 'commentary-1' },
            payload: { messageKind: 'COMMENTARY' as const, phase: 'FINAL' as const, text: 'Two issues match the report.' } }
          : event);
    const markup = body({ task: task('t-1', 'OPEN', 'x'), events: asked, connection: 'open' });

    // The options are the decision, so the raw tool input and its bare allow never appear.
    expect(markup).toContain('<p class="slate-dreq-q">Which issue should I work on?</p>');
    // Then what the task did just before, and its last words before it asked.
    const context = markup.match(/<section aria-label="What led to this question"[^]*?<\/section>/)?.[0] ?? '';
    expect(context).toContain('<code>npm test</code>');
    expect(context).toMatch(/Its last message[^]*Two issues match the report\./);
    expect(context.indexOf('npm test')).toBeLessThan(context.indexOf('Its last message'));
    // Claude's own recommendation is marked as one rather than left in its label.
    expect(markup).toContain('<span class="slate-choice-title">Both</span><span class="slate-choice-desc">Fix them together.</span>');
    expect(markup).toMatch(/<span class="slate-choice-badge"><svg[^>]*>[^]*?<\/svg>Recommended<\/span>/);
    expect(markup).toContain('role="radio" aria-checked="false"');
    // The user can always answer in their own words.
    const own = markup.match(/<textarea[^>]*aria-label="Your own answer: Which issue should I work on\?"[^>]*>/)?.[0] ?? '';
    expect(own).toContain('placeholder="Or tell Dev agent what to do instead"');
    expect(markup).not.toContain('Allow once: Allow Claude AskUserQuestion');
    expect(markup).not.toContain('"multiSelect"');
    // Nothing is sent until a question is answered.
    expect(markup.match(/<button[^>]*aria-label="Send answer: Which issue should I work on\?"[^>]*>/)?.[0]).toContain('disabled=""');
    // Every other approval keeps the allow it had.
    expect(body({ task: task('t-1', 'OPEN', 'x'), events, connection: 'open' })).toContain('aria-label="Allow once: ');
  });

  it('allows text paste while an image loads and keeps submission disabled until it finishes', () => {
    const state: TaskBodyState = {
      ...initialAgentTaskState(), task: task('t-1', 'OPEN', 'x'), connection: 'open', capabilities: CAPABILITIES, composer: 'Screenshot details', sending: true,
    };
    const render = (attaching: boolean) => renderBody(state, { attaching });
    const loadingImage = render(true);
    expect(loadingImage).not.toMatch(/<textarea[^>]*disabled/);
    expect(loadingImage).toMatch(/aria-label="Send message"[^>]*disabled/);
    expect(loadingImage).toMatch(/aria-label="Attach an image"[^>]*disabled/);
    expect(loadingImage).toMatch(/role="menuitem" aria-disabled="true"[^>]*>Mark complete</);
    expect(render(false)).toMatch(/<textarea[^>]*disabled/);
  });

  it('offers the image control only for a model that accepts images, and shows drafts and previews', () => {
    const vision = { ...task('t-1', 'OPEN', 'x'), defaults: { model: 'gpt-5.6-codex', effort: 'high', permissionPolicy: 'AUTO' } };
    const withImages = body({ task: vision, connection: 'open', attachments: [
      { id: 'att-1', name: 'stack-trace.png', mediaType: 'image/png', byteSize: 212 * 1024, width: 800, height: 600 },
    ] }, {}, {}, { 'att-1': { status: 'ready', url: 'blob:draft' } });
    expect(withImages).toMatch(/<button[^>]*class="agt-compose__chip is-icon agt-attach"[^>]*title="5.6 Terra accepts images"[^>]*>/);
    expect(withImages).not.toMatch(/<button[^>]*class="agt-compose__chip is-icon agt-attach"[^>]*disabled/);
    expect(withImages).toMatch(/<button[^>]*aria-label="Preview image stack-trace.png"/);
    expect(withImages).toContain('<img class="agt-thumb" src="blob:draft" alt="stack-trace.png"');
    expect(withImages).not.toContain('agt-draft__name');
    expect(withImages).not.toContain('212 KB');
    expect(withImages.replace(/<[^>]*>/g, '')).not.toContain('stack-trace.png');
    expect(withImages).toContain('aria-label="Remove image stack-trace.png"');

    const textOnly = { ...vision, defaults: { ...vision.defaults, model: 'text-only' } };
    const noImages = body({ task: textOnly, connection: 'open' });
    expect(noImages).toMatch(/<button[^>]*class="agt-compose__chip is-icon agt-attach"[^>]*title="Text only does not accept images"[^>]*disabled/);

    const providerWithoutImages = body({
      task: vision,
      connection: 'open',
      capabilities: { ...CAPABILITIES, attachmentMediaTypes: ['text/plain'] },
    });
    expect(providerWithoutImages).toMatch(/<button[^>]*class="agt-compose__chip is-icon agt-attach"[^>]*disabled/);

    const attachment = { id: 'att-1', name: 'stack-trace.png', mediaType: 'image/png', byteSize: 212 * 1024, width: 800, height: 600 };
    const loading = body({ task: vision, connection: 'open', attachments: [attachment] }, {}, {}, { 'att-1': { status: 'loading' } });
    const omitted = body({ task: vision, connection: 'open', attachments: [attachment] });
    expect(omitted).toContain('Preview not loaded');
    expect(omitted).not.toContain('Loading…');
    expect(loading).toContain('aria-label="stack-trace.png: loading"');
    expect(loading).toContain('Loading…');
    expect(loading.replace(/<[^>]*>/g, '')).not.toContain('stack-trace.png');
    expect(loading).not.toContain('agt-draft__name');
    const sending = body({ task: vision, connection: 'open', attachments: [attachment], sending: true }, {}, {}, { 'att-1': { status: 'ready', url: 'blob:draft' } });
    expect(sending).toMatch(/aria-label="Remove image stack-trace.png"[^>]*disabled/);

    const currentVision = body({
      task: textOnly,
      turn: turn('RUNNING', { settings: { model: 'gpt-5.6-codex', effort: 'high', permissionPolicy: 'AUTO', maximumRuntimeMillis: 3600000, attachments: [] } }),
      connection: 'open',
      composer: 'look here',
      attachments: [attachment],
      capabilities: CAPABILITIES,
    });
    expect(currentVision).not.toMatch(/<button[^>]*class="agt-compose__chip is-icon agt-attach"[^>]*disabled/);
    expect(currentVision).toMatch(/<button[^>]*class="agt-send is-label agt-steer"(?![^>]*disabled)/);
    expect(currentVision).toMatch(/<button[^>]*class="agt-compose__chip"[^>]*disabled[^>]*title="The next-turn model does not accept images"/);

    const nextVision = body({
      task: vision,
      turn: turn('RUNNING', { settings: { model: 'text-only', effort: 'high', permissionPolicy: 'AUTO', maximumRuntimeMillis: 3600000, attachments: [] } }),
      connection: 'open',
      composer: 'look later',
      attachments: [attachment],
      capabilities: CAPABILITIES,
    });
    expect(nextVision).toMatch(/<button[^>]*class="agt-send is-label agt-steer"[^>]*disabled[^>]*title="The running turn’s model does not accept images"/);
    expect(nextVision).toMatch(/<button[^>]*class="agt-compose__chip"(?![^>]*disabled)[^>]*title="Runs after this turn finishes"/);

    // A sent message shows its image once the bytes arrived, and says so when they never will.
    const ready = renderBody({ task: vision, events, connection: 'open' }, { previews: { 'attachment-1': { status: 'ready', url: 'blob:preview' } } });
    expect(ready).toContain('<img class="agt-image" src="blob:preview" alt="flow.png"');
    expect(ready).toMatch(/<button[^>]*aria-label="Preview image flow.png"/);

    const gone = renderBody({ task: vision, events, connection: 'open' }, { previews: { 'attachment-1': { status: 'unavailable' } } });
    expect(gone).toContain('flow.png · unavailable');
  });

  it('shows subagents as chips, lists them in the panel, and inspects one without a second route', () => {
    const child = (
      type: string,
      payload: Record<string, unknown>,
      threadId = 'child-1',
      label: string | null = 'History tests',
    ) => ({
      ...events[1],
      eventId: `child-${type}-${threadId}-${JSON.stringify(payload).length}`,
      type,
      payload,
      source: {
        ...events[1].source,
        providerThreadId: threadId,
        parentProviderThreadId: 'thread-root',
        logicalAgentPath: label,
      },
    });
    const withAgents = [
      ...events,
      child('lifecycle', { phase: 'AGENT_STARTED', message: 'History tests' }),
      child('assistant_message', { messageKind: 'PROMPT', phase: 'FINAL', text: 'run the persistence tests' }),
      child('assistant_message', { messageKind: 'ANSWER', phase: 'FINAL', text: '3 tests failed' }),
      child('lifecycle', { phase: 'AGENT_STARTED', message: 'Renderer range' }, 'child-2', 'Renderer range'),
    ] as typeof events;
    const state = {
      task: task('t-1', 'OPEN', 'x'),
      events: withAgents,
      connection: 'open' as const,
      capabilities: CAPABILITIES,
    };

    const closed = body(state);
    // The parent transcript names the agents; their work is not inlined into it.
    expect(closed).toContain('History tests');
    expect(closed).toContain('started working');
    expect(closed).not.toContain('3 tests failed');
    expect(closed).toContain('PR, changes and subagents (2)');
    // Two agents are still working, so the barrier says what Send and Complete are waiting for.
    expect(closed).toContain('2 subagents are still working — Send, queued messages, and Complete unlock when every agent and command finishes.');

    const panel = renderBody(state, {
      panelOpen: true,
      panelTab: 'agents',
    });
    expect(panel).toContain('aria-label="Subagents"');
    expect(panel).toContain('Active · 2');
    // The name says what each agent does; its prompt's opening words would not tell rows apart.
    expect(panel).not.toContain('run the persistence tests');

    const opened = renderBody(state, {
      panelOpen: true,
      panelTab: 'agents',
      openAgent: 'child-1',
    });
    // The child's own answer is inspectable, and getting there is a filter, not a route.
    expect(opened).toContain('aria-label="Agent: History tests"');
    expect(opened).toContain('3 tests failed');
    expect(opened).not.toContain('run the persistence tests');
    expect(opened).toContain('Back to all subagents');
  });

  it('shows a fresh subagent answer without claiming its empty activity log expired', () => {
    const source = { ...events[1].source, providerThreadId: 'child-answer', parentProviderThreadId: 'thread-root', logicalAgentPath: '/root/ui_smoke_child' };
    const childEvents: AgentEventEnvelope[] = [
      { ...events[1], eventId: 'child-started', source, type: 'lifecycle', payload: { phase: 'AGENT_STARTED', message: '/root/ui_smoke_child' } },
      { ...events[1], eventId: 'child-answer', source, type: 'assistant_message', payload: { messageKind: 'ANSWER', phase: 'FINAL', text: 'SUBAGENT_UI_OK: 323' } },
      { ...events[1], eventId: 'child-completed', source, type: 'lifecycle', payload: { phase: 'AGENT_COMPLETED', message: 'Agent completed' } },
    ];
    const opened = renderBody({ task: task('t-1', 'OPEN', 'x'), events: childEvents, connection: 'open', capabilities: CAPABILITIES }, {
      panelOpen: true,
      panelTab: 'agents',
      openAgent: 'child-answer',
    });
    expect(opened).toContain('SUBAGENT_UI_OK: 323');
    expect(opened).not.toContain('Activity expired');
    expect(opened).not.toContain('retention window');
    expect(opened).not.toContain('Result — kept');
  });

  it('shows failed subagents in the parent transcript and inspector without a successful footer', () => {
    const source = { ...events[1].source, providerThreadId: 'child-failed', parentProviderThreadId: 'thread-root', logicalAgentPath: 'History tests' };
    const childEvents: AgentEventEnvelope[] = [
      { ...events[1], eventId: 'child-started', source, type: 'lifecycle', payload: { phase: 'AGENT_STARTED', message: 'History tests' } },
      { ...events[1], eventId: 'child-failed', source, type: 'lifecycle', payload: { phase: 'AGENT_FAILED', message: 'History tests' } },
    ];
    const state = { task: task('t-1', 'OPEN', 'x'), events: childEvents, connection: 'open' as const, capabilities: CAPABILITIES };
    const closed = renderBody(state);
    expect(closed).toContain('class="agt-agents__phase">failed</span>');
    expect(closed).not.toContain('class="agt-agents__phase">finished</span>');
    const opened = renderBody(state, { panelOpen: true, panelTab: 'agents', openAgent: 'child-failed' });
    expect(opened).toContain('class="agt-panel__outcome is-failed"');
    expect(opened).toContain('class="agt-panel__finished"><span class="agt-icon is-failed"');
    expect(opened).not.toContain('class="agt-panel__finished"><span class="agt-icon is-ok"');
  });

  it.each(['COMPLETED', 'FAILED'])('keeps a cleaned-up %s agent listed with its outcome after its activity expired', (outcome) => {
    const completed: AgentTaskDto = {
      ...task('t-1', 'COMPLETED', 'Shipped'),
      deleteAfter: '2026-08-27T10:05:00Z',
      summary: {
        finalResponse: 'All done.',
        resultBranch: 'shifting/task/t-1',
        resultHead: 'abc123',
        metrics: { inputTokens: 0, cachedInputTokens: 0, outputTokens: 0, cost: null, elapsed: 'PT1S' },
        notes: null,
        children: [{
          threadId: 'child-gone',
          parentThreadId: 'thread-root',
          label: 'Range probe',
          purpose: 'check the selected range',
          outcome,
          result: 'the selection is correct',
          startedAt: '2026-08-20T10:00:00Z',
          endedAt: '2026-08-20T10:02:08Z',
        }],
      },
    };
    const listed = renderBody({ task: completed, connection: 'open', capabilities: CAPABILITIES }, {
      panelOpen: true,
      panelTab: 'agents',
    });
    expect(listed).toContain('Range probe');
    expect(listed).toContain('expired');
    expect(listed).toContain('Aug 20');

    const opened = renderBody({ task: completed, connection: 'open', capabilities: CAPABILITIES }, {
      panelOpen: true,
      panelTab: 'agents',
      openAgent: 'child-gone',
    });
    // The steps are gone; what was kept is still shown, and nothing is reconstructed.
    expect(opened).toContain('Activity expired');
    expect(opened).toContain('Result — kept');
    expect(opened).toContain('the selection is correct');
    expect(opened).toContain(`class="agt-panel__outcome ${outcome === 'FAILED' ? 'is-failed' : 'is-expired'}"`);
    if (outcome === 'FAILED') {
      expect(listed).toContain('class="agt-chip is-warn">failed</span>');
      expect(opened).toContain('class="agt-panel__finished"><span class="agt-icon is-failed"');
      expect(opened).not.toContain('>Done');
    }
  });

  it('says Connecting in the composer until the stream is open', () => {
    const connecting = body({ task: task('t-1', 'OPEN', 'x'), connection: 'connecting' });
    expect(connecting).toContain('placeholder="Connecting\u2026"');
    expect(connecting).not.toContain('aria-label="Show or hide the side panel"');
    expect(body({ connection: 'open' })).toContain('placeholder="Send a follow-up…"');
  });

  it('keeps a healthy connection out of the header and conversation', () => {
    const open = body({ connection: 'open' });
    expect(open).not.toContain('class="agt-conn ');
    expect(open).not.toContain('aria-label="Live"');
  });

  it('says it is reconnecting, from where, without claiming anything was lost', () => {
    const markup = body({ connection: 'reconnecting', lastSequence: 214 });

    expect(markup).toContain('agt-conn is-reconnecting');
    // The resume point is the load-bearing part: 'catching up' alone asks for faith.
    expect(markup).toContain('catching up from event 214');
    expect(markup).toContain('Nothing is lost');
  });

  it('offers a decision on a pending approval and none on a settled one', () => {
    const markup = body({ events, connection: 'open' });

    // The fixture carries both, so the reviewable state is not only the settled one.
    expect(markup).toContain('Allow once');
    expect(markup).toContain('>Deny<');
    // The asking agent is part of the identity of the request, not decoration.
    expect(markup).toContain('root agent');
    expect(markup).toContain('Allowed once');
    expect(markup).toContain('git push origin fix/preview-limit');
    // The scope is what the decision is actually about.
    expect(markup).toContain('cwd: workspaces/riley-repository');
  });

  it('surfaces a held gap and a terminal error instead of a silent hole', () => {
    expect(body({ connection: 'open', gap: true })).toContain('waiting for a missing event');

    const failed = body({ connection: 'failed', connectionDetail: 'stream refused with status 404' });
    expect(failed).toContain('agt-conn is-failed');
    expect(failed).toContain('status 404');

    const errored = body({ events, connection: 'open' });
    expect(errored).toContain('agt-error');
    expect(errored).toContain('role="alert"');
  });
});

describe('task list tabs, today cards, older rows and row actions', () => {
  // A Sunday: this week began on Monday, August 31.
  const noon = new Date(2026, 8, 6, 12).getTime();
  const at = (daysAgo: number, hour = 9): string => new Date(2026, 8, 6 - daysAgo, hour).toISOString();
  const rows: AgentTaskDto[] = [
    { ...task('t-today', 'OPEN', 'hello'), updatedAt: at(0, 10), mutationClaim: { kind: 'TURN', ownerId: 'turn-1', acquiredAt: at(0, 10) } },
    { ...task('t-today-2', 'OPEN', 'Ask about the model'), updatedAt: at(0, 8) },
    { ...task('t-yesterday', 'COMPLETED', 'repository issue reading'), updatedAt: at(1), terminalAt: at(1) },
    { ...task('t-wed', 'FAILED', 'Image journey'), updatedAt: at(3), terminalAt: at(3), terminalReason: 'gave up' },
    { ...task('t-shelved', 'COMPLETED', 'Explain the query planner'), updatedAt: at(9), terminalAt: at(9), archivedAt: at(2) },
  ];
  const section = (markup: string, label: string): string => {
    const start = markup.indexOf(`aria-label="${label}"`);
    return start === -1 ? '' : markup.slice(start, markup.indexOf('</section>', start));
  };
  const typeTab = (markup: string, label: string) => {
    const button = markup.split('</button>').find((chunk) => chunk.includes(`</span>${label}<span class="agt-type-tab__count">`)) ?? '';
    return {
      selected: button.includes('aria-selected="true"'),
      count: Number(button.match(/agt-type-tab__count">(\d+)</)?.[1]),
      needsYou: button.includes('agt-type-tab__needs'),
    };
  };

  it('draws today as cards, busiest first, and older tasks as rows under Yesterday and Earlier this week', () => {
    const markup = renderList(rows, { now: noon });

    expect(markup).toMatch(/role="tab" aria-selected="true"[^>]* class="agt-tab is-active">Active<span class="agt-tab__count">4</);
    expect(markup).toMatch(/role="tab" aria-selected="false"[^>]* title="Tasks marked complete archive after 7 days\.[^"]*"[^>]*>Archived<span class="agt-tab__count">1</);
    const today = section(markup, 'Today');
    expect(today).toContain('class="agt-day__date">Sun, Sep 6<');
    expect(today.match(/class="card agt-item-card"/g)).toHaveLength(2);
    expect(today.indexOf('>hello<')).toBeLessThan(today.indexOf('>Ask about the model<'));
    expect(section(markup, 'Yesterday')).toContain('class="agt-day__date">Sat, Sep 5<');
    expect(section(markup, 'Yesterday')).toContain('class="agt-item-row__title">repository issue reading<');
    expect(section(markup, 'Earlier this week')).toContain('class="agt-day__date">Sep 3<');
    expect(section(markup, 'Earlier this week')).toContain('class="agt-item-row__title">Image journey<');
    // The shelved task waits on the other tab.
    expect(markup).not.toContain('Explain the query planner');
    // Lane and model are one click away inside the task, not on its card.
    expect(markup).not.toContain('test-model');
    expect(markup).toContain('>Running<');
    expect(markup).toContain('>Idle<');
    expect(markup).toContain('>Completed<');
    expect(markup).toContain('>Failed<');
    // Selection, archive and delete stay on every agent task; a running one cannot be deleted.
    expect(markup).toContain('aria-pressed="false" aria-label="Select hello"');
    expect(markup).toContain('aria-label="Archive task: hello"');
    expect(markup).toMatch(/<button[^>]*class="card-iconbtn is-danger"[^>]*title="Stop the task before deleting"[^>]*aria-label="Delete task: hello"[^>]*disabled/);
    expect(markup).toMatch(/<button[^>]*class="card-iconbtn is-danger"[^>]*title="Delete permanently"[^>]*aria-label="Delete task: repository issue reading"(?![^>]*disabled)/);
    expect(markup).toContain('lucide-chevron-right');
    // A development task starts in the composer anchored under the list.
    expect(typeTab(markup, 'All')).toEqual({ selected: true, count: 4, needsYou: false });
    expect(markup).toContain('>New task</button>');
    expect(markup).toContain('aria-label="Describe a task"');
  });

  it('shows only shelved tasks on the archived tab, with restore and no composer', () => {
    const markup = renderList(rows, { now: noon, initialTab: 'archived' });

    expect(section(markup, 'Older')).toContain('Explain the query planner');
    expect(markup).not.toContain('repository issue reading');
    expect(markup).toContain('aria-label="Restore task: Explain the query planner"');
    expect(markup).not.toContain('aria-label="Describe a task"');
    expect(markup).not.toContain('>New task</button>');

    const empty = renderList(rows.slice(0, 2), { now: noon, initialTab: 'archived' });
    expect(empty).toContain('No archived tasks.');
    expect(empty).not.toContain('class="agt-type-tab__count"');
    expect(empty).toContain('<details class="agt-archive-info"><summary>When are tasks archived?</summary>');
    expect(empty).toContain('Tasks without local changes archive after 7 idle days with no pull request,');
    expect(empty).toContain('14 idle days with an open pull request, or 1 idle day once all their pull requests have closed or merged.');
  });

  it('names the pull request a task opened among its links, in place of what its checkout holds', () => {
    const pullRequests: Record<string, PullRequestDto> = {
      't-yesterday': pullRequest(31101, 'Refactor a minor issue', 'merged'),
      't-today-2': pullRequest(482, 'Fix preview output limit', 'open', true),
    };
    const tasks = rows.map((row) => ({ ...row, pullRequest: pullRequests[row.id] ?? null }));
    const changes = { 't-yesterday': { uncommitted: true, commits: 2 } };
    const markup = renderList(tasks, { now: noon, changes });

    expect(markup).toMatch(/class="agt-item-row__title">repository issue reading<\/span>.*?<span class="card-link" title="Refactor a minor issue"><span class="card-src is-pr"><svg[^>]*>.*?<\/svg><\/span><span class="card-key">#31101<\/span><\/span>/);
    expect(markup).toContain('<span class="card-link" title="Fix preview output limit"><span class="card-src is-pr">');
    expect(markup).not.toContain('2 commits · uncommitted changes');
  });

  it('says what a task without a pull request changed, and whether it is committed', () => {
    const changes = {
      't-today': { uncommitted: false, commits: 0 },
      't-today-2': { uncommitted: true, commits: 0 },
      't-yesterday': { uncommitted: false, commits: 1 },
      't-wed': { uncommitted: true, commits: 3 },
    };
    const markup = renderList(rows, { now: noon, changes });
    const change = (title: string) => markup.match(new RegExp(`>${title}<.*?class="agt-item-change">(.*?)</span>`))?.[1];

    expect(change('hello')).toBe('No changes');
    expect(change('Ask about the model')).toBe('Uncommitted changes');
    expect(change('repository issue reading')).toBe('1 commit');
    expect(change('Image journey')).toBe('3 commits · uncommitted changes');
  });

  it('lists reviews, cherry-picks and CI fixes beside agent tasks, one type tab at a time', () => {
    const execution: CherryPickExecution = {
      executionId: 'exec-1', workspaceId: 'workspace-1', repository: 'owner/repository', workBranch: 'cp-1',
      localTargetBranch: '478-lts', targetBranch: '478-lts', status: 'PAUSED', pauseReason: 'CONFLICT',
      initialTargetSha: 'a'.repeat(40), currentTargetSha: 'a'.repeat(40),
      pullRequestDraft: { title: 'Backport conflict classification to 478-lts', body: '' },
      items: [
        { position: 1, sourceSha: 'b'.repeat(40), title: 'one', result: 'APPLIED' },
        { position: 2, sourceSha: 'c'.repeat(40), title: 'two', result: 'PENDING' },
      ],
      createdAt: at(0, 7), updatedAt: at(0, 9), terminalAt: null, lifecycle: lifecycle(),
    };
    const items = [
      reviewItem({ ...runningReviewFixture(), createdAt: at(0, 11) }),
      cherryPickItem(execution),
      ciFixItem({ ...CI_RUN, updatedAt: at(2) }),
    ];
    const all = renderList(rows, { items, now: noon });

    expect(all).toMatch(/>Active<span class="agt-tab__count">7</);
    expect(typeTab(all, 'All')).toEqual({ selected: true, count: 7, needsYou: true });
    expect(typeTab(all, 'Development')).toEqual({ selected: false, count: 4, needsYou: false });
    expect(typeTab(all, 'Review')).toEqual({ selected: false, count: 1, needsYou: false });
    expect(typeTab(all, 'Cherry-pick')).toEqual({ selected: false, count: 1, needsYou: true });
    expect(typeTab(all, 'CI fix')).toEqual({ selected: false, count: 1, needsYou: true });
    // What waits on the user leads today's cards, and says why.
    const today = section(all, 'Today');
    expect(today.indexOf('Backport conflict classification to 478-lts')).toBeLessThan(today.indexOf('>hello<'));
    expect(today).toContain('Paused: Conflict');
    expect(today).toContain('class="agt-item-card__stages"');
    expect(section(all, 'Earlier this week')).toContain('Get CI green on #17');
    expect(section(all, 'Earlier this week')).toContain('attempt 1 of 3');
    // Only agent tasks select, archive and delete.
    expect(all.match(/aria-label="Select /g)).toHaveLength(4);

    const reviews = renderList(rows, { items, now: noon, initialType: 'review', onOpenReviewWorkspace: () => {} });
    expect(reviews.match(/class="card agt-item-card"/g)).toHaveLength(1);
    expect(reviews).toContain('title="View inside workspace"');
    expect(reviews).not.toContain('>hello<');
    expect(reviews).toContain('>Review a pull request</button>');

    const cherryPicks = renderList(rows, { now: noon, initialType: 'cherry' });
    expect(cherryPicks).toContain('No tasks of this type yet.');
    expect(cherryPicks).toContain('>New cherry-pick</button>');
  });

  it('offers Archive or Restore in the title menu beside Mark complete', () => {
    const render = (open: AgentTaskDto) => renderBody({ capabilities: CAPABILITIES, task: open, connection: 'open' }, { onArchive: () => {} });

    const active = render(task('t-1', 'OPEN', 'x'));
    expect(active).toContain('role="menuitem" aria-disabled="false">Archive</button>');
    const shelved = render({ ...task('t-1', 'COMPLETED', 'x'), terminalAt: '2026-08-20T10:05:00Z', archivedAt: '2026-08-21T10:05:00Z' });
    expect(shelved).toContain('role="menuitem" aria-disabled="false">Restore</button>');
    // Without a handler the menu offers neither, as the static states are rendered.
    expect(body({ task: task('t-1', 'OPEN', 'x'), connection: 'open' })).not.toContain('>Archive</button>');
  });

  it('offers a global pin on open and completed task details and displays the current visit action', () => {
    for (const state of ['OPEN', 'COMPLETED']) {
      const markup = renderBody({ task: task('t-1', state, 'Fix upload timeout'), connection: 'open' }, { attentionStatus: 'Prompted' });
      expect(markup).toContain('role="menuitem">Pin</button>');
      expect(markup).toContain('class="attention-visit-status" role="status">Prompted</span>');
    }
    expect(body({ connection: 'connecting' })).not.toContain('>Pin</button>');
  });
});
