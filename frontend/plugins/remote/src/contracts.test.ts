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
import { addressText, parseAddress } from './contracts';

it('reads an address as admins share it and the setup line a new server prints', () => {
  expect(parseAddress('  Shifting.Example.com ')).toEqual({ host: 'shifting.example.com' });
  expect(parseAddress('10.0.4.20 · 7f3a-91c2')).toEqual({ host: '10.0.4.20', fingerprint: '7F3A-91C2' });
  expect(parseAddress('10.0.4.20 7F3A-91C2')).toEqual({ host: '10.0.4.20', fingerprint: '7F3A-91C2' });
  expect(parseAddress('shifting.example.com/abcd-efgh-jkmn-pqrs')).toEqual({ host: 'shifting.example.com', setupCode: 'ABCD-EFGH-JKMN-PQRS' });
  expect(parseAddress('10.0.4.20:8443 · 7F3A-91C2/ABCD-EFGH-JKMN-PQRS'))
    .toEqual({ host: '10.0.4.20:8443', fingerprint: '7F3A-91C2', setupCode: 'ABCD-EFGH-JKMN-PQRS' });
  // This Mac's own server needs no fingerprint.
  expect(parseAddress('localhost:8080')).toEqual({ host: 'localhost:8080' });
  expect(parseAddress('127.0.0.1:8080')).toEqual({ host: '127.0.0.1:8080' });
  for (const unreadable of ['', 'shifting example', '10.0.4.20', 'https://shifting.example.com', 'shifting.example.com/ABCD-EFGH-JKLM-NPQ1',
    'shifting.example.com · 7F3A', 'a_b.example.com']) {
    expect(parseAddress(unreadable), unreadable).toBeNull();
  }
  expect(addressText({ host: '10.0.4.20', fingerprint: '7F3A-91C2' })).toBe('10.0.4.20 · 7F3A-91C2');
  expect(addressText({ host: 'shifting.example.com' })).toBe('shifting.example.com');
});
