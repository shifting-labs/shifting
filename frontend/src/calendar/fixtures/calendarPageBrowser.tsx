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
import { assert, button, runScenarios, until } from '../../fixtures/harness';
import { createFixtureRoot } from '../../fixtures/reactFixture';
import { ZOOM_REFERENCE, type ZoomedReference } from '../../githubReference';
import { runningReviewFixture } from '../../pulls/agent-review/fixtures/review';
import { isoDay } from '../../recent/model';
import type { AgendaDto, AgendaItemDto, AgendaTargetDto, Bridge } from '../../types';
import CalendarPage from '../CalendarPage';
import { openWeekReport } from '../report';

const WORKSPACE = 'workspace-1';
const REPO = 'owner/repo';
const NUMBER = 34;
const REFUSAL = 'The development agent is unavailable';

function pick(ref: string, title: string, action: AgendaItemDto['action'], target: AgendaTargetDto): AgendaItemDto {
  return {
    ref, title, action, target, reason: 'asked', why: '', at: null, workspaceId: target.workspaceId, where: null,
    area: null, size: 'S', upNextOf: null, explore: null, status: 'open', byYou: false, doneText: null, doneAt: null, finish: null,
  };
}

const WORK = pick('work:w22', 'Document the export format', 'start', {
  kind: 'WORK', workspaceId: WORKSPACE, id: 'w22', repo: null, number: null, connectionId: null, cloudId: null,
});
const PULL = pick(`pr:${REPO}#${NUMBER}`, 'Handle empty exports', 'review', {
  kind: 'PULL', workspaceId: WORKSPACE, id: null, repo: REPO, number: NUMBER, connectionId: null, cloudId: null,
});

/** No Google account: the page reads its sources and meetings, and finds none. */
const CALENDAR: Partial<Bridge> = {
  getCalendarBusy: async () => ({ days: {} }),
  getCalendarSources: async () => ({ work: true, reminders: true, accounts: [] }),
  getCalendarMeetings: async () => ({ meetings: [], problems: [] }),
  getGoogleStatus: async () => ({ connector: { state: 'READY', step: 0, failure: null }, accounts: [], signIn: null }),
};

