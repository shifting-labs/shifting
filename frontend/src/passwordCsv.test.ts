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
import { csvRows, importedLogins } from './passwordCsv';

it('reads quoted fields, doubled quotes, commas and line breaks inside quotes', () => {
  expect(csvRows('a,"b, c","say ""hi"""\r\n"line\nbreak",,x\n\n')).toEqual([['a', 'b, c', 'say "hi"'], ['line\nbreak', '', 'x']]);
});

it('reads https sign-ins from a Chrome or Apple Passwords export, and skips the rest', () => {
  const chrome = '\uFEFFname,url,username,password,note\nwiki,https://wiki.example.com/login,dev@example.com,"p,a""ss",\n'
    + 'old,http://intranet.example.com/,dev,secret,\napp,android://abc@com.example/,dev,secret,\nempty,https://a.example.com/,dev,,\n';
  expect(importedLogins(chrome)).toEqual({ logins: [{ origin: 'https://wiki.example.com', username: 'dev@example.com', password: 'p,a"ss' }], skipped: 3 });
  const apple = 'Title,URL,Username,Password,Notes,OTPAuth\nSSO,https://sso.example.com:8443/x,admin,hunter2,,\n';
  expect(importedLogins(apple).logins).toEqual([{ origin: 'https://sso.example.com:8443', username: 'admin', password: 'hunter2' }]);
  expect(() => importedLogins('a,b\n1,2\n')).toThrow('This file has no url, username and password columns.');
});
