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
import type { GoogleMessage } from '../contracts';
import { draftFor, fileSize, listTime, searchQuery, sentBody, senderSite } from './mailFormat';

const message: GoogleMessage = {
  id: 'm1', threadId: 't1', from: { name: 'Riley Park', email: 'riley@example.com' },
  to: [{ name: 'Jamie Lee', email: 'jamie@example.com' }, { name: '', email: 'sam@example.com' }],
  cc: [{ name: 'Alex', email: 'Alex@example.com' }, { name: '', email: 'jamie@example.com' }], replyTo: [],
  subject: 'Release sync', date: '2026-12-06T02:42:00Z', html: null, text: 'Two blockers.\nPin the tag.', quoted: '', attachments: [], starred: false,
};

it('adds the user\'s Gmail search to the picked filter', () => {
  expect(searchQuery('Inbox', '  from:riley newer_than:7d ')).toBe('in:inbox from:riley newer_than:7d');
  expect(searchQuery('Starred', '')).toBe('is:starred');
});

it('says today\'s time, Yesterday, then the date', () => {
  const now = new Date(2026, 11, 6, 15, 0);
  expect(listTime(new Date(2026, 11, 6, 10, 42).toISOString(), now)).toMatch(/10:42/);
  expect(listTime(new Date(2026, 11, 5, 9, 0).toISOString(), now)).toBe('Yesterday');
  expect(listTime(new Date(2026, 11, 2, 9, 0).toISOString(), now)).toBe('Dec 2');
  expect(listTime(new Date(2025, 11, 2, 9, 0).toISOString(), now)).toBe('Dec 2, 2025');
  expect(listTime(null, now)).toBe('');
});

it('addresses a reply to the sender and a reply all to everyone but me', () => {
  expect(draftFor('reply', message, 'jamie@example.com')).toMatchObject({ to: ['riley@example.com'], cc: [], subject: 'Re: Release sync' });
  expect(draftFor('replyAll', message, 'Jamie@Example.com')).toMatchObject({ to: ['riley@example.com', 'sam@example.com'], cc: ['alex@example.com'] });
  expect(draftFor('reply', { ...message, replyTo: [{ name: '', email: 'releases@example.com' }] }, 'jamie@example.com').to).toEqual(['releases@example.com']);
  expect(draftFor('forward', { ...message, subject: 'Fwd: Notes' }, 'jamie@example.com')).toMatchObject({ to: [], subject: 'Fwd: Notes' });
});

it('quotes the original under a reply and carries it under a forward', () => {
  const reply = sentBody({ ...draftFor('reply', message, 'jamie@example.com'), body: 'Thanks.' });
  expect(reply).toMatch(/^Thanks\.\n\nOn .+, Riley Park <riley@example.com> wrote:\n> Two blockers\.\n> Pin the tag\.$/);
  const forward = sentBody({ ...draftFor('forward', message, 'jamie@example.com'), body: 'FYI' });
  expect(forward).toContain('---------- Forwarded message ---------\nFrom: Riley Park <riley@example.com>');
  expect(forward).toContain('To: Jamie Lee <jamie@example.com>, sam@example.com\n\nTwo blockers.');
});

it('writes sizes as Gmail does', () => {
  expect(fileSize(512)).toBe('512 B');
  expect(fileSize(188_416)).toBe('184 KB');
  expect(fileSize(1_258_291)).toBe('1.2 MB');
});

it('names a sender\'s site unless the address is on a personal mail service', () => {
  expect(senderSite('alerts@Mail.Example.com')).toBe('mail.example.com');
  expect(senderSite('notices@library.example.sg')).toBe('library.example.sg');
  for (const email of ['riley@gmail.com', 'riley@hotmail.co.uk', 'riley@yahoo.com.sg', 'riley@outlook.com', 'riley@qq.com', 'riley@icloud.com']) {
    expect(senderSite(email)).toBeNull();
  }
  expect(senderSite('team@live.example.com')).toBe('live.example.com');
  for (const email of ['', 'no-at-sign', '@example.com', 'riley@localhost', 'riley@exa mple.com', 'riley@example.com/x']) {
    expect(senderSite(email)).toBeNull();
  }
});
