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
import type { BriefRulesDto } from '../../artifacts/contracts';
import type {
  AgentRuleAction, AgentRuleAgreement, AgentRuleDefinitionDto, AgentRuleDto, AgentRuleEvent, AgentRuleRunDto, AssistantDecisionRecordDto, AssistantPermissionsDto, Bridge,
} from '../../types';
import RulesPage from '../RulesPage';
import { assert, changeInput, element, settle } from '../../fixtures/harness';
import { errorMessage } from '../../errorMessage';

const RULE = `---
name: Review PRs that need me
when: review-requested
repositories: [acme/warehouse]
does: review
agrees-when: reviewed
---
Review it for correctness first, then nits. Draft comments only.`;

const NOT_A_RULE = 'Add a "does" line to the header';

const SUGGESTIONS: AgentRuleRunDto[] = [
  { subject: 'acme/warehouse#4533', title: 'Cache block reads', occurredAt: '2026-11-05T11:00:00Z', verdict: 'PENDING', suggestion: true, authorization: null, outcome: null, skipped: 'Daily limit' },
  { subject: 'acme/warehouse#4532', title: 'Retry flaky uploads', occurredAt: '2026-11-05T10:00:00Z', verdict: 'EDITED', suggestion: true, authorization: null, outcome: null, skipped: null },
  { subject: 'acme/warehouse#4531', title: 'Split the storage writer', occurredAt: '2026-11-05T09:00:00Z', verdict: 'DISAGREED', suggestion: true, authorization: null, outcome: null, skipped: null },
];

const RUNS: AgentRuleRunDto[] = [
  { subject: 'acme/warehouse#4524', title: 'Cache block reads', occurredAt: '2026-11-04T09:00:00Z', verdict: 'PENDING', suggestion: false, authorization: null, outcome: null, skipped: null },
  { subject: 'acme/warehouse#4523', title: 'Retry flaky uploads', occurredAt: '2026-11-03T16:00:00Z', verdict: 'DISAGREED', suggestion: false, authorization: null, outcome: null, skipped: null },
  // At Suggest it would have prepared this review, but the user is growing there, so it only watched and the user's own review agreed.
  { subject: 'acme/warehouse#4522', title: 'Split the storage writer', occurredAt: '2026-11-03T12:00:00Z', verdict: 'AGREED', suggestion: false, authorization: null, outcome: null,
    skipped: 'You’re growing in plugin/storage (Contributor, rising), so it only watched' },
  { subject: 'acme/warehouse#4521', title: 'Fix the page cache', occurredAt: '2026-11-03T10:00:00Z', verdict: 'AGREED', suggestion: false, authorization: null, outcome: null, skipped: null },
];

/** The backend's reading, reduced to what these scenarios use: a name line, and refusal without a "does" line. */
function read(text: string): AgentRuleDefinitionDto {
  if (!text.includes('\ndoes:')) throw new Error(NOT_A_RULE);
  return {
    name: /^name: (.+)$/m.exec(text)?.[1] ?? 'Unnamed', event: 'REVIEW_REQUESTED', repositories: ['acme/warehouse'], paths: [], labels: [],
    authors: [], hosts: [], operations: [], ownedLines: false, action: 'REVIEW', agreement: 'REVIEWED', withinDays: 3, body: 'Review it.',
  };
}

function saved(id: string, text: string, paused = false): AgentRuleDto {
  return { id, version: 1, text, mode: 'OBSERVE', paused, recordSince: '2026-11-03T08:00:00Z', rule: read(text), runs: 0, agreed: 0, edited: 0, disagreed: 0, builtIn: false,
    suggestable: false, answeredSince: 0 };
}

/** A rule Shifting ships, as the backend lists it. */
function shipped(id: string, name: string, event: AgentRuleEvent, action: AgentRuleAction, agreement: AgentRuleAgreement): AgentRuleDto {
  const text = `---\nname: ${name}\nwhen: ${event}\ndoes: ${action}\nagrees-when: ${agreement}\n---\nDo it well.`;
  return { ...saved(id, text), builtIn: true, rule: { ...read(text), name, event, action, agreement, repositories: [] } };
}

