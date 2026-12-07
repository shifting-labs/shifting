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
import { useState } from 'react';
import { flushSync } from 'react-dom';
import { createFixtureRoot } from '../../fixtures/reactFixture';
import { parseAgentSkillInput } from '../../agents/contracts';
import type { AgentSkillDto, AgentSkillInput, AgentSkillScope, Bridge } from '../../types';
import RulesPage from '../RulesPage';
import { assert, changeInput, settle, element } from '../../fixtures/harness';
import { errorMessage } from '../../errorMessage';

const FOLLOWER_LABELS: Record<AgentSkillScope, string> = { GLOBAL: 'Every agent', DEVELOPMENT: 'Development', REVIEW: 'Reviews' };
const ROW_LABELS: Record<AgentSkillScope, string> = { GLOBAL: 'Every agent and the Assistant', DEVELOPMENT: 'Development tasks', REVIEW: 'Reviews' };
const NO_WORKSPACES: { id: string; repo: string }[] = [];

/** The backend's instruction list, which the Add a rule dialog writes to itself. */
const store = { skills: [] as AgentSkillDto[], writes: [] as AgentSkillInput[] };

function installBridge(initial: AgentSkillDto[]) {
  store.skills = initial;
  store.writes = [];
  const bridge: Partial<Bridge> = {
    getAssistantPermissions: async () => ({ startTasks: false, answerTasks: false, changeWork: false, markAttention: false, changePullRequests: false,
      decideForMe: false, todayPicks: true, readAsks: true, quietFinishes: true }),
    getAgentSkills: async () => store.skills,
    addAgentSkill: async input => {
      const skill = parseAgentSkillInput(input);
      store.writes.push(skill);
      store.skills = [...store.skills, { ...skill, id: `skill-${store.skills.length}`, builtIn: false }];
      return store.skills;
    },
  };
  Object.defineProperty(window, 'bridge', { value: bridge, configurable: true, writable: true });
}

/** The shell's own save wiring around the real page. */
function Harness({ initial }: { initial: AgentSkillDto[] }) {
  const [skills, setSkills] = useState(initial);
  const save = async (input: AgentSkillInput, id: string) => {
    const skill = parseAgentSkillInput(input);
    store.writes.push(skill);
    store.skills = store.skills.map(existing => (existing.id === id ? { ...skill, id, builtIn: existing.builtIn } : existing));
    setSkills(store.skills);
  };
  return (
    <RulesPage rules={[]} skills={skills} workspaces={NO_WORKSPACES} busy={false} error={null}
      onCheck={async () => { throw new Error('No rule files here'); }} onRecord={async () => []} onSave={async () => {}} onActivate={async () => {}}
      onLevel={() => {}} onRemove={() => {}}
      onSkillSave={save}
      onSkillToggle={skill => void save({ ...skill, enabled: !skill.enabled }, skill.id)}
      onSkillRemove={skill => { store.skills = store.skills.filter(existing => existing.id !== skill.id); setSkills(store.skills); }}
      onAdded={() => { void window.bridge.getAgentSkills().then(setSkills); }} />
  );
}

function fixture(initial: AgentSkillDto[] = []) {
  installBridge(initial);
  const { host, root, dispose: disposeRoot } = createFixtureRoot();
  flushSync(() => root.render(<Harness initial={initial} />));
  const section = () => element('section[aria-label="How you work"]', host, 'The How you work section is missing');
  /** While a dialog is open it owns the controls, so "Save rule" means its button. */
  const scope = (): ParentNode => host.querySelector('.setw-dialog') ?? section();
  const followers = () => {
    const group = scope().querySelector('[role="radiogroup"][aria-label="Who follows it"]');
    assert(group !== null, 'The dialog must expose who follows the instruction');
    return [...group.querySelectorAll('button')];
  };

  return {
    rows: () => [...section().querySelectorAll('.setw-row')].map(row => row.textContent ?? ''),
    async click(label: string) {
      const button = [...scope().querySelectorAll('button')]
        .find(item => item.getAttribute('aria-label') === label || item.textContent?.trim() === label);
      assert(button !== undefined && !button.disabled, `Button ${label} must be available`);
      button.click();
      await settle();
    },
    async fill(value: string) {
      changeInput(element<HTMLTextAreaElement>('textarea[aria-label="Instruction"]', scope(), 'The instruction box is missing'), value);
      await settle();
    },
    follower(): AgentSkillScope {
      const chosen = followers().find(button => button.getAttribute('aria-checked') === 'true');
      const entry = Object.entries(FOLLOWER_LABELS).find(([, label]) => label === chosen?.textContent?.trim());
      assert(entry !== undefined, `One follower must always be chosen: ${chosen?.textContent}`);
      return entry[0] as AgentSkillScope;
    },
    async follow(next: AgentSkillScope) {
      const button = followers().find(candidate => candidate.textContent?.trim() === FOLLOWER_LABELS[next]);
      assert(button !== undefined, `${next} must be offered`);
      button.click();
      await settle();
    },
    enabled(name: string): boolean {
      const toggle = [...section().querySelectorAll('button')].find(item => item.getAttribute('aria-label') === `Enable ${name}`);
      assert(toggle !== undefined, `${name} must have an enable switch`);
      return toggle.getAttribute('aria-checked') === 'true';
    },
    dialog: () => host.querySelector('.setw-dialog'),
    dispose() { disposeRoot(); },
  };
}

