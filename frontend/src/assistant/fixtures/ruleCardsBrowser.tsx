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
import type { AppNotice } from '../../notices/contracts';
import type { AssistantCalendarOfferDto, AssistantItemDto, AssistantReportDto, Bridge, HeldReviewReplyDto } from '../../types';
import { NoticeCard } from '../Cards';
import { DurableReportCard, ResultCard } from '../ResultCards';
import { laneOf } from '../results';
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

const MOVE_UP: AppNotice = { delivery: 'INTERRUPT', deliveryReason: 'A decision needs your attention.', report: null,
  id: `rule:${RULE}:1793001600000`, kind: 'QUESTION', taskId: `rule:${RULE}:suggest:REVIEW`, workspaceId: 'rules', turnId: null, reviewId: null,
  title: 'Review PRs that need me', pullRequest: null, pullRequestTitle: null, changes: null,
  message: 'Agreed 10 of 12 times. Move it to Suggest?', repository: 'Rules', laneId: 'rules', occurredAt: '2026-11-04T09:00:00Z',
};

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
    show: (target: { kind: string; number: number | null }) => { assert(target.kind === 'PULL' && target.number === 4530, 'Open resolves the pull request rather than a synthetic task'); opened++; },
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
    moveAgentRuleUp: async (id: string) => {
      calls.push(`up ${id}`);
      if (refused) throw new Error("That rule's record does not let it move up yet");
      return [];
    },
    keepAgentRuleObserving: async (id: string) => { calls.push(`keep ${id}`); return []; },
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
        assert(text.includes('Review pull requests that touch storage') && text.includes('You reviewed 9 of the 11') && text.includes('Starts at Watch'),
          `The card names the rule and the data behind it: ${text}`);
        const box = element<HTMLTextAreaElement>('textarea', fixture.host);
        assert(box.value === STORAGE, 'The whole rule file shows, to change in place');
        const edited = STORAGE.replace('bugs and missing tests', 'bugs');
        changeInput(box, edited); await settle();
        button('Save rule', fixture.host).click(); await settle();
        const alert = fixture.host.querySelector('[role="alert"]')?.textContent ?? '';
        assert(alert.includes('At most 50 rules') && answeredCount() === 0, `A refused save says why and keeps the card: ${alert}`);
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
        assert(text().includes('New event · Calendar · you@example.net') && text().includes('Dana Reyes') && text().includes('free')
          && text().includes('free time unknown') && text().includes('Google Meet link') && text().includes('acme/warehouse#412'), `The card has the offer: ${text()}`);
        assert(text().includes('Remind me 10 min before'), 'The reminder shows, switched on');
        const chips = fixture.host.querySelectorAll<HTMLButtonElement>('.assistant-cal-chip');
        assert(chips.length === 2 && chips[0].getAttribute('aria-pressed') === 'true', 'The soonest time is chosen first');
        chips[1].click(); await settle(); await settle();
        const dana = fixture.host.querySelector('[title="dana@example.net"] .assistant-cal-small')?.textContent;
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
        assert(text().includes('1 guest · all free') && text().includes('Email to 1 guest') && text().includes('from you@example.net'), `A move shows its guests and email: ${text()}`);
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
      let discussion: TaskDiscussionDto | null = null;
      const previous = window.bridge;
      window.bridge = { ...previous,
        listTaskDiscussions: async () => discussion === null ? [] : [discussion],
        askAssistantResult: async (...args: unknown[]) => {
          asked.push(args);
          discussion = { id: 'discussion-1', taskId: 'task-1', turnId: 'source-turn', quote: 'The saved task result explains the cache invalidation change.',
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
        flushSync(() => fixture.root.render(<DurableReportCard report={report} text="Cache invalidation updated" onOpen={() => {}} />));
        const ask = button('Ask', element('.assistant-card .assistant-actions', fixture.host, 'The result keeps its actions in its card'));
        assert(ask.getAttribute('aria-expanded') === 'false', 'Ask is the card’s own action, folded until clicked');
        ask.click(); await settle();
        changeInput(element<HTMLTextAreaElement>('.assistant-card .assistant-ask textarea', fixture.host, 'Ask opens the discussion in the card'), 'What do the checks cover?'); await settle();
        button('Ask', element('.assistant-ask', fixture.host)).click(); await settle();
        assert(asked.length === 1 && JSON.stringify(asked[0]) === JSON.stringify([report.target, report.sourceTurnId, 'What do the checks cover?']),
          'Ask sends the immutable result identity and question, without sending a generated quote or task input');
        assert(fixture.host.textContent?.includes('The focused checks cover invalidation after a write.'), 'The private answer appears directly under the result');
        assert(fixture.host.querySelector('.agt-disc-card__source')?.textContent?.includes('The saved task result'), 'The retained source passage is inspectable');
        assert(!fixture.host.querySelector('.assistant-result-question'), 'An existing discussion takes further questions');
      }
      finally { fixture.dispose(); window.bridge = previous; }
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
    ['lets a rule start preparing work or keeps it watching from its card, and says why a yes was refused', async () => {
      const card = render({ ...MOVE_UP, delivery: 'PASSIVE' });
      try {
        const text = card.host.textContent ?? '';
        assert(text.includes('Should “Review PRs that need me” start preparing work for you?') && text.includes('Rule: Review PRs that need me · only watching now')
          && text.includes('10 of the last 12 times, you reviewed the pull request yourself.') && !text.includes('Suggest') && text.includes('Move up?') && card.host.querySelector('[data-strip="decide"]') !== null, `The card names the rule, its record as evidence, and waits in Decide: ${text}`);
        button('Let it start', card.host).click();
        await settle();
        assert(calls.at(-1) === `up ${RULE}` && card.cleared() === 1, `Let it start moves the rule up to Suggest and clears the card: ${calls.join(' | ')}`);
        button('Keep watching', card.host).click();
        await settle();
        assert(calls.at(-1) === `keep ${RULE}` && card.cleared() === 2, `Keep watching keeps it and clears the card: ${calls.join(' | ')}`);
        refused = true;
        button('Let it start', card.host).click();
        await settle();
        const alert = card.host.querySelector('[role="alert"]')?.textContent ?? '';
        assert(alert.includes('does not let it move up yet') && card.cleared() === 2, `A refused move says why and keeps the card: ${alert}`);
      }
      finally {
        refused = false;
        card.dispose();
      }
    }],
    ['opens a well-used rule at its Activate dialog in Settings from its card, or asks again later', async () => {
      const card = render({ ...MOVE_UP, id: `rule:${RULE}:activate:1793001600000`, taskId: `rule:${RULE}:activate:REVIEW`, delivery: 'PASSIVE',
        message: 'Used as written 9 of 10 times. Activate it?' });
      const hash = window.location.hash;
      try {
        const text = card.host.textContent ?? '';
        assert(text.includes('Should “Review PRs that need me” start working by itself?') && text.includes('9 of the last 10 times, you used its review as written.')
          && text.includes('asks you to check its work now') && !text.includes('Activate it?'), `The card asks about the rule by its name, with its record as evidence: ${text}`);
        const before = calls.length;
        button('Activate in Settings', card.host).click();
        await settle();
        assert(window.location.hash === `#/settings/agents/rules?activate=${RULE}` && calls.length === before && card.cleared() === 0,
          `Activate in Settings opens the rule there and authorizes nothing itself: ${window.location.hash} ${calls.join(' | ')}`);
        button('Keep asking me', card.host).click();
        await settle();
        assert(calls.at(-1) === `keep ${RULE}` && card.cleared() === 1, `Keep asking me asks again later and clears the card: ${calls.join(' | ')}`);
      }
      finally {
        window.location.hash = hash;
        card.dispose();
      }
    }],
    ['asks about a built-in rule that only acts in its own words', async () => {
      const card = render({ ...MOVE_UP, id: 'rule:builtin-hand-off-chores:act:1793001600000', taskId: 'rule:builtin-hand-off-chores:act:FIX', title: 'Hand off chores',
        delivery: 'PASSIVE', message: 'Agreed 9 of 10 times. Activate it?' });
      try {
        const text = card.host.textContent ?? '';
        assert(text.includes('Should an agent start fixing failed checks and conflicts on your pull requests by itself?') && text.includes('Rule: Hand off chores · only watching now')
          && text.includes('9 of the last 10 times, you pushed to the branch yourself.'), `The card says what the rule would do and that it only watched so far: ${text}`);
        assert(button('Activate in Settings', card.host) !== null && button('Keep watching', card.host) !== null, 'Yes is the same Activate dialog, and no keeps it watching');
      }
      finally {
        card.dispose();
      }
    }],
    ['shows automatic merge outcomes with attribution and opens the actual pull request', async () => {
      const notice: AppNotice = { ...RESULT, id: `rule-action:${RULE}:pr:4530`, taskId: `rule:${RULE}`, kind: 'TURN_FINISHED', reviewId: null, turnId: null,
        message: 'Merged the approved pull request.', ruleRun: { subject: 'acme/warehouse#4530', title: 'Cache block reads', occurredAt: RESULT.occurredAt,
          verdict: 'PENDING', suggestion: false, skipped: null, outcome: 'MERGED', authorization: { ruleId: RULE, ruleName: 'Merge approved work', ruleVersion: 2 } } };
      const card = render(notice, true);
      try {
        assert(laneOf(notice, undefined) === 'done', 'A verified merge is done, so Results folds it into Done today');
        assert(card.host.textContent?.includes('Merged the approved pull request.') && card.host.textContent.includes('under Merge approved work'), 'A verified merge is attributed');
        assert(!card.host.textContent?.includes('Check suggestion') && card.host.querySelector('[data-action="dismiss"]') === null, 'An already authorized action does not ask for acceptance');
        button('Open PR', card.host).click();
        await settle();
        assert(card.opened() === 1, 'Open uses the pull request');
      }
      finally { card.dispose(); }
      const run = notice.ruleRun;
      if (run == null) throw new Error('The result needs its rule run');
      const uncertain = render({ ...notice, kind: 'FAILURE', ruleRun: { ...run, outcome: 'UNKNOWN' } }, true);
      try {
        assert(uncertain.host.querySelector('[data-strip="failed"]') !== null && button('Open PR', uncertain.host) !== null && !uncertain.host.textContent?.includes('Retry'),
          'Unknown remote outcomes need attention, never a retry or completion claim');
      }
      finally { uncertain.dispose(); }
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
        assert(card.host.textContent?.includes('under Review changes to my lines') && card.host.textContent.includes('rule revision 3'), 'The card retains the rule and revision that started the review');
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
      finally {
        stale.dispose();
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
