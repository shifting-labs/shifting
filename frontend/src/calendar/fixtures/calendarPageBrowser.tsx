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
import { composerReads } from '../../fixtures/composerReads';
import { flushSync } from 'react-dom';
import { assert, button, changeInput, runScenarios, until } from '../../fixtures/harness';
import { createFixtureRoot } from '../../fixtures/reactFixture';
import { ZOOM_REFERENCE, type ZoomedReference } from '../../githubReference';
import { runningReviewFixture } from '../../pulls/agent-review/fixtures/review';
import { isoDay } from '../../recent/model';
import type { AgendaDto, AgendaItemDto, AgendaTargetDto, AssistantItemDto, Bridge, CalendarFinishedDto, ReminderDraft, ReminderDto, ReportSpan, WeeklyReportDto } from '../../types';
import CalendarPage from '../CalendarPage';
import '../../index.css';
import { reportSpan, weekStart, weekdayDate } from '../model';
import { openCalendarDay, openWeekReport } from '../report';

import { confirmStart, startItemFixture } from '../../home/fixtures/startItem';

const WORKSPACE = 'workspace-1';
const REPO = 'owner/repo';
const NUMBER = 34;
const REFUSAL = 'The development agent is unavailable';

async function moveToTab(group: () => ParentNode, from: string, key: string, to: string) {
  const current = button(from, group());
  current.focus();
  current.dispatchEvent(new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true }));
  await until(() => {
    const next = button(to, group());
    return document.activeElement === next && next.getAttribute('aria-selected') === 'true' && next.tabIndex === 0 && button(from, group()).tabIndex === -1;
  }, `${key} should move focus and selection from ${from} to ${to}`);
}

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
  let offline = false;
  const starts: string[] = [];
  const reviews: string[] = [];
  const marks: string[] = [];
  const opened: ZoomedReference[] = [];
  const previous = window.bridge;
  const bridge: Partial<Bridge> = {
    ...CALENDAR,
    getCalendarDays: async () => {
      if (offline) throw new Error('Offline');
      return { today, days: [] };
    },
    getWeeklyReportMarks: async () => [],
    ...startItemFixture(WORKSPACE),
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
  window.bridge = { ...previous, ...composerReads, ...bridge };
  const onZoom = (event: Event) => { opened.push((event as CustomEvent<ZoomedReference>).detail); };
  window.addEventListener(ZOOM_REFERENCE, onZoom);
  const { host, root, dispose } = createFixtureRoot();
  const buttons = () => [...host.querySelectorAll('button')].map(each => each.textContent);
  const onGrid = (title: string) => host.querySelector<HTMLButtonElement>(`button.cal-pick[title^="${title},"]`);
  try {
    flushSync(() => root.render(<CalendarPage />));
    assert(button('Day', host).getAttribute('aria-selected') === 'true', 'Calendar opens on today');
    assert(host.querySelector('.cal-loading')?.getAttribute('role') === 'status', 'The calendar announces the first read');
    await until(() => onGrid(WORK.title) !== null && onGrid(PULL.title) !== null, 'Today’s picks take their place in the free time');
    offline = true;
    button('Refresh', host).click();
    await until(() => host.querySelector('.cal-load-error')?.textContent?.includes('Offline') === true, 'Refresh errors remain visible with cached data');
    assert(onGrid(WORK.title) !== null, 'A refresh failure keeps the previous calendar visible');
    offline = false;
    button('Retry', host).click();
    await until(() => host.querySelector('.cal-load-error') === null && !button('Refresh', host).disabled, 'Retry clears the error');
    onGrid(WORK.title)?.click();
    await until(() => buttons().includes('Start'), 'A pick opens with its Start action');

    button('Start', host).click();
    await confirmStart(host);
    await until(() => host.querySelector('[role="alert"]')?.textContent === REFUSAL && !button('Start', host).disabled,
      'A refused start shows the error and lets the user retry');
    refuse = false;
    button('Start', host).click();
    await confirmStart(host);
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
    assert(onGrid(PULL.title) !== null, 'A pick closed here keeps its place on the grid');

    await moveToTab(() => host, 'Day', 'End', 'Month');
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

async function summarizesASpan(): Promise<void> {
  const now = new Date();
  const today = isoDay(now);
  const monday = weekStart(today);
  const first = reportSpan('month', today).from;
  const stored = new Map<string, WeeklyReportDto>();
  const writes: string[] = [];
  const report = (span: ReportSpan, start: string, drafting: boolean): WeeklyReportDto => {
    const summary = `- Shipped retries this ${span}.\n- Reviewed two changes.`;
    const text = drafting ? `# Report on ${span} ${start}\n` : `# Report on ${span} ${start}\n\n${summary}\n`;
    return { span, start, text, drafted: text, summary: drafting ? null : summary, issue: null, drafting, people: [], draftedAt: now.toISOString(),
      savedAt: now.toISOString(), past: false };
  };
  const previous = window.bridge;
  const hash = window.location.hash;
  const bridge: Partial<Bridge> = {
    ...CALENDAR,
    getCalendarDays: async () => ({ today, days: [] }),
    getReport: async (span, start) => stored.get(`${span}:${start}`) ?? null,
    // The Assistant is done by the next read.
    writeReport: async (span, start) => {
      writes.push(`${span}:${start}`);
      stored.set(`${span}:${start}`, report(span, start, false));
      return report(span, start, true);
    },
  };
  window.bridge = { ...previous, ...composerReads, ...bridge };
  const { host, root, dispose } = createFixtureRoot();
  const panel = () => host.querySelector('section[aria-label="Summary"]');
  const shows = (text: string) => panel()?.textContent?.includes(text) === true;
  try {
    flushSync(() => root.render(<CalendarPage />));
    await until(() => host.querySelector('.cal-summarize') !== null, 'Summarize sits under the day');
    button('This week', host).click();
    await until(() => shows('Shipped retries this week.'), 'This week drafts the week and shows its bullet points');
    assert(button('Week', host).getAttribute('aria-selected') === 'true' && writes.join() === `week:${monday}`, 'The grid moves to this week, and only it is written');
    assert(host.querySelector('.cal-summarize') === null, 'Summarize leaves while the Summary is open');

    button('Open report', host).click();
    await until(() => host.querySelector('aside[aria-label="Report"]')?.textContent?.includes(`Report on week ${monday}`) === true, 'Open report shows the report over the grid');

    await moveToTab(() => panel() ?? host, 'Week', 'ArrowRight', 'Month');
    await until(() => shows('No summary of this month yet.') && host.querySelector('aside[aria-label="Report"]') === null,
      'Another span shows what it has, without writing, and closes the report');
    button('Summarize', panel() ?? host).click();
    await until(() => shows('Shipped retries this month.'), 'Summarize writes the month');
    assert(writes.join() === `week:${monday},month:${first}`, 'The month is written from its first day');

    button('Back', host).click();
    await until(() => panel() === null && host.querySelector('.cal-summarize') !== null, 'Back shows the column and Summarize again');

    openWeekReport(monday);
    await until(() => button('Week', host).getAttribute('aria-selected') === 'true' && shows('Shipped retries this week.'),
      'Home’s report opens the week with its Summary');
    assert(writes.length === 2, 'Opening a saved report writes nothing');
  }
  finally {
    dispose();
    window.bridge = previous;
    window.location.hash = hash;
  }
}

async function asksTheAssistantInTheRightColumn(): Promise<void> {
  const today = isoDay(new Date());
  const previous = window.bridge;
  const hash = window.location.hash;
  const merged = (number: number, time: string): CalendarFinishedDto => ({ kind: 'merged', title: `Merged change ${number}`, subject: `${REPO}#${number}`, repository: REPO,
    workspaceId: WORKSPACE, author: 'you', additions: 1, deletions: 1, changedLines: null, agent: null, minutes: null, at: `${today}T${time}:00` });
  // Three merged within one half hour share a marker; the one at the next half hour has its own.
  const finished = [merged(1, '09:31'), merged(2, '09:40'), merged(3, '09:59'), merged(4, '10:00')];
  const opened: ZoomedReference[] = [];
  const sent: { conversation: string; text: string; onScreen: string | null }[] = [];
  const read: string[] = [];
  const talks: Record<string, AssistantItemDto[]> = {};
  const onZoom = (event: Event) => { opened.push((event as CustomEvent<ZoomedReference>).detail); };
  window.addEventListener(ZOOM_REFERENCE, onZoom);
  window.bridge = { ...previous, ...composerReads, ...CALENDAR, getWeeklyReportMarks: async () => [],
    getCalendarDays: async () => ({ today, days: [{ day: today, old: false, finished, events: [], recap: null, commits: 0, tasksStarted: 0 }] }),
    listCalendarConversations: async () => [{ id: 'earlier-1', title: 'Move my 2 pm', updatedAt: new Date().toISOString(), running: false, page: null }],
    listAssistantConversations: async () => [],
    getAssistantConversation: async (id: string) => {
      read.push(id);
      return { id, model: null, running: false, waiting: [], items: talks[id] ?? [], rows: {}, assessing: 0 };
    },
    sendAssistantMessage: async (conversation: string, text: string, _visible: string[], onScreen: string | null) => {
      sent.push({ conversation, text, onScreen });
      talks[conversation] = [...talks[conversation] ?? [], { id: crypto.randomUUID(), conversationId: conversation, at: new Date().toISOString(), kind: 'USER', text,
        targets: {}, notReady: false, receipt: null, list: null, draft: null, report: null }];
      return { itemId: 'u1' };
    } } as Bridge;
  window.localStorage.removeItem('shifting.calendar.column-folded');
  const { host, root, dispose } = createFixtureRoot();
  const composer = () => host.querySelector<HTMLTextAreaElement>('textarea[aria-label="Ask the Assistant"]');
  try {
    flushSync(() => root.render(<CalendarPage assistantOn />));
    await until(() => composer() !== null && host.querySelector('.cal-summarize') !== null, 'The composer sits under the day, with Summarize');
    assert(composer()?.placeholder.startsWith('Ask about your days') === true, `The day's composer says what to ask: ${composer()?.placeholder}`);
    const send = button('Send to the Assistant', host).getBoundingClientRect();
    const box = host.querySelector('.cal-ask .agt-compose__box')?.getBoundingClientRect();
    assert(box !== undefined && box.right - send.right < 24 && box.bottom - send.bottom < 24, `Send sits at the composer's bottom right: ${send.right} of ${box?.right}`);
    const [day, week] = [button('Day', host), button('Week', host)];
    assert(getComputedStyle(day).backgroundColor !== getComputedStyle(week).backgroundColor, 'The chosen view stands out from the others');
    assert(host.querySelector<HTMLElement>('.cal-top')?.getBoundingClientRect().height === 40, `The header is the window row's height: ${host.querySelector('.cal-top')?.getBoundingClientRect().height}`);
    button('Hide the right column', host).click();
    await until(() => host.querySelector('.cal-col') === null, 'The right column folds away');
    button('Show the right column', host).click();
    await until(() => host.querySelector('.cal-col') !== null, 'It comes back');

    await until(() => host.querySelectorAll('.cal-mark').length === 2, 'The work lane draws one marker per kind and half hour');
    const group = host.querySelector<HTMLButtonElement>('.cal-mark[aria-haspopup="menu"]');
    assert(group?.querySelector('.cal-mark__n')?.textContent === '3' && group.title.split('\n').length === 3, `The shared marker counts its three: ${group?.title}`);
    group?.click();
    const menu = host.querySelector<HTMLElement>('.cal-mark__menu');
    await until(() => menu?.matches(':popover-open') === true, 'Clicking it lists them');
    const [list, mark] = [menu?.getBoundingClientRect(), group?.getBoundingClientRect()];
    assert(list !== undefined && mark !== undefined && list.right <= mark.left && list.width > 200 && Math.abs(list.top - mark.top) < 2,
      `The list opens beside the marker, to its left: ${JSON.stringify(list)} ${JSON.stringify(mark)}`);
    assert([...(menu?.querySelectorAll('[role="menuitem"]') ?? [])].map(each => each.textContent).join() === '09:31Merged change 1,09:40Merged change 2,09:59Merged change 3',
      `It lists them by time: ${menu?.textContent}`);
    menu?.querySelectorAll<HTMLButtonElement>('[role="menuitem"]')[1].click();
    const last = opened.at(-1);
    assert(last?.kind === 'pull' && last.number === 2 && menu?.matches(':popover-open') === false, `A row opens its pull request: ${JSON.stringify(opened)}`);

    const input = composer() as HTMLTextAreaElement;
    input.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowRight', bubbles: true, cancelable: true }));
    await until(() => input.value === 'move my 2 pm to 4 pm', '→ in the empty composer types its suggestion');
    await until(() => !button('Send to the Assistant', host).disabled, 'Words can be sent');
    button('Send to the Assistant', host).click();
    await until(() => host.querySelector('section[aria-label="Assistant"] .cal-talk__place') !== null, 'Sending opens the Assistant in the column');
    await until(() => sent.length === 1, 'The words go to the Assistant');
    assert(sent[0].text === 'move my 2 pm to 4 pm' && sent[0].onScreen === `calendar:day:${today}`, `It begins a conversation about the day shown: ${JSON.stringify(sent)}`);
    await until(() => host.querySelector('section[aria-label="Assistant"] .cal-talk__place')?.textContent?.includes('move my 2 pm to 4 pm') === true,
      'The conversation shows in the column');
    assert(composer()?.value === '' && composer()?.placeholder === 'Reply, or ask for something else' && host.querySelector('.cal-summarize') === null,
      'The composer goes on with the conversation');
    await moveToTab(() => host, 'Chat', 'ArrowLeft', 'History');
    await until(() => host.querySelector('.cal-history')?.textContent?.includes('Move my 2 pm') === true, 'History lists the week’s conversations');
    host.querySelector<HTMLButtonElement>('.cal-history__row')?.click();
    await until(() => host.querySelector('.cal-history') === null, 'Picking one goes back to the chat');
    await until(() => read.includes('earlier-1'), `The column reads that conversation: ${JSON.stringify(read)}`);
    button('New conversation', host).click();
    await until(() => read.some(id => id !== 'earlier-1' && id !== sent[0].conversation), 'New conversation reads an empty one');
    assert(sent.length === 1, 'New conversation sends nothing');
    button('Back', host).click();
    await until(() => host.querySelector('section[aria-label="Assistant"]') === null && host.querySelector('.cal-summarize') !== null, 'Back shows the day again');
    flushSync(() => root.render(<CalendarPage />));
    await until(() => composer() === null && host.querySelector('.cal-summarize') !== null, 'With the Assistant off, only Summarize shows');
  }
  finally {
    dispose();
    window.removeEventListener(ZOOM_REFERENCE, onZoom);
    window.bridge = previous;
    window.location.hash = hash;
  }
}

/** What `--primary` draws as a background here. */
function themeColor(host: HTMLElement): string {
  const probe = document.createElement('span');
  probe.style.backgroundColor = 'var(--primary)';
  host.append(probe);
  const color = getComputedStyle(probe).backgroundColor;
  probe.remove();
  return color;
}

async function writesAndAnswersAReminder(): Promise<void> {
  const now = new Date();
  const today = isoDay(now);
  let reminders: ReminderDto[] = [];
  const saved: { draft: ReminderDraft; id?: string }[] = [];
  const done: string[] = [];
  const deleted: string[] = [];
  const previous = window.bridge;
  const hash = window.location.hash;
  const bridge: Partial<Bridge> = {
    ...CALENDAR,
    getCalendarDays: async () => ({ today, days: [] }),
    getWeeklyReportMarks: async () => [],
    getReminders: async () => reminders,
    saveReminder: async (draft, id) => {
      saved.push({ draft, id });
      // Kept up to an hour ago on today, so it rings at once.
      const at = new Date(Math.max(new Date(`${today}T00:00`).getTime(), now.getTime() - 3_600_000)).toISOString();
      const reminder: ReminderDto = { ...draft, id: id ?? 'r1', at, snoozedUntil: null, doneAt: null };
      reminders = [...reminders.filter(each => each.id !== reminder.id), reminder];
      return reminder;
    },
    reminderDone: async id => {
      done.push(id);
      reminders = reminders.map(each => each.id === id ? { ...each, doneAt: now.toISOString() } : each);
      return reminders[0];
    },
    deleteReminder: async id => { deleted.push(id); reminders = reminders.filter(each => each.id !== id); },
  };
  window.bridge = { ...previous, ...composerReads, ...bridge };
  const { host, root, dispose } = createFixtureRoot();
  const pill = () => host.querySelector<HTMLButtonElement>('button.cal-rem');
  const field = (label: string) => [...host.querySelectorAll<HTMLLabelElement>('.cal-dialog label')].find(each => each.textContent?.startsWith(label))
    ?.querySelector<HTMLInputElement>('input, textarea');
  try {
    flushSync(() => root.render(<CalendarPage />));
    button('Reminder', host).click();
    await until(() => host.querySelector('.cal-dialog h2')?.textContent === 'New reminder', 'Reminder opens a new reminder');
    assert(button('Save reminder', host).disabled, 'A reminder needs a title');
    assert(host.querySelector('[aria-label="Notify on this Mac"]')?.getAttribute('aria-checked') === 'true', 'It rings on this Mac unless told otherwise');
    changeInput(field('What') as HTMLInputElement, 'Reply on retry backoff');
    changeInput(field('Note') as HTMLInputElement, 'Does it reset after a partial upload?');

    const theme = themeColor(host);
    const time = host.querySelector<HTMLInputElement>('#cal-rem-time') as HTMLInputElement;
    const options = () => [...host.querySelectorAll<HTMLElement>('#cal-rem-time-list [role="option"]')];
    time.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
    await until(() => options().some(each => each.getAttribute('aria-selected') === 'true'), 'The time field lists the quarter hours with its time chosen');
    const chosen = options().find(each => each.getAttribute('aria-selected') === 'true') as HTMLElement;
    assert(getComputedStyle(chosen).backgroundColor === theme, `The chosen time is drawn in the theme's colour: ${getComputedStyle(chosen).backgroundColor} vs ${theme}`);
    time.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
    await until(() => options().length === 0 && host.querySelector('.cal-dialog') !== null, 'Escape closes the list, not the form');
    time.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
    await until(() => options().length === 96, 'A click opens the list again');
    options().find(each => each.textContent === '14:30')?.click();
    await until(() => time.value === '14:30' && options().length === 0, 'Choosing a time fills the field and closes the list');
    time.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowDown', bubbles: true }));
    await until(() => time.value === '14:45', 'Down steps a quarter hour later');
    time.dispatchEvent(new KeyboardEvent('keydown', { key: 'ArrowUp', bubbles: true }));
    await until(() => time.value === '14:30', 'Up steps a quarter hour earlier');

    const next = new Date(now.getFullYear(), now.getMonth() + 1, 1);
    const pop = () => host.querySelector<HTMLElement>('.cal-drop__pop.cal-mini');
    host.querySelector<HTMLButtonElement>('#cal-rem-day')?.click();
    await until(() => pop()?.querySelector('.cal-mini__day.is-cursor') !== null && pop() !== null, 'The day field opens a month with its day chosen');
    const day = pop()?.querySelector('.cal-mini__day.is-cursor') as HTMLElement;
    assert(getComputedStyle(day).backgroundColor === theme, `The chosen day is drawn in the theme's colour: ${getComputedStyle(day).backgroundColor}`);
    button('Next month', pop() as HTMLElement).click();
    await until(() => pop()?.querySelector('.cal-mini__day.is-cursor') === null, 'Next month steps the month');
    pop()?.querySelector<HTMLButtonElement>('.cal-mini__day:not(.is-outside)')?.click();
    await until(() => pop() === null && host.querySelector('#cal-rem-day')?.textContent === `${weekdayDate(isoDay(next))}${next.getFullYear() === now.getFullYear() ? '' : `, ${next.getFullYear()}`}`,
      'Choosing a day fills the field, with its year when it is not this one, and closes the month');
    await until(() => !button('Save reminder', host).disabled, 'A title is enough to save');
    button('Save reminder', host).click();
    await until(() => host.querySelector('.cal-dialog') === null && pill() !== null, 'Saving closes the form and puts the reminder on the day');
    assert(saved[0]?.draft.title === 'Reply on retry backoff' && saved[0].draft.note === 'Does it reset after a partial upload?' && saved[0].id === undefined
      && saved[0].draft.repeat === 'NEVER' && saved[0].draft.alarmMinutes === 0, `The new reminder is saved as written: ${JSON.stringify(saved[0])}`);
    const at = new Date(saved[0].draft.at);
    assert(isoDay(at) === isoDay(next) && at.getHours() === 14 && at.getMinutes() === 30, `The reminder is saved at the chosen day and time: ${saved[0].draft.at}`);

    pill()?.click();
    await until(() => host.querySelector('.cal-rempop') !== null, 'A reminder opens its card');
    assert(host.querySelector('.cal-rempop')?.textContent?.includes('Does it reset after a partial upload?') === true, 'The card shows the note');
    assert([...host.querySelectorAll('.cal-rempop button')].some(each => each.textContent === 'Snooze 10 min'), 'A ringing reminder offers Snooze');
    button('Edit', host).click();
    await until(() => host.querySelector('.cal-dialog h2')?.textContent === 'Edit reminder' && field('What')?.value === 'Reply on retry backoff',
      'Edit opens the form with the reminder’s values');
    changeInput(field('What') as HTMLInputElement, 'Reply to Dana on retry backoff');
    button('Save reminder', host).click();
    await until(() => saved.length === 2 && host.querySelector('.cal-dialog') === null, 'Edit saves');
    assert(saved[1].id === 'r1' && saved[1].draft.title === 'Reply to Dana on retry backoff', 'Edit saves the same reminder');

    await until(() => pill()?.textContent?.startsWith('Reply to Dana') === true, 'The edited title shows');
    pill()?.click();
    await until(() => host.querySelector('.cal-rempop') !== null, 'The card opens again');
    button('Done', host).click();
    await until(() => pill()?.classList.contains('is-done') === true, 'Done strikes the reminder through');
    assert(done.join() === 'r1', 'Done answers it');

    pill()?.click();
    await until(() => host.querySelector('[aria-label="Delete reminder"]') !== null, 'A done reminder can still be deleted');
    host.querySelector<HTMLButtonElement>('[aria-label="Delete reminder"]')?.click();
    await until(() => host.querySelector('.cal-rempop')?.textContent?.includes('Delete this reminder?') === true, 'Delete asks first');
    assert(deleted.length === 0, 'Nothing is deleted before the answer');
    button('Delete', host).click();
    await until(() => pill() === null, 'Delete takes it off the day');
    assert(deleted.join() === 'r1', 'Delete removes it');

    button('Month', host).click();
    openCalendarDay('2026-11-16');
    await until(() => button('Day', host).getAttribute('aria-selected') === 'true' && host.querySelector('.cal-title')?.textContent?.includes('16') === true,
      'An alert opens the Calendar on its day');
  }
  finally {
    dispose();
    window.bridge = previous;
    window.location.hash = hash;
  }
}

export function run(): Promise<{ name: string; error?: string }[]> {
  return runScenarios([['opens on today and starts and marks its picks', startsFromDay], ['summarizes a week and a month, and opens a week from Home', summarizesASpan],
    ['asks the Assistant from the right column', asksTheAssistantInTheRightColumn],
    ['writes a reminder, opens it, and marks it done', writesAndAnswersAReminder]]);
}
