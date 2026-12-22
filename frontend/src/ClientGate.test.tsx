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
import type { RemoteServerStatus } from '@shifting/remote/contracts';
import { clientStep } from './ClientGate';

const base = { host: 'shifting.example.com', email: 'jane@example.com', name: 'Work laptop' };
const connected = (devices: NonNullable<RemoteServerStatus['account']>['devices']): RemoteServerStatus =>
  ({ ...base, joining: null, state: 'connected', admin: false, account: { email: 'jane@example.com', admin: false, waiting: [], devices } });
const laptop = { deviceID: 'C1C1C1C1-0000-4000-8000-000000000001', name: 'Work laptop', kind: 'client' as const, joinedAt: 1, thisDevice: true, online: true };

it('shows a client where it stands in joining, step by step', () => {
  const step = (status: RemoteServerStatus | null) => { const { step: at, heading, sub } = clientStep(status); return `${at} ${heading} · ${sub}`; };
  expect(step(null)).toBe('0 Use your Cloud host from this computer · Join the server your Cloud host is on. Its pull requests, tasks and settings open '
    + 'here; nothing runs on this computer.');
  expect(step({ ...base, joining: 'ask', state: 'waiting', comparisons: [{ name: 'Studio Mac', digits: '482913', confirmed: false }] })).toMatch(/^1 Approve it on one of your devices · On a Mac or your iPhone/);
  // Still asking while the server is away; a code not yet used is still the first step.
  expect(step({ ...base, joining: 'ask', state: 'connecting' })).toMatch(/^1 /);
  expect(step({ ...base, joining: 'code', state: 'connecting' })).toMatch(/^0 /);
  expect(step({ ...base, joining: null, state: 'removed' })).toBe('0 Use your Cloud host from this computer · Someone removed this computer on one of '
    + 'your devices. Ask to join again, or use a new invite.');
  expect(step(connected([laptop]))).toMatch(/^2 Waiting for your Cloud host · Your account has no Cloud host yet\./);
  expect(step(connected([laptop, { ...laptop, deviceID: 'A3A3A3A3-0000-4000-8000-000000000001', name: 'Cloud host', kind: 'host', thisDevice: false, online: false }])))
    .toBe('2 Waiting for your Cloud host · Cloud host is offline. This window opens onto it by itself once it’s back.');
  expect(step({ ...base, joining: null, state: 'connecting' })).toMatch(/^2 Waiting for your Cloud host · Your server can’t be reached now\./);
});
