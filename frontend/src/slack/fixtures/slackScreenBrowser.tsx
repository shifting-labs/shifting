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
import { createFixtureRoot } from '../../fixtures/reactFixture';
import { assert, button, changeInput, element, runScenarios, until } from '../../fixtures/harness';
import type { Bridge, SlackAgentDto, SlackCardDto, SlackViewDto } from '../../types';
import { NO_AGENT_CAPABILITIES } from '../../agents/capabilities';
import { publishSlackView } from '../slackWorkspaces';
import { saveHandled } from '../../home/attention';
import { SlackScreen } from '../SlackScreen';
import '../../index.css';

const AGENT: SlackAgentDto = { laneId: 'claude', label: 'Claude', model: 'haiku', modelLabel: 'Haiku', explicit: false, claude: true };
const ADDED: SlackViewDto = { laneId: 'claude', laneLabel: 'Claude', claude: true, checkedAt: '2026-12-10T08:00:00Z', workspaces: [
  { serverId: 'slack-1', profile: { userId: 'U0SAM', name: 'Sam Rivera', workspace: 'Platform Co' }, groups: [], agent: AGENT, on: true },
] };

const post = (ts: string, authorName: string, text: string, sentAt: string) =>
  ({ ts, authorId: `U0${authorName.toUpperCase().slice(0, 5)}`, authorName, text, permalink: `https://example.slack.com/archives/C0REL/p${ts.replace('.', '')}`, sentAt });
const card = (key: string, kind: SlackCardDto['kind'], channelName: string, posts: SlackCardDto['posts']): SlackCardDto => ({
  key, serverId: 'slack-1', channelId: channelName === 'DM' ? 'D0PRIYA' : 'C0REL', channelName, threadTs: posts[0].ts, kind, yours: kind === 'THREAD',
  group: kind === 'GROUP' ? '@platform-team' : null, posts, handoff: null,
});
const CARDS: SlackCardDto[] = [
  card('slack:C0REL:1', 'MENTION', '#release', [post('1796720000.000100', 'Priya Natarajan-Whitfield',
    '<@U0SAM|sam> can you confirm the connectors fix made the `4.12` cut?', '2026-12-10T07:55:00Z')]),
  card('slack:C0CON:2', 'GROUP', '#connectors-object-storage-and-lakehouse-catalogs', [post('1796720100.000100', 'Alex Okafor-Lindqvist',
    '@platform-team the S3 connector retries forever when a bucket policy denies ListObjectsV2.', '2026-12-10T07:00:00Z')]),
  card('slack:C0REL:3', 'THREAD', '#release', [post('1796720200.000100', 'Jordan Mbeki', 'Docs PR is approved now.', '2026-12-10T07:40:00Z'),
    post('1796720300.000100', 'Casey Liu', 'Release notes draft is in the doc.', '2026-12-10T07:50:00Z')]),
  card('slack:D0PRIYA:4', 'DM', 'DM', [post('1796720400.000100', 'Priya Natarajan-Whitfield', 'are you around after standup?', '2026-12-10T07:58:00Z')]),
];

function mount(view: SlackViewDto, cards: SlackCardDto[], done: SlackCardDto[] = []) {
  const calls = { checks: 0, marks: [] as unknown[] };
  window.bridge = {
    getSlack: () => Promise.resolve(view),
    getSlackCards: () => Promise.resolve(cards),
    getSlackDoneCards: () => Promise.resolve(done),
    changeAttentionMarks: (change: unknown) => { calls.marks.push(change); return Promise.resolve(); },
    setPrAttentionHandled: () => Promise.resolve(),
    getSlackThread: () => Promise.resolve({ channelId: 'C0REL', posts: [] }),
    cardThread: () => Promise.resolve(null),
    cardTalk: () => Promise.resolve({ answers: [], shares: [], offers: [], startsReview: false }),
    readAgentPendingApprovals: () => Promise.resolve([]),
    checkSlack: () => { calls.checks++; return Promise.resolve(cards); },
    getModelSettings: () => Promise.resolve({ checkedAt: '', agents: [], apiKeys: [], keyProviders: [], providers: [{ id: 'claude', label: 'Claude', readiness: 'READY',
      version: '1', diagnostic: '', capabilities: NO_AGENT_CAPABILITIES, models: [{ id: 'haiku', name: 'Haiku', description: '', efforts: ['low'], defaultEffort: 'low' }],
      selectedModel: 'haiku', selectedEffort: 'low' }] }),
    getMcpLanes: (serverIds?: string[], laneId?: string) => Promise.resolve([{ laneId: laneId ?? 'claude', label: 'Claude', agent: 'CLAUDE', unavailable: null,
      servers: (serverIds ?? []).map(serverId => ({ serverId, state: 'CONNECTED', detail: null, tools: [] })) }]),
    readSlackProfile: () => Promise.resolve(view),
  } as unknown as Bridge;
  publishSlackView(view);
  const { host, root, dispose } = createFixtureRoot('div');
  host.style.cssText = 'height: 800px; display: flex; flex-direction: column';
  flushSync(() => root.render(<SlackScreen />));
  return { host, calls, dispose };
}

