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
/**
 * Runs in every web page's top frame, in Electron's isolated world: the page's scripts can't see or call it. It
 * reports a sign-in form's name and password when the form is sent, and fills the ones main sends once macOS allows it.
 * Main trusts only the frame a message comes from, never what the message says about where it came from.
 */
import { ipcRenderer } from 'electron';

const LIMIT = 1_000;

function visible(input: HTMLInputElement): boolean {
  return input.getClientRects().length > 0 && !input.disabled;
}

/** The visible text or email field just before the password field: the sign-in's name. */
function nameField(password: HTMLInputElement): HTMLInputElement | null {
  const fields = [...(password.form ?? document).querySelectorAll<HTMLInputElement>('input')];
  // ponytail: the nearest field before the password; a name asked on an earlier page is not known here.
  return fields.slice(0, fields.indexOf(password)).reverse().find(input => ['text', 'email', 'tel'].includes(input.type) && visible(input)) ?? null;
}

let reported = '';
// One report per click or Return the user makes: a page's own script sending forms in a loop could otherwise learn, from the bars
// that come and go, which of its guesses are saved passwords. A form sent by script is still a trusted submit, so the user's own
// press is what arms a report.
let armed = false;
const arm = (event: PointerEvent | KeyboardEvent) => {
  if (event.isTrusted && (event.type === 'pointerdown' || (event as KeyboardEvent).key === 'Enter')) armed = true;
};
document.addEventListener('pointerdown', arm, true);
document.addEventListener('keydown', arm, true);

function report(scope: ParentNode): void {
  if (!armed) return;
  const password = [...scope.querySelectorAll<HTMLInputElement>('input[type="password"]')].find(input => input.value && visible(input));
  if (!password || password.value.length > LIMIT) return;
  const username = (nameField(password)?.value ?? '').slice(0, LIMIT);
  const key = `${username}\n${password.value}`;
  if (key === reported) return;
  reported = key;
  armed = false;
  ipcRenderer.send('browser:sign-in', { username, password: password.value });
}

// Many sign-in pages send with a button and a script rather than a form submit, so each way counts.
document.addEventListener('submit', event => { if (event.target instanceof HTMLFormElement) report(event.target); }, true);
document.addEventListener('click', event => {
  if (!event.isTrusted) return;
  const button = event.target instanceof Element ? event.target.closest('button, input[type="submit"], [role="button"]') : null;
  if (button) report(button.closest('form') ?? document);
}, true);
document.addEventListener('keydown', event => {
  if (event.isTrusted && event.key === 'Enter' && event.target instanceof HTMLInputElement && event.target.type === 'password') report(event.target.form ?? document);
}, true);

/** Sets a field the way typing does, so the page's own code sees the change. */
function type(input: HTMLInputElement, value: string): void {
  Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')?.set?.call(input, value);
  input.dispatchEvent(new Event('input', { bubbles: true }));
  input.dispatchEvent(new Event('change', { bubbles: true }));
}

ipcRenderer.on('browser:fill', (_event, login: { username: string; password: string }) => {
  const password = [...document.querySelectorAll<HTMLInputElement>('input[type="password"]')].find(visible);
  if (!password) return;
  const name = nameField(password);
  if (name && login.username) type(name, login.username);
  type(password, login.password);
  password.focus();
});
