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
import { flushSync } from 'react-dom';
import { LinkedWorkRequest } from '../LinkedWorkspaceWork';
import { TurnView } from '../AgentConversation';
import { AgentTaskList } from '../AgentTasksView';
import type { LinkedWorkspaceWorkDto } from '../../types';
import { ZOOM_REFERENCE, type ZoomedReference } from '../../githubReference';
import { assert, settle } from '../../fixtures/harness';
import '../../css/base.css';
import '../../css/home.css';
import '../../css/settings-window.css';

const base: LinkedWorkspaceWorkDto = {
  sourceWorkspaceId: 'repository', sourceRepository: 'owner/repository', sourceTaskId: 'source', sourceTitle: 'Investigate Iceberg upgrade', sourceTurnId: 'source-turn',
  targetTaskId: 'destination', targetWorkspaceId: 'iceberg', targetTitle: 'Check API behavior', repository: 'apache/iceberg',
  kind: 'DEPENDENCY', purpose: 'INVESTIGATE', question: 'Check whether v1.6.0 changes manifest caching for the Repository connector.',
  revision: 'v1.6.0', commit: 'a'.repeat(40), state: 'FINISHED', turnId: 'first-turn',
  result: '**Finding:** The cache now expires after the configured interval.\n\n### Commands and limitations\n\nCommands: `./gradlew :iceberg-core:test`\n\nOutcome: fixture passed.\n\nLimitations: no live catalog tested.',
  limitation: null, createdAt: '2026-01-01T00:00:00Z', archived: false, direction: 'DEPENDENCY', pullRequest: null,
  sourcePullRequest: { number: 912, title: 'Backport: Fix dynamic filter pruning when the probe side is empty', state: 'open', draft: false, checks: null, body: null },
  linkId: 'destination',
};
const body = ['Follow-up to #47755. That fix makes the planner collapse the dynamic filter to `none` when the probe side of a join returns no rows, but only a planner unit test covers it.',
  '', '## Changes', '', '- New test in `BaseConnectorTest`, skipped unless the connector supports dynamic filter pushdown', '- No production code changes',
  '', '## Testing', '', '- `./mvnw -pl plugin/connector-base test`', '- Memory and PostgreSQL connectors, run locally'].join('\n');
const fix: LinkedWorkspaceWorkDto = { ...base, purpose: 'FIX', commit: null, revision: 'default branch', result: null, targetTaskId: 'upstream', targetTitle: 'Upstream test follow-up for dynamic filter pruning',
  repository: 'query-engine/query-engine', targetWorkspaceId: 'upstream', direction: 'UPSTREAM',
  question: 'Add a connector-level test for dynamic filter pruning with an empty probe side.\n\nFile: plugin/connector-base/src/test/java/com/example/plugin/base/BaseConnectorTest.java',
  pullRequest: null };
const fixPr = { number: 48210, title: 'Cover dynamic filter pruning when the probe side is empty in connector tests', state: 'open', draft: true,
  checks: { passed: 22, failed: 0, pending: 17, skipped: 0 }, body };

const suggested: LinkedWorkspaceWorkDto = { ...base, purpose: 'FIX', commit: null, revision: 'default branch', result: null, state: 'SUGGESTED', turnId: null,
  targetTaskId: null, targetTitle: 'Not started', targetWorkspaceId: 'repository', repository: 'owner/repository', kind: 'SAME', direction: null,
  question: 'Fix time-zone parsing for pre-1970 dates on main, with a test.', linkId: 'suggested', createdAt: '7' };

export function mount() {
  const stops: unknown[][] = [];
  const answers: unknown[][] = [];
  const links = [
    { ...base, state: 'NEEDS_YOU', result: null, createdAt: '1' },
    { ...base, state: 'UNAVAILABLE', targetTaskId: null, result: null, limitation: 'Managed checkout is unavailable.', createdAt: '2' },
    { ...base, state: 'RUNNING', result: null, createdAt: '3' },
    base,
    { ...base, state: 'STOPPED', result: null, createdAt: '4' },
    { ...fix, createdAt: '5', pullRequest: fixPr },
    { ...fix, targetTaskId: 'merged', createdAt: '6', pullRequest: { ...fixPr, number: 48001, state: 'merged', draft: false } },
    suggested,
  ];
  Object.defineProperty(window, 'bridge', { configurable: true, value: {
    getLinkedWorkspaceWork: async () => links,
    getAgentRuntimeStopImpact: async (...args: unknown[]) => { stops.push(args); return { generation: 'expected-generation' }; },
    stopAgentRuntime: async (...args: unknown[]) => { stops.push(args); },
    startLinkedWork: async (...args: unknown[]) => { answers.push(['start', ...args]); return suggested; },
    declineLinkedWork: async (...args: unknown[]) => { answers.push(['decline', ...args]); return suggested; },
  } });
  const host = document.createElement('main');
  host.style.cssText = 'max-width:1080px;margin:20px auto';
  document.body.append(host);
  const root = createRoot(host);
  flushSync(() => root.render(<AgentTaskList workspaceId="repository" repository="owner/repository" tasks={[]} loading={false} error={null}
    laneId="codex" providers={[]} models={[]} selection={null} draft="" blocker={null} initialType="linked"
    onDraftChange={() => {}} onSelectProvider={() => {}} onSelectModel={() => {}} onCreate={() => {}} onOpenTask={() => {}} />));
  return { host, stops, answers, showRequest: () => flushSync(() => root.render(<TurnView
    turn={{ turnId: 'first-turn', ordinal: 1, blocks: [], answer: null, startedAt: null, endedAt: null, outcome: null,
      users: [{ id: 'request', text: 'Raw generated instructions', attachments: [], delivery: 'TURN', at: '2026-01-01T12:00:00Z' }] }}
    first={true} open={false} now={0} models={[]} durableTurns={{}} activityChoice={{}} previews={{}} agentLabels={{}}
    onToggle={() => {}} onToggleActivity={() => {}} turnRequest={prompt => <LinkedWorkRequest work={base} prompt={prompt} />} />)), close: () => { flushSync(() => root.unmount()); host.remove(); } };
}