let current: { dispose: () => void } | null = null;
const sections = (host: HTMLElement) => [...host.querySelectorAll('.slk-list > [role="group"]')].map(group => group.getAttribute('aria-label'));

export async function run(): Promise<{ name: string; error?: string }[]> {
  return runScenarios([
    ['the inbox holds mentions, threads and DMs, and the first is open', async () => {
      const { host } = current = mount(ADDED, CARDS);
      await until(() => sections(host).length === 3, 'Three sections show');
      assert(JSON.stringify(sections(host)) === JSON.stringify(['Mentions', 'Threads', 'DMs']), 'Mentions, Threads, then DMs');
      const mentions = [...host.querySelectorAll('[aria-label="Mentions"] .slk-row')].map(row => row.querySelector('.slk-who')?.textContent);
      assert(mentions[0] === 'Priya Natarajan-Whitfield' && mentions[1] === 'Alex Okafor-Lindqvist', 'A group mention sits with the mentions, newest first');
      assert(host.querySelector('[aria-label="Threads"]')?.textContent?.includes('Your thread · 2 new') === true, 'A thread names whose it is and how many are new');
      await until(() => host.querySelector('.slk-row.is-on')?.textContent?.includes('Priya') === true, 'The newest mention is open');
      assert(host.textContent?.includes('can you confirm the connectors fix made the') === true, 'A row reads mentions as words');
    }],
    ['the filter keeps matching cards, and Check now reads Slack once', async () => {
      const { host, calls } = current = mount(ADDED, CARDS);
      await until(() => sections(host).length === 3, 'The inbox shows');
      changeInput(element<HTMLInputElement>('input[placeholder="Filter the inbox"]', host), 'retries');
      await until(() => sections(host).length === 1, 'Only the matching section stays');
      assert(host.querySelectorAll('.slk-row').length === 1, 'One card matches');
      button('Check now', host).click();
      await until(() => calls.checks === 1, 'One check runs');
    }],
    ['connections open over the page, and Slack that is off says where to add it', async () => {
      const { host, dispose } = mount(ADDED, CARDS);
      await until(() => sections(host).length === 3, 'The inbox shows');
      button('Slack connections', host).click();
      await until(() => document.querySelector('dialog[open]')?.textContent?.includes('Signed in as Sam Rivera') === true, 'The dialog lists the workspace');
      dispose();
      const off = current = mount({ ...ADDED, workspaces: [] }, []);
      await until(() => off.host.textContent?.includes('Slack is off.') === true, 'An empty Slack says it is off');
      assert(off.host.querySelector('a')?.getAttribute('href') === '#/settings/integrations/slack', 'It links to Settings → Slack');
    }],
    ['the reader holds the picked card; Done waits with Undo, and Reopen brings a done card back', async () => {
      const { host, calls } = current = mount(ADDED, CARDS, [CARDS[1]]);
      // The app reads the marks when it starts; this one was marked done earlier.
      saveHandled({ [CARDS[1].key]: { kind: 'ack', until: null, seenUpdatedAt: '2026-12-10T07:30:00Z', label: 'done' } });
      calls.marks.length = 0;
      await until(() => host.querySelector('.slk-reader textarea') !== null, 'The picked card has its reply box');
      assert(host.querySelector('.slk-reader')?.textContent?.includes('can you confirm the connectors fix made the') === true, 'The reader shows the message');
      button('Done', element('.slk-reader', host)).click();
      await until(() => host.querySelector('.slk-held')?.textContent?.includes('Marking done') === true, 'Done waits with Undo');
      button('Undo 5', host).click();
      await until(() => host.querySelector('.slk-reader textarea') !== null, 'Undo brings the card back');
      await until(() => host.textContent?.includes('1 this week') === true, 'Done this week counts the done card');
      host.querySelector<HTMLButtonElement>('.slk-done__row')?.click();
      await until(() => host.querySelector('.slk-done__item') !== null, 'The fold lists it');
      button('Reopen', host).click();
      await until(() => JSON.stringify(calls.marks).includes('"removed"'), 'Reopen clears its mark');
    }],
  ], () => { current?.dispose(); current = null; });
}
