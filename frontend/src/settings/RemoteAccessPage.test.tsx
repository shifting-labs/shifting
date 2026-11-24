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
import { renderToStaticMarkup } from 'react-dom/server';
import { expect, it } from 'vitest';
import type { CompanionView } from '../companion/contracts';
import { RemoteAccessContents } from './RemoteAccessPage';

const base: CompanionView = { enabled: false, availability: 'disabled', macName: null, invitation: null, pendingPhone: null,
  phones: [], localNetworkDenied: false, lastSyncedAt: null, contentBytes: null, message: null };
function render(value: Partial<CompanionView>) {
  return renderToStaticMarkup(<RemoteAccessContents value={{ ...base, ...value }} busy={false} name="Office Mac" setName={() => {}} copied={false} now={100}
    act={() => {}} copy={() => {}} />);
}

it('keeps unavailable and unpaired builds honest', () => {
  const html = render({ availability: 'unavailable' });
  expect(html).toContain('This build cannot connect to iCloud');
  expect(html).toContain('No iPhones paired');
  expect(html).not.toContain('Create code');
  expect(html).not.toContain('Approve iPhone');
});

it('requires separate explicit approval and hides expired invitations and claims', () => {
  const value: Partial<CompanionView> = { enabled: true, invitation: { invitationID: 'invite', issuedAt: 1, expiresAt: 101, code: '123456' },
    pendingPhone: { invitationID: 'invite', claimID: 'claim', name: 'My iPhone', fingerprint: '1234 abcd', expiresAt: 101 } };
  expect(render(value)).toContain('Approve My iPhone?');
  expect(render(value)).toContain('Approve the iPhone you are pairing to connect it to this Mac.');
  expect(render(value)).toContain('<details><summary>Connection details</summary>Phone key: 1234 abcd</details>');
  expect(render(value)).toContain('123456');
  if (!value.invitation || !value.pendingPhone) throw new Error('Missing fixture');
  const html = render({ ...value, invitation: { ...value.invitation, expiresAt: 99 }, pendingPhone: { ...value.pendingPhone, expiresAt: 99 } });
  expect(html).not.toContain('123456');
  expect(html).not.toContain('Approve iPhone');
});