const BUILT_INS = [
  shipped('builtin-prepare-reviews', 'Prepare reviews', 'REVIEW_REQUESTED', 'REVIEW', 'REVIEWED'),
  shipped('builtin-assigned-issues', 'Start on assigned issues', 'ISSUE_ASSIGNED', 'TASK', 'STARTED_TASK'),
  shipped('builtin-merge-when-ready', 'Merge when ready', 'PULL_REQUEST_READY', 'MERGE', 'MERGED'),
  shipped('builtin-hand-off-chores', 'Hand off chores', 'CHORE_WAITING', 'FIX', 'UPDATED_BRANCH'),
  shipped('builtin-check-tasks', 'Check finished tasks', 'TASK_READY', 'CHECK', 'ASKED_FOR_CHANGES'),
];

const PERMISSIONS: AssistantPermissionsDto = {
  startTasks: false, answerTasks: false, changeWork: false, markAttention: false, changePullRequests: true, decideForMe: true,
  todayPicks: true, readAsks: true, quietFinishes: true,
};
const DECISIONS: AssistantDecisionRecordDto[] = [{ kind: 'PUSH', level: 'ACT', cap: 'ACT', compared: 4, agreed: 4, acted: 2, wrong: 0, ready: false }];

const WORKSPACES = [{ id: 'ws-1', repo: 'acme/warehouse' }, { id: 'ws-2', repo: 'acme/api' }];
// Two of the pull request rules Shifting ships, as the backend lists them.
const SHIPPED_RULES = [{ id: 'builtin-checks-pass', text: 'All CI checks pass' }, { id: 'builtin-threads-resolved', text: 'No review thread is left open' }];

/**
 * The backend behind the page, so a scenario sees each save it sends: the Assistant's switches behind the built-in rows, the rule files
 * the Add a rule form writes, and the brief's list for every repository beside each repository's own.
 */
const backend = { permissions: PERMISSIONS, saved: [] as AssistantPermissionsDto[], added: [] as string[], everywhere: '', repository: {} as Record<string, string>,
  off: [] as string[] };

function installBridge() {
  Object.assign(backend, { permissions: PERMISSIONS, saved: [], added: [], everywhere: 'At least one approval', repository: { 'ws-2': 'Under 500 changed lines' }, off: [] });
  const rules = (id: string): BriefRulesDto => ({ everywhere: backend.everywhere, repository: backend.repository[id] ?? '',
    builtIn: SHIPPED_RULES.map(rule => ({ ...rule, on: !backend.off.includes(rule.id) })) });
  const bridge: Partial<Bridge> = {
    getAssistantPermissions: async () => backend.permissions,
    saveAssistantPermissions: async next => { backend.saved.push(next); backend.permissions = next; return next; },
    getAssistantDecisions: async () => DECISIONS,
    moveAssistantDecision: async () => DECISIONS,
    addAgentRule: async text => { read(text); backend.added.push(text); return []; },
    getBriefRules: async id => rules(id),
    saveBriefRules: async (id, next) => {
      backend.everywhere = next.everywhere;
      backend.repository[id] = next.repository;
      // Like the backend, a built-in rule the request does not name keeps its switch.
      for (const rule of next.builtIn) backend.off = [...backend.off.filter(each => each !== rule.id), ...rule.on ? [] : [rule.id]];
      return rules(id);
    },
  };
  Object.defineProperty(window, 'bridge', { value: bridge, configurable: true, writable: true });
}

/** The shell's own save wiring around the real page, with a backend that answers at once. */
function Harness({ initial }: { initial: AgentRuleDto[] }) {
  const [rules, setRules] = useState(initial);
  return (
    <RulesPage
      rules={rules}
      skills={[]}
      workspaces={WORKSPACES}
      onSkillSave={async () => {}}
      onSkillToggle={() => {}}
      onSkillRemove={() => {}}
      onAdded={kind => { if (kind === 'act') setRules(current => [...current, saved(`rule-${current.length}`, backend.added.at(-1) ?? '')]); }}
      busy={false}
      error={null}
      onCheck={async text => read(text)}
      onRecord={async id => (id === 'rule-1' ? RUNS : id === 'rule-3' ? SUGGESTIONS : id === 'rule-4' ? [{ ...SUGGESTIONS[0],
        authorization: { ruleId: 'rule-4', ruleName: 'Review PRs that need me', ruleVersion: 2 }, outcome: null }] : [])}
      onSave={async (text, id) => {
        read(text);
        setRules(current => (id === null ? [...current, saved(`rule-${current.length}`, text)]
          : current.map(rule => (rule.id === id ? saved(id, text, rule.paused) : rule))));
      }}
      onActivate={async rule => {
        assert(rule.version === 1, 'Activation binds the reviewed revision');
        setRules(current => current.map(each => each.id === rule.id ? { ...each, mode: 'AUTO', version: 2, paused: false } : each));
      }}
      onLevel={(rule, level) => setRules(current => current.map(each => each.id !== rule.id ? each
        : level === 'OFF' ? { ...each, paused: true } : { ...each, paused: false, mode: level === 'WATCH' ? 'OBSERVE' : 'SUGGEST' }))}
      onRemove={rule => setRules(current => current.filter(each => each.id !== rule.id))}
    />
  );
}

