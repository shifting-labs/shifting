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
import { assert, button, changeInput, element, runScenarios, settle, until } from '../../fixtures/harness';
import type { AssistantViewDto, Bridge, SlackCardDto, SlackHandoffDto, SlackSendInput } from '../../types';
import { SlackDecideCard } from '../SlackDecideCard';
import '../../index.css';
import '../../css/home-cards.css';

const NOW = Date.parse('2026-12-09T10:06:00Z');
const KEY = 'slack:C0ESC:1796720000.000100';
const post = (ts: string, authorId: string, authorName: string, text: string, sentAt: string) =>
  ({ ts, authorId, authorName, text, permalink: `https://example.slack.com/archives/C0ESC/p${ts.replace('.', '')}`, sentAt });
const CARD: SlackCardDto = {
  key: KEY, serverId: 'T0DEMO', channelId: 'C0ESC', channelName: '#customer-escalations', threadTs: '1796720000.000100', kind: 'MENTION', yours: false, group: null, handoff: null,
  posts: [post('1796720000.000100', 'U0MORGAN', 'Morgan Ellis-Fairbanks', '<@U0SAM> a customer hit a hang on the Hive connector, can you take a look? Two asks:\n'
    + '1. Is hive.s3.max-error-retries=1 the right setting?\n2. Why is it slower, and is it a bug?', '2026-12-09T09:54:00Z')],
};
const HANDOFF: SlackHandoffDto = {
  taskId: 't1', workspaceId: 'ws1', title: 'Confirm the Hive S3 403 retry setting', agent: 'Claude Code', turnId: 'turn-1', model: 'opus', repository: 'owner/lakehouse',
  branch: 'release-4.12', status: 'RUNNING', approvalId: null, answer: null, reason: null, questions: ['Is it the right setting?', 'Why is it slower?', 'Is it a bug?'],
  plan: 'A dev agent will read the retry code, reproduce the hang on 4.12 with and without the setting, and time a 200 GB scan both ways.',
  letThemKnow: 'Looking into it. I’ll reply here before Thursday’s change window.', at: '2026-12-09T10:00:00Z', endedAt: null, replied: false, ticket: null,
  steps: [
    { text: 'Read the retry code and the docs — S3RetryPolicy, 3 doc pages', state: 'COMPLETED' },
    { text: 'Reproduce the hang on 4.12 — hangs 15 min, then Access Denied', state: 'COMPLETED' },
    { text: 'Try the setting — no hang', state: 'COMPLETED' },
    { text: 'Time a 200 GB scan, with and without it', state: 'IN_PROGRESS' },
    { text: 'Write the answer', state: 'PENDING' },
  ],
};
const ANSWER = `All three confirmed on 4.12.

## Answer
1. **Right setting?** It ends the hang, but it lowers retries for every S3 error, not just 403. Better until a fix ships: keep the default and give the role \`s3:ListBucket\`.
2. **Why slower?** About 6% of S3 requests get 503 SlowDown under load; with 1 retry those splits rerun from the start: 41 min instead of 29.
3. **Fix or expected?** A bug: the retry policy treats 403 as retryable (\`S3RetryPolicy.java:88\`). Worth a ticket.

## Evidence
- repro log: hang for 15 min, then Access Denied
- S3RetryPolicy.java:88 and S3FileSystem.java:412
- 10 timed scans, 5 with the setting and 5 without`;

type Calls = { asked: unknown[][]; sent: SlackSendInput[]; opened?: string[]; tickets?: unknown[][]; checked?: number };

