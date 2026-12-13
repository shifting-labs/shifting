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
import { fitsGroup, GROUP_TYPES, groupPageName, isGroupType } from './browserGroups';

it('fits only Slack\'s own https addresses to a Slack group, and any page to a plain one', () => {
  for (const url of ['https://app.slack.com/client', 'https://acme.slack.com/', 'https://files.slack.com/files-pri/x', 'https://slack.com/signin']) {
    expect(fitsGroup('slack', url)).toBe(true);
  }
  for (const url of ['http://app.slack.com/', 'https://slack.com.example.com/', 'https://notslack.com/', 'https://example.com/slack.com', 'not a url']) {
    expect(fitsGroup('slack', url)).toBe(false);
  }
  expect(fitsGroup('plain', 'https://example.com/')).toBe(true);
});

it('keeps only Slack\'s app address in the page, and knows its kinds', () => {
  expect(GROUP_TYPES.slack.inPage('https://app.slack.com/client/T1')).toBe(true);
  expect(GROUP_TYPES.slack.inPage('https://files.slack.com/x')).toBe(false);
  expect(GROUP_TYPES.plain.inPage('https://example.com/')).toBe(false);
  expect([isGroupType('slack'), isGroupType('plain'), isGroupType('chat'), isGroupType('toString')]).toEqual([true, true, false, false]);
});

it('names a Slack page by its workspace, also while Slack counts unread items in its title', () => {
  const page = (title: string) => groupPageName('slack', { name: '', title, url: 'https://app.slack.com/client/T1/C1' });
  expect(page('new-channel (Channel) - Acme - Slack')).toBe('Acme');
  expect(page('new-channel (Channel) - Acme - 3 new items - Slack')).toBe('Acme');
  expect(page('Alex (DM) - Acme Labs - 1 new item - Slack')).toBe('Acme Labs');
});
