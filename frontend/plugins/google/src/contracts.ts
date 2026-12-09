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
export type GoogleAccountState = 'READY' | 'EXPIRED' | 'BLOCKED';
/** `profile` is Shifting's id for the account's sign-in on this Mac; `problem` is Google's words when it is expired or blocked. */
export type GoogleAccount = { profile: string; accountId: string; email: string; name: string; state: GoogleAccountState; problem: string | null };
export type GoogleConnectorState = 'MISSING' | 'INSTALLING' | 'READY' | 'FAILED';
/** `step` runs 1 to 3 while installing; `failure` is why the last install or repair failed, with the tool's own output. */
export type GoogleConnector = { state: GoogleConnectorState; step: number; failure: string | null };
/** A sign-in in progress, or how the last one ended. `profile` is the account signing in again, null for a new one. */
export type GoogleSignIn = { profile: string | null; state: 'CHECKING' | 'WAITING' | 'REFUSED' | 'FAILED'; message: string | null };
export type GoogleStatus = { connector: GoogleConnector; accounts: GoogleAccount[]; signIn: GoogleSignIn | null };

export type GoogleMailAddress = { name: string; email: string };
/** `date` is an ISO instant, or null when the mail's Date header could not be read. */
export type GoogleMailSummary = {
  id: string; threadId: string; from: GoogleMailAddress; subject: string; snippet: string; date: string | null;
  unread: boolean; starred: boolean; attachments: boolean;
};
export type GoogleMailPage = { mail: GoogleMailSummary[]; nextPageToken: string | null };
export type GoogleAttachment = { id: string; name: string; type: string; size: number };
/** `html` is the sender's own HTML, rendered only in a sandbox; `quoted` is the history the plain text cites, folded on screen. */
export type GoogleMessage = {
  id: string; threadId: string; from: GoogleMailAddress; to: GoogleMailAddress[]; cc: GoogleMailAddress[]; replyTo: GoogleMailAddress[];
  subject: string; date: string | null; html: string | null; text: string; quoted: string; attachments: GoogleAttachment[]; starred: boolean;
};
/** `inReplyTo` keeps a reply in its thread; `forwarding` carries that message's attachments along. */
export type GoogleOutgoingMail = { to: string[]; cc: string[]; subject: string; body: string; inReplyTo: string | null; forwarding: string | null };

export type GoogleReply = 'NEEDS_ACTION' | 'ACCEPTED' | 'TENTATIVE' | 'DECLINED';
/** `primary` is the account's own calendar. Google's calendar list carries no colours, so the app gives each one a Slate label colour. */
export type GoogleCalendar = { id: string; name: string; primary: boolean };
/** `start` and `end` are RFC 3339 times, or ISO dates for all-day events (end exclusive); `myReply` is null when the user is not a guest. */
export type GoogleEvent = { id: string; calendarId: string; title: string; start: string; end: string; allDay: boolean; myReply: GoogleReply | null; mine: boolean };
export type GoogleAttendee = { name: string; email: string; reply: GoogleReply; organizer: boolean; optional: boolean; self: boolean };
export type GoogleEventDetail = {
  event: GoogleEvent; place: string; video: string | null; organizer: GoogleMailAddress; attendees: GoogleAttendee[]; description: string; editable: boolean;
  link: string | null;
};
export type GoogleEventDraft = { calendarId: string; title: string; start: string; end: string; allDay: boolean; attendees: string[]; description: string; meet?: boolean };

