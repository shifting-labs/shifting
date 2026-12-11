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
import { companionID, companionName, parseIdentity, parseInvitation, parseState } from './contracts';

it('normalizes UUIDs without accepting arbitrary route or path strings', () => {
  expect(companionID('AAAAAAAA-AAAA-4AAA-8AAA-AAAAAAAAAAAA')).toBe('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa');
  expect(() => companionID('../private')).toThrow();
});

it('bounds UTF-8 device names and rejects invisible control characters', () => {
  expect(companionName('工作 Mac')).toBe('工作 Mac');
  for (const name of ['', ' Mac ', 'a\nMac', 'a\u007fMac', 'a\u200dMac', '工作'.repeat(21)]) expect(() => companionName(name)).toThrow();
});

it('forwards only the identity fields and limits invitations to five minutes', () => {
  const macID = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';
  expect(parseIdentity({ macID: macID.toUpperCase(), accountScope: 'a'.repeat(64), macName: 'Mac', macPublicKey: 'YQ==', extra: 'not forwarded' }))
    .toEqual({ macID, accountScope: 'a'.repeat(64), macName: 'Mac', macPublicKey: 'YQ==' });
  expect(() => parseInvitation({ invitationID: macID, issuedAt: 1, expiresAt: 300_002 })).toThrow();
});

it('accepts unpaired state but rejects enabled state without an identity or unbounded grants', () => {
  const empty = { version: 1, enabled: false, macID: null, accountScope: null, macName: null, macPublicKey: null,
    revision: 0, invitation: null, pendingClaim: null, grants: [], flow: null };
  expect(parseState(empty)).toEqual(empty);
  expect(parseState({ ...empty, flow: { server: true, chosenAt: 5 } }).flow).toEqual({ server: true, chosenAt: 5 });
  expect(() => parseState({ ...empty, flow: { server: true, chosenAt: 0 } })).toThrow();
  expect(() => parseState({ ...empty, enabled: true })).toThrow();
  expect(() => parseState({ ...empty, grants: Array(33).fill({}) })).toThrow();
});
