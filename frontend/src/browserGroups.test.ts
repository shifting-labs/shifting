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
import { expect, it } from 'vitest';
import { fitsType, groupPageName, groupPageState, isPageType, PAGE_TYPES, pageTeam, typeFor, unreadOf } from './browserGroups';

it('fits only Slack\'s own https addresses to a Slack page, and any address to a plain one', () => {
  for (const url of ['https://app.slack.com/client', 'https://acme.slack.com/', 'https://files.slack.com/files-pri/x', 'https://slack.com/signin']) {
    expect(fitsType('slack', url)).toBe(true);
    expect(typeFor(url)).toBe('slack');
  }
  for (const url of ['http://app.slack.com/', 'https://slack.com.example.com/', 'https://notslack.com/', 'https://example.com/slack.com', 'not a url']) {
    expect(fitsType('slack', url)).toBe(false);
    expect(typeFor(url)).toBe('plain');
  }
  expect(fitsType('plain', 'https://example.com/')).toBe(true);
});

it('keeps only Slack\'s app address in the page, and knows its types', () => {
  expect(PAGE_TYPES.slack.inPage('https://app.slack.com/client/T1')).toBe(true);
  expect(PAGE_TYPES.slack.inPage('https://files.slack.com/x')).toBe(false);
  expect(PAGE_TYPES.plain.inPage('https://example.com/')).toBe(false);
  expect([isPageType('slack'), isPageType('plain'), isPageType('chat'), isPageType('toString')]).toEqual([true, true, false, false]);
});

it('says how a Slack page stands, and nothing for a plain one', () => {
  const state = (url: string, type: 'plain' | 'slack' = 'slack', loading = false) => groupPageState({ url, type, loading });
  expect(state('https://app.slack.com/client/T1/C1')).toBe('live');
  expect(state('https://app.slack.com/client/T1/C1', 'slack', true)).toBe('loading');
  expect(state('https://slack.com/signin')).toBe('signed-out');
  expect(state('https://example.com/')).toBe('not-read');
  expect(state('https://app.slack.com/client/T1/C1', 'plain')).toBeNull();
});

it('names a Slack page by its workspace, also while Slack counts unread items in its title', () => {
  const page = (title: string, type: 'plain' | 'slack' = 'slack') => groupPageName({ name: '', title, url: 'https://app.slack.com/client/T1/C1', type });
  expect(page('new-channel (Channel) - Acme - Slack')).toBe('Acme');
  expect(page('new-channel (Channel) - Acme - 3 new items - Slack')).toBe('Acme');
  expect(page('Alex (DM) - Acme Labs - 1 new item - Slack')).toBe('Acme Labs');
  expect(page('new-channel (Channel) - Acme - Slack', 'plain')).toBe('new-channel (Channel) - Acme - Slack');
});

it('knows a Slack page\'s workspace by its address', () => {
  expect([pageTeam('https://app.slack.com/client/T1/C1'), pageTeam('https://app.slack.com/client/E07ORG/C1'), pageTeam('https://app.slack.com/client'),
    pageTeam('https://slack.com/signin'), pageTeam('https://app.slack.com/client/T1x')]).toEqual(['T1', 'E07ORG', null, null, null]);
});

it('reads Slack\'s own count of new items from a Slack page\'s title, and none from any other page', () => {
  const tab = (title: string, type: 'plain' | 'slack' = 'slack', url = 'https://app.slack.com/client/T1/C1') => unreadOf({ title, type, url });
  expect(tab('#release (Channel) - Acme - 3 new items - Slack')).toBe(3);
  expect(tab('Alex (DM) - Acme Labs - 1 new item - Slack')).toBe(1);
  expect(tab('#release (Channel) - Acme - Slack')).toBe(0);
  expect(tab('#release (Channel) - Acme - 3 new items - Slack', 'plain')).toBe(0);
  expect(tab('Docs - 3 new items - Slack', 'slack', 'https://example.com/')).toBe(0);
});