function fixture(initial: AgentRuleDto[] = []) {
  installBridge();
  const { host, root, dispose } = createFixtureRoot();
  flushSync(() => root.render(<Harness initial={initial} />));
  // While a dialog is open it owns the controls, so "Save rule" means its button.
  const scope = (): ParentNode => host.querySelector('.setw-dialog') ?? host;
  const assistantRows = () => [...host.querySelectorAll('section[aria-label="What the Assistant does"] .setw-row')];
  // Built-in rows carry their badge, and Decide for me's kinds sit under it.
  const shipped = (row: Element) => row.querySelector('.setw-badge') !== null || row.closest('.setw-decide-kinds') !== null;
  return {
    // The user's own rules, listed after the built-in ones.
    rows: () => assistantRows().filter(row => !shipped(row)).map(row => row.textContent ?? ''),
    builtIns: () => assistantRows().filter(shipped).map(row => row.textContent ?? ''),
    standards: () => [...host.querySelectorAll('section[aria-label="What makes a pull request good"] .setw-row')].map(row => row.textContent ?? ''),
    /** A button in one section of the page, such as its own Add a rule. */
    async clickIn(section: string, label: string) {
      const button = [...element(`section[aria-label="${section}"]`, host).querySelectorAll('button')].find(item => item.textContent?.trim() === label);
      assert(button !== undefined && !button.disabled, `${section} must offer ${label}`);
      button.click();
      await settle();
    },
    field: <T extends HTMLInputElement | HTMLSelectElement>(label: string) => element<T>(`[aria-label="${label}"]`, scope(), `${label} is missing`),
    async choose(label: string, value: string) {
      const select = element<HTMLSelectElement>(`select[aria-label="${label}"]`, scope(), `${label} is missing`);
      Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype, 'value')?.set?.call(select, value);
      select.dispatchEvent(new Event('change', { bubbles: true }));
      await settle();
    },
    async fill(label: string, value: string) {
      changeInput(element<HTMLInputElement>(`[aria-label="${label}"]`, scope(), `${label} is missing`), value);
      await settle();
    },
    // A rule's level, or an on/off feature's state, as its drop-down shows it.
    level: (label: string) => host.querySelector(`button[aria-label="${label}"] .setw-pill-label`)?.textContent ?? null,
    /** The drop-down's choices: each one's name, what it says, and whether it can be picked. */
    async options(label: string): Promise<[string, string, boolean][]> {
      const pill = element<HTMLButtonElement>(`button[aria-label="${label}"]`, host, `${label} is missing`);
      pill.click();
      await settle();
      const items = [...pill.parentElement?.querySelectorAll<HTMLButtonElement>('.setw-menu-item') ?? []].map(item => [
        item.querySelector('.setw-menu-label')?.firstChild?.textContent ?? '', item.querySelector('.setw-menu-desc')?.textContent ?? '', !item.disabled] as [string, string, boolean]);
      pill.click();
      await settle();
      return items;
    },
    async pick(label: string, option: string) {
      const pill = element<HTMLButtonElement>(`button[aria-label="${label}"]`, host, `${label} is missing`);
      assert(!pill.disabled, `${label} must be available`);
      pill.click();
      await settle();
      const item = [...pill.parentElement?.querySelectorAll<HTMLButtonElement>('.setw-menu-item') ?? []]
        .find(each => each.querySelector('.setw-menu-label')?.firstChild?.textContent === option);
      assert(item !== undefined && !item.disabled, `${label} offers ${option}`);
      item.click();
      await settle();
    },
    dialog: () => host.querySelector('.setw-dialog'),
    said: () => host.querySelector('[aria-label="What the rule says"]')?.textContent ?? null,
    alert: () => scope().querySelector('[role="alert"]')?.textContent ?? null,
    record: () => [...scope().querySelectorAll('.setw-rule-run')]
      .map(run => `${run.querySelector('[role="img"]')?.getAttribute('aria-label')} ${run.textContent}`),
    async click(label: string) {
      const button = [...scope().querySelectorAll('button')]
        .find(item => item.getAttribute('aria-label') === label || item.textContent?.trim() === label);
      assert(button !== undefined && !button.disabled, `Button ${label} must be available`);
      button.click();
      await settle();
    },
    async type(value: string) {
      changeInput(element<HTMLTextAreaElement>('textarea[aria-label="Rule text"]', scope(), 'The rule box is missing'), value);
      await settle();
    },
    text: () => element<HTMLTextAreaElement>('textarea[aria-label="Rule text"]', scope(), 'The rule box is missing').value,
    dispose,
  };
}