function stub(calls: Calls): void {
  const view = (): AssistantViewDto => ({ assessing: 0, id: 'conv-1', model: null, running: false, waiting: [], rows: {}, items: [] });
  window.bridge = {
    ...window.bridge,
    getSlackThread: async () => ({ channelId: 'C0ESC', posts: [
      { ts: '1796720000.000100', authorId: 'U0MORGAN', authorName: 'Morgan Ellis-Fairbanks', text: 'the ask' },
      { ts: '1796720100.000100', authorId: 'U0JORDAN', authorName: 'Jordan Mbeki', text: 'Might be the same 403 retry problem Alex posted in #connectors.' },
      { ts: '1796720150.000100', authorId: 'U0SAM', authorName: 'Sam Rivera', text: 'Looking.' },
    ] }),
    getSlackGroupSettings: async () => [{ team: 'T0DEMO', name: 'Demo', url: 'https://demo.slack.com/', userId: 'U0SAM', live: true, mentions: [],
      everyMinutes: 15, dms: 'EVERY_MESSAGE', mpims: 'MENTIONS', channels: {}, checkedAt: new Date(NOW - 3 * 60_000).toISOString() }],
    checkSlack: async () => { calls.checked = (calls.checked ?? 0) + 1; return []; },
    // An empty composer drafts from the thread; words in it come back polished.
    polishSlackReply: async (reply: { text: string }) => reply.text.trim() === '' ? 'Checking the retry path now.' : `${reply.text.trim()}, polished`,
    cardThread: async (_key: string, create: boolean) => create ? 'conv-1' : null,
    cardTalk: async () => ({ answers: [], shares: [], offers: [], startsReview: false }),
    getAssistantConversation: async () => view(),
    sendAssistantMessage: async (...args: unknown[]) => { calls.asked.push(args); return 'item-1'; },
    sendSlack: async (send: SlackSendInput) => { calls.sent.push(send); return { permalink: 'https://example.slack.com/p', ts: '1796720200.000100' }; },
    // Open in Slack points the workspace's page in the Slack group at the conversation.
    openSlackInGroup: async (team: string, channel: string, threadTs: string | null) => { calls.opened?.push(`${team} ${channel} ${threadTs}`); return 'tab-1'; },
    readAgentPendingApprovals: async () => [],
    draftSlackReplyFromAnswer: async () => '1. It ends the hang but lowers every retry.\n2. 503s rerun splits: 41 min instead of 29.\n3. A bug; filing a ticket.',
    openInAppBrowser: async (url: string) => { calls.opened?.push(url); },
    listJiraConnections: async () => [{ id: 'conn-1', authType: 'oauth', tokenEmail: null, state: 'connected', sites: [{ id: 'cloud-1', name: 'Demo', url: 'https://demo.atlassian.net/' }],
      account: { accountId: 'acct-sam', displayName: 'Sam Rivera', email: null }, authorizationUrl: null, pairingCode: null, error: null, duplicateOf: null }],
    draftSlackTicket: async () => ({ title: 'S3 list calls retry 403 until the query times out', description: 'What happens\nThe query hangs for 15 minutes.',
      labels: ['hive', 's3'], last: { connectionId: 'conn-1', cloudId: 'cloud-1', project: 'DEMO', typeId: '10004' } }),
    slackJiraTypes: async () => [{ id: '10004', name: 'Bug' }, { id: '10001', name: 'Task' }],
    createSlackTicket: async (...args: unknown[]) => {
      calls.tickets?.push(args);
      return { ticket: { connectionId: 'conn-1', cloudId: 'cloud-1', issueId: '10042', key: 'DEMO-31', title: 'S3 list calls retry 403 until the query times out' },
        url: 'https://demo.atlassian.net/browse/DEMO-31', warning: null };
    },
    cancelAgentTurn: async () => ({}),
  } as unknown as Bridge;
}

// The keys Decide's hold was given, newest last: a reply that keeps its card holds as a part of it.
const heldKeys: string[] = [];

function show(card: SlackCardDto) {
  const fixture = createFixtureRoot();
  fixture.host.style.cssText = 'width:860px;margin:24px auto';
  flushSync(() => fixture.root.render(
    <SlackDecideCard card={card} now={NOW} hold={(key, _words, _subject, run) => { heldKeys.push(key); void run(); }} more={() => null} />));
  return fixture;
}

const key = (target: HTMLElement, name: string) => target.dispatchEvent(new KeyboardEvent('keydown', { key: name, bubbles: true }));
const text = (root: ParentNode) => (root as HTMLElement).textContent ?? '';
const conversations = (root: ParentNode) => [...root.querySelectorAll<HTMLButtonElement>('.home-fold__row')].find(row => text(row).startsWith('Conversations'));