function card(host: HTMLElement, text: string): HTMLElement {
  const found = [...host.querySelectorAll<HTMLElement>('.linked-card')].find(each => each.textContent?.includes(text));
  assert(found !== undefined, `Card for ${text}`);
  return found;
}

export async function run() {
  const view = mount();
  const zooms: ZoomedReference[] = [];
  const listen = (event: Event) => zooms.push((event as CustomEvent<ZoomedReference>).detail);
  window.addEventListener(ZOOM_REFERENCE, listen);
  try {
    await settle();
    assert(view.host.textContent?.includes('Linked work'), 'Existing Tasks sub-tab');
    assert(![...view.host.querySelectorAll('button')].some(button => button.textContent?.includes('New task')), 'No task creation button for linked work');
    assert(view.host.querySelectorAll('.linked-card').length === 8, 'Every saved link shown');
    assert([...view.host.querySelectorAll('.linked-work-list h3')].map(heading => heading.textContent?.trim()).join(',') === 'Needs you 2,Suggested 1,Running 1,Finished 3,Stopped 1', 'Prototype groups and counts');

    const offer = card(view.host, suggested.question);
    assert(offer.querySelector('.linked-dir')?.textContent === 'Same repo' && offer.textContent?.includes('Suggested') === true, 'A suggestion names itself');
    const offerButtons = [...offer.querySelectorAll<HTMLButtonElement>('button')].map(button => button.textContent);
    assert(offerButtons.join('|') === 'Not now|Start task', `Only the two answers (${offerButtons.join('|')})`);
    assert(offer.querySelector('.sh-btn.is-primary')?.textContent === 'Start task', 'Start task is the primary action');
    [...offer.querySelectorAll<HTMLButtonElement>('button')].find(button => button.textContent === 'Not now')?.click(); await settle();
    [...offer.querySelectorAll<HTMLButtonElement>('button')].find(button => button.textContent === 'Start task')?.click(); await settle();
    assert(JSON.stringify(view.answers) === JSON.stringify([['decline', 'repository', 'suggested'], ['start', 'repository', 'suggested']]),
      'Both answers go to the link in the source workspace');
    assert(view.host.querySelector('a[href="#/workspaces/repository/tasks/agent/source"]') !== null, 'Source conversation link');

    const draft = card(view.host, '#48210');
    assert(draft.querySelector('.linked-dir')?.textContent === 'Upstream', 'Direction names where the repository sits');
    assert(draft.querySelector('.linked-dir')?.getAttribute('title') === 'query-engine/query-engine is upstream of owner/repository', 'Direction sentence on hover');
    assert(draft.querySelector('.linked-card__pr')?.textContent === '#48210 Cover dynamic filter pruning when the probe side is empty in connector tests', 'PR leads the card');
    assert(draft.querySelector('.pr-counts')?.getAttribute('title') === '22 passed, 17 running', 'Checks as counts, zeros hidden');
    assert(draft.textContent?.includes('Draft') === true, 'Draft state chip');
    assert(draft.querySelector('.fold-text__body.is-folded') !== null, 'Description starts folded');
    const more = [...draft.querySelectorAll<HTMLButtonElement>('button')].find(button => button.textContent === 'Show more');
    assert(more !== undefined, 'Show more for a long description');
    more.click(); await settle();
    assert(draft.querySelector('.fold-text__body.is-folded') === null && draft.querySelector('.agt-markdown code') !== null, 'Description unfolds in place as Markdown');
    assert(draft.querySelector('.linked-card__request') === null, 'Request starts hidden');
    [...draft.querySelectorAll<HTMLButtonElement>('button')].find(button => button.textContent === 'Request')?.click(); await settle();
    assert(draft.querySelector('.linked-card__request pre')?.textContent === fix.question, 'Request unfolds the exact request');
    assert(zooms.length === 0, 'Folding never opens anything');
    draft.querySelector<HTMLButtonElement>('.linked-card__pr')?.click();
    [...draft.querySelectorAll<HTMLButtonElement>('button')].find(button => button.textContent === 'Open task')?.click();
    assert(JSON.stringify(zooms) === JSON.stringify([{ kind: 'pull', repo: 'query-engine/query-engine', number: 48210, workspaceId: 'upstream' },
      { kind: 'task', workspaceId: 'upstream', taskId: 'upstream', from: 'Investigate Iceberg upgrade' }]), 'PR and task open over the current task');

    const merged = card(view.host, '#48001');
    assert(merged.classList.contains('is-merged') && merged.textContent?.includes('Merged') === true && merged.querySelector('.fold-text') === null, 'Merged work is one line');
    const unavailable = card(view.host, 'Managed checkout is unavailable.');
    assert(unavailable.querySelector('a.sh-btn')?.textContent === 'Open repository settings', 'Unavailable recovery link');
    const finished = [...view.host.querySelectorAll<HTMLElement>('.linked-card.is-done')].find(each => each.querySelector('.linked-card__result') !== null);
    assert(finished?.querySelector('.linked-card__result strong')?.textContent === 'Finding:', 'Actual rendered Markdown result');
    [...finished.querySelectorAll<HTMLButtonElement>('button')].find(button => button.textContent === 'Commands and limitations')?.click(); await settle();
    assert(finished.textContent?.includes('Limitations: no live catalog tested.'), 'Result limitations preserved');
    const needsYou = view.host.querySelector<HTMLElement>('.linked-card.is-warn');
    assert(needsYou?.querySelector('.sh-btn.is-primary')?.textContent === 'Answer', 'Needs you makes Answer the primary action');
    const stop = [...view.host.querySelectorAll<HTMLButtonElement>('.linked-card.is-live button')].find(button => button.textContent === 'Stop');
    assert(stop !== undefined, 'Stop action');
    stop.click(); await settle();
    assert(JSON.stringify(view.stops) === JSON.stringify([['destination', 'iceberg'], ['destination', 'iceberg', 'expected-generation']]), 'Reuse version-guarded destination Stop');
    view.host.style.width = '560px'; await settle();
    const wide = [...view.host.querySelectorAll<HTMLElement>('.linked-card')].filter(each => each.scrollWidth > each.clientWidth);
    assert(wide.length === 0, `No card scrolls sideways at 560px (${wide.length})`);
    view.host.style.width = '';
    view.showRequest(); await settle();
    const row = view.host.querySelector('.agt-instruction');
    assert(row?.querySelector('.agt-instruction__action')?.textContent === 'Investigation request from', 'Request row names its purpose');
    assert(row.querySelector('.agt-instruction__topic')?.textContent === 'owner/repository', 'Request row names the source repository');
    assert(row.querySelector<HTMLElement>('.agt-instruction__content')?.hidden === true, 'The prompt starts folded');
    zooms.length = 0;
    const links = [...row.querySelectorAll<HTMLButtonElement>('.agt-instruction__link')];
    assert(links.map(link => link.textContent).join('|') === 'Investigate Iceberg upgrade|#912', 'Links back to the starting task and its PR');
    links.forEach(link => link.click());
    assert(JSON.stringify(zooms) === JSON.stringify([{ kind: 'task', workspaceId: 'repository', taskId: 'source', from: 'Check API behavior' },
      { kind: 'pull', repo: 'owner/repository', number: 912, workspaceId: 'repository' }]), 'Links open over the task instead of leaving it');
    assert(row.querySelector<HTMLElement>('.agt-instruction__content')?.hidden === true, 'A link does not unfold the prompt');
    row.querySelector<HTMLButtonElement>('.agt-instruction__toggle')?.click(); await settle();
    assert(row.querySelector<HTMLElement>('.agt-instruction__content')?.hidden === false, 'The rest of the row unfolds the prompt');
    assert(row.querySelector('.agt-instruction__prompt pre')?.textContent === 'Raw generated instructions', 'Unfolds the exact prompt the agent received');
    assert(row.querySelector('.agt-instruction__meta')?.textContent?.includes('Investigation at v1.6.0 · commit aaaaaaaaaaaa') === true, 'Meta names revision and commit');
    assert(row.scrollWidth <= row.clientWidth, 'Row never scrolls sideways');
    return [{ name: 'linked-work groups, links, results and Stop' }];
  } finally { window.removeEventListener(ZOOM_REFERENCE, listen); view.close(); }
}
