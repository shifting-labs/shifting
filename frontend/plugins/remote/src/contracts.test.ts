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
import { addressText, parseAddress, parseSignIn, webAddress } from './contracts';

it('reads an address as admins share it and the setup line a new server prints', () => {
  expect(parseAddress('  Shifting.Example.com ')).toEqual({ host: 'shifting.example.com' });
  expect(parseAddress('10.0.4.20 · 7f3a-91c2')).toEqual({ host: '10.0.4.20', fingerprint: '7F3A-91C2' });
  expect(parseAddress('10.0.4.20 7F3A-91C2')).toEqual({ host: '10.0.4.20', fingerprint: '7F3A-91C2' });
  expect(parseAddress('shifting.example.com/abcd-efgh-jklm-npqr')).toEqual({ host: 'shifting.example.com', code: 'ABCD-EFGH-JKLM-NPQR' });
  expect(parseAddress('10.0.4.20:8443 · 7F3A-91C2/ABCD-EFGH-JKLM-NPQR'))
    .toEqual({ host: '10.0.4.20:8443', fingerprint: '7F3A-91C2', code: 'ABCD-EFGH-JKLM-NPQR' });
  // This Mac's own server needs no fingerprint.
  expect(parseAddress('localhost:8080')).toEqual({ host: 'localhost:8080' });
  expect(parseAddress('127.0.0.1:8080')).toEqual({ host: '127.0.0.1:8080' });
  for (const unreadable of ['', 'shifting example', '10.0.4.20', 'https://shifting.example.com', 'shifting.example.com/ABCD-EFGH-JKLM-NPQ1',
    'shifting.example.com/ABCD', 'shifting.example.com/', 'shifting.example.com · 7F3A', 'a_b.example.com', '10.0.4.20/ABCD-EFGH-JKLM-NPQR']) {
    expect(parseAddress(unreadable), unreadable).toBeNull();
  }
  expect(addressText({ host: '10.0.4.20', fingerprint: '7F3A-91C2' })).toBe('10.0.4.20 · 7F3A-91C2');
  expect(addressText({ host: 'shifting.example.com' })).toBe('shifting.example.com');
});

it('reads an invite link the way it reads a setup line', () => {
  expect(parseAddress(' shifting://join?server=shifting.example.com&invite=k7qf-2m9d-xw4h-pt6r '))
    .toEqual({ host: 'shifting.example.com', code: 'K7QF-2M9D-XW4H-PT6R' });
  expect(parseAddress('shifting://join?server=10.0.4.20%3A8443&key=7f3a-91c2&invite=K7QF-2M9D-XW4H-PT6R'))
    .toEqual({ host: '10.0.4.20:8443', fingerprint: '7F3A-91C2', code: 'K7QF-2M9D-XW4H-PT6R' });
  expect(parseAddress('SHIFTING://join?invite=K7QF-2M9D-XW4H-PT6R&server=Shifting.Example.com'))
    .toEqual({ host: 'shifting.example.com', code: 'K7QF-2M9D-XW4H-PT6R' });
  for (const unreadable of ['shifting://join?invite=K7QF-2M9D-XW4H-PT6R', 'shifting://join?server=10.0.4.20&invite=K7QF-2M9D-XW4H-PT6R',
    'shifting://join?server=shifting.example.com&invite=K7QF', 'shifting://join?server=shifting.example.com&key=7F3A&invite=K7QF-2M9D-XW4H-PT6R',
    'shifting://join?server=a%20b&invite=K7QF-2M9D-XW4H-PT6R', 'shifting://pair?server=shifting.example.com&invite=K7QF-2M9D-XW4H-PT6R']) {
    expect(parseAddress(unreadable), unreadable).toBeNull();
  }
  // A link without an invite names only its server, which joining with a code turns away.
  expect(parseAddress('shifting://join?server=shifting.example.com')).toEqual({ host: 'shifting.example.com' });
});

it('reads where to sign in from a link, or from an invite code’s page pasted here', () => {
  expect(parseSignIn(' shifting://sign-in?server=Shifting.Example.com ')).toEqual({ host: 'shifting.example.com' });
  expect(parseSignIn('shifting://sign-in?server=localhost%3A8080')).toEqual({ host: 'localhost:8080' });
  expect(parseSignIn('https://shifting.example.com/invite/k7pm-4xq2-vrtn-9hbe')).toEqual({ host: 'shifting.example.com', code: 'K7PM-4XQ2-VRTN-9HBE' });
  for (const unreadable of ['', 'shifting://sign-in', 'shifting://sign-in?server=', 'shifting://sign-in?server=a%20b', 'shifting://sign-in?server=shifting.example.com/ABCD-EFGH-JKLM-NPQR',
    'shifting://join?server=shifting.example.com&invite=K7PM-4XQ2-VRTN-9HBE', 'https://shifting.example.com/invite/K7PM', 'https://shifting.example.com/',
    'https://jane@shifting.example.com/invite/K7PM-4XQ2-VRTN-9HBE', 'shifting.example.com']) {
    expect(parseSignIn(unreadable), unreadable).toBeNull();
  }
  expect([webAddress('shifting.example.com'), webAddress('localhost:8080')]).toEqual(['https://shifting.example.com', 'http://localhost:8080']);
});
