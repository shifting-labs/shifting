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
import { createRoot, type Root } from 'react-dom/client';
import {
  GOOGLE_CHANGED, type GoogleAccount, type GoogleAttendee, type GoogleCalendar, type GoogleEvent, type GoogleEventDetail, type GoogleEventDraft, type GoogleMailPage,
  type GoogleMailSummary, type GoogleMessage, type GoogleOutgoingMail, type GoogleStatus,
} from '@shifting/google/contracts';
import type { GoogleSubject } from '@shifting/google/renderer';
import { GmailScreen, GoogleSettings, type AskAboutGoogle } from '../google';
import CalendarPage from '../../calendar/CalendarPage';
import type { Bridge, CalendarMeetingDto, CalendarSourcesDto } from '../../types';
import { assert, changeInput, choose, closeMenu, element, press, settle, runScenarios, until } from '../../fixtures/harness';
import '../../index.css';
import '../../css/settings-window.css';

let root: Root | null = null;
let status: GoogleStatus;
let calls: string[];
const ONE = '00000000-0000-0000-0000-000000000001';
const TWO = '00000000-0000-0000-0000-000000000002';
const account = (profile: string, email: string, state: GoogleAccount['state'] = 'READY', problem: string | null = null): GoogleAccount =>
  ({ profile, accountId: `people/${profile.slice(-1)}`, email, name: 'Jamie Lee', state, problem });
const ready = (accounts: GoogleAccount[] = []): GoogleStatus => ({ connector: { state: 'READY', step: 0, failure: null }, accounts, signIn: null });

/** What a change of the accounts waits for before it is answered. */
let beforeAct: Promise<void>;
/** The calls that are refused. */
let refusing: RegExp | null;
/** The backend, which refuses those. */
const refusable = (bridge: Partial<Bridge>) => new Proxy(bridge as Bridge, { get: (target, key: string) => async (...args: never[]) => {
  if (refusing?.test(key)) throw new Error('Google did not answer.');
  return (target[key as keyof Bridge] as (...all: never[]) => unknown)(...args);
} });

async function mount(initial: GoogleStatus, refused: RegExp | null = null) {
  root?.unmount();
  document.body.innerHTML = '<div id="root" style="height:100vh;overflow:auto;padding:40px 32px"></div>';
  status = structuredClone(initial);
  calls = []; beforeAct = Promise.resolve(); refusing = refused;
  const answer = () => structuredClone(status);
  const bridge: Partial<Bridge> = {
    getGoogleStatus: async () => answer(),
    installGoogleConnector: async () => { calls.push('install'); status.connector = { state: 'INSTALLING', step: 1, failure: null }; return answer(); },
    addGoogleAccount: async () => { calls.push('add'); await beforeAct; status.signIn = { profile: null, state: 'WAITING', message: null }; return answer(); },
    reconnectGoogleAccount: async profile => { calls.push(`reconnect ${profile}`); status.signIn = { profile, state: 'WAITING', message: null }; return answer(); },
    removeGoogleAccount: async profile => { calls.push(`remove ${profile}`); status.accounts = status.accounts.filter(item => item.profile !== profile); return answer(); },
    cancelGoogleSignIn: async () => { calls.push('cancel'); status.signIn = null; return answer(); },
    dismissGoogleSignIn: async () => { calls.push('dismiss'); status.signIn = null; return answer(); },
  };
  window.bridge = refusable(bridge);
  const host = document.getElementById('root');
  assert(host !== null, 'Fixture root exists');
  root = createRoot(host);
  root.render(<GoogleSettings />);
  await settle(); await settle();
}

async function changed(next: (current: GoogleStatus) => void) {
  next(status);
  window.dispatchEvent(new Event(GOOGLE_CHANGED));
  await settle(); await settle();
}

function button(label: string, scope: ParentNode = document): HTMLButtonElement {
  const value = [...scope.querySelectorAll('button')].find(item => item.textContent?.trim() === label || item.getAttribute('aria-label') === label);
  assert(value !== undefined, `Missing button ${label}`);
  return value;
}

/** The rows of the accounts in Settings, which begin with a person's mark. */
const accountRows = () => [...document.querySelectorAll<HTMLElement>('.setw-row')].filter(row => row.querySelector('.gw-person') !== null && !row.textContent?.includes('No Google account yet'));

const text = () => document.body.textContent ?? '';

// Gmail: two accounts, a page with real-length names and subjects, an HTML mail with attachments and a long thread.
const day = (offset: number, hour: number) => { const value = new Date(); value.setDate(value.getDate() + offset); value.setHours(hour, 42, 0, 0); return value.toISOString(); };
const person = (name: string, email: string) => ({ name, email });
const RILEY = person('Riley Park', 'riley@example.com');
const SAM = person('Sam Ortiz', 'sam@example.com');
const row = (id: string, threadId: string, from: { name: string; email: string }, subject: string, offset: number, extra: Partial<GoogleMailSummary> = {}): GoogleMailSummary =>
  ({ id, threadId, from, subject, snippet: `${subject} — the notes and what is next.`, date: day(offset, 10), unread: false, starred: false, attachments: false, ...extra });
const ROWS: GoogleMailSummary[] = [
  row('m1', 't1', RILEY, 'Release sync: notes and the two blockers for Thursday', 0, { attachments: true }),
  row('m2', 't2', SAM, 'Design review moved to Thursday', 0, { unread: true, starred: true }),
  row('m3', 't3', person('Alexandra Montgomery-Fitzgerald, Platform Infrastructure', 'alexandra@example.com'),
    'Re: Quarterly planning: one shared on-call rotation across the three platform teams, with a proposal for handoffs, paging rules and the escalation ladder', -1),
  row('m4', 't3', SAM, 'Re: Quarterly planning', -3), row('m5', 't3', RILEY, 'Re: Quarterly planning', -4, { starred: true }), row('m6', 't3', SAM, 'Quarterly planning', -5),
  row('m7', 't7', person('', 'builds@ci.example.net'), '[owner/repo] Run failed: build on main (a1b2c3d)', -2),
];
/** The list has one row for each conversation. */
const TALKS = new Set(ROWS.map(each => each.threadId)).size;
const LOGO = 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII=';
const HTML_MAIL: GoogleMessage = {
  id: 'm1', threadId: 't1', from: RILEY, to: [person('Jamie Lee', 'jamie@example.com'), SAM], cc: [], replyTo: [], subject: ROWS[0].subject, date: ROWS[0].date,
  html: '<p onclick="window.parent.hacked = true">Notes from today. <a target="_self" href="https://elsewhere.example/">github.com</a></p><img src="https://example.test/tracker.png"><script>window.parent.hacked = true</script>'
    + '<div class="gmail_quote">On Fri, Sam wrote: pin the tag?</div>',
  text: '', quoted: '', starred: false,
  attachments: [{ id: 'a1', name: 'release-notes-2026-12-thursday-final.pdf', type: 'application/pdf', size: 188_416 }, { id: 'a2', name: 'run.command', type: 'text/plain', size: 12 }],
};
const PLAIN_MAIL: GoogleMessage = {
  id: 'm3', threadId: 't3', from: ROWS[2].from, to: [person('Jamie Lee', 'jamie@example.com')], cc: [person('', 'riley@example.com')], replyTo: [], subject: ROWS[2].subject,
  date: ROWS[2].date, html: null, text: 'I folded everyone’s comments into the second draft.', quoted: 'On Mon, Sam Ortiz wrote:\n> Can we keep paging rules per team?', attachments: [],
  starred: false,
};
let searches: string[];
let sent: GoogleOutgoingMail[];
let sendFailure: string | null;
/** What sending a mail waits for before Gmail answers. */
let beforeSend: Promise<void>;
/** What opening a file waits for. */
let beforeFile: Promise<void>;
/** What archiving an email waits for, which may refuse it. */
let beforeArchive: Promise<void>;

