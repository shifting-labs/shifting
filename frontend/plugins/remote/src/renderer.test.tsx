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
import { expect, it, vi } from 'vitest';
import type { RemoteServerStatus } from './contracts';
import { createRemoteBridge } from './preload';
import { RemoteServerContents, RemoteServerSettings, type RemoteActions, type RemoteHost } from './renderer';
import { RemoteHostProvider } from './renderer/host';

const invoke = vi.fn();
const host: RemoteHost = {
  bridge: createRemoteBridge({ invoke }), macName: vi.fn(), openIPhoneAccess: vi.fn(), openExternal: vi.fn(), Dialog: () => null,
};
const act: RemoteActions = { join: vi.fn(), leave: vi.fn(), retry: vi.fn(), decide: vi.fn() };
const now = Date.UTC(2026, 11, 7, 12);
const base: RemoteServerStatus = { host: 'shifting.example.com', email: 'jane@example.com', name: 'Jane’s MacBook Pro', setup: false, state: 'paused' };

function page(status: RemoteServerStatus | null, retrying = false): string {
  return renderToStaticMarkup(<RemoteHostProvider host={host}>
    <RemoteServerContents status={status} now={now} macName="Jane’s MacBook Pro" busy={false} retrying={retrying} act={act} />
  </RemoteHostProvider>).replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ');
}

it('reads nothing until the page opens on the desktop', () => {
  expect(renderToStaticMarkup(<RemoteServerSettings host={host} />)).toContain('Remote server');
  expect(invoke).not.toHaveBeenCalled();
});

it('draws each state the helper reports', () => {
  expect(page(null)).toContain('Server address From whoever runs the server. If that’s you, paste the setup line it printed.');
  expect(page({ ...base, host: '10.0.4.20', fingerprint: '7F3A-91C2', state: 'wrongKey' }))
    .toContain('The server at 10.0.4.20 isn’t 7F3A-91C2. Check the address with your admin.');
  expect(page({ ...base, setup: true, state: 'refused', closeCode: 4403 })).toContain('That setup line or email isn’t this server’s.');
  expect(page({ ...base, state: 'connecting' })).toContain('shifting.example.com Connecting… Remove');
  expect(page({ ...base, state: 'connecting', nextTryAt: now + 7_400 })).toContain('Can’t reach it · trying again in 8 s Try now Remove');
  expect(page({ ...base, state: 'connecting' }, true)).toContain('Can’t reach it · trying now');
  expect(page({ ...base, state: 'waiting', requestCode: '482913', expiresAt: now + 86_400_000 }))
    .toContain('Waiting for the admin to approve Cancel request Your code The admin sees the same code with your request. 482 913');
  expect(page({ ...base, state: 'declined' })).toContain('The admin declined this request. Ask again Remove');
  expect(page({ ...base, state: 'expired' })).toContain('No answer within 24 hours. Ask again Remove');
  expect(page({ ...base, state: 'removed' })).toContain('The admin removed this Mac. Ask again Remove Your iPhones still reach this Mac through iCloud.');
  expect(page({ ...base, state: 'refused', closeCode: 4426 })).toContain('Update Shifting or the server so they match Remove');
  expect(page({ ...base, state: 'refused', closeCode: 4409 })).toContain('Another copy of Shifting on this Mac is using this server Remove');
  expect(page({ ...base, state: 'refused', closeCode: 4401 })).toContain('That server didn’t accept this Mac Remove');
  expect(page({ ...base, state: 'refused', closeCode: 4429 })).toContain('Too many requests from here. Ask again in an hour. Ask again Remove');
  expect(page(base)).toContain('Paused while iPhone access is off Open iPhone access Remove');
  expect(page({ ...base, state: 'connected', admin: false })).toContain('shifting.example.com Connected Remove');
  expect(page({ ...base, state: 'connected', admin: false })).not.toContain('Requests');
});

it('shows the admin the requests and members, with the address to share', () => {
  const admin = page({ ...base, host: '10.0.4.20', fingerprint: '7F3A-91C2', email: 'admin@example.com', name: 'Studio Mac', state: 'connected', admin: true, roster: {
    requests: [{ macID: 'mac-2', name: 'Jane’s MacBook Pro', email: 'jane@example.com', code: '482913', askedAt: now - 120_000, expiresAt: now + 86_000_000 }],
    members: [
      { macID: 'mac-3', name: 'Sam’s Mac mini', email: 'sam@example.com', joinedAt: Date.UTC(2026, 11, 4, 12), admin: false },
      { macID: 'mac-1', name: 'Studio Mac', email: 'admin@example.com', joinedAt: Date.UTC(2026, 11, 1, 12), admin: true },
    ],
  } });
  expect(admin).toContain('10.0.4.20 · 7F3A-91C2 Connected · you’re the admin Remove');
  expect(admin).toContain('Requests Jane’s MacBook Pro jane@example.com · code 482 913 · 2 min ago Decline Approve');
  expect(admin).toContain('Members Studio Mac admin@example.com · this Mac · admin Sam’s Mac mini sam@example.com · joined Dec 4 Remove');
  expect(admin).toContain('Share the address so people can ask: 10.0.4.20 · 7F3A-91C2. Only you let them in. Copy address');
  expect(page({ ...base, state: 'connected', admin: true, roster: { requests: [], members: [] } })).toContain('No requests waiting.');
});