export async function run(): Promise<{ name: string; error?: string }[]> {
  return runScenarios([
    ['hands the question to the Assistant from an @ alone at the start of the box, and the token goes with Backspace', async () => {
      const calls: Calls = { asked: [], sent: [] };
      stub(calls);
      const fixture = show(CARD);
      try {
        await settle();
        const box = element<HTMLTextAreaElement>('textarea', fixture.host);
        box.focus();
        assert(getComputedStyle(box).outlineStyle === 'none', `The reply box draws the only ring, none on the field inside it: ${getComputedStyle(box).outline}`);
        changeInput(box, '@'); await settle();
        const list = element('[role="listbox"]', fixture.host);
        assert(text(list).startsWith('In Shifting, not postedAssistanthands it to an agent') && text(list).includes('Jordan Mbeki') && !text(list).includes('Sam Rivera'),
          `@ alone lists the Assistant first, then the thread's people but not the user: ${text(list)}`);
        key(box, 'Enter'); await settle();
        assert(fixture.host.querySelector('.slack-token') !== null && text(fixture.host).includes('To the Assistant · stays in Shifting, not posted to Slack')
          && text(fixture.host).includes('Stays in Shifting') && button('Ask Assistant', fixture.host) !== null && box.value === '',
          'Picking the Assistant turns the box into a question for it');
        assert(fixture.host.querySelector('button[aria-label="Send"]') === null && ![...fixture.host.querySelectorAll('button')].some(each => /Polish|Draft reply/.test(each.textContent ?? '')),
          'Send and Polish hide');
        changeInput(box, 'could you work with a dev agent to confirm both questions?'); await settle();
        button('Ask Assistant', fixture.host).click();
        await until(() => calls.asked.length === 1, 'Ask Assistant sends the words');
        assert(JSON.stringify(calls.asked[0].slice(0, 4)) === JSON.stringify(['conv-1', 'could you work with a dev agent to confirm both questions?', [], KEY]),
          `The words go to the card's conversation, about the card: ${JSON.stringify(calls.asked[0])}`);
        await until(() => box.value === '' && fixture.host.querySelector('.slack-token') === null, 'The box is a Slack reply again after asking');

        changeInput(box, '@as'); await settle();
        key(box, 'Enter'); await settle();
        box.setSelectionRange(0, 0);
        key(box, 'Backspace'); await settle();
        assert(fixture.host.querySelector('.slack-token') === null && button('Send', fixture.host) !== null, 'Backspace at the start deletes the token');
      }
      finally { fixture.dispose(); }
    }],
    ['mentions a person from the thread as Slack does, and offers no Assistant after other words', async () => {
      const calls: Calls = { asked: [], sent: [] };
      stub(calls);
      const fixture = show(CARD);
      try {
        await settle();
        const box = element<HTMLTextAreaElement>('textarea', fixture.host);
        changeInput(box, 'thanks @jo'); await settle();
        const list = element('[role="listbox"]', fixture.host);
        assert(!text(list).includes('Assistant') && text(list).includes('Jordan Mbeki') && !text(list).includes('Morgan'), `Only the matching person: ${text(list)}`);
        key(box, 'Enter'); await settle();
        assert(box.value === 'thanks @Jordan Mbeki ', `The name goes in the box: ${box.value}`);
        changeInput(box, 'thanks @Jordan Mbeki, see Morgan’s question'); await settle();
        button('Send', fixture.host).click();
        await until(() => calls.sent.length === 1, 'Send posts the reply');
        assert(calls.sent[0].text === 'thanks <@U0JORDAN>, see Morgan’s question', `Slack gets its own mention: ${calls.sent[0].text}`);
      }
      finally { fixture.dispose(); }
    }],
    ['shows where the hand-off stands, its answer with the evidence folded, and why it could not start', async () => {
      const calls: Calls = { asked: [], sent: [] };
      stub(calls);
      let fixture = show({ ...CARD, handoff: HANDOFF });
      try {
        await settle();
        const row = conversations(fixture.host);
        assert(row !== undefined, 'The card has its Conversations fold');
        assert(text(row).includes('Conversations') && text(row).includes('Dev agent, running · 3 of 5 · 6m'), `The folded line: ${text(row)}`);
        if (row.getAttribute('aria-expanded') !== 'true') row.click();
        await settle();
        const all = text(fixture.host);
        assert(all.includes('Confirm the Hive S3 403 retry setting') && all.includes('Dev agent · Claude Code · opus · owner/lakehouse · release-4.12')
          && all.includes('Running · 6m') && all.includes('Only you see this') && all.includes('S3RetryPolicy, 3 doc pages'), `The task row and its steps: ${all}`);
        assert(button('Stop the task', fixture.host) !== null && button('Open task', fixture.host) !== null, 'A working task can be opened or stopped');
        fixture.dispose();

        fixture = show({ ...CARD, handoff: { ...HANDOFF, status: 'NEEDS_YOU', approvalId: 'a1' } });
        await settle();
        assert(text(fixture.host).includes('Dev agent asks · 6m') && text(fixture.host).includes('Needs you') && text(fixture.host).includes('waiting for you'),
          `A question waits on the user: ${text(fixture.host)}`);
        fixture.dispose();

        fixture = show({ ...CARD, handoff: { ...HANDOFF, status: 'ANSWERED', answer: ANSWER, endedAt: '2026-12-09T10:24:00Z',
          steps: HANDOFF.steps.map(step => ({ ...step, state: 'COMPLETED' as const })) } });
        await settle();
        const answered = text(fixture.host);
        assert(answered.includes('Dev agent answered · 24m') && answered.includes('Dev agent’s answer') && answered.includes('24m · 5 of 5 steps')
          && answered.includes('treats 403 as retryable') && answered.includes('Evidence') && !answered.includes('10 timed scans, 5 with'),
          `The answer shows with its evidence folded: ${answered}`);
        button('Ask a follow-up', fixture.host).click(); await settle();
        assert(fixture.host.querySelector('.slack-token') !== null, 'Ask a follow-up turns the box to the Assistant');
        const box = element<HTMLTextAreaElement>('textarea', fixture.host);
        changeInput(box, '@'); await settle();
        assert(fixture.host.querySelector('[role="listbox"]') === null, 'Words to the Assistant mention no one in Slack');
        changeInput(box, ''); box.setSelectionRange(0, 0);
        key(box, 'Backspace'); await settle();
        fixture.dispose();

        fixture = show({ ...CARD, handoff: { ...HANDOFF, status: 'ANSWERED', answer: ANSWER, endedAt: '2026-12-09T10:24:00Z' } });
        await settle();
        button('Use as reply', fixture.host).click();
        await until(() => element<HTMLTextAreaElement>('textarea', fixture.host).value.startsWith('1. It ends the hang'), 'Use as reply drafts the reply in the box');
        assert(element('.slate-composer-dest', fixture.host).querySelector('.slack-drafted')?.textContent === 'Drafted' && button('Send', fixture.host) !== null,
          'The draft is a Slack reply, marked Drafted at the end of the line that says where it goes');
        fixture.dispose();

        fixture = show({ ...CARD, handoff: { ...HANDOFF, status: 'FAILED', reason: 'Claude is not signed in', steps: [] } });
        await settle();
        assert(text(fixture.host).includes('Couldn’t start') && text(fixture.host).includes('Claude is not signed in'), `Why it could not start: ${text(fixture.host)}`);
      }
      finally { fixture.dispose(); }
    }],
    ['suggests a short reply while the agent works, in the composer, sends it, and keeps the card on the hand-off', async () => {
      const calls: Calls = { asked: [], sent: [], opened: [] };
      stub(calls);
      const suggested = 'slack:C0ESC:1796720007.000100';
      let fixture = show({ ...CARD, key: suggested, handoff: HANDOFF });
      try {
        const box = element<HTMLTextAreaElement>('textarea', fixture.host);
        await until(() => box.value === 'Looking into it. I’ll reply here before Thursday’s change window.', 'The suggestion waits in the composer while the agent works');
        assert(fixture.host.querySelector('.slack-drafted') !== null && !text(fixture.host).includes('Let Morgan know'), 'It is marked Drafted, with no row of its own');
        button('Send', fixture.host).click();
        await until(() => text(fixture.host).includes('Sent in thread'), 'The receipt shows under the box');
        assert(calls.sent[0]?.text === 'Looking into it. I’ll reply here before Thursday’s change window.' && fixture.host.querySelector('.slack-drafted') === null,
          'Send posts it and the marker goes');
        assert(heldKeys.at(-1) === `${suggested}:reply`, `While the agent works, the reply is a part of the card, which stays: ${heldKeys.at(-1)}`);
        button('Open in Slack', fixture.host).click();
        await until(() => calls.opened?.length === 1, 'Open in Slack opens the conversation');
        assert(calls.opened?.[0] === 'T0DEMO C0ESC 1796720000.000100', `Open in Slack opens the thread in the group's page: ${calls.opened?.[0]}`);
        fixture.dispose();

        fixture = show({ ...CARD, key: 'slack:C0ESC:1796720009.000100', handoff: { ...HANDOFF, replied: true } });
        await settle();
        assert(element<HTMLTextAreaElement>('textarea', fixture.host).value === '', 'No suggestion once the user replied');
        fixture.dispose();

        const declined = { ...CARD, key: 'slack:C0ESC:1796720008.000100', handoff: HANDOFF };
        fixture = show(declined);
        await until(() => element<HTMLTextAreaElement>('textarea', fixture.host).value !== '', 'The suggestion fills the composer');
        changeInput(element<HTMLTextAreaElement>('textarea', fixture.host), ''); await settle();
        fixture.dispose();
        fixture = show(declined);
        await settle();
        assert(element<HTMLTextAreaElement>('textarea', fixture.host).value === '' && fixture.host.querySelector('.slack-drafted') === null,
          'Clearing the suggestion declines it: it is not offered again');
      }
      finally { fixture.dispose(); }
    }],
    ['names the workspace and channel with when they were read, marks the reader\'s mention, and drafts or polishes in the composer', async () => {
      const calls: Calls = { asked: [], sent: [] };
      stub(calls);
      const fixture = show({ ...CARD, key: 'slack:C0ESC:1796720006.000100' });
      try {
        await until(() => text(element('.decision-card__name', fixture.host)) === 'Demo/#customer-escalations', 'The head names the workspace and the channel');
        assert(!text(element('.decision-card__name', fixture.host)).includes('customer hit a hang'), 'The first message is no title');
        assert(text(element('.slate-sync', fixture.host)) === 'MonitoringSynced 3 minutes ago', `When the workspace was read: ${text(element('.slate-sync', fixture.host))}`);
        button('Refresh now', fixture.host).click();
        await until(() => calls.checked === 1 && text(element('.slate-sync', fixture.host)).endsWith('Synced just now'), 'Refresh reads Slack now');
        await until(() => fixture.host.querySelector('article[data-highlighted] .slate-mention[data-self]')?.textContent === '@Sam Rivera',
          'The message naming the user is highlighted, its mention of them drawn as theirs');
        assert(text(fixture.host).includes('Replies in #customer-escalations on Slack as Sam Rivera'), `Where a reply goes: ${text(element('.slate-composer-dest', fixture.host))}`);

        const box = element<HTMLTextAreaElement>('textarea', fixture.host);
        button('Draft reply', fixture.host).click();
        await until(() => box.value === 'Checking the retry path now.', 'An empty composer drafts a reply from the thread');
        assert(fixture.host.querySelector('.slack-drafted') !== null && button('Polish', fixture.host) !== null, 'The draft is marked, and with words in it Polish replaces Draft reply');
        changeInput(box, 'on it'); await settle();
        assert(fixture.host.querySelector('.slack-drafted') === null, 'The user\'s own words are not marked');
        button('Polish', fixture.host).click();
        await until(() => box.value === 'on it, polished' && fixture.host.querySelector('.slack-drafted') !== null, 'Polish puts better words in the composer, marked');
        changeInput(box, ''); await settle();
        assert(button('Draft reply', fixture.host) !== null, 'An empty composer offers Draft reply again');
      }
      finally { fixture.dispose(); }
    }],
    ['drafts a Jira ticket from the answer, creates exactly the words shown, and offers Fix it', async () => {
      const calls: Calls = { asked: [], sent: [], tickets: [] };
      stub(calls);
      const answered = { ...HANDOFF, status: 'ANSWERED' as const, answer: ANSWER, endedAt: '2026-12-09T10:24:00Z' };
      let fixture = show({ ...CARD, handoff: answered });
      try {
        await settle();
        button('Draft Jira ticket', fixture.host).click();
        await until(() => fixture.host.querySelector('form[aria-label="New Jira ticket, not created yet"]') !== null, 'The draft shows');
        const form = element('form[aria-label="New Jira ticket, not created yet"]', fixture.host);
        await until(() => element<HTMLSelectElement>('select', form).value === '10004', 'The last project\'s type is picked once its types are read');
        assert(element<HTMLInputElement>('input', form).value === 'DEMO' && text(form).includes('Assigned to Sam Rivera') && text(form).includes('Creates it as you'),
          `Where the last ticket went, assigned to the user: ${text(form)}`);
        const [title, description] = [...form.querySelectorAll('textarea')];
        changeInput(description, 'What happens\nThe query hangs for 15 minutes, then Access Denied.'); await settle();
        button('Create in Jira', form).click();
        await until(() => (calls.tickets?.length ?? 0) === 1, 'Create sends the ticket');
        assert(JSON.stringify(calls.tickets?.[0]) === JSON.stringify([KEY, { destination: { connectionId: 'conn-1', cloudId: 'cloud-1', project: 'DEMO', typeId: '10004' },
          title: title.value, description: 'What happens\nThe query hangs for 15 minutes, then Access Denied.', labels: ['hive', 's3'] }]),
          `Create sends exactly the words shown: ${JSON.stringify(calls.tickets?.[0])}`);
        fixture.dispose();

        fixture = show({ ...CARD, handoff: { ...answered, ticket: { connectionId: 'conn-1', cloudId: 'cloud-1', issueId: '10042', key: 'DEMO-31',
          title: 'S3 list calls retry 403 until the query times out' } } });
        await settle();
        assert(text(fixture.host).includes('DEMO-31') && button('Fix it', fixture.host) !== null && !text(fixture.host).includes('Draft Jira ticket'),
          'The created ticket shows with Fix it');
      }
      finally { fixture.dispose(); }
    }],
  ]);
}