async function startsFromDay(): Promise<void> {
  const date = new Date();
  const today = isoDay(date);
  let agenda: AgendaDto = {
    day: today, generatedAt: date.toISOString(), items: [WORK, PULL], calendar: null,
    stepUp: null, lesson: null, lessons: {}, stories: {}, reads: {},
  };
  let refuse = true;
  const starts: string[] = [];
  const reviews: string[] = [];
  const marks: string[] = [];
  const opened: ZoomedReference[] = [];
  const previous = window.bridge;
  const bridge: Partial<Bridge> = {
    ...CALENDAR,
    getCalendarDays: async () => ({ today, days: [] }),
    getWeeklyReportMarks: async () => [],
    getAgendaToday: async () => agenda,
    openedPick: async () => {},
    listRunningTasks: async () => [],
    startAgendaItem: async ref => {
      starts.push(ref);
      if (refuse) throw new Error(REFUSAL);
      agenda = { ...agenda, items: [{ ...WORK, status: 'done', doneText: 'Started' }, PULL] };
      return agenda;
    },
    startAgentReview: async (workspace, repo, number) => {
      reviews.push(`${workspace}/${repo}#${number}`);
      return { ...runningReviewFixture(), workspaceId: workspace, repo, number };
    },
    markAgendaItem: async (ref, mark) => {
      marks.push(`${ref}:${mark}`);
      agenda = { ...agenda, items: agenda.items.map(item => item.ref === ref ? { ...item, status: 'done', byYou: true } : item) };
      return agenda;
    },
  };
  window.bridge = { ...previous, ...bridge };
  const onZoom = (event: Event) => { opened.push((event as CustomEvent<ZoomedReference>).detail); };
  window.addEventListener(ZOOM_REFERENCE, onZoom);
  const { host, root, dispose } = createFixtureRoot();
  const buttons = () => [...host.querySelectorAll('button')].map(each => each.textContent);
  const onGrid = (title: string) => host.querySelector<HTMLButtonElement>(`button.cal-pick[title^="${title},"]`);
  try {
    flushSync(() => root.render(<CalendarPage />));
    assert(button('Day', host).getAttribute('aria-selected') === 'true', 'Calendar opens on today');
    await until(() => onGrid(WORK.title) !== null && onGrid(PULL.title) !== null, 'Today’s picks take their place in the free time');
    onGrid(WORK.title)?.click();
    await until(() => buttons().includes('Start'), 'A pick opens with its Start action');

    button('Start', host).click();
    await until(() => host.querySelector('[role="alert"]')?.textContent === REFUSAL && !button('Start', host).disabled,
      'A refused start shows the error and lets the user retry');
    refuse = false;
    button('Start', host).click();
    await until(() => !buttons().includes('Start'), 'Starting work refreshes the calendar picks');
    assert(starts.join() === [WORK.ref, WORK.ref].join() && marks.join() === '', 'Start and retry use the work item ref without marking it');

    await until(() => onGrid(WORK.title) === null, 'The started pick leaves the grid');
    onGrid(PULL.title)?.click();
    await until(() => buttons().includes(PULL.title), 'The review pick opens with its actions');
    button(PULL.title, host).click();
    const target = opened[0];
    assert(target?.kind === 'pull' && target.repo === REPO && target.number === NUMBER && target.workspaceId === WORKSPACE,
      'The title opens the pull request in its workspace');
    assert(reviews.join() === '', 'Opening the title leaves the review unstarted');

    button('Review', host).click();
    await until(() => buttons().includes('Open review'), 'The running review can be opened from its pick');
    assert(reviews.join() === `${WORKSPACE}/${REPO}#${NUMBER}` && marks.join() === '', 'Review starts the matching pull request review without marking it');
    button('Done', host).click();
    await until(() => buttons().includes('Undo'), 'Done marks the pick and offers Undo');
    assert(marks.join() === `${PULL.ref}:DONE`, 'Done marks the pick separately');

    button('Month', host).click();
    await until(() => buttons().includes('Open day'), 'Month shows a day to open');
    button('Open day', host).click();
    await until(() => button('Day', host).getAttribute('aria-selected') === 'true', 'Open day goes back to the Day view');
  }
  finally {
    dispose();
    window.removeEventListener(ZOOM_REFERENCE, onZoom);
    window.bridge = previous;
  }
}

async function opensWeekForReport(): Promise<void> {
  const now = new Date();
  const previous = window.bridge;
  const hash = window.location.hash;
  const bridge: Partial<Bridge> = {
    ...CALENDAR,
    getCalendarDays: async () => ({ today: isoDay(now), days: [] }),
    getWeeklyReport: async week => {
      const text = `# Report for ${week}`;
      return { week, text, drafted: text, summary: null, issue: null, drafting: false, people: [], draftedAt: now.toISOString(), savedAt: now.toISOString(), past: false };
    },
  };
  window.bridge = { ...previous, ...bridge };
  const { host, root, dispose } = createFixtureRoot();
  const showsWeek = (week: string) => button('Week', host).getAttribute('aria-selected') === 'true' &&
    host.querySelector('aside[aria-label="Weekly report"]')?.textContent?.includes(`Report for ${week}`) === true;
  try {
    openWeekReport('2026-11-16');
    flushSync(() => root.render(<CalendarPage />));
    await until(() => showsWeek('2026-11-16'), 'Opening Calendar for a report shows its week and sheet');

    flushSync(() => button('Month', host).click());
    openWeekReport('2026-11-23');
    await until(() => showsWeek('2026-11-23'), 'Opening a report from an already mounted Calendar also shows its week and sheet');
  }
  finally {
    dispose();
    window.bridge = previous;
    window.location.hash = hash;
  }
}

export function run(): Promise<{ name: string; error?: string }[]> {
  return runScenarios([['opens on today and starts and marks its picks', startsFromDay], ['opens Week for a report', opensWeekForReport]]);
}