async function mountGmail(page: GoogleMailPage | null = { mail: ROWS, nextPageToken: 'next' }, ask: { askAbout?: AskAboutGoogle; askBlocked?: string } = {}, refused: RegExp | null = null) {
  root?.unmount();
  document.body.innerHTML = '<div id="root" style="height:100vh"></div>';
  status = ready([account(ONE, 'jamie@example.com'), account(TWO, 'jamie.lee@example.org')]);
  calls = []; searches = []; sent = []; sendFailure = null; beforeSend = Promise.resolve(); beforeFile = Promise.resolve(); beforeArchive = Promise.resolve(); refusing = refused;
  const bridge: Partial<Bridge> = {
    getGoogleStatus: async () => structuredClone(status),
    searchGoogleMail: async (profile, query, token) => {
      searches.push(`${profile.slice(-1)} ${query} ${token}`);
      if (page === null) return new Promise<GoogleMailPage>(() => undefined);
      if (token !== '') return { mail: page.mail.map(each => ({ ...each, id: `${each.id}-${token}` })), nextPageToken: null };
      return structuredClone(query.includes('from:') ? { mail: [], nextPageToken: null } : page);
    },
    getGoogleSenderLogo: async site => site === 'ci.example.net' ? LOGO : null,
    openGoogleMail: async (_profile, id) => { calls.push(`read ${id}`); return structuredClone(id === 'm1' ? HTML_MAIL : { ...PLAIN_MAIL, id }); },
    starGoogleMail: async (_profile, id, starred) => { calls.push(`star ${id} ${starred}`); },
    archiveGoogleMail: async (_profile, id) => { calls.push(`archive ${id}`); await beforeArchive; },
    markGoogleMailUnread: async (_profile, id) => { calls.push(`unread ${id}`); },
    sendGoogleMail: async (_profile, mail) => { await beforeSend; if (sendFailure) throw new Error(sendFailure); sent.push(mail); },
    openGoogleAttachment: async (_profile, _id, attachment) => { calls.push(`open ${attachment}`); await beforeFile; },
    saveGoogleAttachment: async (_profile, _id, attachment) => { calls.push(`save ${attachment}`); return true; },
    openExternal: async url => { calls.push(`external ${url}`); },
  };
  window.bridge = refusable(bridge);
  const host = document.getElementById('root');
  assert(host !== null, 'Fixture root exists');
  root = createRoot(host);
  root.render(<GmailScreen {...ask} />);
  await settle(); await settle(); await settle();
}

const rowButton = (label: string) => {
  const hit = [...document.querySelectorAll<HTMLButtonElement>('.gw-hit')].find(item => item.getAttribute('aria-label')?.includes(label));
  assert(hit !== undefined, `Missing row ${label}`);
  return hit;
};
const openRow = async (label: string) => { rowButton(label).click(); await settle(); await settle(); };
/** The words being written on screen, if any. */
const writing = () => document.querySelector<HTMLTextAreaElement>('textarea[aria-label="Message"]');
const write = async (words: string) => { changeInput(element<HTMLTextAreaElement>('textarea[aria-label="Message"]'), words); await settle(); };
/** What the marked rows say of the mail that waits on them. */
const marks = () => [...document.querySelectorAll('.gw-row')].filter(item => item.querySelector('.lucide-pen-line') !== null)
  .map(item => item.querySelector('.gw-hit')?.getAttribute('title') ?? '');
/** What the list says of mail that was not sent. */
const notSent = () => element('.gw-refused').textContent ?? '';
const switchTo = async (email: string) => {
  element<HTMLButtonElement>('.gw-switch-btn').click(); await settle();
  [...document.querySelectorAll<HTMLButtonElement>('[role="menuitemradio"]')].find(item => item.textContent?.includes(email))?.click(); await settle(); await settle();
};
const frameDoc = async () => {
  await until(() => document.querySelector<HTMLIFrameElement>('.gw-html')?.contentDocument?.body?.textContent?.includes('Notes from today.') === true, 'The HTML mail renders');
  return element<HTMLIFrameElement>('.gw-html');
};

// Google Calendar: this week, Monday first, with overlaps on Thursday, an all-day event across the week and an invite.
const monday = (() => { const date = new Date(); date.setHours(0, 0, 0, 0); date.setDate(date.getDate() - ((date.getDay() + 6) % 7)); return date; })();
const dayOf = (offset: number) => { const date = new Date(monday); date.setDate(date.getDate() + offset); return date; };
const isoOf = (date: Date) => `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`;
const at = (offset: number, hour: number, minute = 0) => { const date = dayOf(offset); date.setHours(hour, minute); return date.toISOString(); };
const timed = (id: string, calendarId: string, title: string, offset: number, from: [number, number], to: [number, number], extra: Partial<GoogleEvent> = {}): GoogleEvent =>
  ({ id, calendarId, title, start: at(offset, ...from), end: at(offset, ...to), allDay: false, myReply: null, mine: true, ...extra });
const CALENDARS: Record<string, GoogleCalendar[]> = {
  [ONE]: [{ id: 'jamie@example.com', name: 'Jamie Lee', primary: true }, { id: 'releases@group.calendar.google.com', name: 'Releases', primary: false },
    { id: 'team@group.calendar.google.com', name: 'Team owner/repo', primary: false }, { id: 'holidays@group.v.calendar.google.com', name: 'Holidays', primary: false }],
  [TWO]: [{ id: 'jamie.lee@example.org', name: 'Jamie Lee', primary: true }],
};
const EVENTS: Record<string, GoogleEvent[]> = {
  'jamie@example.com': [timed('focus', 'jamie@example.com', 'Focus: upgrade test', 1, [13, 0], [16, 0])],
  'releases@group.calendar.google.com': [
    { id: 'week', calendarId: 'releases@group.calendar.google.com', title: 'Release week', start: isoOf(dayOf(0)), end: isoOf(dayOf(5)), allDay: true, myReply: null, mine: true },
    timed('gonogo', 'releases@group.calendar.google.com', 'Release go/no-go', 3, [10, 0], [10, 30], { myReply: 'ACCEPTED' }),
    timed('sync', 'releases@group.calendar.google.com', 'Release sync', 3, [10, 15], [10, 45])],
  'team@group.calendar.google.com': [timed('review', 'team@group.calendar.google.com', 'Design review', 3, [14, 0], [14, 45], { myReply: 'NEEDS_ACTION', mine: false })],
  'holidays@group.v.calendar.google.com': [{ id: 'holiday', calendarId: 'holidays@group.v.calendar.google.com', title: 'A holiday', start: isoOf(dayOf(2)),
    end: isoOf(dayOf(3)), allDay: true, myReply: null, mine: true }],
  'jamie.lee@example.org': [timed('call', 'jamie.lee@example.org', 'Customer call: Northwind migration plan and the data export timeline', 3, [10, 0], [11, 0])],
};
const guest = (name: string, email: string, reply: GoogleAttendee['reply'], extra: Partial<GoogleAttendee> = {}): GoogleAttendee =>
  ({ name, email, reply, organizer: false, optional: false, self: false, ...extra });
const DETAILS: Record<string, GoogleEventDetail> = {
  review: { event: EVENTS['team@group.calendar.google.com'][0], place: 'Room 4B, second floor, North building, by the kitchen (capacity 8)',
    video: 'https://meet.google.com/abc-defg-hij', organizer: { name: 'Casey Nguyen', email: 'casey@example.com' }, description: 'We go through the onboarding mockups.',
    editable: false, link: 'https://www.google.com/calendar/event?eid=review',
    attendees: [guest('Casey Nguyen', 'casey@example.com', 'ACCEPTED', { organizer: true }), guest('Sam Ortiz', 'sam@example.com', 'ACCEPTED'),
      guest('Riley Park', 'riley@example.com', 'DECLINED'), guest('Jamie Lee', 'jamie@example.com', 'NEEDS_ACTION', { self: true }),
      guest('Alex Morgan', 'alex@example.com', 'ACCEPTED'), guest('', 'morgan@example.com', 'NEEDS_ACTION')] },
  gonogo: { event: EVENTS['releases@group.calendar.google.com'][1], place: '', video: null, organizer: { name: 'Jamie Lee', email: 'jamie@example.com' },
    description: 'Decide whether Thursday’s release ships.', editable: true, link: null,
    attendees: [guest('Jamie Lee', 'jamie@example.com', 'ACCEPTED', { self: true, organizer: true }), guest('Riley Park', 'riley@example.com', 'ACCEPTED'),
      guest('Sam Ortiz', 'sam@example.com', 'ACCEPTED'), guest('Alex Morgan', 'alex@example.com', 'ACCEPTED', { optional: true })] },
};
let created: GoogleEventDraft[];
/** What an event's read waits for before it answers. */
let beforeRead: (eventId: string) => Promise<void>;