let preview: ReturnType<typeof createFixtureRoot> | null = null;

/** One state for a screenshot: running, answered, or the Assistant box. */
export async function showPreview(state: 'running' | 'answered' | 'asking' | 'ticket'): Promise<void> {
  preview?.dispose();
  stub({ asked: [], sent: [] });
  document.body.style.background = 'var(--background)';
  const handoff = state === 'running' ? HANDOFF : state === 'answered' || state === 'ticket'
    ? { ...HANDOFF, status: 'ANSWERED' as const, answer: ANSWER, endedAt: '2026-12-09T10:24:00Z', steps: HANDOFF.steps.map(step => ({ ...step, state: 'COMPLETED' as const })) }
    : null;
  preview = show({ ...CARD, handoff });
  await settle();
  const row = conversations(preview.host);
  if (row !== undefined && row.getAttribute('aria-expanded') !== 'true') row.click();
  if (state === 'ticket') {
    button('Draft Jira ticket', preview.host).click();
    await until(() => preview?.host.querySelector('form[aria-label="New Jira ticket, not created yet"] select option[value="10004"]') !== null, 'The ticket draft shows');
  }
  if (state === 'asking') {
    const box = element<HTMLTextAreaElement>('textarea', preview.host);
    changeInput(box, '@');
    await settle();
  }
  await settle();
}
