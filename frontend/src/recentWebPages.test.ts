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
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { RecentWebPages } from './recentWebPages';
import { signInAddress, withoutSecrets } from './webPageRules';

let directory: string;
let file: string;
const recent = () => new RecentWebPages(() => file);
const page = (url: string, title = url, spaceId = 'default') => ({ url, title, favicon: null, spaceId });
beforeEach(() => {
  directory = fs.mkdtempSync(path.join(os.tmpdir(), 'shifting-recent-pages-'));
  file = path.join(directory, 'browser-recent.json');
  vi.useFakeTimers({ now: new Date('2026-01-10T09:00:00Z'), toFake: ['Date'] });
});
afterEach(() => { vi.useRealTimers(); vi.restoreAllMocks(); fs.rmSync(directory, { recursive: true, force: true }); });

it('keeps pages newest first for 30 days, across restarts, in a private file', () => {
  const pages = recent();
  pages.add(page('https://example.com/old'));
  vi.setSystemTime(new Date('2026-02-08T09:00:00Z'));
  pages.add(page('https://example.com/new'));
  expect(fs.statSync(file).mode & 0o777).toBe(0o600);
  expect(recent().list().map(saved => saved.url)).toEqual(['https://example.com/new', 'https://example.com/old']);
  vi.setSystemTime(new Date('2026-02-10T09:00:00Z'));
  expect(recent().list().map(saved => saved.url)).toEqual(['https://example.com/new']);
  expect(fs.readFileSync(file, 'utf8')).not.toContain('/old');
});

it('lists a page once, moving it up with its latest title, and follows sites that route by hash', () => {
  const pages = recent();
  pages.add(page('https://docs.example/guide', 'Guide'));
  pages.add(page('https://chat.example/', 'Chat'));
  pages.add(page('https://docs.example/guide#setup', 'Guide'));
  pages.add(page('https://chat.example/', '(1) Chat'));
  expect(pages.list().map(saved => [saved.url, saved.title])).toEqual([
    ['https://chat.example/', '(1) Chat'], ['https://docs.example/guide#setup', 'Guide'],
  ]);
  pages.add(page('https://mail.example/#inbox/1', 'First message'));
  pages.add(page('https://mail.example/#inbox/2', 'Second message'));
  expect(pages.list()).toHaveLength(4);
  const capped = new RecentWebPages(() => file, 100);
  for (let i = 0; i < 120; i++) capped.add(page(`https://example.com/${i}`));
  expect(capped.list()).toHaveLength(100);
  expect(capped.list()[0].url).toBe('https://example.com/119');
});

it('keeps a line per page for each day and each space', () => {
  const pages = recent();
  pages.add(page('https://example.com/', 'Home'));
  pages.add(page('https://example.com/', 'Home', 'personal'));
  vi.setSystemTime(new Date('2026-01-11T09:00:00Z'));
  pages.add(page('https://example.com/', 'Home'));
  pages.add(page('https://example.com/', 'Home'));
  expect(pages.list().map(saved => [saved.spaceId, saved.visitedAt])).toEqual([
    ['default', '2026-01-11T09:00:00.000Z'], ['personal', '2026-01-10T09:00:00.000Z'], ['default', '2026-01-10T09:00:00.000Z'],
  ]);
});

it('clears the visits since a time, in one space or every space', () => {
  const pages = recent();
  pages.add(page('https://example.com/early'));
  vi.setSystemTime(new Date('2026-01-10T12:00:00Z'));
  pages.add(page('https://example.com/late'));
  pages.add(page('https://example.com/other', 'Other', 'personal'));
  pages.clear({ since: '2026-01-10T11:00:00Z', spaceId: 'default' });
  expect(pages.list().map(saved => saved.url)).toEqual(['https://example.com/other', 'https://example.com/early']);
  pages.clear({ since: null, spaceId: 'personal' });
  expect(recent().list().map(saved => saved.url)).toEqual(['https://example.com/early']);
});

it.each([
  'https://accounts.google.com/v3/signin/identifier',
  'https://us-east-1.signin.aws.amazon.com/oauth',
  'https://github.com/login?return_to=%2Fowner%2Frepo',
  'https://github.com/sessions/two-factor/app',
  'https://gitlab.example/users/sign_in',
  'https://example.okta.com/app/github/abc/sso/saml',
  'https://example.okta.com/login/login.htm',
  'https://app.example/oauth/callback?code=abc&state=def',
  'https://app.example/#access_token=abc&token_type=bearer',
  'https://app.example/#/reset?token=abc',
  'https://files.example/report.pdf?X-Amz-Signature=abc',
  'https://user:password@example.com/',
  'file:///etc/passwd',
  'about:blank',
  '',
])('never saves a sign-in step, a secret or an unsafe address: %s', url => {
  recent().add(page(url));
  expect(fs.existsSync(file)).toBe(false);
  fs.writeFileSync(file, JSON.stringify([{ ...page(url), visitedAt: new Date().toISOString() }]));
  expect(recent().list()).toEqual([]);
});

it.each([
  'https://github.com/owner/repo/pull/1?code_owner=me',
  'https://gitlab.example/owner/repo/-/issues?state=opened',
  'https://docs.example/settings#personal-access-token',
  'https://blog.example/loginless-design',
  'https://myaccount.example/authors',
  'http://localhost:3000/',
])('saves an ordinary page: %s', url => {
  const pages = recent();
  pages.add(page(url));
  expect(pages.list().map(saved => saved.url)).toEqual([url]);
});

it('clears the saved pages, and keeps listing them when the file cannot be cleared', () => {
  const pages = recent();
  pages.add(page('https://example.com/'));
  const write = vi.spyOn(fs, 'writeFileSync').mockImplementationOnce(() => { throw new Error('Disk full'); });
  expect(() => pages.clear()).toThrow('Disk full');
  expect(pages.list()).toHaveLength(1);
  write.mockRestore();
  pages.clear();
  expect(pages.list()).toEqual([]);
  expect(recent().list()).toEqual([]);
});

it('starts empty when the file cannot be read, and skips damaged entries', () => {
  const warn = vi.spyOn(console, 'warn').mockImplementation(() => {});
  fs.writeFileSync(file, '{');
  expect(recent().list()).toEqual([]);
  expect(warn).toHaveBeenCalledOnce();
  const visitedAt = new Date().toISOString();
  fs.writeFileSync(file, JSON.stringify([null, { url: 'https://example.com/' }, { ...page('https://example.com/when'), visitedAt: 'never' },
    { url: 'https://example.com/ok', title: 'OK', favicon: 'javascript:alert(1)', visitedAt }]));
  expect(recent().list()).toEqual([{ url: 'https://example.com/ok', title: 'OK', favicon: null, visitedAt, spaceId: 'default' }]);
});

it('names sign-in steps and takes one-time codes and tokens out of an address', () => {
  expect(signInAddress('https://accounts.example.com/x')).toBe(true);
  expect(signInAddress('https://example.com/oauth/authorize')).toBe(true);
  expect(signInAddress('https://example.com/docs/login-flow-guide')).toBe(false);
  expect(withoutSecrets('https://example.com/cb?code=1&state=2&api_token=3&page=4')).toBe('https://example.com/cb?state=2&page=4');
  expect(withoutSecrets('https://example.com/#id_token=abc')).toBe('https://example.com/');
  expect(withoutSecrets('https://example.com/docs#install')).toBe('https://example.com/docs#install');
});
