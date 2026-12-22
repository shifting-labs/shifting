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
import { assert, changeInput, element, settle, runScenarios, until } from '../../fixtures/harness';
import '../../css/base.css';
import '../../css/settings-window.css';

let root: Root | null = null;
let status: GoogleStatus;
let calls: string[];
const ONE = '00000000-0000-0000-0000-000000000001';
const TWO = '00000000-0000-0000-0000-000000000002';
const account = (profile: string, email: string, state: GoogleAccount['state'] = 'READY', problem: string | null = null): GoogleAccount =>
  ({ profile, accountId: `people/${profile.slice(-1)}`, email, name: 'Jamie Lee', state, problem });
const ready = (accounts: GoogleAccount[] = []): GoogleStatus => ({ connector: { state: 'READY', step: 0, failure: null }, accounts, signIn: null });

async function mount(initial: GoogleStatus) {
  root?.unmount();
  document.body.innerHTML = '<div id="root" style="height:100vh;overflow:auto;padding:40px 32px"></div>';
  status = structuredClone(initial);
  calls = [];
  const answer = () => structuredClone(status);
  const bridge: Partial<Bridge> = {
    getGoogleStatus: async () => answer(),
    installGoogleConnector: async () => { calls.push('install'); status.connector = { state: 'INSTALLING', step: 1, failure: null }; return answer(); },
    addGoogleAccount: async () => { calls.push('add'); status.signIn = { profile: null, state: 'WAITING', message: null }; return answer(); },
    reconnectGoogleAccount: async profile => { calls.push(`reconnect ${profile}`); status.signIn = { profile, state: 'WAITING', message: null }; return answer(); },
    removeGoogleAccount: async profile => { calls.push(`remove ${profile}`); status.accounts = status.accounts.filter(item => item.profile !== profile); return answer(); },
    cancelGoogleSignIn: async () => { calls.push('cancel'); status.signIn = null; return answer(); },
    dismissGoogleSignIn: async () => { calls.push('dismiss'); status.signIn = null; return answer(); },
  };
  window.bridge = bridge as Bridge;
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
  row('m4', 't3', SAM, 'Re: Quarterly planning', -3), row('m5', 't3', RILEY, 'Re: Quarterly planning', -4), row('m6', 't3', SAM, 'Quarterly planning', -5),
  row('m7', 't7', person('', 'builds@ci.example.net'), '[owner/repo] Run failed: build on main (a1b2c3d)', -2),
];
const LOGO = 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII=';
const HTML_MAIL: GoogleMessage = {
  id: 'm1', threadId: 't1', from: RILEY, to: [person('Jamie Lee', 'jamie@example.com'), SAM], cc: [], replyTo: [], subject: ROWS[0].subject, date: ROWS[0].date,
  html: '<p onclick="window.parent.hacked = true">Notes from today.</p><img src="https://example.test/tracker.png"><script>window.parent.hacked = true</script>'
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

async function mountGmail(page: GoogleMailPage | null = { mail: ROWS, nextPageToken: 'next' }, ask: { askAbout?: AskAboutGoogle; askBlocked?: string } = {}) {
  root?.unmount();
  document.body.innerHTML = '<div id="root" style="height:100vh"></div>';
  status = ready([account(ONE, 'jamie@example.com'), account(TWO, 'jamie.lee@example.org')]);
  calls = []; searches = []; sent = []; sendFailure = null;
  const bridge: Partial<Bridge> = {
    getGoogleStatus: async () => structuredClone(status),
    searchGoogleMail: async (profile, query, token) => {
      searches.push(`${profile.slice(-1)} ${query} ${token}`);
      if (page === null) return new Promise<GoogleMailPage>(() => undefined);
      return structuredClone(query.includes('from:') ? { mail: [], nextPageToken: null } : page);
    },
    getGoogleSenderLogo: async site => site === 'ci.example.net' ? LOGO : null,
    openGoogleMail: async (_profile, id) => { calls.push(`read ${id}`); return structuredClone(id === 'm1' ? HTML_MAIL : { ...PLAIN_MAIL, id }); },
    starGoogleMail: async (_profile, id, starred) => { calls.push(`star ${id} ${starred}`); },
    archiveGoogleMail: async (_profile, id) => { calls.push(`archive ${id}`); },
    markGoogleMailUnread: async (_profile, id) => { calls.push(`unread ${id}`); },
    sendGoogleMail: async (_profile, mail) => { if (sendFailure) throw new Error(sendFailure); sent.push(mail); },
    openGoogleAttachment: async (_profile, _id, attachment) => { calls.push(`open ${attachment}`); },
    saveGoogleAttachment: async (_profile, _id, attachment) => { calls.push(`save ${attachment}`); return true; },
    openExternal: async url => { calls.push(`external ${url}`); },
  };
  window.bridge = bridge as Bridge;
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
  calls = []; created = [];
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
    readGoogleEvent: async (_profile, _calendarId, eventId) => structuredClone(DETAILS[eventId]),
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
      assert(button('Add account').disabled, 'No account can be added before the connector');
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
      assert(text().includes('No account. Add one to see Gmail and Calendar here.'), 'No account says what to do first');
      button('Add account').click(); await settle(); await settle();
      assert(calls.includes('add') && text().includes('Waiting for Google in your browser'), 'Add account waits on the browser');
      assert(button('Add account').disabled, 'A second sign-in cannot start');
      button('Cancel').click(); await settle(); await settle();
      assert(calls.includes('cancel') && !text().includes('Waiting for Google'), 'Cancel ends the wait');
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
      const rows = [...document.querySelectorAll<HTMLElement>('.gw-account')];
      assert(rows.length === 2 && rows[1].textContent?.includes('Expired'), 'The expired account is marked');
      assert(!rows[0].textContent?.includes('Expired'), 'Only that account is marked');
      assert(document.querySelectorAll('img').length === 0, 'No letter or stand-in picture is drawn for a person');
      assert(text().includes('Agents can use Gmail, Calendar, Docs, Drive, Sheets, Slides and Chat through these accounts')
        && [...document.querySelectorAll('a')].some(link => link.textContent === 'MCP servers' && link.getAttribute('href')?.endsWith('/mcp')), 'Settings says what agents can use');
      button('Reconnect', rows[1]).click(); await settle(); await settle();
      assert(calls.includes(`reconnect ${TWO}`), 'Reconnect names its account');
      const waiting = document.querySelectorAll<HTMLElement>('.gw-account')[1];
      assert(waiting.textContent?.includes('Waiting for Google in your browser'), 'The account row waits on the browser');
    },
    async 'loads Gmail quietly and opens an HTML mail with nothing that runs or loads'() {
      await mountGmail(null);
      assert(document.querySelectorAll('.gw-row-skel').length === 7, 'First load shows the rows it will fill');
      await mountGmail();
      assert(document.querySelectorAll('.gw-row').length === ROWS.length && text().includes('No message open'), 'The page lists mail with nothing open');
      assert(document.documentElement.scrollWidth <= document.documentElement.clientWidth, 'Long names and subjects never scroll sideways');
      assert(document.querySelector('.gw-row .is-unread')?.textContent === 'Sam Ortiz', 'Unread mail is marked');
      await until(() => document.querySelector('.gw-row .gw-person img') !== null, "A company sender shows its site's logo");
      const logos = [...document.querySelectorAll('.gw-row')].map(item => item.querySelector('.gw-person img')?.getAttribute('src') ?? null);
      assert(logos.filter(Boolean).length === 1 && logos.at(-1) === LOGO, 'Only the sender whose site has a logo shows one');
      assert(document.querySelectorAll('.gw-row .gw-person').length === ROWS.length && !/^[A-Z]$/.test(element('.gw-row .gw-person').textContent ?? ''),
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
      assert(text().includes('2 attachments') && text().includes('184 KB'), 'Attachments show name and size');
      button('Open release-notes-2026-12-thursday-final.pdf').click(); await settle();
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
      sendFailure = null;
      button('Try again').click(); await settle(); await settle();
      assert(sent.at(0)?.inReplyTo === 'm3' && sent.at(0)?.body.includes('> I folded everyone') === true, 'The reply goes into its thread with the quote');
      assert(text().includes('Just now'), 'The sent reply shows in the thread');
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
    async 'draws a busy week with overlaps, a week-long all-day event and an invite'() {
      await mountCalendar();
      assert(document.querySelectorAll('.cal-week__day').length === 7 && document.querySelector('.cal-week__day .cal-muted')?.textContent === 'Mon', 'The week runs Monday to Sunday');
      const week = eventButton('Release week');
      assert(week.style.gridColumn === '1 / 6', `An all-day event spans its days: ${week.style.gridColumn}`);
      const overlap = ['Release go/no-go', 'Release sync', 'Customer call'].map(title => eventButton(title).style.width);
      assert(overlap.every(width => width.includes('33.3')), `Three overlapping events sit side by side: ${overlap.join(', ')}`);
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
      assert(calls.length === 0, 'Nothing is sent before Send reply');
      button('Send reply').click(); await settle(); await settle();
      assert(calls.includes('answer review ACCEPTED'), 'Send reply answers the invite');
    },
    async 'deletes my own event after review and tells whether guests hear of it'() {
      await mountCalendar();
      eventButton('Release go/no-go').click(); await settle(); await settle();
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
      assert(shown() === '09:30', `A whole time is taken as HH:MM: ${shown()}`);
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
      assert(asked.at(0)?.kind === 'mail' && asked.at(0)?.id === 'm1' && asked.at(0)?.title === ROWS[0].subject && [ONE, TWO].includes(asked.at(0)?.profile ?? ''), 'Ask names the email');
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
      button('Remove', document.querySelectorAll<HTMLElement>('.gw-account')[1]).click(); await settle();
      assert(text().includes('Remove jamie.lee@example.org?') && text().includes('This clears its sign-in on this Mac.'), 'Remove asks first');
      assert(calls.length === 0, 'Opening the question removes nothing');
      button('Yes, remove account').click(); await settle(); await settle();
      assert(calls.includes(`remove ${TWO}`) && document.querySelectorAll('.gw-account').length === 1, 'Only that account goes');
    },
  };
  const results = await runScenarios(Object.entries(scenarios));
  root?.unmount();
  return results;
}
