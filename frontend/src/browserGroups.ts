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
import type { BrowserGroupType } from './types';

/**
 * What each kind of group is: which pages fit it, and whether its pages are live, which means they load at launch, never
 * sleep and keep their timers running while hidden, because Shifting reads them. A later type adds an entry here and its
 * settings tab; the group's layout stays the same.
 */
export const GROUP_TYPES: Record<BrowserGroupType, GroupKind> = {
  plain: { label: 'Plain', live: false, fits: () => true, inPage: () => false, firstPage: null },
  slack: { label: 'Slack', live: true, fits: slackAddress, inPage: url => hostOf(url) === 'app.slack.com', firstPage: 'https://app.slack.com/client' },
};

type GroupKind = {
  label: string;
  live: boolean;
  /** A page at this address is one the group reads. */
  fits: (url: string) => boolean;
  /** A link to this address stays in the page that opened it, as the app's own pages do. */
  inPage: (url: string) => boolean;
  /** Where a new group of this kind starts. */
  firstPage: string | null;
};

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