export async function run(): Promise<{ name: string; error?: string }[]> {
  const results: { name: string; error?: string }[] = [];
  const check = async (name: string, test: (view: ReturnType<typeof fixture>) => Promise<void>, initial?: AgentRuleDto[]) => {
    const view = fixture(initial);
    try { await settle(); await test(view); results.push({ name }); }
    catch (error) { results.push({ name, error: errorMessage(error) }); }
    finally { view.dispose(); }
  };

  await check('pastes a rule, shows what it says, and saves it at Watch', async view => {
    assert(view.rows().length === 0, 'No rules are listed before one is saved');
    await view.click('Add a rule');
    await view.click('Paste a rule file');
    await view.type(RULE);
    await view.click('Check rule');
    const said = view.said();
    assert(said?.includes('When: A review is requested from you · in acme/warehouse') === true
      && said.includes('Does: Reviews the pull request') && said.includes('Agrees when you review it within 3 days'), `Check rule shows what the rule says: ${said}`);
    await view.type(`${RULE}\nNever post.`);
    assert(view.said() === null, 'Editing the text clears a check of the text before it');
    await view.click('Save rule');
    assert(view.dialog() === null, 'Saving closes the box');
    assert(view.rows().length === 1 && view.rows()[0].includes('Review PRs that need me') && view.rows()[0].includes('A review is requested from you')
      && view.level('Review PRs that need me level') === 'Watch', `The saved rule is listed at Watch: ${view.rows().join(' | ')}`);
  });

  await check('says why a text is not a rule, on Check and on Save', async view => {
    await view.click('Add a rule');
    await view.click('Paste a rule file');
    await view.type(RULE.replace('does: review\n', ''));
    await view.click('Check rule');
    assert(view.alert()?.includes(NOT_A_RULE) === true && view.said() === null, `Check rule says why: ${view.alert()}`);
    await view.click('Save rule');
    assert(view.dialog() !== null && view.alert()?.includes(NOT_A_RULE) === true, 'A refused save keeps the box open with the reason');
    assert(view.rows().length === 0, 'Nothing was saved');
  });

  await check('turns a saved rule off and on, edits and removes it', async view => {
    await view.pick('Review PRs that need me level', 'Off');
    assert(view.level('Review PRs that need me level') === 'Off', `Off shows on the row: ${view.rows()[0]}`);
    await view.pick('Review PRs that need me level', 'Watch');
    assert(view.level('Review PRs that need me level') === 'Watch', 'Watch runs it again');
    await view.click('Edit Review PRs that need me');
    assert(view.text() === RULE, 'Edit opens the saved text');
    await view.type(RULE.replace('need me', 'ask for me'));
    await view.click('Save rule');
    assert(view.rows().length === 1 && view.rows()[0].includes('Review PRs that ask for me'), `The edit is saved: ${view.rows().join(' | ')}`);
    await view.click('Edit Review PRs that ask for me');
    await view.click('Remove rule');
    assert(view.rows().length === 0 && view.dialog() === null, 'Remove deletes the rule and closes the box');
  }, [saved('rule-1', RULE)]);

  await check('shows a rule\'s record on its row and each run in its box', async view => {
    assert(view.rows()[0].includes('A review is requested from you · 4 runs · 67% agree') && view.level('Review PRs that need me level') === 'Watch',
      `The row counts the record: ${view.rows()[0]}`);
    await view.click('Edit Review PRs that need me');
    const record = view.record();
    assert(record.length === 4 && record[0].startsWith('Waiting for you acme/warehouse#4524Cache block reads')
      && record[1].startsWith('You did not, in time acme/warehouse#4523') && record[3].startsWith('You agreed acme/warehouse#4521')
      && record[2].startsWith('You agreed · You’re growing in plugin/storage (Contributor, rising), so it only watched acme/warehouse#4522'),
    `The box lists each run with what you did: ${record.join(' | ')}`);
    await view.click('Cancel');
    await view.click('Edit Review PRs that ask for me');
    assert(view.record().length === 0, 'A rule with no runs shows no record');
  }, [{ ...saved('rule-1', RULE), runs: 4, agreed: 2, disagreed: 1 }, saved('rule-2', RULE.replace('need me', 'ask for me'))]);

  await check('moves a rule in Suggest back to Watch and shows what you did with its suggestions', async view => {
    assert(view.rows()[0].includes('A review is requested from you · 3 runs · 0% agree') && view.level('Review PRs that suggest level') === 'Suggest',
      `The row shows the rule in Suggest: ${view.rows()[0]}`);
    await view.click('Edit Review PRs that suggest');
    const record = view.record();
    assert(record.length === 3 && record[0].startsWith('Daily limit acme/warehouse#4533') && record[1].startsWith('You changed it first acme/warehouse#4532')
      && record[2].startsWith('You did not take it acme/warehouse#4531'),
    `The box shows a skipped suggestion's reason, an edited one and one turned down: ${record.join(' | ')}`);
    assert(!(view.dialog()?.textContent ?? '').includes('Move down'), 'The box no longer moves the rule; its level does');
    await view.click('Cancel');
    await view.pick('Review PRs that suggest level', 'Watch');
    assert(view.level('Review PRs that suggest level') === 'Watch', `Watch moves it back down: ${view.rows()[0]}`);
    // A rule still earning Suggest offers it greyed out, saying how far along it is.
    const choices = await view.options('Review PRs that need me level');
    assert(JSON.stringify(choices) === JSON.stringify([['Off', 'Paused: records nothing, does nothing', true], ['Watch', 'Only records what it would have done', true],
      ['Suggest', 'After 10 answered runs, 80% agreeing · 0 of 10 so far', false], ['Act', 'Does it on its own; you confirm first', true]]),
    `Each level says what it means, and Suggest waits on the record: ${JSON.stringify(choices)}`);
  }, [{ ...saved('rule-3', RULE.replace('need me', 'suggest')), mode: 'SUGGEST', suggestable: true, runs: 3, edited: 1, disagreed: 1 }, saved('rule-1', RULE)]);

  await check('activates only the reviewed revision and returns edits to Watch', async view => {
    assert(view.level('Review PRs that need me level') === 'Watch', 'A learned rule is not active');
    await view.pick('Review PRs that need me level', 'Act');
    assert(view.dialog()?.querySelector('[aria-label="Authorization scope"]')?.textContent?.includes('acme/warehouse'), 'Activation presents its repository scope');
    assert(view.dialog()?.textContent?.includes('without another approval card'), 'Activation explains automatic authority');
    await view.click('Cancel');
    assert(view.level('Review PRs that need me level') === 'Watch', 'Cancelling grants no authority');
    await view.pick('Review PRs that need me level', 'Act');
    await view.click('Activate rule');
    assert(view.dialog() === null && view.level('Review PRs that need me level') === 'Act', 'The explicit authorization activates the saved revision');
    await view.click('Edit Review PRs that need me');
    assert(view.dialog()?.textContent?.includes('Editing an active rule returns it to Watch'), 'Editing discloses that the authorization will stop');
    await view.type(`${RULE}\nCheck retry handling.`);
    await view.click('Save rule');
    assert(view.level('Review PRs that need me level') === 'Watch', 'Changed instructions need fresh activation');
    // Off is a pause, and coming back to Act from it asks again.
    await view.pick('Review PRs that need me level', 'Off');
    await view.pick('Review PRs that need me level', 'Act');
    assert(view.dialog()?.querySelector('[aria-label="Authorization scope"]') !== null, 'Back from Off, Act shows what it may do again');
    await view.click('Cancel');
    assert(view.level('Review PRs that need me level') === 'Off', 'Cancelling keeps it off');
  }, [saved('rule-1', RULE)]);

  await check('opens the Activate dialog for the rule an Assistant card asks about, and lets the card ask again', async view => {
    try {
      // The card's Review and activate opens this page at `?activate=<id>`, here while the page is already open.
      window.location.hash = '#/settings/agents/rules?activate=rule-3';
      await settle();
      assert(view.dialog()?.querySelector('[aria-label="Authorization scope"]')?.textContent?.includes('Review PRs that need me'),
        'The card opens the rule’s own Activate dialog');
      await view.click('Cancel');
      assert(view.dialog() === null && window.location.hash === '#/settings/agents/rules' && view.level('Review PRs that need me level') === 'Suggest',
        `Cancelling grants nothing and drops the request: ${window.location.hash}`);
      window.location.hash = '#/settings/agents/rules?activate=rule-3';
      await settle();
      await view.click('Activate rule');
      assert(view.dialog() === null && view.level('Review PRs that need me level') === 'Act', 'The explicit click activates the reviewed revision');
    }
    finally { window.location.hash = ''; }
  }, [{ ...saved('rule-3', RULE), mode: 'SUGGEST', suggestable: true }]);

  await check('shows an active rule’s skipped work with its reason and authorization', async view => {
    await view.click('Edit Review PRs that need me');
    assert(view.record()[0]?.startsWith('Skipped: Daily limit under Review PRs that need me'), 'A budget skip names the reason instead of suggesting agreement or success');
  }, [{ ...saved('rule-4', RULE), mode: 'AUTO', version: 2, runs: 1 }]);

  await check('distinguishes a merge rule’s prose notes from enforced conditions', async view => {
    await view.pick('Review PRs that need me level', 'Act');
    const scope = view.dialog()?.querySelector('[aria-label="Authorization scope"]')?.textContent ?? '';
    assert(scope.includes('Notes (not enforced)Only on Fridays.') && scope.includes('Conditions written in notes are not enforced.'),
      'Activation says the prose timing condition is not executable policy');
    await view.click('Cancel');
  }, [{ ...saved('rule-5', RULE), rule: { ...read(RULE), event: 'PULL_REQUEST_READY', action: 'MERGE', agreement: 'MERGED', body: 'Only on Fridays.' } }]);

  await check('lists the built-in rules first, each with a drop-down that turns it off and on again', async view => {
    const rows = view.builtIns();
    assert(rows.length === 10 && rows[0].startsWith('Today’s picksBuilt inEach morning') && rows[1].startsWith('Read what people askBuilt in')
      && rows[2].startsWith('Decide for meBuilt in') && rows[3].startsWith('Pushes') && rows[4].startsWith('Quiet finishesBuilt in')
      && rows[5].includes('Prepare reviewsBuilt inA review is requested from you · prepares a review, drafts only')
      && rows[7].includes('Merge when readyBuilt inYour pull request is approved and checks pass · merges it')
      && rows[8].includes('Hand off choresBuilt inYour pull request has failing checks or a conflict · hands the fix to its task')
      && rows[9].includes('Check finished tasksBuilt inA task says its work is ready · sends back what breaks your rules')
      && ['Prepare reviews', 'Start on assigned issues', 'Merge when ready', 'Hand off chores', 'Check finished tasks'].every(name => view.level(`${name} level`) === 'Watch'),
    `The Assistant's own rules come first, then the rule files: ${rows.join(' | ')}`);
    assert(view.rows().length === 0, `Your own sections list none of them: ${view.rows().join(' | ')}`);
    // Each offers only the levels it can reach: an issue's task never acts, and a merge or a hand-off has nothing to prepare.
    const names = async (label: string) => (await view.options(label)).map(([name]) => name).join('|');
    assert(await names('Start on assigned issues level') === 'Off|Watch|Suggest' && await names('Merge when ready level') === 'Off|Watch|Act'
      && await names('Hand off chores level') === 'Off|Watch|Act' && await names('Check finished tasks level') === 'Off|Watch|Act', 'Each rule offers the levels it can reach');
    await view.pick('Run Quiet finishes', 'Off');
    assert(backend.saved.at(-1)?.quietFinishes === false && backend.saved.at(-1)?.decideForMe === true && view.level('Run Quiet finishes') === 'Off',
      'Turning Quiet finishes off saves only that setting');
    await view.pick('Run Quiet finishes', 'On');
    assert(backend.saved.at(-1)?.quietFinishes === true && view.level('Run Quiet finishes') === 'On', 'It turns on again');
    await view.pick('Run Decide for me', 'Off');
    assert(!view.builtIns().some(row => row.startsWith('Pushes')), 'Decide for me off hides its kinds');
    await view.pick('Prepare reviews level', 'Off');
    assert(view.level('Prepare reviews level') === 'Off', 'A built-in rule turns off like your own');
    await view.pick('Hand off chores level', 'Act');
    const scope = view.dialog()?.querySelector('[aria-label="Authorization scope"]')?.textContent ?? '';
    assert(scope.includes('Authorizes: Sends the fix to your pull request’s task') && scope.includes('The task still asks before it pushes'),
      `Activating the chore hand-off says what it sends and that pushes still ask: ${scope}`);
    await view.click('Cancel');
    await view.pick('Check finished tasks level', 'Act');
    const checks = view.dialog()?.querySelector('[aria-label="Authorization scope"]')?.textContent ?? '';
    assert(checks.includes('Authorizes: Checks the task’s work against your rules and sends back what fails') && checks.includes('twice at most for each task')
      && checks.includes('Fix instructions'), `Activating the task check says what it sends back, how often, and that pushes still ask: ${checks}`);
    await view.click('Cancel');
  }, BUILT_INS);

  await check('shows a built-in rule’s text and what it says, with nothing to save or remove', async view => {
    await view.click('View Prepare reviews');
    const dialog = view.dialog();
    assert(dialog?.querySelector('.setw-dialog-head')?.textContent?.includes('Built-in rule') === true, 'The box says the rule is built in');
    assert(dialog !== null && element<HTMLTextAreaElement>('textarea[aria-label="Rule text"]', dialog, 'The rule box is missing').readOnly, 'Its text cannot be edited');
    assert(view.said()?.includes('When: A review is requested from you') === true, `It says what the rule does without a check: ${view.said()}`);
    assert(!(dialog?.textContent ?? '').includes('Remove rule') && !(dialog?.textContent ?? '').includes('Check rule'), 'Nothing removes or rechecks it');
    await view.click('Done');
    assert(view.dialog() === null, 'Done closes the box');
  }, BUILT_INS);

  await check('adds an Assistant rule from the form: a suggestion fills it, the job follows the event, and it saves at Watch', async view => {
    await view.click('Add a rule');
    assert(view.dialog()?.querySelector('[role="radio"][aria-checked="true"]')?.textContent === 'Do something when…', 'The Assistant’s section adds a job');
    await view.choose('When', 'PULL_REQUEST_READY');
    assert(view.field<HTMLSelectElement>('Do').disabled && view.field<HTMLSelectElement>('Do').value === 'MERGE', 'An event with one job offers only that job');
    await view.click('Prepare backports of merged fixes');
    assert(view.field('When').value === 'PULL_REQUEST_MERGED' && view.field('Do').value === 'BACKPORT' && view.field('Labels').value === 'backport'
      && view.field('Name').value === 'Prepare backports of merged fixes', 'A suggestion fills the form');
    await view.choose('When', 'ISSUE_ASSIGNED');
    assert(view.field('Do').value === 'TASK' && view.dialog()?.querySelector('[aria-label="Folders"]') === null, 'The job follows the event, and an issue has no folders');
    await view.fill('Repositories', 'acme/warehouse, acme/api');
    await view.click('Save rule');
    assert(view.dialog() === null, 'Saving closes the dialog');
    assert(backend.added.at(-1) === ['---', 'name: Prepare backports of merged fixes', 'when: issue-assigned', 'repositories: [acme/warehouse, acme/api]', 'labels: [backport]',
      'does: task', 'agrees-when: started-task', '---', 'Find where the change belongs and make it, with tests.'].join('\n'), `The form writes the rule file: ${backend.added.at(-1)}`);
    assert(view.rows().length === 1 && view.level('Prepare backports of merged fixes level') === 'Watch', `The rule is listed at Watch: ${view.rows().join(' | ')}`);
  });

  await check('switches a built-in pull request rule off, adds rules for one repository, and edits and removes rules on the page', async view => {
    await settle();
    assert(JSON.stringify(view.standards()) === JSON.stringify(['All CI checks passBuilt inEvery repository', 'No review thread is left openBuilt inEvery repository',
      'At least one approvalEvery repositoryEdit', 'Under 500 changed linesacme/api onlyEdit']),
    `Shifting's rules come first, then the user's for every repository, then each repository's: ${JSON.stringify(view.standards())}`);
    const section = element<HTMLElement>('section[aria-label="What makes a pull request good"]', document.body);
    assert(!view.standards()[0].includes('Edit') && section.querySelector('[aria-label="Edit All CI checks pass"]') === null, 'A built-in rule’s words can’t be edited');
    await view.click('Enable No review thread is left open');
    assert(JSON.stringify(backend.off) === JSON.stringify(['builtin-threads-resolved']) && backend.everywhere === 'At least one approval'
      && section.querySelector('[aria-label="Enable No review thread is left open"]')?.getAttribute('aria-checked') === 'false', 'Its switch turns it off and keeps every list');

    await view.clickIn('What makes a pull request good', 'Add a rule');
    assert(view.dialog()?.querySelector('[role="radio"][aria-checked="true"]')?.textContent === 'A pull request is good if…', 'The section adds its own kind');
    const chip = (label: string) => [...view.dialog()?.querySelectorAll<HTMLButtonElement>('.setw-chip') ?? []].find(each => each.textContent === label);
    assert(chip('All CI checks pass') === undefined, 'A built-in rule is not offered again');
    assert(chip('At least one approval')?.disabled === true, 'A suggestion already counted for every repository shows as added');
    assert(view.dialog()?.textContent?.includes('2 rules count for every repository now') === true, 'The count takes in the built-in rules that are on');
    await view.choose('Applies to', 'ws-1');
    assert(chip('At least one approval')?.disabled === false, 'For one repository alone it can be added');
    await view.click('At least one approval');
    await view.click('Under 500 changed lines');
    await view.click('At least one approval');
    await view.fill('Rule', 'Changes under storage/ need a maintainer');
    view.field('Rule').dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
    await settle();
    const items = () => [...view.dialog()?.querySelectorAll('[aria-label="Rules to add"] [role="listitem"]') ?? []].map(item => item.textContent);
    assert(JSON.stringify(items()) === JSON.stringify(['Under 500 changed lines', 'Changes under storage/ need a maintainer']) && view.field('Rule').value === ''
      && chip('Under 500 changed lines')?.getAttribute('aria-pressed') === 'true' && chip('At least one approval')?.getAttribute('aria-pressed') === 'false',
      `Suggestions are picked and dropped, and Enter lists a rule of your own, each as its own item: ${JSON.stringify(items())}`);
    await view.click('Remove Under 500 changed lines');
    await view.fill('Rule', 'Every new endpoint has a test');
    await view.click('Save 2 rules');
    assert(view.dialog() === null && backend.repository['ws-1'] === 'Changes under storage/ need a maintainer\nEvery new endpoint has a test'
      && backend.everywhere === 'At least one approval' && JSON.stringify(backend.off) === JSON.stringify(['builtin-threads-resolved']),
    'One save adds every listed rule and the one still typed, to that repository’s list only, and leaves the switches');
    assert(view.standards().some(row => row.startsWith('Changes under storage/ need a maintaineracme/warehouse only')), `The page lists it: ${view.standards().join(' | ')}`);
    await view.click('Edit Under 500 changed lines');
    await view.fill('Rule', 'Under 400 changed lines');
    await view.click('Save rule');
    assert(backend.repository['ws-2'] === 'Under 400 changed lines' && view.standards().some(row => row.startsWith('Under 400 changed lines')), 'An edit replaces the rule');
    await view.click('Edit At least one approval');
    await view.click('Remove rule');
    assert(view.dialog() === null && backend.everywhere.length === 0 && !view.standards().some(row => row.startsWith('At least one approval')), 'Remove drops it');
    await view.click('Enable No review thread is left open');
    assert(backend.off.length === 0 && section.querySelector('[aria-label="Enable No review thread is left open"]')?.getAttribute('aria-checked') === 'true',
      'Switched back on, it counts again');
  });

  return results;
}