/** The Calendar page's view of the two accounts: each calendar keyed by its account and coloured in list order, and their events as meetings. */
function calendarSources(hidden: ReadonlySet<string>): CalendarSourcesDto {
  const colors = ['blue', 'teal', 'purple', 'pink', 'green', 'red'];
  let index = 0;
  return { work: true, reminders: true, accounts: status.accounts.map(each => ({ accountId: each.accountId, email: each.email, state: each.state, problem: each.problem,
    calendars: (CALENDARS[each.profile] ?? []).map(calendar => ({ key: `${each.accountId}|${calendar.id}`, id: calendar.id, name: calendar.name, primary: calendar.primary,
      color: colors[index++ % colors.length], shown: !hidden.has(`${each.accountId}|${calendar.id}`) })) })) };
}

function calendarMeetings(hidden: ReadonlySet<string>): CalendarMeetingDto[] {
  const sources = calendarSources(hidden);
  return status.accounts.flatMap(each => sources.accounts.find(found => found.accountId === each.accountId)?.calendars.filter(calendar => calendar.shown)
    .flatMap(calendar => (EVENTS[calendar.id] ?? []).map(event => ({ calendarKey: calendar.key, color: calendar.color, profile: each.profile, calendarId: calendar.id,
      id: event.id, title: event.title, start: event.start, end: event.end, allDay: event.allDay, declined: event.myReply === 'DECLINED',
      invited: event.myReply === 'NEEDS_ACTION' && !event.mine, mine: event.mine }))) ?? []);
}

/** The Calendar page in its week, with the accounts' calendars and events. */
async function mountCalendar(assistantOn = false) {
  root?.unmount();
  document.body.innerHTML = '<div id="root" style="height:100vh"></div>';
  status = ready([account(ONE, 'jamie@example.com'), account(TWO, 'jamie.lee@example.org')]);
  calls = []; created = []; beforeRead = async () => undefined;
  const hidden = new Set<string>();
  const today = isoOf(new Date());
  const bridge: Partial<Bridge> = {
    getGoogleStatus: async () => structuredClone(status),
    getCalendarDays: async () => ({ today, days: [] }),
    getCalendarSources: async () => calendarSources(hidden),
    showCalendarSource: async (key, shown) => { if (shown) hidden.delete(key); else hidden.add(key); return calendarSources(hidden); },
    getCalendarMeetings: async () => ({ meetings: calendarMeetings(hidden), problems: [] }),
    getAgendaToday: async () => ({ day: today, generatedAt: new Date().toISOString(), items: [], calendar: null, stepUp: null, lesson: null, lessons: {}, stories: {},
      reads: {} }) as unknown as Awaited<ReturnType<Bridge['getAgendaToday']>>,
    getWeeklyReportMarks: async () => [],
    getReminders: async () => [],
    getUserProfile: async () => ({ login: 'jamie' }) as Awaited<ReturnType<Bridge['getUserProfile']>>,
    // The Assistant's composer reads whether dictation is on.
    getVoiceSettings: async () => ({ enabled: false, spoken: null, written: null }),
    onVoiceChanged: () => () => undefined,
    readGoogleEvent: async (_profile, _calendarId, eventId) => { await beforeRead(eventId); return structuredClone(DETAILS[eventId]); },
    answerGoogleInvite: async (_profile, _calendarId, eventId, reply) => { calls.push(`answer ${eventId} ${reply}`); },
    deleteGoogleEvent: async (_profile, _calendarId, eventId) => { calls.push(`delete ${eventId}`); },
    createGoogleEvent: async (_profile, draft) => { created.push(draft); },
    updateGoogleEvent: async (_profile, eventId) => { calls.push(`update ${eventId}`); },
    openExternal: async url => { calls.push(`external ${url}`); },
  };
  // The Calendar also reads the user's own work; whatever a call here leaves out answers with nothing.
  window.bridge = new Proxy(bridge as Bridge, { get: (target, key: string) => key in target ? target[key as keyof Bridge] : async () => undefined });
  const host = document.getElementById('root');
  assert(host !== null, 'Fixture root exists');
  root = createRoot(host);
  root.render(<CalendarPage assistantOn={assistantOn} />);
  await settle(); await settle();
  button('Week').click();
  // Today's Day may already show meetings, so wait for the week's own columns to hold them.
  await until(() => document.querySelectorAll('.cal-week__day').length === 7 && document.querySelectorAll('.cal-week .cal-ev').length > 0, 'The week shows its meetings');
}

const eventButton = (title: string) => {
  const found = [...document.querySelectorAll<HTMLButtonElement>('.cal-ev, .cal-allday')].find(item => item.textContent?.startsWith(title));
  assert(found !== undefined, `Missing event ${title}`);
  return found;
};

