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
import { assert, button, changeInput, controlTimers, element, runScenarios, settle, until } from '../../fixtures/harness';
import type { AppNotice } from '../../notices/contracts';
import type { AgentRuleDto, AssistantCalendarOfferDto, AssistantItemDto, AssistantReportDto, Bridge, HeldReviewReplyDto, ReviewFixApprovalDto } from '../../types';
import { BUILT_IN, foundIn, ruleNotice, ruleOf, startNotice } from '../../rules/fixtures/builtInRules';
import { NoticeCard } from '../Cards';
import { DurableReportCard, ResultCard } from '../ResultCards';
import { laneOf } from '../results';
import DraftCard, { TaskDraftCard } from '../DraftCard';
import PreferenceOfferCard from '../PreferenceOfferCard';
import RuleOfferCard from '../RuleOfferCard';
import SlackSendCard from '../SlackSendCard';
import CommentOfferCard from '../CommentOfferCard';
import CalendarOfferCard from '../CalendarOfferCard';
import { currentGhosts, setEventEditor, type EventValues } from '../../calendar/offers';
import StandardsOfferCard from '../StandardsOfferCard';
import type { TaskDiscussionDto } from '../../agents/discussions/contracts';
import '../../index.css';
import '../../css/assistant.css';

const RULE = '6f1c9a52-3d0e-4b8a-9a1d-2b7c4e5f6a70';

const STORAGE = `---
name: Review pull requests that touch storage
when: review-requested
repositories: [acme/warehouse]
paths: [src/storage/**]
does: review
agrees-when: reviewed
---
Check the storage changes for bugs and missing tests.`;

const OFFER: AssistantItemDto = { id: 'offer-1', conversationId: 'c1', at: '2026-11-06T09:00:00Z', kind: 'RULE', targets: {}, notReady: false,
  text: 'You reviewed 9 of the 11 pull requests that touched src/storage', receipt: null, list: null, draft: null, report: null, key: null, rule: STORAGE };

const PREFERENCE: AssistantItemDto = { ...OFFER, id: 'preference-1', kind: 'PREFERENCE', text: 'Rebase onto main instead of merging it.', rule: null };

const STANDARDS: AssistantItemDto = { ...OFFER, id: 'standards-1', kind: 'STANDARDS', rule: null,
  text: 'All CI checks pass\nAt least one approval\nNo review thread left open', standards: { workspaceId: 'ws1', repository: 'acme/warehouse' } };

const SLACK: AssistantItemDto = { ...OFFER, id: 'slack-1', kind: 'SLACK', rule: null, text: 'Yes, it is in the 4.12 cut.',
  slack: { serverId: 'slack-1', channelId: 'C0REL', threadTs: '1796720000.000100', to: '#release' } };

const COMMENT: AssistantItemDto = { ...OFFER, id: 'comment-1', kind: 'COMMENT', rule: null, text: '@cla-bot check',
  targets: { 'pr:acme/warehouse#12': { kind: 'PULL', workspaceId: 'ws1', repo: 'acme/warehouse', number: 12, id: '5', connectionId: null, cloudId: null } } };

// Tomorrow at 10:30 and 15:00 here, so the chips name the weekday.
const at = (hour: number, minute = 0) => { const day = new Date(); day.setDate(day.getDate() + 1); day.setHours(hour, minute, 0, 0); return day.toISOString(); };
const EVENT: AssistantCalendarOfferDto = {
  kind: 'EVENT', profile: 'p1', account: 'you@example.net', calendarId: 'you@example.net', calendar: 'Calendar', eventId: null, title: 'Retry backoff on timeouts',
  times: [{ start: at(10, 30), end: at(11) }, { start: at(15), end: at(15, 30) }], was: null,
  guests: [{ name: 'Dana Reyes', email: 'dana@example.net', free: [true, false] }, { name: '', email: 'robin@example.net', free: null }],
  description: 'Walk through the timeout path.', meet: true, remindMinutes: 10, about: 'acme/warehouse#412', mail: null };
const INVITE: AssistantItemDto = { ...OFFER, id: 'cal-1', kind: 'CALENDAR', rule: null, text: 'Retry backoff on timeouts', calendar: EVENT };
const MOVE: AssistantItemDto = { ...INVITE, id: 'cal-2', calendar: { ...EVENT, kind: 'MOVE', eventId: 'review', title: 'Design review',
  times: [{ start: at(16), end: at(17) }], was: { start: at(14), end: at(15) }, guests: [{ name: 'Dana Reyes', email: 'dana@example.net', free: [true] }],
  description: '', meet: false, remindMinutes: null, about: null, mail: { to: ['dana@example.net'], subject: 'Design review moves to 4 pm', body: 'I have to step out.' } } };

const RESULT: AppNotice = { delivery: 'INTERRUPT', deliveryReason: 'A decision needs your attention.', report: null,
  id: `rule-result:${RULE}:pr:4530:requested:0`, kind: 'QUESTION', taskId: 'task-1', workspaceId: 'ws1', turnId: 'turn-1', reviewId: 'review-1',
  title: 'Review acme/warehouse#4530', pullRequest: 'acme/warehouse#4530', pullRequestTitle: 'Cache block reads', changes: null,
  message: 'Review PRs that need me · drafted its findings; nothing is posted until you publish them', repository: 'acme/warehouse', laneId: 'claude',
  occurredAt: '2026-11-04T09:30:00Z',
};

const REPLIES: AppNotice = { delivery: 'INTERRUPT', deliveryReason: 'A decision needs your attention.', report: null,
  id: 'replies:task-2:1793001600000', kind: 'APPROVAL', taskId: 'task-2', workspaceId: 'ws1', turnId: 'turn-2', reviewId: null,
  title: 'Cache block reads', pullRequest: 'acme/warehouse#4530', pullRequestTitle: 'Cache block reads', changes: null,
  message: '2 review replies are ready to check before they post.', repository: 'acme/warehouse', laneId: 'claude', occurredAt: '2026-11-04T09:30:00Z',
};

const HELD: HeldReviewReplyDto[] = [
  { commentId: 11, author: 'bob', comment: 'Rename this to blockCache so it matches the reader.', url: 'https://github.com/acme/warehouse/pull/4530#discussion_r11',
    reply: 'Renamed it to blockCache in both places.', fixed: true, postAt: '2026-11-04T09:55:00Z' },
  { commentId: 21, author: 'carol', comment: 'Use a map here?', url: 'https://github.com/acme/warehouse/pull/4530#discussion_r21',
    reply: 'A list keeps the order the API promises, so I left it.', fixed: false, postAt: '2026-11-04T09:55:00Z' },
];

const heldBridge = (held: () => HeldReviewReplyDto[], calls: string[]): Partial<Bridge> => ({
  readHeldReviewReplies: async (taskId: string, workspaceId: string) => { calls.push(`read ${taskId} ${workspaceId}`); return held(); },
  postHeldReviewReplies: async (taskId: string) => { calls.push(`post ${taskId}`); return []; },
  keepHeldReviewReplies: async (taskId: string) => { calls.push(`keep back ${taskId}`); return []; },
});

function render(notice: AppNotice, result = false) {
  const { host, root, dispose } = createFixtureRoot();
  let opened = 0;
  let reviewed = 0;
  let cleared = 0;
  const links = {
    show: (target: { kind: string; number: number | null; workspaceId: string | null }) => {
      assert(target.kind === 'PULL' && target.number === 4530, 'Open resolves the pull request rather than a synthetic task');
      assert(!notice.workspaceId.startsWith('account-') || target.workspaceId === null, 'A pull request outside every workspace opens without one');
      opened++;
    },
    openNotice: () => { reviewed++; },
    openUrl: () => {},
  };
  flushSync(() => root.render(result
    ? <ResultCard notice={notice} lane={laneOf(notice, undefined)} host={links} />
    : <NoticeCard notice={notice} onOpen={() => { opened++; }} onClear={() => { cleared++; }} />));
  // Read through functions: an assertion on a plain field would narrow it to the count it checked.
  return { host, opened: () => opened, reviewed: () => reviewed, cleared: () => cleared, dispose };
}