export type GoogleBridge = {
  getGoogleStatus: () => Promise<GoogleStatus>;
  installGoogleConnector: () => Promise<GoogleStatus>;
  addGoogleAccount: () => Promise<GoogleStatus>;
  reconnectGoogleAccount: (profile: string) => Promise<GoogleStatus>;
  removeGoogleAccount: (profile: string) => Promise<GoogleStatus>;
  cancelGoogleSignIn: () => Promise<GoogleStatus>;
  dismissGoogleSignIn: () => Promise<GoogleStatus>;
  searchGoogleMail: (profile: string, query: string, pageToken: string) => Promise<GoogleMailPage>;
  /** The site's logo as a data URL from Google's favicon service, null when it has none. */
  getGoogleSenderLogo: (domain: string) => Promise<string | null>;
  /** Reads a message and marks it read, as opening it in Gmail does. */
  openGoogleMail: (profile: string, messageId: string) => Promise<GoogleMessage>;
  sendGoogleMail: (profile: string, mail: GoogleOutgoingMail) => Promise<void>;
  archiveGoogleMail: (profile: string, messageId: string) => Promise<void>;
  starGoogleMail: (profile: string, messageId: string, starred: boolean) => Promise<void>;
  markGoogleMailUnread: (profile: string, messageId: string) => Promise<void>;
  openGoogleAttachment: (profile: string, messageId: string, attachmentId: string) => Promise<void>;
  /** False when the user closes the save panel without saving. */
  saveGoogleAttachment: (profile: string, messageId: string, attachmentId: string) => Promise<boolean>;
  listGoogleCalendars: (profile: string) => Promise<GoogleCalendar[]>;
  listGoogleEvents: (profile: string, calendarId: string, from: string, to: string) => Promise<GoogleEvent[]>;
  readGoogleEvent: (profile: string, calendarId: string, eventId: string) => Promise<GoogleEventDetail>;
  /** Google emails the guests an invitation. */
  createGoogleEvent: (profile: string, draft: GoogleEventDraft) => Promise<void>;
  /** Google does not email the guests about the change. */
  updateGoogleEvent: (profile: string, eventId: string, draft: GoogleEventDraft) => Promise<void>;
  /** Google does not email the guests. */
  deleteGoogleEvent: (profile: string, calendarId: string, eventId: string) => Promise<void>;
  answerGoogleInvite: (profile: string, calendarId: string, eventId: string, reply: Exclude<GoogleReply, 'NEEDS_ACTION'>) => Promise<void>;
  /** The MCP server that runs as this account, which a task picks to use Google Workspace. */
  getGoogleAgentServer: (profile: string) => Promise<{ id: string }>;
};

/** Files a mail attachment may open in their own app straight away; anything else is saved first, where macOS checks it. */
export const OPENABLE_ATTACHMENT = /\.(pdf|png|jpe?g|gif|webp|heic|txt|csv|md|rtf|docx?|xlsx?|pptx?|key|pages|numbers|ics)$/i;

export const GOOGLE_CHANGED = 'shifting:google-changed';

/** The install step's words, as the connector card shows them. */
export const CONNECTOR_STEPS = ['Getting the connector', 'Installing packages', 'Checking the connector'];

function trustedLink(raw: string, hosts: string[]): string | null {
  try {
    const url = new URL(raw);
    return url.protocol === 'https:' && hosts.includes(url.hostname)
      && !url.username && !url.password && !url.port ? url.href : null;
  } catch { return null; }
}

export const googleLink = (raw: string) => trustedLink(raw, ['calendar.google.com', 'www.google.com']);
/** Mail bodies are untrusted, so a link taken from one opens only when it is GitHub's own. */
export const githubLink = (raw: string) => trustedLink(raw.replace(/^http:/i, 'https:'), ['github.com']);

export function localDate(): string {
  const date = new Date();
  return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`;
}

/** Use the same local clock as the 24-hour grid, including days with a daylight-saving change. */
export function eventHours(event: { start: string; end: string }, day: string): { start: number; end: number } {
  const dayStart = new Date(`${day}T00:00:00`);
  const dayEnd = new Date(dayStart); dayEnd.setDate(dayEnd.getDate() + 1);
  const startDate = new Date(event.start); const endDate = new Date(event.end);
  const hour = (date: Date) => date.getHours() + date.getMinutes() / 60 + date.getSeconds() / 3600;
  const start = startDate <= dayStart ? 0 : hour(startDate);
  // An event across the repeated hour still needs a visible row when its end clock precedes its start clock.
  return { start, end: Math.max(start, endDate >= dayEnd ? 24 : hour(endDate)) };
}

/** Side-by-side columns for the events of one day, so overlapping ones stay readable. */
export function dayLayout(events: { start: number; end: number }[]): { column: number; columns: number }[] {
  const layout = events.map(() => ({ column: 0, columns: 1 }));
  const order = events.map((_, index) => index).sort((a, b) => events[a].start - events[b].start || events[b].end - events[a].end);
  let group: number[] = [];
  let ends: number[] = [];
  const close = () => { for (const index of group) layout[index].columns = ends.length; group = []; ends = []; };
  for (const index of order) {
    if (group.length && ends.every(end => end <= events[index].start)) close();
    const free = ends.findIndex(end => end <= events[index].start);
    const column = free === -1 ? ends.length : free;
    ends[column] = events[index].end;
    layout[index].column = column;
    group.push(index);
  }
  close();
  return layout;
}
