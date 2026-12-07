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
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { afterEach, beforeEach, expect, it } from 'vitest';
import { BrowserPermissions, originOf } from './browserPermissions';

let file: string;
beforeEach(() => { file = path.join(fs.mkdtempSync(path.join(os.tmpdir(), 'shifting-permissions-')), 'permissions.json'); });
afterEach(() => { fs.rmSync(path.dirname(file), { recursive: true, force: true }); });

it('keeps each site\'s answers by origin, and forgets an answer set back to Ask', () => {
  const permissions = new BrowserPermissions(() => file);
  expect(permissions.get('https://chat.example.com')).toEqual({ notifications: 'ask', geolocation: 'ask' });
  permissions.set('https://chat.example.com/team', 'notifications', 'allow');
  permissions.set('https://maps.example.com', 'geolocation', 'block');
  expect(new BrowserPermissions(() => file).list()).toEqual([
    { origin: 'https://chat.example.com', notifications: 'allow', geolocation: 'ask', zoom: null },
    { origin: 'https://maps.example.com', notifications: 'ask', geolocation: 'block', zoom: null },
  ]);
  expect(fs.statSync(file).mode & 0o777).toBe(0o600);
  permissions.set('https://maps.example.com', 'geolocation', 'ask');
  permissions.reset('https://chat.example.com');
  expect(permissions.list()).toEqual([]);
  expect(() => permissions.set('file:///etc', 'notifications', 'allow')).toThrow('Invalid site permission.');
  expect(() => permissions.set('https://a.example', 'media', 'allow')).toThrow('Invalid site permission.');
  expect([originOf('https://a.example:8443/x'), originOf('javascript:alert(1)'), originOf(null)]).toEqual(['https://a.example:8443', null, null]);
});

it('skips damaged answers in the file', () => {
  fs.writeFileSync(file, JSON.stringify({ 'https://a.example': { notifications: 'allow', media: 'allow', geolocation: 'maybe' }, 'not a site': { notifications: 'allow' } }));
  expect(new BrowserPermissions(() => file).list()).toEqual([{ origin: 'https://a.example', notifications: 'allow', geolocation: 'ask', zoom: null }]);
});