export async function run(): Promise<{ name: string; error?: string }[]> {
  const calls: string[] = [];
  let refused = false;
  window.bridge = {
    turnOnAgentRule: async (id: string, step: string, version: number) => {
      calls.push(`on ${id} ${step} ${version}`);
      if (refused) throw new Error('The rule changed; look at what it does now before you turn it on');
      return [];
    },
    notNowAgentRule: async (id: string) => { calls.push(`not now ${id}`); return []; },
    watchAgentRule: async (id: string) => { calls.push(`watch ${id}`); return Object.values(BUILT_IN); },
    dismissAgentRuleRun: async (id: string, key: string) => { calls.push(`dismiss ${id} ${key}`); return []; },
    removeAppNotice: async (id: string) => { calls.push(`remove ${id}`); },
    findStoredPullRequest: async () => null,
    onPullRequestsSynced: () => () => {},
  } as unknown as Bridge;
  return runScenarios([
    ['saves an offered rule as the user changed it, says why a save was refused, or leaves it unsaved', async () => {
      const fixture = createFixtureRoot();
      const answers: unknown[][] = [];
      let refuse = true;
      let answered = 0;
      // Read through a function: an assertion on the count itself would narrow it to the number it checked.
      const answeredCount = () => answered;
      const previous = window.bridge;
      window.bridge = { ...previous,
        checkAgentRule: async (text: string) => {
          if (!text.includes('\ndoes: ')) throw new Error('Add a "does" line to the header');
          return ruleOf('Review pull requests that touch storage', 'REVIEW_REQUESTED', 'REVIEW', 'REVIEWED', { withinDays: text.includes('\nwithin: ') ? 14 : 3, repositories: ['acme/warehouse'], paths: ['src/storage/**'] });
        },
        answerAssistantRule: async (...args: unknown[]) => {
          answers.push(args);
          if (refuse) {
            refuse = false;
            throw new Error('At most 50 rules can be saved');
          }
        },
      } as Bridge;
      const show = (done: boolean) => flushSync(() => fixture.root.render(<RuleOfferCard item={OFFER} answered={done} onAnswered={() => { answered++; }} />));
      try {
        show(false);
        const text = fixture.host.textContent ?? '';
        assert(text.includes('Review pull requests that touch storage') && text.includes('You reviewed 9 of the 11') && text.includes('Only watches at first'),
          `The card names the rule and the data behind it: ${text}`);
        const box = () => element<HTMLTextAreaElement>('textarea', fixture.host), told = STORAGE.split('---\n').at(-1) ?? '';
        const alerted = () => fixture.host.querySelector('[role="alert"]')?.textContent ?? '';
        assert(box().value === told && !/---|agrees-when/.test(text) && !/---|agrees-when/.test(box().value), `Only what the agent is told shows, to change in place: ${box().value}`);
        await until(() => fixture.host.textContent?.includes('When a review is requested from you in acme/warehouse and it touches src/storage: an agent reads the change') === true, 'A sentence says what the rule does');
        changeInput(box(), told.replace('bugs and missing tests', 'bugs ')); await settle();
        assert(box().value.includes('bugs '), 'A blank can be typed');
        changeInput(box(), told.replace('bugs and missing tests', 'bugs')); await settle();
        const edited = STORAGE.replace('bugs and missing tests', 'bugs');
        button('Edit as text', fixture.host).click(); await settle();
        assert(box().value === edited, `The file has what was changed in words: ${box().value}`);
        // What Shifting can't read stays as text and says why, and so does what a sentence can't tell.
        changeInput(box(), edited.replace('\ndoes: ', '\ndoing: ')); await settle();
        button('Back to words', fixture.host).click(); await settle();
        assert(alerted().includes('"does" line') && box().value.includes('doing: '), `A file that is no rule stays, with the reason: ${alerted()}`);
        button('Save rule', fixture.host).click(); await settle();
        assert(alerted().includes('"does" line') && answers.length === 0, 'It is not sent either');
        changeInput(box(), edited.replace('\ndoes: ', '\nwithin: 14d\ndoes: ')); await settle();
        button('Back to words', fixture.host).click(); await settle();
        assert(alerted().includes('stays as text') && box().value.includes('within: 14d'), `A rule with more to it stays as text: ${alerted()}`);
        changeInput(box(), edited); await settle();
        button('Back to words', fixture.host).click(); await settle();
        assert(box().getAttribute('aria-label') === null && !box().value.includes('---') && alerted() === '', 'The words are back');
        button('Save rule', fixture.host).click(); await settle();
        assert(alerted().includes('At most 50 rules') && answeredCount() === 0, `A refused save says why and keeps the card: ${alerted()}`);
        button('Save rule', fixture.host).click(); await settle();
        assert(JSON.stringify(answers[1]) === JSON.stringify(['c1', 'offer-1', edited]) && answeredCount() === 1, `Save sends the rule as changed: ${JSON.stringify(answers)}`);
        button('Not now', fixture.host).click(); await settle();
        assert(JSON.stringify(answers[2]) === JSON.stringify(['c1', 'offer-1', null]) && answeredCount() === 2, 'Not now saves nothing');
        show(true);
        assert(fixture.host.querySelector('form') === null, 'An answered offer leaves only its receipt');
      }
      finally { fixture.dispose(); window.bridge = previous; }
    }],
    ['saves an offered preference as the user reworded it, says why a save was refused, or leaves it unsaved', async () => {
      const fixture = createFixtureRoot();
      const answers: unknown[][] = [];
      let refuse = true;
      let answered = 0;
      const answeredCount = () => answered;
      const previous = window.bridge;
      window.bridge = { ...previous,
        answerAssistantPreference: async (...args: unknown[]) => {
          answers.push(args);
          if (refuse) {
            refuse = false;
            throw new Error('At most 50 agent skills can be saved');
          }
        },
      } as Bridge;
      const show = (done: boolean) => flushSync(() => fixture.root.render(<PreferenceOfferCard item={PREFERENCE} answered={done} onAnswered={() => { answered++; }} />));
      try {
        show(false);
        const text = fixture.host.textContent ?? '';
        assert(text.includes('Preference') && text.includes('Every task and the Assistant follow it'), `The card says what saving it does: ${text}`);
        const box = element<HTMLTextAreaElement>('textarea', fixture.host);
        assert(box.value === 'Rebase onto main instead of merging it.', 'The offered sentence shows, to reword in place');
        changeInput(box, '  Rebase onto main; never merge main into a branch.  '); await settle();
        button('Save preference', fixture.host).click(); await settle();
        const alert = fixture.host.querySelector('[role="alert"]')?.textContent ?? '';
        assert(alert.includes('At most 50 agent skills') && answeredCount() === 0, `A refused save says why and keeps the card: ${alert}`);
        button('Save preference', fixture.host).click(); await settle();
        assert(JSON.stringify(answers[1]) === JSON.stringify(['c1', 'preference-1', 'Rebase onto main; never merge main into a branch.']) && answeredCount() === 1,
          `Save sends the sentence as reworded: ${JSON.stringify(answers)}`);
        button('Not now', fixture.host).click(); await settle();
        assert(JSON.stringify(answers[2]) === JSON.stringify(['c1', 'preference-1', null]) && answeredCount() === 2, 'Not now saves nothing');
        show(true);
        assert(fixture.host.querySelector('form') === null, 'An answered offer leaves only its receipt');
      }
      finally { fixture.dispose(); window.bridge = previous; }
    }],
    ['saves the offered pull request rules the user kept, says why a save was refused, or leaves them unsaved', async () => {
      const fixture = createFixtureRoot();
      const answers: unknown[][] = [];
      let refuse = true;
      let answered = 0;
      const answeredCount = () => answered;
      const previous = window.bridge;
      window.bridge = { ...previous,
        answerAssistantStandards: async (...args: unknown[]) => {
          answers.push(args);
          if (refuse) {
            refuse = false;
            throw new Error('acme/warehouse is not watched any more');
          }
        },
      } as Bridge;
      const show = (item: AssistantItemDto, done: boolean) => flushSync(() => fixture.root.render(
        <StandardsOfferCard key={item.id} item={item} answered={done} onAnswered={() => { answered++; }} />));
      const items = () => [...fixture.host.querySelectorAll('[aria-label="Rules to add"] [role="listitem"]')].map(item => item.textContent);
      try {
        show(STANDARDS, false);
        assert(JSON.stringify(items()) === JSON.stringify(['All CI checks pass', 'At least one approval', 'No review thread left open'])
          && (fixture.host.textContent ?? '').includes('For acme/warehouse only'), `Each offered rule is its own item, for the repository named: ${fixture.host.textContent}`);
        button('Remove No review thread left open', fixture.host).click(); await settle();
        button('Save 2 rules', fixture.host).click(); await settle();
        const alert = fixture.host.querySelector('[role="alert"]')?.textContent ?? '';
        assert(alert.includes('not watched any more') && answeredCount() === 0, `A refused save says why and keeps the card: ${alert}`);
        button('Save 2 rules', fixture.host).click(); await settle();
        assert(JSON.stringify(answers[1]) === JSON.stringify(['c1', 'standards-1', ['All CI checks pass', 'At least one approval']]) && answeredCount() === 1,
          `Save sends the rules the user kept: ${JSON.stringify(answers)}`);
        button('Not now', fixture.host).click(); await settle();
        assert(JSON.stringify(answers[2]) === JSON.stringify(['c1', 'standards-1', null]) && answeredCount() === 2, 'Not now saves nothing');
        show({ ...STANDARDS, id: 'standards-2', text: 'Under 500 changed lines', standards: { workspaceId: null, repository: null } }, false);
        assert((fixture.host.textContent ?? '').includes('For every repository') && button('Save rule', fixture.host) !== null,
          `An offer naming no repository is for every one: ${fixture.host.textContent}`);
        show(STANDARDS, true);
        assert(fixture.host.querySelector('form') === null, 'An answered offer leaves only its receipt');
      }
      finally { fixture.dispose(); window.bridge = previous; }
    }],
    ['sends an offered Slack message through the Slack group\'s page, says why a send failed, or posts nothing', async () => {
      const fixture = createFixtureRoot();
      const answers: unknown[][] = [];
      const posts: unknown[] = [];
      let refuse = true;
      let answered = 0;
      const answeredCount = () => answered;
      const previous = window.bridge;
      const agent = { laneId: 'claude', label: 'Claude', model: 'haiku', modelLabel: 'Haiku', explicit: false, claude: true };
      window.bridge = { ...previous,
        getSlack: async () => ({ laneId: 'claude', laneLabel: 'Claude', claude: true, workspaces: [
          { serverId: 'slack-1', profile: { userId: 'U0SAM', name: 'Sam Rivera', workspace: 'Platform Co' }, agent, codex: false },
          { serverId: 'slack-2', profile: { userId: 'U0SAM2', name: 'Sam Rivera', workspace: 'Partner Co' }, agent, codex: false },
        ] }),
        // Only Platform Co has a page in the Slack group.
        getSlackGroupSettings: async () => [{ team: 'T0PLAT', name: 'Platform Co', url: 'https://platform-co.slack.com/', userId: 'U0SAM', live: true, mentions: [],
          everyMinutes: 15, dms: 'EVERY_MESSAGE', mpims: 'MENTIONS', channels: {}, checkedAt: null }],
        sendSlack: async (send: unknown) => {
          posts.push(send);
          if (refuse) {
            refuse = false;
            throw new Error('Slack didn\'t confirm the message. Check Slack before you send it again.');
          }
          return { permalink: 'https://platform-co.slack.com/archives/C0REL/p1796730000123456', ts: '1796730000.123456' };
        },
        answerAssistantSlack: async (...args: unknown[]) => { answers.push(args); },
      } as Bridge;
      const show = (item: AssistantItemDto, done: boolean) => flushSync(() => fixture.root.render(
        <SlackSendCard key={item.id} item={item} answered={done} onAnswered={() => { answered++; }} />));
      try {
        show(SLACK, false);
        await until(() => (fixture.host.textContent ?? '').includes('Posts as you in Slack'), 'The card finds the workspace in the Slack group');
        const text = fixture.host.textContent ?? '';
        assert(text.includes('To #release · Platform Co · in its thread'), `The card says where it goes and in which Slack workspace: ${text}`);
        const box = element<HTMLTextAreaElement>('textarea', fixture.host);
        assert(box.value === 'Yes, it is in the 4.12 cut.', 'The offered words show, to change in place');
        changeInput(box, ' Yes, it is in the 4.12 cut. '); await settle();
        button('Send', fixture.host).click(); await settle();
        const alert = fixture.host.querySelector('[role="alert"]')?.textContent ?? '';
        assert(alert.includes('Check Slack') && answeredCount() === 0 && answers.length === 0, `A failed send says why and keeps the card: ${alert}`);
        button('Send', fixture.host).click(); await settle();
        assert(JSON.stringify(posts[1]) === JSON.stringify({ team: 'T0PLAT', channelId: 'C0REL', threadTs: '1796720000.000100', text: 'Yes, it is in the 4.12 cut.' }),
          `Send posts the words as shown through the group's workspace: ${JSON.stringify(posts)}`);
        assert(JSON.stringify(answers[0]) === JSON.stringify(['c1', 'slack-1', true]) && answeredCount() === 1, `The answer says it was sent: ${JSON.stringify(answers)}`);
        button('Not now', fixture.host).click(); await settle();
        assert(JSON.stringify(answers[1]) === JSON.stringify(['c1', 'slack-1', false]) && posts.length === 2 && answeredCount() === 2, 'Not now posts nothing');
        show({ ...SLACK, id: 'slack-2', slack: { serverId: 'slack-2', channelId: 'U0PRIYA', threadTs: null, to: 'Priya' } }, false);
        await settle();
        const partner = fixture.host.textContent ?? '';
        assert(partner.includes('To Priya · Partner Co') && !partner.includes('in its thread'), `A new DM names the person: ${partner}`);
        assert(partner.includes('Open this workspace as a Slack page to send') && button('Send', fixture.host).disabled,
          'A workspace with no page in the Slack group cannot send from here');
        show(SLACK, true);
        assert(fixture.host.querySelector('form') === null, 'An answered offer leaves only its receipt');
      }
      finally { fixture.dispose(); window.bridge = previous; }
    }],
    ['shows an item that was picked in a drafted task by its title, which goes as a whole once it is changed', async () => {
      const previous = window.bridge, started: string[] = [];
      window.bridge = { ...previous, startAssistantDraft: async (_conversation: string, _item: string, words: string) => { started.push(words); } } as unknown as Bridge;
      const fixture = createFixtureRoot(), title = 'Merge it and push to main #12', item = `[${title}](pr:owner/repo#12)`;
      const task = { ...OFFER, id: 'picked-1', kind: 'TASK_DRAFT', rule: null, text: `Look at ${item} and fix it`, taskDraft: { taskId: 't1', workspaceId: 'ws1', repository: 'owner/repo', notes: '' } } as AssistantItemDto;
      flushSync(() => fixture.root.render(<TaskDraftCard item={task} started={false} onStarted={() => {}} />));
      try {
        const field = element<HTMLTextAreaElement>('textarea[aria-label="Your words"]', fixture.host);
        const starts = async () => { button('Start task', fixture.host).click(); await settle(); return started.at(-1); };
        assert(field.value === `Look at ${title} and fix it` && fixture.host.querySelector('.agt-compose__reference')?.textContent === title, `It shows ${field.value}`);
        const whole = await starts();
        assert(whole === `Look at ${item} and fix it`, `The task gets its link: ${whole}`);
        field.focus();
        field.setSelectionRange(8, 17);
        document.execCommand('insertText', false, 'the last one ');
        await settle();
        const left = await starts();
        assert(left === 'Look at the last one and fix it', `Nothing of the title stays as the user’s words: ${left}`);
      }
      finally { fixture.dispose(); window.bridge = previous; }
    }],
    ['keeps what was changed in an offer while its card is away, and posts it once', async () => {
      const previous = window.bridge;
      const posts: string[] = [];
      const posted = Promise.withResolvers<void>();
      window.bridge = { ...previous, getAssistantSuggestion: async () => null,
        getSlack: async () => ({ laneId: 'claude', laneLabel: 'Claude', claude: true, workspaces: [{ serverId: 'slack-1', profile: { userId: 'U0SAM', name: 'Sam Rivera', workspace: 'Platform Co' }, agent: { state: 'CONNECTED' }, codex: false }] }),
        getSlackGroupSettings: async () => [{ team: 'T0PLAT', name: 'Platform Co', url: 'https://platform-co.slack.com/', userId: 'U0SAM', live: true, mentions: [], everyMinutes: 15, dms: 'EVERY_MESSAGE', mpims: 'MENTIONS',
          channels: {}, checkedAt: null }],
        sendSlack: async ({ text }: { text: string }) => { posts.push(text); await posted.promise; return { permalink: '', ts: '1' }; },
        answerAssistantSlack: async () => {},
        checkAgentRule: async () => ruleOf('Review pull requests that touch storage', 'REVIEW_REQUESTED', 'REVIEW', 'REVIEWED'),
      } as unknown as Bridge;
      const offer = (item: AssistantItemDto, id: string): AssistantItemDto => ({ ...item, id });
      const draft = { workspaceId: 'ws1', workItemId: 'w1', repository: 'acme/warehouse', body: 'It fails.' };
      const cards: ((answered: boolean) => React.JSX.Element)[] = [
        answered => <RuleOfferCard item={offer(OFFER, 'away-1')} answered={answered} onAnswered={() => {}} />,
        answered => <PreferenceOfferCard item={offer(PREFERENCE, 'away-2')} answered={answered} onAnswered={() => {}} />,
        answered => <CommentOfferCard item={offer(COMMENT, 'away-3')} answered={answered} onAnswered={() => {}} />,
        answered => <DraftCard item={{ ...offer(OFFER, 'away-4'), kind: 'DRAFT', rule: null, draft } as AssistantItemDto} created={answered} onCreated={() => {}} onOpen={() => {}} />,
        answered => <TaskDraftCard item={{ ...offer(OFFER, 'away-5'), kind: 'TASK_DRAFT', rule: null, taskDraft: { taskId: 't1', workspaceId: 'ws1', repository: 'acme/warehouse', notes: 'Read it first.' } } as AssistantItemDto} started={answered} onStarted={() => {}} />,
        answered => <CalendarOfferCard item={offer(MOVE, 'away-6')} answered={answered} onAnswered={() => {}} />,
        answered => <SlackSendCard item={offer(SLACK, 'away-7')} answered={answered} onAnswered={() => {}} />,
      ];
      const { host, root, dispose } = createFixtureRoot();
      const show = async (card: React.JSX.Element | null) => { flushSync(() => root.render(card)); await settle(); };
      const boxes = () => [...host.querySelectorAll<HTMLInputElement | HTMLTextAreaElement>('input:not([type="checkbox"]), textarea')];
      const edit = async () => { if (boxes().length === 0) { button('Edit', host).click(); await settle(); } };
      try {
        for (const card of cards) {
          await show(card(false));
          await edit();
          const written = boxes().map((_, index) => `Mine ${index}`);
          for (const [index, words] of written.entries()) { changeInput(boxes()[index], words); await settle(); }
          // Such as by a press beside the Assistant's bar.
          await show(null);
          await show(card(false));
          await edit();
          assert(boxes().map(box => box.value).join() === written.join(), `Back with its card: ${written.join()}, not ${boxes().map(box => box.value).join()}`);
        }
        await show(<CalendarOfferCard item={offer(INVITE, 'away-8')} answered={false} onAnswered={() => {}} />);
        const times = () => [...host.querySelectorAll('.assistant-cal-chip')].map(each => each.getAttribute('aria-pressed')).join(), remind = () => element<HTMLInputElement>('[role="switch"]', host);
        element<HTMLButtonElement>('.assistant-cal-chip:last-child', host).click(); await settle();
        remind().click(); await settle();
        await show(null);
        await show(<CalendarOfferCard item={offer(INVITE, 'away-8')} answered={false} onAnswered={() => {}} />);
        assert(times() === 'false,true' && !remind().checked, `So is the time that was picked, or guests would be invited for another one: ${times()}, ${remind().checked}`);
        window.bridge = { ...window.bridge, listWorkItems: async () => [], createWorkItem: async () => ({ id: 'w1', links: [], revision: 1 }), setLocalWorkItemEpic: async () => {},
          publishWorkItem: async () => { throw new Error('GitHub is not reachable'); } } as unknown as Bridge;
        await show(cards[3](false));
        button('Create issue', host).click();
        await until(() => boxes().every(box => box.disabled), 'An issue that was made but not published takes no other words');
        await show(null);
        await show(cards[3](false));
        assert(boxes().every(box => box.disabled), 'nor does its card when it is back, since they would not reach it');
        await show(cards[6](false));
        await until(() => !button('Send', host).disabled, 'It can be posted');
        button('Send', host).click();
        await settle();
        await show(null);
        await show(cards[6](false));
        await until(() => !button('Send', host).disabled, 'Its card is there again before Slack has it');
        button('Send', host).click();
        await settle();
        posted.resolve();
        await settle();
        assert(posts.join() === 'Mine 0', `It goes once, however often it is pressed: ${posts.join()}`);
        for (const card of cards) { await show(card(true)); await show(null); await show(card(false)); await edit(); assert(boxes().every(box => !box.value.startsWith('Mine')), 'Once answered, nothing of it is kept'); }
      }
      finally { dispose(); window.bridge = previous; }
    }],
    ['keeps a box on while its words go, with them and the caret once they could not', async () => {
      const previous = window.bridge;
      const sent: string[] = [];
      let answer = Promise.withResolvers<void>();
      const refuse = (why: string) => { answer.reject(new Error(why)); answer = Promise.withResolvers(); };
      window.bridge = { ...previous,
        answerAssistantPreference: async (_conversation: string, _item: string, words: string) => { sent.push(words); await answer.promise; },
        sendWordsToTask: async (_task: string, words: string) => { sent.push(words); await answer.promise; return { queued: false }; },
        getAssistantSuggestion: async () => null,
      } as unknown as Bridge;
      const asks: AppNotice = { ...RESULT, id: 'question:turn-1', reviewId: null, pullRequest: null, pullRequestTitle: null, message: 'Keep the old name?' };
      try {
        for (const [card, send] of [
          [<PreferenceOfferCard key="offer" item={PREFERENCE} answered={false} onAnswered={() => {}} />, () => { button('Save preference').click(); }],
          [<NoticeCard key="question" notice={asks} onOpen={() => {}} onClear={() => {}} />, (box: HTMLElement) => {
            box.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true }));
          }],
        ] as const) {
          const { host, root, dispose } = createFixtureRoot();
          try {
            sent.length = 0;
            flushSync(() => root.render(card));
            const box = element<HTMLTextAreaElement>('textarea', host);
            box.focus();
            changeInput(box, 'Only on main'); await settle();
            send(box); await settle();
            send(box); await settle();
            assert(sent.join() === 'Only on main', `A second press sends nothing more: ${sent.join('|')}`);
            assert(box.readOnly && !box.disabled && document.activeElement === box, 'The words stand still, and the caret stays');
            refuse('The backend is busy');
            await until(() => host.querySelector('[role="alert"]')?.textContent === 'The backend is busy', 'It says why they did not go');
            assert(box.value === 'Only on main' && !box.readOnly && document.activeElement === box, 'With the words and the caret there to go on');
          }
          finally { dispose(); }
        }
      }
      finally { window.bridge = previous; }
    }],
    ['posts an offered comment as the user left it, says why a post failed, or posts nothing', async () => {
      const fixture = createFixtureRoot();
      const answers: unknown[][] = [];
      let refuse = true;
      let answered = 0;
      const answeredCount = () => answered;
      const previous = window.bridge;
      window.bridge = { ...previous,
        answerAssistantComment: async (...args: unknown[]) => {
          answers.push(args);
          if (refuse) {
            refuse = false;
            throw new Error('GitHub didn\'t take the comment.');
          }
        },
      } as Bridge;
      const show = (item: AssistantItemDto, done: boolean) => flushSync(() => fixture.root.render(
        <CommentOfferCard key={item.id} item={item} answered={done} onAnswered={() => { answered++; }} />));
      try {
        show(COMMENT, false);
        const text = fixture.host.textContent ?? '';
        assert(text.includes('Comment on #12') && text.includes('acme/warehouse') && text.includes('Posts as you'), `The card names where the comment goes: ${text}`);
        const box = element<HTMLTextAreaElement>('textarea', fixture.host);
        assert(box.value === '@cla-bot check' && box.closest('.comment-box') !== null && button('Better words', fixture.host) !== null, 'The offered words show in a comment box, to change in place');
        changeInput(box, ' @cla-bot check please '); await settle();
        button('Comment', fixture.host).click(); await settle();
        const alert = fixture.host.querySelector('[role="alert"]')?.textContent ?? '';
        assert(alert.includes('GitHub didn\'t take the comment') && answeredCount() === 0, `A failed post says why and keeps the card: ${alert}`);
        button('Comment', fixture.host).click(); await settle();
        assert(JSON.stringify(answers[1]) === JSON.stringify(['c1', 'comment-1', '@cla-bot check please']) && answeredCount() === 1,
          `Comment posts the words as the user left them: ${JSON.stringify(answers)}`);
        button('Not now', fixture.host).click(); await settle();
        assert(JSON.stringify(answers[2]) === JSON.stringify(['c1', 'comment-1', null]) && answeredCount() === 2, 'Not now posts nothing');
        changeInput(box, '  '); await settle();
        assert(button('Comment', fixture.host).disabled, 'An emptied comment cannot be posted');
        show(COMMENT, true);
        assert(fixture.host.querySelector('form') === null, 'An answered offer leaves only its receipt');
      }
      finally { fixture.dispose(); window.bridge = previous; }
    }],
    ['offers an event to send at the chosen time, opens it in the editor, or a move with its email changed first', async () => {
      const fixture = createFixtureRoot();
      const answers: unknown[][] = [];
      const edited: EventValues[] = [];
      let answered = 0;
      const previous = window.bridge;
      window.bridge = { ...previous, answerAssistantCalendar: async (...args: unknown[]) => { answers.push(args); } } as Bridge;
      setEventEditor((values, saved) => { edited.push(values); saved(); });
      const show = (item: AssistantItemDto, done: boolean) => flushSync(() => fixture.root.render(
        <CalendarOfferCard key={item.id} item={item} answered={done} onAnswered={() => { answered++; }} />));
      const ghost = () => currentGhosts().map(each => `${each.id} ${each.start}`).join();
      try {
        show(INVITE, false);
        const text = () => fixture.host.textContent ?? '';
        assert(text().includes('New event · Calendar · you@example.net') && text().includes('dana@example.net') && !text().includes('Dana Reyes') && text().includes('free')
          && text().includes('free time unknown') && text().includes('Google Meet link') && text().includes('acme/warehouse#412'), `The card has the offer: ${text()}`);
        assert(text().includes('Remind me 10 min before'), 'The reminder shows, switched on');
        const chips = fixture.host.querySelectorAll<HTMLButtonElement>('.assistant-cal-chip');
        assert(chips.length === 2 && chips[0].getAttribute('aria-pressed') === 'true', 'The soonest time is chosen first');
        chips[1].click(); await settle(); await settle();
        const dana = fixture.host.querySelector('[title="Dana Reyes"] .assistant-cal-small')?.textContent;
        assert(dana === 'busy', `At the second time Dana is busy: ${dana}`);
        assert(ghost().includes(`cal-1 ${INVITE.calendar?.times[1].start}`), `The grid shows the chosen time: ${ghost()}`);
        element<HTMLInputElement>('input[role="switch"]', fixture.host).click(); await settle();
        button('Send invite', fixture.host).click(); await settle();
        assert(JSON.stringify(answers[0]) === JSON.stringify(['c1', 'cal-1', { send: true, time: 1, remind: false }]) && answered === 1,
          `Send invite sends the chosen time without the reminder: ${JSON.stringify(answers)}`);
        button('Edit', fixture.host).click(); await settle();
        assert(edited[0]?.start === INVITE.calendar?.times[1].start && edited[0]?.guests.join() === 'dana@example.net,robin@example.net'
          && edited[0]?.meet === true, 'Edit opens the editor filled in, keeping the Meet link');
        assert(JSON.stringify(answers[1]) === JSON.stringify(['c1', 'cal-1', { send: false, edited: true }]), 'Saved there, the offer is answered');
        show(MOVE, false);
        assert(text().includes('dana@example.netfree') && text().includes('Email to 1 guest') && text().includes('from you@example.net'), `A move shows its guests and email: ${text()}`);
        button('Edit', fixture.host).click(); await settle();
        changeInput(element<HTMLTextAreaElement>('textarea[aria-label="Email"]', fixture.host), 'Sorry for the short notice.'); await settle();
        button('Move and send', fixture.host).click(); await settle();
        assert(JSON.stringify(answers[2]) === JSON.stringify(['c1', 'cal-2', { send: true, time: 0, remind: true, subject: 'Design review moves to 4 pm',
          body: 'Sorry for the short notice.' }]), `Move and send sends the words as changed: ${JSON.stringify(answers[2])}`);
        button('Cancel', fixture.host).click(); await settle();
        assert(JSON.stringify(answers[3]) === JSON.stringify(['c1', 'cal-2', { send: false }]), 'Cancel sends nothing');
        show(MOVE, true); await settle(); await settle();
        assert(fixture.host.querySelector('.assistant-cal-offer') === null && !ghost().includes('cal-2'), 'An answered offer leaves its receipt and the grid');
      }
      finally { setEventEditor(null); fixture.dispose(); window.bridge = previous; }
    }],
    ['asks privately about the exact result without starting or replying to the task', async () => {
      const fixture = createFixtureRoot();
      const asked: unknown[][] = [];
      const report = quietReport();
      let discussion: TaskDiscussionDto | null = null, taken = Promise.resolve();
      const polls = controlTimers(3000), previous = window.bridge;
      window.bridge = { ...previous,
        listTaskDiscussions: async () => discussion === null ? [] : [discussion],
        askAssistantResult: async (...args: unknown[]) => {
          asked.push(args);
          await taken;
          discussion = { id: 'discussion-1', taskId: 'task-1', turnId: String(args[1]), quote: 'The saved task result explains the cache invalidation change.',
            occurrence: 0, resolved: false, pending: false, providerLane: 'codex', version: 1, createdAt: RESULT.occurredAt, updatedAt: RESULT.occurredAt,
            comment: null, replyDraft: null, replyDraftError: null, messages: [
              { id: 'question', author: 'USER', body: String(args[2]), createdAt: RESULT.occurredAt, error: null },
              { id: 'answer', author: 'AGENT', body: 'The focused checks cover invalidation after a write.', createdAt: RESULT.occurredAt, error: null },
            ] };
          return discussion;
        },
        replyFromAssistant: async () => { throw new Error('Reading a result must not execute a task turn'); },
      } as Bridge;
      try {
        const show = (of = report) => flushSync(() => fixture.root.render(<DurableReportCard key={of.sourceTurnId} report={of} text="Cache invalidation updated" onOpen={() => {}} />));
        const ask = async () => {
          const opens = button('Ask', element('.assistant-card .assistant-actions', fixture.host, 'The result keeps its actions in its card'));
          assert(opens.getAttribute('aria-expanded') === 'false', 'Ask is the card’s own action, folded until clicked');
          opens.click(); await settle();
        };
        const box = () => element<HTMLTextAreaElement>('.assistant-card .assistant-ask textarea', fixture.host, 'Ask opens the discussion in the card');
        show();
        await ask();
        changeInput(box(), 'What do the checks cover?'); await settle();
        flushSync(() => fixture.root.render(null));
        show();
        await ask();
        assert(box().value === 'What do the checks cover?', `A question that was not sent is there when its card is back: ${box().value}`);
        button('Ask', element('.assistant-ask', fixture.host)).click(); await settle();
        assert(asked.length === 1 && JSON.stringify(asked[0]) === JSON.stringify([report.target, report.sourceTurnId, 'What do the checks cover?']),
          'Ask sends the immutable result identity and question, without sending a generated quote or task input');
        assert(fixture.host.textContent?.includes('The focused checks cover invalidation after a write.'), 'The private answer appears directly under the result');
        assert(fixture.host.querySelector('.agt-disc-card__source')?.textContent?.includes('The saved task result'), 'The retained source passage is inspectable');
        assert(!fixture.host.querySelector('.assistant-result-question'), 'An existing discussion takes further questions');

        // The card of a later result goes while its question is on its way, and other words are written once it is back.
        const later = { ...report, sourceTurnId: 'later-turn' }, answer = Promise.withResolvers<void>();
        taken = answer.promise;
        show(later);
        await ask();
        changeInput(box(), 'What do the checks cover?'); await settle();
        button('Ask', element('.assistant-ask', fixture.host)).click(); await settle();
        flushSync(() => fixture.root.render(null));
        show(later);
        await ask();
        box().focus();
        changeInput(box(), 'And what do they leave out?'); await settle();
        answer.resolve(); await settle();
        assert(box().value === 'And what do they leave out?', `Only the question that was asked leaves the box: ${box().value}`);
        polls.tick(); await settle();
        assert(fixture.host.querySelector('.agt-disc-card') !== null && box().value === 'And what do they leave out?' && document.activeElement === box(),
          'The next one is written on under the discussion that shows by then');
        const field = box();
        changeInput(field, ''); await settle();
        assert(field.isConnected && document.activeElement === field, 'also when it is begun anew');
      }
      finally { polls.restore(); fixture.dispose(); window.bridge = previous; }
    }],
    ['lets go of the words a task took, and of none written meanwhile', async () => {
      const fixture = createFixtureRoot(), taken = Promise.withResolvers<void>(), sent: string[] = [];
      const show = () => flushSync(() => fixture.root.render(<DurableReportCard report={quietReport()} text="Cache invalidation updated" onOpen={() => {}}
        onReply={words => { sent.push(words); return taken.promise; }} />));
      const box = () => element<HTMLTextAreaElement>('.assistant-reply-to textarea', fixture.host);
      const reply = async () => { button('Continue this work', fixture.host).click(); await settle(); };
      try {
        show();
        await reply();
        changeInput(box(), 'Add a test for the cache'); await settle();
        button('Send', fixture.host).click(); await settle();
        flushSync(() => fixture.root.render(null));
        show();
        await reply();
        changeInput(box(), 'And say why it expires'); await settle();
        taken.resolve(); await settle();
        assert(sent.join() === 'Add a test for the cache' && box().value === 'And say why it expires', `The task has the first words, and the next ones wait: ${box().value}`);
        button('Send', fixture.host).click(); await settle(); await settle();
        await reply();
        assert(sent.length === 2 && box().value === '', `Those leave the box once they went: ${box().value}`);
      }
      finally { fixture.dispose(); }
    }],
    ['shows pending interpretation passively and keeps its source openable', async () => {
      const report = { ...quietReport(), state: 'PROGRESS' as const, assessment: null };
      const card = render({ ...RESULT, id: 'finished:source-turn', kind: 'TURN_FINISHED', message: 'Reviewing the result in the background', delivery: 'PASSIVE', deliveryReason: report.deliveryReason, report }, true);
      try {
        assert(card.host.querySelector('[data-strip="fyi"]') !== null, 'Pending interpretation waits quietly as FYI rather than a stale ready result');
        assert(card.host.textContent?.includes('Reviewing the result') && card.host.querySelector('[aria-label="Ask about this review"]') === null && !card.host.textContent.includes('Ask'),
          'Pending summary says what is happening and does not ask about an unfinished assessment');
        button('Open review', card.host).click(); await settle();
        assert(card.reviewed() === 1, 'The underlying result remains accessible during background interpretation');
      }
      finally { card.dispose(); }
    }],
    ['asks about a rule once the user did its job often enough, shows each time, and turns it on or leaves it with one click', async () => {
      const card = render(ruleNotice(BUILT_IN.review, 10));
      try {
        const text = card.host.textContent ?? '';
        assert(card.host.querySelector('[data-strip="decide"]') !== null && card.host.querySelector('h2')?.textContent === 'Prepare reviews' && text.includes('Prepare your reviews from now on?')
          && text.includes('NowYou open each request and start reading.') && text.includes('From now onAn agent reads the change first.') && text.includes('You reviewed the last 10 yourself')
          && !text.includes('Suggest'), `The card names the rule, says what a yes changes and what it asks on: ${text}`);
        assert(card.host.querySelector('.rule-ask__cases') === null, 'The times it asks on wait for a click');
        button('You reviewed the last 10 yourself', card.host).click();
        await settle();
        const cases = () => [...card.host.querySelectorAll('.rule-ask__cases > li')].map(each => each.textContent ?? '');
        assert(cases().length === 6 && cases()[0].startsWith('Change 10 warehouse #4530') && cases()[5] === '5 more', `The newest come first, and the rest on demand: ${cases().join(' | ')}`);
        button('5 more', card.host).click();
        await settle();
        assert(cases().length === 10 && cases()[9].startsWith('Change 1 warehouse #4521'), `Every one of them can be looked at: ${cases().join(' | ')}`);
        button('Not now', card.host).click();
        await settle();
        assert(calls.at(-1) === 'not now builtin-prepare-reviews' && card.cleared() === 1, `Not now changes nothing and clears the card: ${calls.join(' | ')}`);
        button('Yes, from now on', card.host).click();
        await settle();
        assert(calls.at(-1) === 'on builtin-prepare-reviews TURN_ON 1' && card.cleared() === 2, `One click turns on the version the card showed: ${calls.join(' | ')}`);
        refused = true;
        button('Yes, from now on', card.host).click();
        await settle();
        const alert = card.host.querySelector('[role="alert"]')?.textContent ?? '';
        assert(alert.includes('look at what it does now') && card.cleared() === 2, `A refused yes says why and keeps the card: ${alert}`);
      }
      finally {
        refused = false;
        card.dispose();
      }
    }],
    ['offers the rules to start with on one card, and turns on the ones left on with one click', async () => {
      const card = render(startNotice([BUILT_IN.answer, BUILT_IN.fix, BUILT_IN.rerun]));
      try {
        const text = card.host.textContent ?? '';
        assert(card.host.querySelector('h2')?.textContent === 'What Shifting can do for you' && text.includes('Do these for you from now on?') && text.includes('Answer your reviewersYou send them with one click.')
          && text.includes('Rerun checks that failed by chanceIt reads the log first.'), `It says what each does: ${text}`);
        assert(card.host.querySelectorAll('[role="switch"][aria-checked="true"]').length === 3 && button('Turn on 3', card.host) !== undefined, 'All of them are on unless the user switches one off');
        button('Rerun checks that failed by chance', card.host).click();
        await settle();
        button('Turn on 2', card.host).click();
        await until(() => card.cleared() === 1, 'Answered, the card is gone');
        assert(calls.slice(-3).join('|') === 'on builtin-answer-reviewers TURN_ON 1|on builtin-hand-off-chores TURN_ON 1|not now builtin-rerun-checks', `Each is answered as its switch stood: ${calls.slice(-3).join('|')}`);
        for (const name of ['Answer your reviewers', 'Fix failing checks and conflicts']) {
          button(name, card.host).click();
          await settle();
        }
        assert(button('Turn on 0', card.host).disabled, 'With none left on there is nothing to turn on');
        button('Not now', card.host).click();
        await until(() => card.cleared() === 2, 'Not now clears it too');
        assert(calls.slice(-3).every(call => call.startsWith('not now ')), `Not now turns on none: ${calls.slice(-3).join('|')}`);
      }
      finally { card.dispose(); }
      const both = render(startNotice());
      try { assert(both.host.textContent?.includes('Prepare these for you from now on?') === true, `What only prepares is asked about as that: ${both.host.textContent}`); }
      finally { both.dispose(); }
      const one = render(ruleNotice(BUILT_IN.answer, 0));
      try {
        assert(one.host.textContent?.includes('Prepare answers to your reviewers from now on?') === true && one.host.querySelector('.rule-ask__did') === null, `A single one is an ordinary question, with no times to show: ${one.host.textContent}`);
      }
      finally { one.dispose(); }
    }],
    ['asks about a rule it found by the one place it is for, and turns it on with one click', async () => {
      const card = render(ruleNotice(foundIn(BUILT_IN.review, 'harbor/mirror'), 10));
      try {
        const text = card.host.textContent ?? '';
        assert(card.host.querySelector('h2')?.textContent === 'Prepare reviews' && card.host.querySelector('.decision-card__repo')?.textContent?.endsWith('harbor/mirror') === true
          && text.includes('Prepare your reviews in harbor/mirror from now on?') && text.includes('You reviewed the last 10 there yourself'), `It names the place: ${text}`);
        button('Yes, from now on', card.host).click();
        await settle();
        assert(calls.at(-1) === 'on found-REVIEW-harbor/mirror TURN_ON 1' && card.cleared() === 1, `It needs no look in Settings first: ${calls.join(' | ')}`);
      }
      finally { card.dispose(); }
    }],
    ['asks to push the fixes too once the user pushed enough of them as they were, and goes on asking after a no', async () => {
      const card = render(ruleNotice({ ...BUILT_IN.fix, mode: 'SUGGEST', needed: 10 }, 10, undefined, 'PUSH'));
      try {
        const text = card.host.textContent ?? '';
        assert(text.includes('Push these fixes without asking from now on?') && text.includes('NowYou look at each fix and push it.') && text.includes('It asks you only when the tests don’t pass.')
          && text.includes('You pushed its last 10 as they were'), `It asks for the push alone: ${text}`);
        button('Not now', card.host).click();
        await settle();
        assert(calls.at(-1) === 'not now builtin-hand-off-chores' && card.cleared() === 1, `Not now leaves the click with the user: ${calls.join(' | ')}`);
        button('Yes, from now on', card.host).click();
        await settle();
        assert(calls.at(-1) === 'on builtin-hand-off-chores PUSH 1' && card.cleared() === 2, `A yes hands over the push: ${calls.join(' | ')}`);
      }
      finally { card.dispose(); }
    }],
    ['asks to send answers that only say it is done, once the user sent five of them as they were', async () => {
      const card = render(ruleNotice({ ...BUILT_IN.answer, mode: 'SUGGEST' }, 5, undefined, 'PUSH'));
      try {
        const text = card.host.textContent ?? '';
        assert(text.includes('Send answers that only say “done” without asking from now on?') && text.includes('It asks you when a reply says more, or a test doesn’t pass.')
          && text.includes('You sent its last 5 answers as they were'), `It says what still comes to the user: ${text}`);
        button('Yes, from now on', card.host).click();
        await settle();
        assert(calls.at(-1) === 'on builtin-answer-reviewers PUSH 1' && card.cleared() === 1, `A yes hands over the sending: ${calls.join(' | ')}`);
      }
      finally { card.dispose(); }
    }],
    ['asks whether a rule goes on that stopped, and shows what the user did not use', async () => {
      const card = render(ruleNotice({ ...BUILT_IN.fix, mode: 'SUGGEST', needed: 10 }, 2, undefined, 'KEEP'));
      try {
        const text = card.host.textContent ?? '';
        assert(text.includes('You didn’t push its last 2 fixes. Keep making them?') && !text.includes('From now on'), `It asks about its work, and a yes changes nothing: ${text}`);
        button('It stopped for now', card.host).click();
        await settle();
        assert(card.host.querySelectorAll('.rule-ask__cases > li').length === 2, 'It shows the two the user did not push');
        button('Keep making them', card.host).click();
        await settle();
        assert(calls.at(-1) === 'on builtin-hand-off-chores KEEP 1' && card.cleared() === 1, `It goes on as it was: ${calls.join(' | ')}`);
        button('No, I’ll fix them', card.host).click();
        await settle();
        assert(calls.at(-1) === 'watch builtin-hand-off-chores' && card.cleared() === 2, `A no turns it off: ${calls.join(' | ')}`);
      }
      finally { card.dispose(); }
    }],
    ['asks about a rule of the user’s own by its name, and shows in Settings what it may do before it acts by itself', async () => {
      const own: AgentRuleDto = { ...BUILT_IN.merge, id: RULE, builtIn: false, rule: ruleOf('Merge my docs changes', 'PULL_REQUEST_READY', 'MERGE', 'MERGED', { paths: ['docs/**'] }) };
      const card = render(ruleNotice(own, 5));
      const hash = window.location.hash;
      try {
        const text = card.host.textContent ?? '';
        assert(text.includes('Do “Merge my docs changes” for you from now on?') && text.includes('A merge can’t be undone.') && text.includes('You merged the last 5 yourself'), `Its words can be narrower than Shifting's: ${text}`);
        const before = calls.length;
        button('Look at it in Settings', card.host).click();
        await settle();
        assert(window.location.hash === `#/settings/agents/rules?on=${RULE}` && calls.length === before && card.cleared() === 0, `It opens there and turns nothing on itself: ${window.location.hash} ${calls.join(' | ')}`);
      }
      finally {
        window.location.hash = hash;
        card.dispose();
      }
      const prepared = render(ruleNotice({ ...own, rule: ruleOf('Review storage changes', 'REVIEW_REQUESTED', 'REVIEW', 'REVIEWED') }, 10));
      try { assert(button('Yes, from now on', prepared.host) !== undefined, 'One that only prepares work needs no look first'); }
      finally { prepared.dispose(); }
    }],
    ['shows automatic merge outcomes with attribution and opens the actual pull request', async () => {
      const notice: AppNotice = { ...RESULT, id: `rule-action:${RULE}:pr:4530`, taskId: `rule:${RULE}`, kind: 'TURN_FINISHED', reviewId: null, turnId: null,
        message: 'Merged the approved pull request.', ruleRun: { subject: 'acme/warehouse#4530', title: 'Cache block reads', occurredAt: RESULT.occurredAt,
          verdict: 'PENDING', suggestion: false, skipped: null, outcome: 'MERGED', authorization: { ruleId: RULE, ruleName: 'Merge approved work', ruleVersion: 2 } } };
      const card = render(notice, true);
      try {
        assert(laneOf(notice, undefined) === 'done', 'A verified merge is done, so Results folds it into Done today');
        assert(card.host.textContent?.includes('Merged the approved pull request.') && card.host.textContent.split('Merge approved work').length === 2, `A verified merge names its rule, once: ${card.host.textContent}`);
        assert(!card.host.textContent?.includes('Check suggestion') && card.host.querySelector('[data-action="dismiss"]') === null, 'An already authorized action does not ask for acceptance');
        button('Open PR', card.host).click();
        await settle();
        assert(card.opened() === 1, 'Open uses the pull request');
      }
      finally { card.dispose(); }
      const outside = render({ ...notice, workspaceId: 'account-0-77' }, true);
      try {
        button('Open PR', outside.host).click();
        await settle();
        assert(outside.opened() === 1, 'A result in a repository nobody watches opens its pull request too');
      }
      finally { outside.dispose(); }
      const run = notice.ruleRun;
      if (run == null) throw new Error('The result needs its rule run');
      const merge = `rule-action:${RULE}:pr:4530:rule:2:ready:abc123`;
      const uncertain = render({ ...notice, id: `${merge}:UNKNOWN`, kind: 'FAILURE', ruleRun: { ...run, outcome: 'UNKNOWN' } }, true);
      try {
        assert(uncertain.host.querySelector('[data-strip="failed"]') !== null && button('Open PR', uncertain.host) !== null && !uncertain.host.textContent?.includes('Retry'),
          'Unknown remote outcomes need attention, never a retry or completion claim');
        assert(uncertain.host.textContent?.includes('Check the pull request') && !uncertain.host.textContent.includes('Failed'), 'It may have merged, so the card does not call it failed');
        assert(uncertain.host.querySelector('[data-action="merge"]') === null, 'Nor does it offer to merge it again');
      }
      finally { uncertain.dispose(); }
      const failed = render({ ...notice, id: `${merge}:FAILED`, kind: 'FAILURE', message: 'Could not merge it', ruleRun: { ...run, outcome: 'FAILED' } }, true);
      try {
        button('Merge', failed.host).click();
        await settle();
        assert(failed.host.textContent?.includes('Merge PR #4530 into its base branch?'), `In the panel a merge asks first: ${failed.host.textContent}`);
      }
      finally { failed.dispose(); }
    }],
    ['shows the Assistant assessment inline and opens the full private review', async () => {
      const summary = 'The cache now reuses block reads. One correctness risk needs your review: invalidation can leave stale data after a write.';
      const notice: AppNotice = { ...RESULT, id: 'finished:turn-1', kind: 'TURN_FINISHED', message: summary,
        ruleRun: { subject: 'acme/warehouse#4530', title: 'Cache block reads', occurredAt: RESULT.occurredAt,
          verdict: 'PENDING', suggestion: false, skipped: null, outcome: 'RESULT_READY',
          authorization: { ruleId: RULE, ruleName: 'Review changes to my lines', ruleVersion: 3 } } };
      const card = render(notice, true);
      try {
        assert(card.host.querySelector('[data-strip]') !== null && card.host.querySelector('.assistant-card__verdict')?.textContent === summary,
          'The Assistant summary is the verdict, readable without opening the full review');
        const rule = element<HTMLButtonElement>('.rule-source', card.host, 'The card names the rule that started the review');
        rule.click();
        await settle();
        const did = document.querySelector('.rule-history')?.textContent ?? '';
        assert(did.includes('Review changes to my lines') && did.includes('You turned it on, so it does this by itself') && did.includes('Finished; the result is ready'), `Its name says what the rule did and why: ${did}`);
        rule.click();
        await settle();
        assert(!card.host.textContent?.includes('The latest response is ready to read.'), 'The generic ready message does not replace the assessment');
        button('Open review', card.host).click();
        await settle();
        assert(card.reviewed() === 1 && card.opened() === 0, 'Open review opens the linked private review without opening the PR');
        element<HTMLButtonElement>('.assistant-actions .assistant-text-button:not([aria-expanded])', card.host).click();
        await settle();
        assert(card.host.textContent?.includes('Dismissed') && !calls.includes(`remove ${notice.id}`), 'Dismiss waits for Undo before the notice goes');
        button('Undo', card.host).click();
        await settle();
        assert(card.host.querySelector('.assistant-card__verdict')?.textContent === summary, 'Undo brings the card back as it was');
      }
      finally { card.dispose(); }
    }],
    ['shows exactly what Auto-Review fix would handle and sends only the decision on those comments', async () => {
      const notice = { ...REPLIES, id: 'review-fix:task-2:snapshot', message: 'Let Auto-Review fix handle @riley’s 2 comments?' };
      const request: ReviewFixApprovalDto = { requestId: 'snapshot', repo: 'acme/warehouse', number: 4530, author: 'riley', comments: [
        { commentId: 11, path: 'src/Reader.java', line: 12, comment: '<b>Test the empty case?</b>', url: HELD[0].url },
        { commentId: 12, path: null, line: null, comment: 'Could this be a map?', url: null },
      ] };
      const previous = window.bridge;
      const decisions: string[] = [];
      let unavailable = true;
      let changed = true;
      window.bridge = { ...previous,
        readReviewFixApproval: async (task, workspace) => {
          assert(task === 'task-2' && workspace === 'ws1', 'The comments belong to this task and workspace');
          if (unavailable) throw new Error('Temporarily unavailable');
          return request;
        },
        decideReviewFix: async (task, workspace, id, approve) => {
          if (changed) throw new Error('These review comments changed.');
          decisions.push(`${task} ${workspace} ${id} ${approve}`);
        },
      };
      try {
        const card = render(notice);
        try {
          await settle();
          assert(card.host.textContent?.includes('Temporarily unavailable') && !card.host.textContent.includes('Approve and fix'), 'Only a readable request can be approved');
          unavailable = false;
          button('Try again', card.host).click();
          await until(() => card.host.textContent?.includes('Approve and fix') === true, 'The request loads');
          const text = card.host.textContent ?? '';
          assert(text.includes('@riley doesn’t have push access to acme/warehouse') && text.includes('#4530') && request.comments.every(item => text.includes(item.comment)),
            `The user sees the scope and both comments as literal text: ${text}`);
          assert(card.host.querySelector('a[title="src/Reader.java:12"]')?.getAttribute('href') === HELD[0].url, 'The file and line link to the thread');
          const yes = button('Approve and fix', card.host);
          assert(yes.hasAttribute('data-click-only') && decisions.length === 0, 'The card shortcut cannot approve');
          yes.click(); await settle();
          assert(card.host.textContent?.includes('These review comments changed.') && card.cleared() === 0, 'A failed decision stays visible');
          changed = false;
          yes.click(); await settle();
          assert(decisions.join() === 'task-2 ws1 snapshot true' && card.cleared() === 1 && !card.host.textContent?.includes('Approve and fix'),
            'Approval names this request and removes the button even before its notice goes');
        }
        finally { card.dispose(); }
        const skip = render(notice);
        try {
          await settle();
          button('Skip', skip.host).click(); await settle();
          assert(decisions.at(-1) === 'task-2 ws1 snapshot false' && skip.cleared() === 1, 'Skip declines only these comments');
        }
        finally { skip.dispose(); }
        for (const stale of [null, { ...request, requestId: 'newer' }]) {
          window.bridge.readReviewFixApproval = async () => stale;
          const old = render(notice);
          try {
            await settle();
            assert(old.host.textContent?.includes('Approval no longer needed') && !old.host.textContent.includes('Approve and fix'), 'No decision on missing or changed comments');
          }
          finally { old.dispose(); }
        }
      }
      finally { window.bridge = previous; }
    }],
    ['offers future approvals for just this reviewer and repository, with a separate explicit decision', async () => {
      const rule = foundIn(BUILT_IN.answer, 'acme/warehouse', { name: 'Approve Auto-Review fix for @riley', event: 'REVIEW_FIX_REQUESTED', action: 'ALLOW', agreement: 'ALLOWED', authors: ['riley'] });
      const before = calls.length;
      const card = render(ruleNotice(rule, 5));
      try {
        const text = card.host.textContent ?? '';
        assert(text.includes('Let Auto-Review fix handle @riley’s comments in acme/warehouse from now on?') && text.includes('You approved the last 5 requests'),
          `The question names the reviewer, scope and evidence: ${text}`);
        const yes = button('Yes, from now on', card.host);
        assert(yes.hasAttribute('data-click-only') && calls.length === before, 'The rule is off until clicked');
        yes.click(); await settle();
        assert(calls.at(-1) === `on ${rule.id} TURN_ON ${rule.version}` && card.cleared() === 1, 'The user turns on the rule as shown');
      }
      finally { card.dispose(); }
    }],
    ['shows held review replies under their comments, posts them now or keeps them back, and turns stale', async () => {
      let held = HELD;
      const previous = window.bridge;
      window.bridge = { ...previous, ...heldBridge(() => held, calls) } as Bridge;
      const card = render(REPLIES);
      try {
        await settle();
        const text = card.host.textContent ?? '';
        assert(calls.at(-1) === 'read task-2 ws1' && text.includes('Replies ready') && text.includes('carol: Use a map here?')
          && text.includes('A list keeps the order the API promises') && text.includes('Posting at'), `Each reply shows under the comment it answers: ${text}`);
        assert(card.host.querySelector('a.assistant-replies__comment')?.getAttribute('href') === HELD[0].url, 'A comment links to its thread');
        button('Post now', card.host).click();
        await settle();
        assert(calls.at(-1) === 'post task-2' && card.cleared() === 1, `Post now posts the task's replies and clears the card: ${calls.join(' | ')}`);
        button('Don’t post', card.host).click();
        await settle();
        assert(calls.at(-1) === 'keep back task-2' && card.cleared() === 2, `Don't post keeps them back and clears the card: ${calls.join(' | ')}`);
      }
      finally { card.dispose(); }
      const countdown = render({ ...REPLIES, id: `${REPLIES.id}:last`, expiresAt: new Date(Date.now() + 240_000).toISOString(),
        message: '2 review replies post when the timer ends.' });
      try {
        await settle();
        const text = countdown.host.textContent ?? '';
        assert(/Posting replies.*[34]:\d\d left/.test(text) && !text.includes('Posting at'), `The second alert counts down: ${text}`);
      }
      finally { countdown.dispose(); }
      held = [];
      const stale = render(REPLIES);
      try {
        await settle();
        const text = stale.host.textContent ?? '';
        assert(text.includes('Replies no longer held') && !text.includes('Post now'), `A card whose replies went out offers no post: ${text}`);
      }
      finally { stale.dispose(); }
      const { readHeldReviewReplies } = window.bridge;
      window.bridge.readHeldReviewReplies = async () => { throw new Error('The backend is busy'); };
      held = HELD;
      const unread = render(REPLIES);
      try {
        await settle();
        const text = unread.host.textContent ?? '';
        assert(text.includes('Couldn’t read the repliesThe backend is busy') && !text.includes('no longer held') && !text.includes('Post now'), `Replies that can't be read are not gone: ${text}`);
        window.bridge.readHeldReviewReplies = readHeldReviewReplies;
        button('Try again', unread.host).click();
        await until(() => unread.host.textContent?.includes('Use a map here?') === true, 'Try again brings them');
      }
      finally {
        unread.dispose();
        window.bridge = previous;
      }
    }],
    ["opens a rule's finished work, or dismisses it as the run it came from", async () => {
      const card = render(RESULT, true);
      try {
        const text = card.host.textContent ?? '';
        assert(text.includes('PR #4530 Cache block reads') && text.includes('rule Review PRs that need me') && text.includes('nothing is posted until you publish them')
          && card.host.querySelector('[data-strip="next"]') !== null, `The card names the work, the rule, and that nothing was posted: ${text}`);
        button('Open', card.host).click();
        await settle();
        assert(card.reviewed() === 1 && !calls.some(call => call.startsWith('remove')), 'Open opens the work and keeps the card until the record decides');
        button('Dismiss', card.host).click();
        await settle();
        assert(calls.includes(`dismiss ${RULE} pr:4530:requested:0`) && calls.at(-1) === `remove ${RESULT.id}`, `Dismiss names the rule and the run: ${calls.join(' | ')}`);
      }
      finally {
        card.dispose();
      }
    }],
  ]);
}


