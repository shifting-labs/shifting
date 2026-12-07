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
import { flushSync } from 'react-dom';
import { assert, button, changeInput, element, settle, until } from '../../fixtures/harness';
import { createFixtureRoot } from '../../fixtures/reactFixture';
import type { BriefRulesDto, BuiltInRuleDto } from '../../artifacts/contracts';
import RulesPage from '../../settings/RulesPage';
import type { AgentSkillDto, AssistantDecisionRecordDto, AssistantPermissionsDto, Bridge } from '../../types';
import '../../index.css';

// The website's sample repository; no real repository or person appears in the movie.
const WORKSPACES = [{ id: 'ws1', repo: 'example/harbor' }];
const PERMISSIONS: AssistantPermissionsDto = {
  startTasks: false, answerTasks: false, changeWork: false, markAttention: false, changePullRequests: true, decideForMe: true,
  todayPicks: true, readAsks: true, quietFinishes: true,
};
const DECISIONS: AssistantDecisionRecordDto[] = [];
const GOOD = 'What makes a pull request good';
// The pull request rules Shifting ships, in the backend's words.
const SHIPPED: BuiltInRuleDto[] = [
  ['builtin-checks-pass', 'All CI checks pass'],
  ['builtin-tests-come-with-changes', 'New behavior and bug fixes come with tests'],
  ['builtin-no-test-removed', 'No test is deleted or skipped, unless the code it tested is gone too'],
  ['builtin-threads-resolved', 'No review thread is left open'],
  ['builtin-no-secrets', 'No keys, tokens or passwords in the changed lines'],
  ['builtin-one-change', 'It does one thing, with nothing unrelated mixed in'],
].map(([id, text]) => ({ id, text, on: true }));
// The instructions Shifting ships, by name; the movie never opens one, so their words are left short.
const SKILLS: AgentSkillDto[] = ['Done means tested', 'When an old test breaks, decide who’s right', 'Fix failures, don’t hide them', 'Say when a failure isn’t yours',
  'Fix bugs test-first', 'Follow the repository’s guide', 'Stay on the task', 'Keep secrets out']
  .map((name, index) => ({ id: `builtin-${index}`, name, instructions: name, enabled: true, scope: 'DEVELOPMENT', builtIn: true }));

const wait = (milliseconds: number) => new Promise(resolve => setTimeout(resolve, milliseconds));

/** Settings → Rules on a backend that answers at once, with Shifting's built-in rules and none of the user's own yet. */
function mount(): HTMLElement {
  const saved: BriefRulesDto = { everywhere: '', repository: '', builtIn: SHIPPED };
  window.bridge = {
    getAssistantPermissions: async () => PERMISSIONS,
    getAssistantDecisions: async () => DECISIONS,
    saveAssistantPermissions: async (next: AssistantPermissionsDto) => next,
    moveAssistantDecision: async () => DECISIONS,
    getBriefRules: async () => ({ ...saved }),
    saveBriefRules: async (_workspaceId: string, next: BriefRulesDto) => {
      // Like the backend, a built-in rule the request does not name keeps its switch.
      Object.assign(saved, { ...next, builtIn: saved.builtIn.map(rule => next.builtIn.find(named => named.id === rule.id) ?? rule) });
      return { ...saved };
    },
  } as unknown as Bridge;
  document.body.style.margin = '0';
  const { host, root } = createFixtureRoot('main');
  const nothing = async () => undefined;
  flushSync(() => root.render(<div className="setw-scroll" style={{ height: '100vh', boxSizing: 'border-box' }}>
    <RulesPage rules={[]} skills={SKILLS} workspaces={WORKSPACES} busy={false} error={null} onCheck={async () => { throw new Error('Not in this story'); }}
      onRecord={async () => []} onSave={nothing} onActivate={nothing} onLevel={() => undefined} onRemove={() => undefined} onSkillSave={nothing}
      onSkillToggle={() => undefined} onSkillRemove={() => undefined} onAdded={() => undefined} />
  </div>));
  return host;
}

async function* story(): AsyncGenerator<number> {
  const host = mount();
  const section = () => element<HTMLElement>(`section[aria-label="${GOOD}"]`, host);
  const listed = () => [...section().querySelectorAll('.setw-row')].map(row => row.textContent ?? '');
  const dialog = () => host.querySelector<HTMLDialogElement>('dialog.setw-dialog');
  const chip = (label: string) => [...dialog()?.querySelectorAll<HTMLButtonElement>('.setw-chip') ?? []].find(each => each.textContent === label);
  const items = () => [...dialog()?.querySelectorAll('[aria-label="Rules to add"] [role="listitem"]') ?? []].map(item => item.textContent);
  const field = () => element<HTMLInputElement>('input[aria-label="Rule"]', dialog() ?? host);
  // The body scrolls in a short window; keep the list and the field in view as they grow.
  const follow = () => field().scrollIntoView({ block: 'nearest' });

  await until(() => listed().length === SHIPPED.length, 'The page lists Shifting’s own rules');
  section().scrollIntoView({ block: 'start' });
  await wait(200);
  yield 1800;

  button('Enable It does one thing, with nothing unrelated mixed in', section()).click();
  await until(() => button('Enable It does one thing, with nothing unrelated mixed in', section()).getAttribute('aria-checked') === 'false', 'Its switch turns it off');
  await wait(200);
  yield 1400;

  const add = [...section().querySelectorAll('button')].find(each => each.textContent?.trim() === 'Add a rule');
  assert(add !== undefined, 'The section adds its own kind of rule');
  add.click();
  await until(() => dialog()?.querySelector('[role="radio"][aria-checked="true"]')?.textContent === 'A pull request is good if…', 'Add a rule opens on pull request rules');
  await until(() => dialog()?.textContent?.includes('5 rules count for every repository now') === true, 'The built-in rules that are on count already');
  await wait(300);
  yield 1600;

  for (const label of ['At least one approval', 'Under 500 changed lines']) {
    chip(label)?.click();
    await settle();
    follow();
    yield 1000;
  }
  changeInput(field(), 'Changes under storage/');
  await settle();
  yield 600;
  changeInput(field(), 'Changes under storage/ need a maintainer');
  await settle();
  yield 1100;
  field().dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
  await settle();
  follow();
  assert(JSON.stringify(items()) === JSON.stringify(['At least one approval', 'Under 500 changed lines', 'Changes under storage/ need a maintainer']),
    `Each picked or typed rule is its own item: ${JSON.stringify(items())}`);
  yield 1500;

  button('Remove Under 500 changed lines', dialog() ?? host).click();
  await settle();
  yield 1500;

  button('Save 2 rules', dialog() ?? host).click();
  await until(() => dialog() === null && listed().length === SHIPPED.length + 2, 'One save lists each new rule on the page');
  section().scrollIntoView({ block: 'start' });
  await wait(200);
  assert(listed().slice(SHIPPED.length).map(row => row.replace(/Every repositoryEdit$/, '')).join('|') === 'At least one approval|Changes under storage/ need a maintainer',
    `The page lists the new rules after Shifting’s own: ${listed().join(' | ')}`);
  yield 3200;
}

let movie: AsyncGenerator<number> | null = null;

/** Draws the next frame of the story and returns how long it holds, or null after the last one. */
export async function next(): Promise<number | null> {
  movie ??= story();
  const frame = await movie.next();
  return frame.done === true ? null : frame.value;
}
