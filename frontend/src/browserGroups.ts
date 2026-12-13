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
import type { InAppBrowserTab, PageType } from './types';
import { host } from './webAddress';

/** Asks the app to show a group's page beside the app; its detail is the page's tab id. */
export const SHOW_GROUP_PAGE = 'shifting:show-group-page';
/** The most groups one can keep, and the most pages a group holds. */
export const GROUP_LIMIT = 5;
export const GROUP_PAGE_LIMIT = 8;

/**
 * What each type of page is: which addresses it fits, and whether it is live, which means it loads at launch, never
 * sleeps and keeps its timers running while hidden, because Shifting reads it. A later type adds an entry here.
 */
export const PAGE_TYPES: Record<PageType, PageKind> = {
  plain: { label: 'Plain', live: false, fits: () => true, inPage: () => false, signedIn: () => true },
  slack: {
    label: 'Slack', live: true, fits: slackAddress, inPage: url => hostOf(url) === 'app.slack.com',
    // Slack's app lives under app.slack.com/client/<team>; any other Slack address is a sign-in step.
    signedIn: url => url.startsWith('https://app.slack.com/client/T'),
  },
};

type PageKind = {
  label: string;
  live: boolean;
  /** A page at this address can be of this type. */
  fits: (url: string) => boolean;
  /** A link to this address stays in the page that opened it, as the app's own pages do. */
  inPage: (url: string) => boolean;
  /** A page at this address is past signing in. */
  signedIn: (url: string) => boolean;
};

/** How a page Shifting reads stands: read live, loading, waiting for a sign-in, or gone to an address it can't read. */
export type GroupPageState = 'live' | 'loading' | 'signed-out' | 'not-read';

export function groupPageState(tab: Pick<InAppBrowserTab, 'url' | 'loading' | 'type'>): GroupPageState | null {
  const kind = PAGE_TYPES[tab.type];
  if (!kind.live) return null;
  if (!kind.fits(tab.url)) return 'not-read';
  if (tab.loading) return 'loading';
  return kind.signedIn(tab.url) ? 'live' : 'signed-out';
}

/** A group page's name: the one the user gave it, else, for Slack, the workspace its title names, else its title or site. */
export function groupPageName(tab: Pick<InAppBrowserTab, 'name' | 'title' | 'url' | 'type'>): string {
  if (tab.name) return tab.name;
  const slack = tab.type === 'slack' && slackAddress(tab.url);
  // Slack titles its pages "#release (Channel) - Acme - Slack", with "- 3 new items" before "Slack" while some are unread.
  const parts = slack ? tab.title.split(' - ').filter(part => !/^\d+ new items?$/.test(part)) : [];
  if (parts.length >= 3 && parts[parts.length - 1] === 'Slack') return parts[parts.length - 2].trim();
  if (slack && !PAGE_TYPES.slack.signedIn(tab.url)) return 'Sign in to Slack';
  return tab.title || host(tab.url) || 'New page';
}

/** The workspace a Slack page shows, from its address: app.slack.com/client/<team>/… */
export function pageTeam(url: string): string | null {
  // An Enterprise Grid organization names its pages by the organization's id, E…, in place of a workspace's T….
  return /^https:\/\/app\.slack\.com\/client\/([TE][A-Z0-9]+)(?:[/?#]|$)/.exec(url)?.[1] ?? null;
}

/** How many new items Slack counts in a Slack page's title ("… - Acme - 3 new items - Slack"); 0 for any other page. */
export function unreadOf(tab: Pick<InAppBrowserTab, 'title' | 'url' | 'type'>): number {
  if (tab.type !== 'slack' || !slackAddress(tab.url)) return 0;
  return Number(/ - (\d+) new items? - Slack$/.exec(tab.title)?.[1] ?? 0);
}

export function isPageType(value: unknown): value is PageType {
  return typeof value === 'string' && Object.hasOwn(PAGE_TYPES, value);
}

/** Whether a page at this address can be of this type; a Slack page that browses elsewhere is kept, but not read. */
export function fitsType(type: PageType, url: string): boolean {
  return PAGE_TYPES[type].fits(url);
}

/** The type a page at this address starts as when added to a group: Slack for a Slack address, else plain. */
export function typeFor(url: string): PageType {
  return slackAddress(url) ? 'slack' : 'plain';
}

function slackAddress(url: string): boolean {
  const host = url.startsWith('https:') ? hostOf(url) : '';
  return host === 'slack.com' || host.endsWith('.slack.com');
}

function hostOf(url: string): string {
  try { return new URL(url).hostname; }
  catch { return ''; }
}
