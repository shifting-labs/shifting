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
import type { BrowserGroupType, InAppBrowserTab } from './types';
import { host } from './webAddress';

/**
 * What each kind of group is: which pages fit it, and whether its pages are live, which means they load at launch, never
 * sleep and keep their timers running while hidden, because Shifting reads them. A later type adds an entry here and its
 * settings tab; the group's layout stays the same.
 */
/** Asks the app to show a group's page beside the app; its detail is the page's tab id. */
export const SHOW_GROUP_PAGE = 'shifting:show-group-page';

export const GROUP_TYPES: Record<BrowserGroupType, GroupKind> = {
  plain: { label: 'Plain', live: false, fits: () => true, inPage: () => false, signedIn: () => true, firstPage: null },
  slack: {
    label: 'Slack', live: true, fits: slackAddress, inPage: url => hostOf(url) === 'app.slack.com',
    // Slack's app lives under app.slack.com/client/<team>; any other Slack address is a sign-in step.
    signedIn: url => url.startsWith('https://app.slack.com/client/T'), firstPage: 'https://app.slack.com/client',
  },
};

type GroupKind = {
  label: string;
  live: boolean;
  /** A page at this address is one the group reads. */
  fits: (url: string) => boolean;
  /** A link to this address stays in the page that opened it, as the app's own pages do. */
  inPage: (url: string) => boolean;
  /** A page at this address is past signing in. */
  signedIn: (url: string) => boolean;
  /** Where a new group of this kind starts. */
  firstPage: string | null;
};

/** How a group's page stands for its tab: read live, loading, waiting for a sign-in, or not one the group reads. */
export type GroupPageState = 'live' | 'loading' | 'signed-out' | 'not-read';

export function groupPageState(type: BrowserGroupType, tab: Pick<InAppBrowserTab, 'url' | 'loading'>): GroupPageState | null {
  const kind = GROUP_TYPES[type];
  if (!kind.live) return null;
  if (!kind.fits(tab.url)) return 'not-read';
  if (tab.loading) return 'loading';
  return kind.signedIn(tab.url) ? 'live' : 'signed-out';
}

/** A group page's name: the one the user gave it, else, for Slack, the workspace its title names, else its title or site. */
export function groupPageName(type: BrowserGroupType, tab: Pick<InAppBrowserTab, 'name' | 'title' | 'url'>): string {
  if (tab.name) return tab.name;
  // Slack titles its pages "#release (Channel) - Acme - Slack", with "- 3 new items" before "Slack" while some are unread.
  const parts = type === 'slack' && GROUP_TYPES.slack.fits(tab.url) ? tab.title.split(' - ').filter(part => !/^\d+ new items?$/.test(part)) : [];
  if (parts.length >= 3 && parts[parts.length - 1] === 'Slack') return parts[parts.length - 2].trim();
  if (type === 'slack' && GROUP_TYPES.slack.fits(tab.url) && !GROUP_TYPES.slack.signedIn(tab.url)) return 'Sign in to Slack';
  return tab.title || host(tab.url) || 'New page';
}

export function isGroupType(value: unknown): value is BrowserGroupType {
  return typeof value === 'string' && Object.hasOwn(GROUP_TYPES, value);
}

/** Whether a page at this address is one its group can read; a page that doesn't fit is kept, but not read. */
export function fitsGroup(type: BrowserGroupType, url: string): boolean {
  return GROUP_TYPES[type].fits(url);
}

function slackAddress(url: string): boolean {
  const host = url.startsWith('https:') ? hostOf(url) : '';
  return host === 'slack.com' || host.endsWith('.slack.com');
}

function hostOf(url: string): string {
  try { return new URL(url).hostname; }
  catch { return ''; }
}
