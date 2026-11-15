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

import { createFixtureRoot } from '../../fixtures/reactFixture';
import { flushSync } from 'react-dom';
import type { AgentTaskDto, AgentTurnDto, Bridge, ModelSettingsDto, PullRequestConflictsDto, StartAgentTurnRequest } from '../../types';
import { element as fixtureElement, assert, settle, until } from '../../fixtures/harness';
import { NO_AGENT_CAPABILITIES } from '../../agents/capabilities';
import type { ConflictFixTarget } from '../ConflictFix';
import MergeBox from '../MergeBox';
import { prDetail } from './pullRequest';
import { remotePullRequest } from '../PullsScreen';
import '../../css/base.css';
import '../../css/pulls.css';

export async function run(): Promise<string> {
  const originalBridge = window.bridge;
  const calls: { repo: string; number: number; response: ReturnType<typeof Promise.withResolvers<PullRequestConflictsDto>> }[] = [];
  const bridge = {
    fetchPrConflicts: (repo, number) => {
      const response = Promise.withResolvers<PullRequestConflictsDto>();
      calls.push({ repo, number, response });
      return response.promise;
    },
    fetchMergeMode: async () => ({ mergeQueue: true }),
  } satisfies Pick<Bridge, 'fetchPrConflicts' | 'fetchMergeMode'>;
  Object.assign(window, { bridge });
  const { host, root, dispose } = createFixtureRoot();
  host.style.width = '360px';
  const detail = (number: number) => prDetail({ repo: 'owner/repo', number, viewerCanWrite: true, mergeable: false, mergeableState: 'dirty', baseRef: 'release/next' });
  const render = (number: number, conflictFix?: ConflictFixTarget) => flushSync(() => root.render(<MergeBox key={number} pr={remotePullRequest(detail(number), 'bob')}
    detail={detail(number)} onRefresh={async () => {}} onDetailUpdate={() => {}} conflictFix={conflictFix} />));
  const click = (label: string) => {
    const target = [...host.querySelectorAll<HTMLButtonElement>('button')].find(button => button.textContent === label);
    assert(target !== undefined, `Missing button: ${label}`);
    target.click();
  };
  const reply = (files: string[]): PullRequestConflictsDto => ({ baseRef: 'release/next', files });
  const paths = () => [...host.querySelectorAll<HTMLElement>('.merge-box__file')].map(node => node.title);
  try {
    render(7);
    await settle();
    assert(calls.length === 1 && calls[0].repo === 'owner/repo' && calls[0].number === 7, 'Reads only the selected PR');
    assert(host.textContent?.includes('Checking…') === true, 'Shows a loading state');
    assert(host.textContent?.includes('Resolve conflicts first') === true, 'Conflicts block the merge and say why');
    const names = ['src/目录/' + 'long-name-'.repeat(18) + '.ts', 'file with spaces\nand newline.txt', '<img src=x onerror=alert(1)>.txt'];
    calls[0].response.resolve(reply(names));
    await settle();
    assert(JSON.stringify(paths()) === JSON.stringify(names), 'Keeps conflict paths as plain text, the full path on hover');
    assert(!host.querySelector('img'), 'File names cannot inject markup');
    assert(host.textContent?.includes('3 files') === true, 'Shows the count');
    assert(fixtureElement<HTMLElement>('.merge-box', host).scrollWidth <= 360, 'Long paths shrink with an ellipsis in a narrow panel');
    render(8);
    await settle();
    calls[1].response.reject(new Error('Watch repository to list conflicted files'));
    await settle();
    assert(host.textContent?.includes('Watch repository to list conflicted files') === true, 'Explains unavailable local code');
    [...host.querySelectorAll<HTMLButtonElement>('button')].find(button => button.textContent === 'Retry')?.click();
    await settle();
    assert(Number(calls.length) === 3 && calls[2].number === 8, 'Retry reads the files again');

    // Asking the developer agent: the PR's developer task gets the request at once, in the user's own words.
    const turns: StartAgentTurnRequest[] = [];
    const assigned: unknown[][] = [];
    const model = (id: string) => ({ id, name: 'GPT-5.6-Sol', description: '', efforts: ['medium', 'high'], defaultEffort: 'medium' });
    Object.assign(window, { bridge: { ...bridge,
      getAgentTask: async () => ({ state: 'OPEN', checkoutRemovedAt: null, developmentContinuationUnfinished: false, mutationClaim: null, version: 3 }) as AgentTaskDto,
      startAgentTurn: async (request: StartAgentTurnRequest) => { turns.push(request); return { state: 'RUNNING', knownUnsent: false } as AgentTurnDto; },
      queueAgentInput: async () => { throw new Error('A free task starts the turn instead of queueing it'); },
      assignPullRequestAgent: async (...args: unknown[]) => { assigned.push(args); return { workspaceId: 'ws', taskId: 'new-task' }; },
      getModelSettings: async () => ({
        agents: [{ type: 'DEVELOPMENT', explicit: false, configId: 'codex', label: 'Codex', model: 'codex-model', modelLabel: '5.6 Sol', effort: 'high' }],
        providers: [
          { id: 'claude', label: 'Claude', readiness: 'CLI_MISSING', version: null, diagnostic: '', capabilities: NO_AGENT_CAPABILITIES, models: [model('claude-model')], selectedModel: 'claude-model', selectedEffort: '' },
          { id: 'codex', label: 'Codex', readiness: 'READY', version: null, diagnostic: '', capabilities: NO_AGENT_CAPABILITIES, models: [model('codex-model')], selectedModel: 'codex-model', selectedEffort: 'high' },
        ],
      }) as ModelSettingsDto,
    } });
    render(9, { workspaceId: 'ws', developerTask: { workspaceId: 'ws', taskId: 'dev' }, authored: true });
    await settle();
    calls[3].response.resolve(reply(['src/A.java']));
    await settle();
    assert(host.textContent?.includes('Rebases onto release/next and resolves 1 file') === true, 'The row says what the agent will do');
    click('Fix conflicts');
    await until(() => host.textContent?.includes('Sent to the developer') === true, 'An existing developer task gets the request in one click');
    assert(turns.length === 1 && turns[0].taskId === 'dev' && turns[0].idempotencyKey.startsWith('conflict-fix:')
      && turns[0].message.startsWith('# Merge conflict fix request\n\nPull request: owner/repo#9\nBase branch: release/next\nConflicting files:\n- src/A.java\n'),
    'The request names the PR, base and files, and counts as the user\'s own words');
    assert(assigned.length === 0 && [...host.querySelectorAll('button')].some(button => button.textContent === 'Open task'), 'Sent leaves a way to the task');

    // Without a developer task, the row asks which agent starts it; a provider that is not set up stays listed, disabled.
    render(10, { workspaceId: 'ws', developerTask: null, authored: true });
    await settle();
    calls[4].response.resolve(reply(['src/A.java', 'src/B.java']));
    await settle();
    click('Fix conflicts');
    await until(() => host.querySelector('.merge-box__launch select') !== null, 'The agent choice unfolds in the row');
    const claude = host.querySelector<HTMLOptionElement>('.merge-box__launch option[value="claude"]');
    assert(claude?.disabled === true && claude.textContent?.includes('Not installed') === true, 'An unavailable provider is disabled with its status');
    assert(host.querySelector<HTMLSelectElement>('.merge-box__launch select')?.value === 'codex', 'The Development default is chosen');
    assert(fixtureElement<HTMLElement>('.merge-box', host).scrollWidth <= 360, 'The choice fits a narrow panel');
    click('Start and send');
    await until(() => turns.length === 2, 'Start creates the task and sends the request');
    assert(JSON.stringify(assigned[0]) === JSON.stringify(['ws', 'owner/repo', 10, false, { laneId: 'codex', model: 'codex-model', effort: 'high' }]),
      `The task starts on the chosen agent (${JSON.stringify(assigned[0])})`);
    assert(turns[1].taskId === 'new-task' && turns[1].message.includes('- src/A.java\n- src/B.java\n'), 'The new task gets the request');
    assert(host.querySelector('.merge-box__launch') === null && host.textContent?.includes('Sent to the developer') === true, 'The choice folds once sent');

    // Someone else's PR without a developer task: ByteQuay never pushes to their branch, so the row says so.
    render(11, { workspaceId: 'ws', developerTask: null, authored: false });
    await settle();
    const fixButton = [...host.querySelectorAll<HTMLButtonElement>('button')].find(button => button.textContent === 'Fix conflicts');
    assert(fixButton?.disabled === true && host.textContent?.includes('Only for your own pull requests') === true, 'Other people\'s PRs offer no fix');
    return 'Conflict files stay plain, narrow and retryable';
  }
  finally {
    dispose();
    Object.assign(window, { bridge: originalBridge });
  }
}