export async function run() {
  const scenarios: Record<string, () => Promise<void>> = {
    async 'installs the connector step by step and keeps a failed reason folded'() {
      await mount({ connector: { state: 'MISSING', step: 0, failure: null }, accounts: [], signIn: null });
      assert(text().includes('Needed for Gmail and Calendar here, and for agents'), 'A missing connector says what it is for');
      assert(![...document.querySelectorAll('button')].some(item => item.textContent?.trim() === 'Add account'), 'No account can be added before the connector');
      button('Install').click(); await settle(); await settle();
      await changed(current => { current.connector = { state: 'INSTALLING', step: 2, failure: null }; });
      assert(text().includes('Installing packages · 2 of 3'), 'Installing shows its step');
      assert(document.querySelector('[role="progressbar"]')?.getAttribute('aria-valuenow') === '2', 'The bar follows the step');
      const output = ['Connector setup failed. Check Node.js, npm and your network, then retry.', 'npm error code EACCES', 'npm error syscall mkdir',
        'npm error path ~/.gemini/extensions/google-workspace/node_modules/@modelcontextprotocol/sdk/dist/esm/server/streamableHttp', 'npm error errno -13',
        'npm error Your cache folder contains root-owned files.'].join('\n');
      await changed(current => { current.connector = { state: 'FAILED', step: 0, failure: output }; });
      assert(text().includes('Install failed') && button('Retry') !== null, 'A failed install offers Retry');
      const pre = document.querySelector('.gw-failure pre');
      assert(pre?.classList.contains('is-folded'), 'A long reason starts folded');
      button('Show all 6 lines').click(); await settle();
      assert(!pre?.classList.contains('is-folded'), 'Show all opens it in place');
      assert(document.querySelector('[role="alert"]') === null, 'A failed background install is no banner');
    },
    async 'adds an account through the browser and cancels the wait'() {
      await mount(ready());
      assert(text().includes('No Google account yet') && text().includes('Add one to see its mail and calendar here.'), 'No account says what to do first');
      let go = () => {};
      beforeAct = new Promise(resolve => { go = resolve; });
      const add = button('Add account');
      add.click(); await settle();
      add.click(); await settle();
      assert(calls.join() === 'add' && add.ariaBusy === 'true' && !add.disabled && button('More for the connector').disabled, `Add account waits in its place, and asks once: ${calls.join()}`);
      go(); await settle(); await settle();
      assert(calls.includes('add') && text().includes('Waiting for Google in your browser'), 'Add account waits on the browser');
      assert(button('Add an account').ariaDisabled === 'true', 'A second sign-in cannot start');
      button('Cancel').click(); await settle(); await settle();
      assert(calls.includes('cancel') && !text().includes('Waiting for Google'), 'Cancel ends the wait');
    },
    async 'keeps the keyboard on the line that adds another account while it waits'() {
      await mount(ready([account(ONE, 'jamie@example.com')]));
      let go = () => {};
      beforeAct = new Promise(resolve => { go = resolve; });
      const add = button('Add an account');
      add.focus(); add.click(); await settle(); add.click();
      await until(() => add.querySelector('.slate-spinner') !== null, 'A spinner takes the place of its plus');
      assert(calls.join() === 'add' && add.ariaBusy === 'true' && document.activeElement === add && add.textContent === 'Add an account', `It keeps its words and the focus, and asks once: ${calls.join()}`);
      go(); await until(() => text().includes('Waiting for Google in your browser'), 'The answer brings the wait for the browser');
      assert(document.activeElement === add && add.ariaDisabled === 'true', 'and leaves the keyboard where it was');
    },
    async "shows Google's refusal plainly with no retry"() {
      const refusal = "Access blocked: jamie@work.example.com's administrator has not allowed this app. Error 400: admin_policy_enforced";
      await mount({ ...ready([account(ONE, 'jamie@example.com')]), signIn: { profile: null, state: 'REFUSED', message: refusal } });
      assert(text().includes('Google refused the sign-in') && text().includes(refusal), "Google's words are shown as they came");
      assert(text().includes('Only your Google Workspace admin can allow it.'), 'An admin block says who can lift it');
      assert(![...document.querySelectorAll('button')].some(item => item.textContent?.trim() === 'Retry'), 'A refusal is not retried');
      button('Dismiss').click(); await settle(); await settle();
      assert(calls.includes('dismiss') && !text().includes('Google refused'), 'Dismiss clears it');
    },
    async 'marks an expired sign-in and reconnects only that account'() {
      await mount(ready([account(ONE, 'jamie@example.com'), account(TWO, 'jamie.lee@example.org', 'EXPIRED', 'invalid_grant')]));
      const rows = accountRows();
      assert(rows.length === 2 && rows[1].textContent?.includes('Signed out'), 'The expired account is marked');
      assert(!rows[0].textContent?.includes('Signed out'), 'Only that account is marked');
      assert(document.querySelectorAll('img').length === 0, 'No letter or stand-in picture is drawn for a person');
      assert(text().includes('Agents can use Gmail, Calendar, Docs, Drive, Sheets, Slides and Chat through these accounts')
        && [...document.querySelectorAll('a')].some(link => link.textContent === 'MCP servers' && link.getAttribute('href')?.endsWith('/mcp')), 'Settings says what agents can use');
      button('Sign in', rows[1]).click(); await settle(); await settle();
      assert(calls.includes(`reconnect ${TWO}`), 'Sign in names its account');
      const waiting = accountRows()[1];
      assert(waiting.textContent?.includes('Waiting for Google in your browser'), 'The account row waits on the browser');
    },
    async 'loads Gmail quietly and opens an HTML mail with nothing that runs or loads'() {
      await mountGmail(null);
      assert(document.querySelectorAll('.gw-row-skel').length === 7, 'First load shows the rows it will fill');
      await mountGmail();
      assert(document.querySelectorAll('.gw-row').length === TALKS && text().includes('No message open'), 'The page lists each conversation once, with nothing open');
      assert(document.documentElement.scrollWidth <= document.documentElement.clientWidth, 'Long names and subjects never scroll sideways');
      assert(document.querySelector('.gw-row .is-unread')?.textContent === 'Sam Ortiz', 'Unread mail is marked');
      await until(() => document.querySelector('.gw-row .gw-person img') !== null, "A company sender shows its site's logo");
      const logos = [...document.querySelectorAll('.gw-row')].map(item => item.querySelector('.gw-person img')?.getAttribute('src') ?? null);
      assert(logos.filter(Boolean).length === 1 && logos.at(-1) === LOGO, 'Only the sender whose site has a logo shows one');
      assert(document.querySelectorAll('.gw-row .gw-person').length === TALKS && !/^[A-Z]$/.test(element('.gw-row .gw-person').textContent ?? ''),
        'Everyone else keeps the person mark, never a letter');
      rowButton('Release sync').click(); await settle(); await settle();
      const frame = await frameDoc();
      assert(frame.getAttribute('sandbox') === 'allow-same-origin allow-popups allow-popups-to-escape-sandbox', 'The mail cannot run script');
      assert(!frame.srcdoc.includes('<script') && !frame.srcdoc.includes('onclick'), 'Script and handlers are removed');
      assert(/img-src data:"/.test(frame.srcdoc), 'Remote images stay off');
      assert(text().includes('Images are off for this sender'), 'It says images are off');
      const quote = () => element('.gmail_quote', element<HTMLIFrameElement>('.gw-html').contentDocument ?? document);
      assert(frame.contentDocument !== null && getComputedStyle(quote()).display === 'none', 'Quoted history starts folded');
      document.querySelector<HTMLButtonElement>('[aria-label="Show quoted text"]')?.click(); await settle();
      await until(() => element<HTMLIFrameElement>('.gw-html').contentDocument?.querySelector('.gmail_quote') != null
        && getComputedStyle(quote()).display !== 'none', 'Quoted history opens');
      [...document.querySelectorAll('button')].find(item => item.textContent === 'Show images')?.click(); await settle();
      assert(/img-src data: https: http:/.test(element<HTMLIFrameElement>('.gw-html').srcdoc), 'Show images allows them');
      assert((window as unknown as { hacked?: boolean }).hacked !== true, 'Nothing in the mail ran');
      const link = element<HTMLAnchorElement>('a', element<HTMLIFrameElement>('.gw-html').contentDocument ?? document);
      assert(link.title === 'https://elsewhere.example/' && !link.hasAttribute('target'), 'A link says where it goes, and opens beside the mail');
      assert(text().includes('2 attachments') && text().includes('184 KB'), 'Attachments show name and size');
      let fetched = () => {};
      beforeFile = new Promise(resolve => { fetched = resolve; });
      const open = button('Open release-notes-2026-12-thursday-final.pdf');
      open.click(); await settle();
      assert(open.getAttribute('aria-busy') === 'true' && button('Save run.command').getAttribute('aria-busy') === null, 'A file waits on its own button while it is fetched');
      open.click();
      fetched(); await settle();
      assert(open.getAttribute('aria-busy') === null && calls.filter(call => call === 'open a1').length === 1, 'and is fetched once');
      assert(![...document.querySelectorAll('button')].some(item => item.getAttribute('aria-label') === 'Open run.command'), 'A file that could run is saved, not opened');
      button('Save run.command').click(); await settle();
      assert(calls.includes('open a1') && calls.includes('save a2'), 'Open and Save name their attachment');
      const reads = (id: string) => calls.filter(call => call === `read ${id}`).length;
      rowButton('Quarterly planning: one shared').click(); await settle(); await settle();
      rowButton('Release sync').click(); await settle();
      await frameDoc();
      assert(reads('m1') === 1, 'An email opened before opens again without a read');
      rowButton('Design review').click(); await settle(); await settle();
      button('Mark unread').click(); await settle();
      rowButton('Design review').click(); await settle(); await settle();
      assert(reads('m2') === 2, 'An email marked unread is read again, which marks it read');
    },
    async 'reviews a reply all and keeps it when Google refuses to send'() {
      await mountGmail();
      rowButton('Quarterly planning: one shared').click(); await settle(); await settle();
      assert(text().includes('3 earlier messages') === false && text().includes('earlier messages'), 'An old thread folds its middle');
      assert(!text().includes('Can we keep paging rules'), 'Quoted history starts folded');
      button('Show quoted text').click(); await settle();
      assert(text().includes('Can we keep paging rules'), 'It opens in place');
      button('Reply all').click(); await settle();
      assert(text().includes('Replies to Alexandra') && text().includes('and riley@example.com') && text().includes('from jamie@example.com') && text().includes('Can we keep paging rules'),
        `The reply is written under its message and says who gets it: ${element('.gw-under').textContent}`);
      button('Add people').click(); await settle();
      const chips = [...document.querySelectorAll('.gw-chip')].map(item => item.textContent);
      assert(chips.includes('alexandra@example.com') && chips.includes('riley@example.com') && !chips.some(item => item?.includes('jamie@example.com')),
        'Reply all adds everyone but me');
      assert(button('Review and send').disabled, 'An empty reply cannot be reviewed');
      changeInput(element<HTMLTextAreaElement>('textarea[aria-label="Message"]'), 'Thanks, I’ll take the upgrade test.'); await settle();
      button('Review and send').click(); await settle();
      assert(text().includes('Review before sending') && text().includes('Sends from jamie@example.com to 2 people'), 'Review shows the final mail');
      assert(sent.length === 0, 'Nothing is sent before Send');
      sendFailure = 'Google: Daily user sending limit exceeded.';
      button('Send').click(); await settle(); await settle();
      assert(text().includes('Not sent. Your reply is still here.') && text().includes('Daily user sending limit exceeded.'), "A refusal shows Google's words");
      sendFailure = 'Sending could not be confirmed. Check Sent mail and Drafts in Gmail before trying again. Google: The operation was aborted.';
      button('Try again').click(); await settle(); await settle();
      assert(!text().includes('Not sent.') && text().includes('Your reply is still here.') && text().includes('Check Sent mail and Drafts in Gmail before trying again.'),
        `Nobody says that a reply was not sent when it may be: ${element('.gw-sendfail').textContent}`);
      sendFailure = null;
      button('Try again').click(); await settle(); await settle();
      assert(sent.at(0)?.inReplyTo === 'm3' && sent.at(0)?.body.includes('> I folded everyone') === true, 'The reply goes into its thread with the quote');
      assert(text().includes('Just now'), 'The sent reply shows in the thread');
    },
    async 'keeps a reply while the user looks around, until they discard it'() {
      const planning = 'Quarterly planning: one shared', answer = `${'A long careful answer\n'.repeat(40)}with an end`;
      await mountGmail();
      await openRow(planning);
      button('Reply').click(); await settle();
      await openRow('Design review');
      await openRow(planning);
      assert(writing() === null && marks().length === 0, 'A reply that was only opened is nothing to keep');
      button('Reply').click(); await settle();
      await write(answer);
      await openRow('Design review');
      assert(writing() === null && marks().join() === 'Your reply is not sent yet', `Another email opens on its own, and the row of the first is marked: ${marks().join()}`);
      assert(rowButton(planning).getAttribute('aria-label')?.endsWith('. Your reply is not sent yet') === true, 'The mark is said as well');
      await openRow(planning);
      const box = writing();
      assert(box?.value === answer && document.activeElement === box && box.selectionStart === answer.length, 'Back at that email the words are there, with the caret at their end');
      assert(box.scrollHeight > box.clientHeight && box.scrollTop + box.clientHeight >= box.scrollHeight - 2, `which is in view: ${box.scrollTop} of ${box.scrollHeight - box.clientHeight}`);
      button('Reply all').click(); await settle();
      assert(writing()?.value === answer && text().includes('and riley@example.com'), 'Reply all changes who gets them, not the words');
      button('Forward').click(); await settle();
      assert(document.querySelector('form[aria-label="Forward"]') !== null && writing()?.value === answer, 'Forward keeps them as well');
      button('Back to the message').click(); await settle();
      assert(writing() === null && marks().join() === 'Your forward is not sent yet', 'Going back keeps them');
      button('Archive').click(); await settle();
      assert(text().includes('I folded everyone’s comments'), 'Archived, the email stays open with them, since its row and mark are gone');
      await mountGmail();
      assert(marks().length === 1, 'They outlive Gmail being closed');
      await openRow(planning);
      button('Discard').click(); await settle();
      assert(writing() === null && marks().length === 0 && text().includes('Your forward was discarded'), 'Only Discard deletes them');
      button('Reply').click(); await settle();
      await write('A new start');
      button('Undo').click(); await settle(); await settle();
      assert(writing()?.value === `${answer}\n\nA new start` && marks().length === 1 && !text().includes('was discarded'), `Undo brings them back and loses nothing written since: ${writing()?.value}`);
      button('Discard').click(); await settle();
    },
    async 'keeps a new mail for the account it is written from'() {
      await mountGmail();
      button('Compose').click(); await settle();
      await write('Hello from here');
      await openRow('Design review');
      assert(writing() === null && marks().length === 0, 'An email opens over a new mail');
      button('Compose').click(); await settle();
      assert(writing()?.value === 'Hello from here', 'Compose goes on with it');
      await switchTo('jamie.lee@example.org');
      assert(writing() === null && text().includes('No message open'), 'Another account has none');
      await switchTo('jamie@example.com');
      assert(writing()?.value === 'Hello from here', 'It is there again with its account');
      changeInput(element<HTMLInputElement>('[aria-label="Add a recipient"]'), 'riley@example.com'); await settle();
      await mountGmail();
      assert(writing()?.value === 'Hello from here' && document.querySelector('.gw-chip')?.textContent === 'riley@example.com', 'and when Gmail opens again, with the address that was being typed');
      changeInput(element<HTMLInputElement>('[aria-label="Add a recipient"]'), 'sam@example.com'); await settle();
      button('Discard').click(); await settle();
      assert(writing() === null && text().includes('Your message was discarded'), 'until it is discarded');
      button('Undo').click(); await settle();
      assert(writing()?.value === 'Hello from here', 'which Undo takes back');
      button('Discard').click(); await settle();
    },
    async 'sends a reply on its own while the user goes on with another'() {
      const planning = 'Quarterly planning: one shared';
      const sendAndGoOn = async () => {
        await openRow(planning);
        button('Reply').click(); await settle();
        await write('The first answer');
        button('Review and send').click(); await settle();
        let go = () => {};
        beforeSend = new Promise(resolve => { go = resolve; });
        const send = button('Send');
        send.click(); await settle();
        send.click(); await settle();
        assert(send.getAttribute('aria-busy') === 'true' && !send.disabled && send.textContent === 'Send' && button('Edit').disabled && button('Back to editing').disabled,
          'Send waits in its place, and the ways back to editing are off');
        await openRow('Design review');
        button('Reply').click(); await settle();
        await write('The second answer');
        return async () => { go(); await settle(); await settle(); };
      };
      await mountGmail();
      let arrives = await sendAndGoOn();
      assert(marks().length === 2 && sent.length === 0, 'The first is on its way while the second is written');
      await arrives();
      assert(sent.map(mail => mail.inReplyTo).join() === 'm3' && marks().length === 1 && writing()?.value === 'The second answer', 'Sent, it takes nothing of the second with it');
      button('Discard').click(); await settle();

      sendFailure = 'Google: Daily user sending limit exceeded.';
      arrives = await sendAndGoOn();
      await arrives();
      assert(writing()?.value === 'The second answer' && notSent() === `Couldn’t send your reply to alexandra@example.com${sendFailure}Try againOpen`, `One that could not be sent says so over the list, and leaves the second on screen: ${notSent()}`);
      assert(marks().includes(`Your reply was not sent. ${sendFailure}`), `Its row says why: ${marks().join(' | ')}`);
      sendFailure = 'Sending could not be confirmed. Check Sent mail and Drafts in Gmail before trying again.';
      button('Try again').click(); await settle(); await settle();
      assert(notSent() === `Your reply to alexandra@example.com is still here${sendFailure}Try againOpen` && marks().includes(`Your reply is still here. ${sendFailure}`),
        `Neither says that a reply was not sent when it may be: ${notSent()}, ${marks().join(' | ')}`);
      sendFailure = 'Google: Daily user sending limit exceeded.';
      button('Try again').click(); await settle(); await settle();
      await switchTo('jamie.lee@example.org');
      assert(notSent() === `Couldn’t send your reply to alexandra@example.com from jamie@example.com${sendFailure}Try again`, `So does another account’s list: ${notSent()}`);
      await switchTo('jamie@example.com');
      button('Open').click(); await settle(); await settle();
      assert(text().includes('Not sent. Your reply is still here.') && text().includes('The first answer') && notSent() === '', 'Open shows it, where it says so itself');
      await openRow('Design review');
      sendFailure = null;
      button('Try again').click(); await settle(); await settle();
      assert(sent.map(mail => mail.inReplyTo).join() === 'm3,m3', `Pressed twice, each was sent once: ${sent.length}`);
      assert(sent.at(-1)?.body.startsWith('The first answer') === true && notSent() === '' && marks().join() === 'Your reply is not sent yet' && writing()?.value === 'The second answer', 'From the list it goes again as well');
      button('Discard').click(); await settle();

      await mountGmail({ mail: ROWS.map(each => ({ ...each, threadId: each.id })), nextPageToken: null });
      sendFailure = 'Google: Daily user sending limit exceeded.';
      for (let index = 0; index < ROWS.length; index++) {
        document.querySelectorAll<HTMLButtonElement>('.gw-hit')[index].click(); await settle(); await settle();
        button('Reply').click(); await settle();
        await write('An answer');
        button('Review and send').click(); await settle();
        button('Send').click(); await settle();
      }
      button('Compose').click(); await settle();
      const [lines, list] = [element('.gw-refused'), element('.gw-list')];
      assert(lines.childElementCount === ROWS.length && lines.offsetHeight <= Math.ceil(list.clientHeight / 2) && lines.scrollHeight > lines.clientHeight,
        `Many that were not sent leave the list in view, and scroll by themselves: ${lines.childElementCount} in ${lines.offsetHeight} of ${list.clientHeight}`);
      sendFailure = null;
      while (notSent() !== '') { button('Try again').click(); await settle(); await settle(); }
    },
    async 'sends a new mail only from its review, and tells until it is sent'() {
      const secondPress = (label: string) => button(label).dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, detail: 2 }));
      await mountGmail();
      button('Compose').click(); await settle();
      changeInput(element<HTMLInputElement>('[aria-label="Add a recipient"]'), 'riley@example.com'); await settle();
      element<HTMLInputElement>('[aria-label="Add a recipient"]').dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true })); await settle();
      await write('Hello from here');
      button('Review').click(); await settle();
      secondPress('Send'); await settle();
      assert(sent.length === 0 && text().includes('Review before sending'), 'A double press on Review does not reach Send under it');
      button('Edit').click(); await settle();
      secondPress('Discard'); await settle();
      assert(writing()?.value === 'Hello from here', 'nor one on Edit Discard');
      button('Review').click(); await settle();
      sendFailure = 'Google: Daily user sending limit exceeded.';
      button('Send').click();
      await openRow('Design review');
      assert(notSent() === `Couldn’t send your message to riley@example.com${sendFailure}Try againOpen` && marks().length === 0, `One that was not sent has no row to say so, but the list does: ${notSent()}`);
      button('Starred').click(); await settle(); await settle();
      assert(notSent() !== '', 'whatever it shows');
      button('Open').click(); await settle();
      assert(text().includes('Not sent. Your message is still here.') && notSent() === '', 'until the user goes back to it');
      button('Edit').click(); await settle();
      await openRow('Design review');
      assert(notSent() === '', 'or on with it');
      button('Compose').click(); await settle();
      button('Discard').click(); await settle();
    },
    async 'grows a new message with its words until it fills the pane'() {
      await mountGmail();
      button('Compose').click(); await settle();
      const message = element<HTMLTextAreaElement>('textarea[aria-label="Message"]');
      const fields = () => [...document.querySelectorAll<HTMLElement>('.gw-compose-body > .gw-field')].map(item => item.offsetHeight).join();
      const [empty, before] = [message.offsetHeight, fields()];
      changeInput(message, 'One line of the message\n'.repeat(12)); await settle();
      const grown = message.offsetHeight;
      assert(empty === 188 && grown > empty && message.scrollHeight <= message.clientHeight + 1, `The box grows to show every line: ${empty}→${grown} ${message.scrollHeight}/${message.clientHeight}`);
      changeInput(message, 'One line of the message\n'.repeat(200)); await settle();
      const [body, foot] = [element('.gw-compose-body').getBoundingClientRect(), element('.gw-pane-foot').getBoundingClientRect()];
      assert(message.offsetHeight > grown && message.scrollHeight > message.clientHeight && message.getBoundingClientRect().bottom <= body.bottom && foot.bottom <= innerHeight + 1,
        `A long message scrolls in its box, above Review: ${message.offsetHeight} ${message.getBoundingClientRect().bottom}/${body.bottom} ${foot.bottom}/${innerHeight}`);
      assert(fields() === before, `The people and subject keep their height: ${before} → ${fields()}`);
      changeInput(message, ''); await settle();
      assert(message.offsetHeight === empty, `It shrinks back once emptied: ${message.offsetHeight}`);
    },
    async 'searches with Gmail syntax, filters, stars and switches accounts'() {
      await mountGmail();
      const input = element<HTMLInputElement>('[aria-label="Search mail"]');
      changeInput(input, 'from:riley newer_than:7d'); await settle();
      input.form?.requestSubmit(); await settle(); await settle();
      assert(searches.at(-1) === '1 in:inbox from:riley newer_than:7d ', 'The search runs with Gmail syntax inside the Inbox');
      assert(text().includes('No mail matches') && text().includes('from:riley newer_than:7d'), 'An empty search says so with its query');
      button('Clear search').click(); await settle(); await settle();
      button('Starred').click(); await settle(); await settle();
      assert(searches.at(-1) === '1 is:starred ', 'Starred is its own search');
      button('Star', document.querySelectorAll('.gw-row')[0]).click(); await settle();
      assert(calls.includes('star m1 true'), 'A star is written on the click');
      button('Next page').click(); await settle(); await settle();
      assert(searches.at(-1) === '1 is:starred next', 'Next page asks for the next page');
      element<HTMLButtonElement>('.gw-switch-btn').click(); await settle();
      const other = [...document.querySelectorAll<HTMLButtonElement>('[role="menuitemradio"]')].find(item => item.textContent?.includes('jamie.lee@example.org'));
      assert(other !== undefined, 'The menu lists the other account');
      other.click();
      await settle(); await settle();
      assert(searches.at(-1)?.startsWith('2 is:starred'), 'The other account reads its own mail');
    },
    async 'says what Gmail could not read or change, each in its place'() {
      const [list, reader] = ['.gw-list', '.gw-reader'].map(part => () => element(part));
      const alerts = (within: HTMLElement) => [...within.querySelectorAll('[role="alert"]')].map(item => item.textContent).join();
      const again = async (within: HTMLElement) => { button('Try again', within).click(); await settle(); await settle(); };
      await mount(ready([account(ONE, 'jamie@example.com')]), /getGoogleStatus/);
      assert(text().includes('Couldn’t load your Google accountsGoogle did not answer.') && accountRows().length === 0, 'Settings says why it can’t show the accounts');
      refusing = null;
      await again(document.body);
      assert(accountRows().length === 1, 'and shows them once they are read');

      await mountGmail(undefined, {}, /getGoogleStatus/);
      assert(text().includes('Couldn’t load Gmail') && text().includes('Google did not answer.'), 'Without its accounts Gmail says why there is nothing');
      refusing = /searchGoogleMail/;
      await again(document.body);
      changeInput(element<HTMLInputElement>('[aria-label="Search mail"]'), 'has:attachment'); await settle();
      element<HTMLInputElement>('[aria-label="Search mail"]').form?.requestSubmit(); await settle(); await settle();
      assert(alerts(list()) === 'Couldn’t load your mailGoogle did not answer.Try again' && document.querySelector('.gw-row') === null, `A list never read says so in place of its rows: ${list().textContent}`);
      refusing = null;
      await again(list());
      assert(document.querySelectorAll('.gw-row').length === TALKS && alerts(list()) === '', 'Try again fills it');

      refusing = /searchGoogleMail/;
      button('Next page').click(); await settle(); await settle();
      assert(list().lastElementChild?.textContent === 'Couldn’t load the next pageGoogle did not answer.Try again' && document.querySelectorAll('.gw-row').length === TALKS,
        `A next page that fails says so where it was asked for: ${list().lastElementChild?.textContent}`);
      refusing = null;
      await again(list());
      assert(searches.at(-1)?.endsWith('has:attachment next') === true && alerts(list()) === '', 'and is asked for again there');
      refusing = /searchGoogleMail/;
      button('Refresh').click(); await settle(); await settle();
      assert(alerts(list()).startsWith('Couldn’t refresh your mail') && element('[role="alert"]', list()).getBoundingClientRect().bottom <= element('.gw-row').getBoundingClientRect().top + 1, 'A refresh that fails says so over the rows it leaves there');

      refusing = /openGoogleMail/;
      await openRow('build on main');
      assert(alerts(reader()) === 'Couldn’t load this emailGoogle did not answer.Try again', `An email that can’t be read says so: ${reader().textContent}`);
      refusing = null;
      await again(reader());
      assert(reader().textContent?.includes('I folded everyone’s comments') === true, 'Try again opens it');

      /** The conversations, each with how many mails it has. */
      const subjects = () => [...document.querySelectorAll('.gw-row')].map(item => item.textContent).join('\n');
      const asBefore = subjects();
      let refuse = () => {};
      beforeArchive = new Promise((_resolve, reject) => { refuse = () => reject(new Error('Google did not answer.')); });
      button('Archive').click(); await settle();
      const starred = element<HTMLButtonElement>('.gw-star');
      const was = starred.ariaPressed;
      starred.click(); await settle();
      refuse(); await settle(); await settle();
      assert(alerts(list()).startsWith('Couldn’t archive the email') && subjects() === asBefore, `A change Gmail refuses is taken back and named: ${subjects()}`);
      assert(element('.gw-star').ariaPressed !== was, 'and takes nothing else back with it');
      beforeArchive = Promise.resolve();
      await openRow('Design review');
      refusing = null;
      await again(list());
      assert(alerts(list()) === '' && subjects() !== asBefore && reader().textContent?.includes('I folded everyone’s comments') === true, 'Try again makes the change and leaves the email read by now open');
      await openRow('Quarterly planning: one shared');
      refusing = /starGoogleMail/;
      button('Star', reader()).click(); await settle(); await settle();
      assert(button('Star', reader()).ariaPressed === 'false' && alerts(list()).startsWith('Couldn’t star the email'), 'A star Gmail refuses is taken back beside the email as well');

      refusing = null;
      // An earlier email's star is the conversation's, and a press takes off every one it has.
      const [planning] = [...document.querySelectorAll<HTMLElement>('.gw-row')].filter(each => each.textContent?.includes('on-call rotation'));
      assert(button('Unstar', planning).ariaPressed === 'true', 'The row shows the star of an earlier email');
      button('Unstar', planning).click(); await settle();
      assert(calls.slice(-2).join() === 'star m5 false,star m5-next false' && button('Star', planning).ariaPressed === 'false', `It takes off both stars: ${calls.join()}`);
      button('Star', reader()).click();
      button('Unread').click(); await settle(); await settle();
      changeInput(element<HTMLInputElement>('[aria-label="Search mail"]'), 'from:nobody'); await settle();
      refusing = /archiveGoogleMail/;
      button('Archive').click();
      element<HTMLInputElement>('[aria-label="Search mail"]').form?.requestSubmit(); await settle(); await settle(); await settle();
      assert(text().includes('No mail matches') && document.querySelectorAll('.gw-row').length === 0, 'A change refused after another list came up leaves that list alone');
    },
    async 'draws a busy week with overlaps, a week-long all-day event and an invite'() {
      await mountCalendar();
      assert(document.querySelectorAll('.cal-week__day').length === 7 && document.querySelector('.cal-week__day .cal-week__name')?.textContent === 'Mon', 'The week runs Monday to Sunday');
      const week = eventButton('Release week');
      assert(week.style.gridColumn === '1 / 6', `An all-day event spans its days: ${week.style.gridColumn}`);
      const overlap = ['Customer call', 'Release go/no-go', 'Release sync'].map(eventButton).sort((one, other) => one.getBoundingClientRect().left - other.getBoundingClientRect().left);
      overlap[0].scrollIntoView({ block: 'center' });
      const [day, ...edges] = [overlap[0].closest('.cal-day__plane') ?? overlap[0], ...overlap].map(each => each.getBoundingClientRect());
      assert(edges.every((box, index) => box.left - (edges[index - 1] ?? day).left >= (index === 0 ? 0 : day.width / 5) && box.right <= day.right + 1), `Three overlapping events each begin in a part of the day of their own: ${edges.map(box => Math.round(box.left - day.left)).join(', ')} of ${Math.round(day.width)}`);
      assert(overlap.every(each => { const name = element('.cal-ev__title', each).getBoundingClientRect(); return each.contains(document.elementFromPoint(name.left + 4, name.top + 6)); }), 'and none covers where the name of another begins');
      assert(eventButton('Design review').classList.contains('is-invite'), 'An invite waiting for my reply is drawn apart');
      assert(document.documentElement.scrollWidth <= document.documentElement.clientWidth, 'A long title never scrolls sideways');
      const holidays = () => [...document.querySelectorAll<HTMLButtonElement>('[role="checkbox"]')].find(item => item.textContent === 'Holidays');
      assert(holidays()?.getAttribute('aria-checked') === 'true' && text().includes('A holiday'), 'Every calendar starts shown');
      holidays()?.click();
      await until(() => holidays()?.getAttribute('aria-checked') === 'false' && !text().includes('A holiday'), 'Hiding a calendar hides its events');
      button('Day').click(); await settle(); await settle();
      button('Next day').click(); await settle(); await settle();
      assert(document.querySelectorAll('.cal-week__day').length === 0 && document.querySelector('.cal-day') !== null, 'Day shows one day');
    },
    async 'answers an invite only after reviewing the reply'() {
      await mountCalendar();
      eventButton('Design review').click(); await settle(); await settle();
      assert(text().includes('6 guests') && text().includes('Room 4B') && text().includes('Join the video call'), 'An invite shows its guests, place and call');
      assert(document.querySelector('[title="3 yes, 1 no, 2 waiting"]') !== null, 'Replies are counts with the sentence on hover');
      assert(!text().includes('Edit event') && document.querySelector('[aria-label="Delete event"]') === null, 'Another person’s event cannot be changed');
      button('2 more').click(); await settle();
      assert(text().includes('morgan@example.com'), 'The rest of the guests open in place');
      button('Yes').click(); await settle();
      assert(text().includes('Reply Yes to Design review') && text().includes('Casey Nguyen sees your reply.'), 'The reply is reviewed first');
      closeMenu(); await settle();
      assert(text().includes('Reply Yes to Design review'), 'A press beside it does not take the question away');
      assert(calls.length === 0, 'Nothing is sent before Send reply');
      button('Send reply').click(); await settle(); await settle();
      assert(calls.includes('answer review ACCEPTED'), 'Send reply answers the invite');
    },
    async 'keeps a card on its own event when another one’s details come late'() {
      for (const answers of [true, false]) {
        await mountCalendar();
        let late = () => {};
        beforeRead = id => id !== 'review' ? Promise.resolve() : new Promise((resolve, reject) => { late = () => answers ? resolve() : reject(new Error('Google did not answer.')); });
        eventButton('Design review').click(); await settle();
        const heading = () => element('.gw-pop h3').textContent;
        assert(heading() === 'Design review' && text().includes('Reading the event'), 'A card names its event before its details are read');
        eventButton('Release go/no-go').click(); await settle(); await settle();
        assert(heading() === 'Release go/no-go' && text().includes('4 guests'), 'Another event opens with its own details');
        late(); await settle(); await settle();
        assert(heading() === 'Release go/no-go' && text().includes('4 guests') && document.querySelector('.gw-pop [role="alert"]') === null,
          `The first one's late ${answers ? 'details' : 'failure'} stay off its card`);
        if (!answers) {
          eventButton('Design review').click(); await settle();
          late(); await settle(); await settle();
          assert(heading() === 'Design review' && text().includes('Couldn’t read this event') && text().includes('Google did not answer.'), 'On its own card the failure says why the rest is missing');
          beforeRead = () => Promise.resolve();
          button('Try again').click(); await settle(); await settle();
          assert(text().includes('6 guests') && document.querySelector('.gw-pop [role="alert"]') === null, 'and Try again reads it');
          eventButton('Release go/no-go').click(); await settle(); await settle();
        }
        button('Delete event').click(); await settle();
        assert(text().includes('Delete Release go/no-go?'), 'The question names the event that is open');
        button('Yes, delete event').click(); await settle(); await settle();
        assert(calls.join() === 'delete gonogo', `and that is the one deleted: ${calls.join()}`);
      }
    },
    async 'deletes my own event after review and tells whether guests hear of it'() {
      await mountCalendar();
      press(eventButton('Release go/no-go')); await settle(); await settle();
      const card = () => document.querySelector('.gw-pop') !== null;
      button('Edit event').click(); await settle();
      closeMenu(); await settle();
      assert(card() && document.querySelector('.gw-dialog') !== null, 'A press in the dialog over the card leaves the card open');
      button('Cancel').click(); await settle();
      document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true })); await settle();
      assert(!card() && document.activeElement === eventButton('Release go/no-go'), 'Escape closes the card, and the keyboard is on the event');
      press(eventButton('Release go/no-go')); await settle(); await settle();
      button('Delete event').click(); await settle();
      assert(text().includes('Delete Release go/no-go?') && text().includes("Google doesn't email your 3 guests about it."), 'Delete is reviewed and says guests are not emailed');
      assert(calls.length === 0, 'Nothing is deleted before the confirm');
      button('Yes, delete event').click(); await settle(); await settle();
      assert(calls.includes('delete gonogo'), 'Yes, delete event deletes it');
    },
    async 'creates an event after reviewing who gets invited'() {
      await mountCalendar();
      button('Event').click(); await settle();
      assert(button('Review').disabled, 'An event needs a title');
      changeInput(element<HTMLInputElement>('.gw-dialog input[aria-label="Title"]'), 'Design review: onboarding flow'); await settle();
      const guests = element<HTMLInputElement>('input[aria-label="Add guests"]');
      changeInput(guests, 'riley@example.com'); await settle();
      guests.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true })); await settle();
      const [starts, ends] = [element<HTMLInputElement>('#gw-event-start'), element<HTMLInputElement>('#gw-event-end')];
      const shown = () => starts.value;
      changeInput(starts, '9:3'); await settle();
      assert(shown() === '9:3' && !button('Review').disabled, 'A half-typed time waits without changing the event');
      changeInput(starts, '9:30'); await settle();
      assert(shown() === '9:30', 'A whole one stays as it is typed, since more may follow');
      starts.dispatchEvent(new FocusEvent('focusout', { bubbles: true })); await settle();
      assert(shown() === '09:30', `and is written as the clock does once the field is left: ${shown()}`);
      ends.dispatchEvent(new MouseEvent('mousedown', { bubbles: true })); await settle();
      [...document.querySelectorAll<HTMLElement>('#gw-event-end-list [role="option"]')].find(each => each.textContent === '10:15')?.click(); await settle();
      assert(ends.value === '10:15' && document.querySelector('#gw-event-end-list') === null, 'The end is chosen from the quarter hours');
      button('Review').click(); await settle();
      assert(text().includes('Review the new event') && text().includes('riley@example.com gets an invitation email'), 'Review says who is invited');
      assert(created.length === 0, 'Nothing is saved before Save');
      button('Save and invite').click(); await settle(); await settle();
      assert(created.at(0)?.title === 'Design review: onboarding flow' && created.at(0)?.attendees.join() === 'riley@example.com', 'Save creates the event');
      const [start, end] = [new Date(created.at(0)?.start ?? ''), new Date(created.at(0)?.end ?? '')];
      assert(start.getHours() === 9 && start.getMinutes() === 30 && end.getHours() === 10 && end.getMinutes() === 15, `Save keeps the chosen times: ${created.at(0)?.start}`);
      assert(document.querySelector('.gw-dialog') === null, 'The dialog closes once saved');
    },
    async 'asks about an email in a task, or an event in the Calendar’s composer, or says why it cannot'() {
      const asked: GoogleSubject[] = [];
      await mountGmail(undefined, { askAbout: subject => { asked.push(subject); } });
      rowButton('Release sync').click(); await settle(); await settle();
      button('Ask about this').click(); await settle();
      const [mail] = asked;
      assert(mail.kind === 'mail' && mail.id === 'm1' && mail.threadId === 't1' && mail.title === ROWS[0].subject && [ONE, TWO].includes(mail.profile), 'Ask names the email and its thread');
      await mountGmail(undefined, { askAbout: subject => { asked.push(subject); }, askBlocked: 'Add a workspace first' });
      rowButton('Release sync').click(); await settle(); await settle();
      const blocked = button('Ask about this');
      assert(blocked.getAttribute('aria-disabled') === 'true' && blocked.title === 'Add a workspace first', 'Without a workspace it says why on hover');
      blocked.click(); await settle();
      assert(asked.length === 1, 'A blocked Ask starts nothing');
      // On the Calendar, Ask names the event in the Assistant's composer under the right column.
      await mountCalendar(true);
      eventButton('Design review').click(); await settle(); await settle();
      button('Ask about this').click(); await settle(); await settle();
      const composer = document.querySelector<HTMLTextAreaElement>('textarea[aria-label="Ask the Assistant"]');
      const chip = document.querySelector('.cal-ask .ctx-chip');
      assert(composer?.value === '' && chip?.textContent?.startsWith('Design review') === true && document.activeElement === composer,
        `Ask names the event as a chip in the Assistant's composer: ${chip?.textContent} "${composer?.value}"`);
      button(`Leave out Design review`).click(); await settle();
      assert(document.querySelector('.cal-ask .ctx-chip') === null, '× leaves the event out');
    },
    async 'confirms before removing an account and removes only that one'() {
      await mount(ready([account(ONE, 'jamie@example.com'), account(TWO, 'jamie.lee@example.org')]));
      await choose('Remove…', 'More for jamie.lee@example.org');
      assert(text().includes('Remove jamie.lee@example.org?') && text().includes('This clears its sign-in on this Mac.'), 'Remove asks first');
      assert(calls.length === 0, 'Opening the question removes nothing');
      button('Yes, remove account').click(); await settle(); await settle();
      assert(calls.includes(`remove ${TWO}`) && accountRows().length === 1, 'Only that account goes');
      // Without the connector an account can still go, but not sign in again.
      await changed(current => { current.connector = { state: 'MISSING', step: 0, failure: null }; });
      button('More for jamie@example.com').click(); await settle();
      assert([...document.querySelectorAll<HTMLButtonElement>('[role^="menuitem"]')].map(each => `${each.textContent}${each.disabled || each.ariaDisabled === 'true' ? ' (off)' : ''}`).join() === 'Sign in again (off),Remove…',
        `What is left: ${[...document.querySelectorAll('[role^="menuitem"]')].map(each => each.outerHTML).join()}`);
    },
  };
  const results = await runScenarios(Object.entries(scenarios));
  root?.unmount();
  return results;
}