function quietReport(): AssistantReportDto {
  return { state: 'RESULT_READY', delivery: 'PASSIVE', deliveryReason: 'The requested checks passed. No decision is needed.',
    noticeId: 'finished:source-turn', target: { kind: 'TASK', id: 'task-1', workspaceId: 'ws1', repo: 'owner/repository', number: null, connectionId: null, cloudId: null },
    sourceTurnId: 'source-turn', assessment: 'The cache now invalidates after a write. Focused checks passed; the changes are ready for review.', outcome: null,
    evidence: ['Focused cache checks passed', 'Three files changed'], ruleActions: [{ ruleId: 'build-access', ruleName: 'Build access', ruleVersion: 2,
      outcome: 'ALLOWED', detail: 'Read dependencies from packages.example.test' }] };
}

let preview: { dispose: () => void } | null = null;
export async function showQuietPreview(): Promise<void> {
  preview?.dispose();
  const fixture = createFixtureRoot();
  preview = fixture;
  document.body.style.background = 'var(--background)';
  fixture.host.className = 'assistant-home';
  fixture.host.style.cssText = 'padding:32px;max-width:640px;margin:auto';
  flushSync(() => fixture.root.render(<div className="assistant-work-report">
    <p style={{ color: 'var(--muted-foreground)' }}>Assistant · Results</p>
    <DurableReportCard report={quietReport()} text="Cache invalidation updated" onOpen={() => {}} />
    <DurableReportCard report={{ ...quietReport(), state: 'PROGRESS', assessment: 'Reviewing the next result in the background. You can keep chatting.' }} text="Reviewing a pull request" onOpen={() => {}} />
  </div>));
  await settle();
}

export async function showRepliesPreview(): Promise<void> {
  preview?.dispose();
  window.bridge = { ...window.bridge, ...heldBridge(() => HELD, []) } as Bridge;
  const fixture = createFixtureRoot();
  preview = fixture;
  document.body.style.background = 'var(--background)';
  fixture.host.className = 'assistant-home';
  fixture.host.style.cssText = 'padding:32px;max-width:640px;margin:auto';
  flushSync(() => fixture.root.render(<div className="assistant-work-report">
    <p style={{ color: 'var(--muted-foreground)' }}>Assistant · Decision</p>
    <NoticeCard notice={REPLIES} onOpen={() => {}} onClear={() => {}} />
    <NoticeCard notice={{ ...REPLIES, id: `${REPLIES.id}:last`, expiresAt: new Date(Date.now() + 240_000).toISOString(), message: '2 review replies post when the timer ends.' }}
      onOpen={() => {}} onClear={() => {}} />
  </div>));
  await settle();
}
