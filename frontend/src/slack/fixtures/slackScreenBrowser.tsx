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
import type { Bridge, SlackAgentDto, SlackCardDto, SlackChannelDto, SlackChannelReadDto, SlackViewDto } from '../../types';
import { NO_AGENT_CAPABILITIES } from '../../agents/capabilities';
import { publishSlackView } from '../slackWorkspaces';
import { saveHandled } from '../../home/attention';
import { SlackScreen } from '../SlackScreen';
import { onOpenAssistant, type AssistantRequest } from '../../assistant/model';
import '../../index.css';

const AGENT: SlackAgentDto = { laneId: 'claude', label: 'Claude', model: 'haiku', modelLabel: 'Haiku', explicit: false, claude: true };
const ADDED: SlackViewDto = { laneId: 'claude', laneLabel: 'Claude', claude: true, shown: true, checkedAt: '2026-12-10T08:00:00Z', workspaces: [
  { serverId: 'slack-1', profile: { userId: 'U0SAM', name: 'Sam Rivera', workspace: 'Platform Co' }, groups: [], agent: AGENT, on: true, codex: false },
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

const RELEASE: SlackChannelDto = { id: 'C0REL', name: 'release', secret: false, purpose: '4.12 cut on Friday' };
const CHANNEL: SlackChannelReadDto = { channelId: 'C0REL', channelName: '#release', earlier: null, readAt: '2026-12-10T07:58:00Z', messages: [
  { ts: '1796720000.000100', authorId: 'U0JORDAN', authorName: 'Jordan Mbeki', text: 'Release branch is cut: `release-4.12`.', replies: 0 },
  { ts: '1796720100.000100', authorId: 'U0PRIYA', authorName: 'Priya Natarajan-Whitfield', text: '<@U0SAM|sam> can you confirm the fix made the cut?', replies: 2 },
] };

function mount(view: SlackViewDto, cards: SlackCardDto[], done: SlackCardDto[] = []) {
  const calls = { checks: 0, marks: [] as unknown[], saved: [] as unknown[][], sent: [] as unknown[], polished: 0 };
  let added: SlackChannelDto[] = [];
  window.bridge = {
    getSlackChannels: () => Promise.resolve([{ serverId: 'slack-1', channels: added }]),
    getMySlackChannels: () => Promise.resolve([RELEASE, { id: 'C0OPS', name: 'platform-oncall', secret: true, purpose: '' }]),
    saveSlackChannels: (serverId: string, channels: SlackChannelDto[]) => { calls.saved.push([serverId, channels]); added = channels; return Promise.resolve(channels); },
    readSlackChannel: () => Promise.resolve(CHANNEL),
    sendSlackReply: (reply: unknown) => { calls.sent.push(reply); return Promise.resolve({ permalink: 'https://example.slack.com/p', ts: '1796720300.000100' }); },
    polishSlackReply: () => { calls.polished++; return Promise.resolve('Yes, the fix is in the 4.12 cut.'); },
    getSlack: () => Promise.resolve(view),
    getSlackCards: () => Promise.resolve(cards),
    getSlackDoneCards: () => Promise.resolve(done),
    getSlackPictures: () => Promise.resolve([{ serverId: 'slack-1', pictures: { U0PRIYA: PICTURE } }]),
    changeAttentionMarks: (change: unknown) => { calls.marks.push(change); return Promise.resolve(); },
    setPrAttentionHandled: () => Promise.resolve(),
    getSlackThread: () => Promise.resolve({ channelId: 'C0REL', posts: [
      { ts: '1796720100.000100', authorId: 'U0PRIYA', authorName: 'Priya Natarajan-Whitfield', text: 'can you confirm the fix made the cut?' },
      { ts: '1796720150.000100', authorId: 'U0ALEX', authorName: 'Alex Okafor-Lindqvist', text: 'It merged this morning.' },
      { ts: '1796720160.000100', authorId: 'U0CASEY', authorName: 'Casey Liu', text: 'Docs follow next week.' },
    ] }),
    cardThread: () => Promise.resolve(null),
    cardTalk: () => Promise.resolve({ answers: [], shares: [], offers: [], startsReview: false }),
    readAgentPendingApprovals: () => Promise.resolve([]),
    checkSlack: () => { calls.checks++; view = { ...view, checkedAt: new Date().toISOString() }; return Promise.resolve(cards); },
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

const PICTURE = 'data:image/svg+xml,%3Csvg xmlns=%22http://www.w3.org/2000/svg%22 width=%222%22 height=%222%22/%3E';
let current: { dispose: () => void } | null = null;
const sections = (host: HTMLElement) => [...host.querySelectorAll('.slk-list > [role="group"]')].map(group => group.getAttribute('aria-label'));

export async function run(): Promise<{ name: string; error?: string }[]> {
  return runScenarios([
    ['the inbox holds mentions, threads and DMs, and the first is open', async () => {
      const { host } = current = mount(ADDED, CARDS);
      await until(() => sections(host).length === 3, 'Three sections show');
      assert(JSON.stringify(sections(host)) === JSON.stringify(['Mentions', 'Threads', 'DMs']), 'Mentions, Threads, then DMs');
      await until(() => host.querySelector(`.slk-row .slk-avatar > img[src="${PICTURE}"]`) !== null, 'A person Slack has a picture for shows it');
      assert([...host.querySelectorAll('.slk-row .slk-avatar')].some(face => face.querySelector('img') === null && /^[A-Z]{2}$/.test(face.textContent ?? '')),
        'Someone without one shows initials');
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
      await until(() => host.querySelector('.slk-head')?.textContent?.includes('Checked just now') === true, 'The page says when Slack was last checked');
    }],
    ['connections open over the page, and Slack that is off says where to add it', async () => {
      const { host, dispose } = mount(ADDED, CARDS);
      await until(() => sections(host).length === 3, 'The inbox shows');
      button('Slack connections', host).click();
      await until(() => document.querySelector('dialog[open]')?.textContent?.includes('Signed in as Sam Rivera') === true, 'The dialog lists the workspace');
      dispose();
      const off = current = mount({ ...ADDED, workspaces: [] }, []);
      await until(() => off.host.textContent?.includes('Slack is not added.') === true, 'An empty Slack says it is not added');
      assert(off.host.querySelector('a')?.getAttribute('href') === '#/settings/integrations/slack', 'It links to Settings → Slack');
      off.dispose();
      const hidden = current = mount({ ...ADDED, shown: false }, CARDS);
      await until(() => hidden.host.textContent?.includes('Slack is hidden.') === true, 'A hidden Slack says so');
      assert(hidden.host.textContent?.includes('Show Slack in Settings') === true && hidden.host.querySelector('.slk-row') === null, 'It shows no cards and says where to show it');
    }],
    ['the reader holds the picked card; Done waits with Undo, and Reopen brings a done card back', async () => {
      const { host, calls } = current = mount(ADDED, CARDS, [CARDS[1]]);
      // The app reads the marks when it starts; this one was marked done earlier.
      saveHandled({ [CARDS[1].key]: { kind: 'ack', until: null, seenUpdatedAt: '2026-12-10T07:30:00Z', label: 'done' } });
      calls.marks.length = 0;
      await until(() => host.querySelector('.slk-reader textarea') !== null, 'The picked card has its reply box');
      assert(host.querySelector('.slk-reader')?.textContent?.includes('can you confirm the connectors fix made the') === true, 'The reader shows the message');
      const asked: AssistantRequest[] = [];
      const stop = onOpenAssistant(request => asked.push(request));
      button('Ask about this', element('.slk-reader', host)).click();
      stop();
      assert(asked.length === 1 && asked[0].conversation === undefined && asked[0].draft === 'What does this thread need from me?' && asked[0].about?.kind === 'slack'
        && asked[0].about.name.startsWith('#') && asked[0].about.words.startsWith('@slack About the Slack thread https://example.slack.com/archives/'),
      `Ask about this opens the Assistant with the thread as a chip and its question unsent: ${JSON.stringify(asked)}`);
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
    ['channels: add one from the picker, open it and a thread, and send with Undo after Polish', async () => {
      const { host, calls } = current = mount(ADDED, CARDS);
      button('Channels', host).click();
      await until(() => host.textContent?.includes('Add the channels you follow.') === true, 'No channels yet');
      button('Add channel', host).click();
      await until(() => host.querySelector('.slk-picker__item') !== null, 'The picker lists your channels');
      const release = [...host.querySelectorAll<HTMLButtonElement>('.slk-picker__item')].find(item => item.textContent?.includes('release'));
      assert(release !== undefined, 'release is offered'); release.click();
      await until(() => calls.saved.length === 1, 'The channel is saved');
      assert(JSON.stringify(calls.saved[0]) === JSON.stringify(['slack-1', [RELEASE]]), 'Only release is added');
      await until(() => host.querySelector('.slk-channel') !== null, 'The list shows release');
      host.querySelector<HTMLButtonElement>('.slk-channel')?.click();
      await until(() => host.querySelector('.slk-reader')?.textContent?.includes('Release branch is cut') === true, 'The channel is read on open');
      button('Replies 2', host).click();
      await until(() => host.querySelector('.slk-reader')?.textContent?.includes('It merged this morning.') === true, 'The thread opens in place');
      changeInput(element<HTMLTextAreaElement>('.slk-composer__box', host), 'yes its in');
      button('Polish', host).click();
      await until(() => host.textContent?.includes('Yes, the fix is in the 4.12 cut.') === true, 'Polish offers better words');
      button('Use', host).click();
      await until(() => element<HTMLTextAreaElement>('.slk-composer__box', host).value === 'Yes, the fix is in the 4.12 cut.', 'Use puts them in the box');
      button('Send', element('.slk-composer', host)).click();
      await until(() => host.querySelector('.slk-held')?.textContent?.includes('Sending') === true, 'Send waits with Undo');
      button('Undo 5', host).click();
      await until(() => host.querySelector('.slk-composer__box') !== null, 'Undo keeps the words');
      assert(calls.sent.length === 0 && element<HTMLTextAreaElement>('.slk-composer__box', host).value.startsWith('Yes'), 'Nothing was sent');
    }],
    ['two Slack workspaces: rows name theirs, and the switch shows one at a time', async () => {
      const two: SlackViewDto = { ...ADDED, workspaces: [...ADDED.workspaces,
        { serverId: 'slack-2', profile: { userId: 'U0SAM2', name: 'Sam Rivera', workspace: 'Open Data Community' }, groups: [], agent: AGENT, on: true, codex: false }] };
      const theirs = { ...card('slack:C0MNT:5', 'MENTION', '#maintainers', [post('1796720500.000100', 'Morgan Kim', '<@U0SAM2|sam> safe to backport?',
        '2026-12-10T07:59:00Z')]), serverId: 'slack-2' };
      const { host } = current = mount(two, [...CARDS, theirs]);
      await until(() => host.querySelectorAll('.slk-row').length === 5, 'Both workspaces fill the inbox');
      assert(host.textContent?.includes('#maintainers · Open Data Community') === true, 'A row names its workspace');
      const pick = element<HTMLSelectElement>('.slk-workspaces select', host);
      pick.value = 'slack-2';
      pick.dispatchEvent(new Event('change', { bubbles: true }));
      await until(() => host.querySelectorAll('.slk-row').length === 1, 'The switch shows one workspace');
      assert(host.querySelector('.slk-row')?.textContent?.includes('Morgan Kim') === true, 'Only its card stays');
    }],
  ], () => { current?.dispose(); current = null; });
}
