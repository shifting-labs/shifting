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
import { GOOGLE_CHANGED, type GoogleAccount, type GoogleMailPage, type GoogleMailSummary, type GoogleMessage, type GoogleOutgoingMail, type GoogleStatus }
  from '@shifting/google/contracts';
import { GmailScreen, GoogleSettings } from '../google';
import type { Bridge } from '../../types';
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
  row('m7', 't7', person('', 'CI for owner/repo'), '[owner/repo] Run failed: build on main (a1b2c3d)', -2),
];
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

async function mountGmail(page: GoogleMailPage | null = { mail: ROWS, nextPageToken: 'next' }) {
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
    openGoogleMail: async (_profile, id) => structuredClone(id === 'm1' ? HTML_MAIL : PLAIN_MAIL),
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
  root.render(<GmailScreen />);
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
      assert(document.querySelectorAll('.gw-row img').length === 0 && document.querySelectorAll('.gw-row .gw-person').length === ROWS.length, 'People are never letters');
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
    },
    async 'reviews a reply all and keeps it when Google refuses to send'() {
      await mountGmail();
      rowButton('Quarterly planning: one shared').click(); await settle(); await settle();
      assert(text().includes('3 earlier messages') === false && text().includes('earlier messages'), 'An old thread folds its middle');
      assert(!text().includes('Can we keep paging rules'), 'Quoted history starts folded');
      button('Show quoted text').click(); await settle();
      assert(text().includes('Can we keep paging rules'), 'It opens in place');
      button('Reply all').click(); await settle();
      const chips = [...document.querySelectorAll('.gw-chip')].map(item => item.textContent);
      assert(chips.includes('alexandra@example.com') && chips.includes('riley@example.com') && !chips.some(item => item?.includes('jamie@example.com')),
        'Reply all adds everyone but me');
      assert(button('Review').disabled, 'An empty reply cannot be reviewed');
      changeInput(element<HTMLTextAreaElement>('textarea[aria-label="Message"]'), 'Thanks, I’ll take the upgrade test.'); await settle();
      button('Review').click(); await settle();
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
