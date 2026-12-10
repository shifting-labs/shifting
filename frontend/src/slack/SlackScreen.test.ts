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
import { describe, expect, it } from 'vitest';
import type { SlackCardDto } from '../types';
import { inboxGroups, plainLine } from './SlackScreen';

const card = (key: string, kind: SlackCardDto['kind'], sentAt: string, text = 'can you check?', author = 'Priya Shah'): SlackCardDto => ({
  key, serverId: 'slack-1', channelId: kind === 'DM' ? 'D0PRIYA' : 'C0REL', channelName: kind === 'DM' ? 'DM' : '#release', threadTs: '1796720000.000100', kind,
  yours: kind === 'THREAD', group: kind === 'GROUP' ? '@platform-team' : null, handoff: null,
  posts: [{ ts: '1796720000.000100', authorId: 'U0PRIYA', authorName: author, text, permalink: 'https://example.slack.com/p', sentAt }],
});

describe('inboxGroups', () => {
  it('puts group mentions with mentions, then threads, then DMs, newest first', () => {
    const groups = inboxGroups([
      card('dm', 'DM', '2026-12-10T08:00:00Z'),
      card('old', 'MENTION', '2026-12-10T07:00:00Z'),
      card('group', 'GROUP', '2026-12-10T09:00:00Z'),
      card('thread', 'THREAD', '2026-12-10T06:00:00Z'),
    ], '');
    expect(groups.map(group => [group.name, group.cards.map(each => each.key)])).toEqual([
      ['Mentions', ['group', 'old']], ['Threads', ['thread']], ['DMs', ['dm']],
    ]);
  });

  it('keeps the cards whose words, people or place hold every filter word, and drops empty sections', () => {
    const cards = [card('a', 'MENTION', '2026-12-10T07:00:00Z', 'the S3 retry hangs'), card('b', 'DM', '2026-12-10T08:00:00Z', 'lunch?', 'Alex Kim')];
    expect(inboxGroups(cards, 'retry s3').map(group => group.cards.map(each => each.key))).toEqual([['a']]);
    expect(inboxGroups(cards, 'alex').map(group => group.name)).toEqual(['DMs']);
    expect(inboxGroups(cards, 'nothing here')).toEqual([]);
  });
});

describe('plainLine', () => {
  it('reads mentions, channels and links as words on one line', () => {
    expect(plainLine('<@U0SAM|sam> see <#C0REL|release> and <https://example.com|the doc>:\n`4.12` is cut')).toBe('@sam see #release and the doc: 4.12 is cut');
  });
});