/** An instruction Shifting ships, as the backend lists it. */
const SHIPPED: AgentSkillDto = { id: 'builtin-done-means-tested', name: 'Done means tested', instructions: 'When you add or change behavior, add tests that show it works.',
  enabled: true, scope: 'DEVELOPMENT', builtIn: true };

export async function run(): Promise<{ name: string; error?: string }[]> {
  const results: { name: string; error?: string }[] = [];
  const check = async (name: string, test: (view: ReturnType<typeof fixture>) => Promise<void>, initial?: AgentSkillDto[]) => {
    const view = fixture(initial);
    try { await settle(); await test(view); results.push({ name }); }
    catch (error) { results.push({ name, error: errorMessage(error) }); }
    finally { view.dispose(); }
  };

  await check('adds an instruction for each follower from Add a rule and lists who follows it', async view => {
    assert(view.rows().length === 0, 'No instructions are listed before one is added');
    for (const scope of ['GLOBAL', 'DEVELOPMENT', 'REVIEW'] as const) {
      await view.click('Add a rule');
      assert(view.dialog()?.querySelector('[role="radio"][aria-checked="true"]')?.textContent === 'How you work', 'Add a rule opens on the section’s kind');
      assert(view.follower() === 'GLOBAL', 'A new instruction is for every agent at first');
      await view.fill(`  Instructions for ${FOLLOWER_LABELS[scope]}.  `);
      if (scope !== 'GLOBAL') await view.follow(scope);
      await view.click('Save rule');
      assert(view.dialog() === null, 'Saving closes the dialog');
      assert(JSON.stringify(store.writes.at(-1)) === JSON.stringify({
        name: `Instructions for ${FOLLOWER_LABELS[scope]}`, instructions: `Instructions for ${FOLLOWER_LABELS[scope]}.`, enabled: true, scope,
      }), `${scope} reaches the save complete, named from its first line: ${JSON.stringify(store.writes.at(-1))}`);
      await settle();
      assert(view.rows().some(row => row.includes(ROW_LABELS[scope])), `The row says who follows it: ${view.rows().join(' | ')}`);
    }
    assert(view.rows().length === 3, 'The three instructions are listed');
  });

  await check('keeps who follows through edits and toggles, renames only a name taken from the text, and removes', async view => {
    await view.click('Edit Review preference');
    assert(view.follower() === 'REVIEW', 'Edit starts with the saved follower');
    await view.fill('Updated review instructions.');
    await view.click('Save rule');
    assert(store.writes.at(-1)?.scope === 'REVIEW' && store.writes.at(-1)?.instructions === 'Updated review instructions.'
      && store.writes.at(-1)?.name === 'Review preference', 'An edit keeps the follower and the name the user gave');

    await view.click('Enable Review preference');
    assert(store.writes.at(-1)?.scope === 'REVIEW' && store.writes.at(-1)?.enabled === false && !view.enabled('Review preference'), 'Turning it off keeps the follower');

    await view.click('Edit Review preference');
    await view.follow('DEVELOPMENT');
    await view.click('Save rule');
    assert(store.writes.at(-1)?.scope === 'DEVELOPMENT' && store.writes.at(-1)?.enabled === false, 'A new follower keeps it off');
    assert(view.rows().some(row => row.startsWith('Review preferenceDevelopment tasks')), `The row shows the new follower: ${view.rows().join(' | ')}`);

    await view.click('Edit Check the tests');
    await view.fill('Check the tests twice.');
    await view.click('Save rule');
    assert(store.writes.at(-1)?.name === 'Check the tests twice', 'A name taken from the instruction follows it');

    await view.click('Edit Review preference');
    await view.click('Remove rule');
    assert(view.dialog() === null && !view.rows().some(row => row.includes('Review preference')), 'Remove drops the instruction');
  }, [
    { id: 'review', name: 'Review preference', instructions: 'Original instructions.', enabled: true, scope: 'REVIEW', builtIn: false },
    { id: 'tests', name: 'Check the tests', instructions: 'Check the tests.', enabled: true, scope: 'GLOBAL', builtIn: false },
  ]);

  await check('shows a built-in instruction’s words without letting them change, and switches it off', async view => {
    assert(view.rows()[0].startsWith('Done means testedBuilt inDevelopment tasks') && view.rows()[1].startsWith('My preference'),
      `Built-in instructions come first, marked: ${view.rows().join(' | ')}`);
    await view.click('View Done means tested');
    const box = element<HTMLTextAreaElement>('textarea[aria-label="Instruction"]', view.dialog() ?? document.body, 'The instruction box is missing');
    assert(box.readOnly && box.value === SHIPPED.instructions, 'The box shows its words and can’t change them');
    assert(view.dialog()?.querySelector('[role="radiogroup"]') === null
      && ![...view.dialog()?.querySelectorAll('button') ?? []].some(button => ['Remove rule', 'Save rule'].includes(button.textContent?.trim() ?? '')), 'Nothing in it saves or removes');
    await view.click('Done');
    assert(view.dialog() === null && store.writes.length === 0, 'Done closes it and saves nothing');
    await view.click('Enable Done means tested');
    assert(JSON.stringify(store.writes.at(-1)) === JSON.stringify({ name: SHIPPED.name, instructions: SHIPPED.instructions, enabled: false, scope: 'DEVELOPMENT' })
      && !view.enabled('Done means tested'), 'Its switch turns it off with its words unchanged');
  }, [SHIPPED, { id: 'mine', name: 'My preference', instructions: 'Keep it short.', enabled: true, scope: 'GLOBAL', builtIn: false }]);

  return results;
}
