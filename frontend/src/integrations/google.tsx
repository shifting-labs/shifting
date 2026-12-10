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
import { GmailScreen as Gmail, GoogleSettings as Settings, type GoogleHost, type GoogleSubject } from '@shifting/google/renderer';
import { DayField, TimeField } from '../calendar/DayTimeFields';
import { ConfirmDialog } from '../ConfirmDialog';
import { settingsRoute } from '../settings/routes';
import StarButton from '../starred/StarButton';

// ponytail: the common meeting hosts; a meeting on another one opens here, where it gets no camera or microphone.
const VIDEO_CALL = /(?:^|\.)(?:meet\.google\.com|zoom\.us|teams\.microsoft\.com|teams\.live\.com|webex\.com)$/i;

function isVideoCall(url: string): boolean {
  try { return VIDEO_CALL.test(new URL(url).hostname); }
  catch { return false; }
}

/** Opens the task composer about an email or event; absent while no repository workspace exists to run a task in. */
export type AskAboutGoogle = ((subject: GoogleSubject) => void) | undefined;

/** What the Google pages and the Calendar's event popover reach the app through. */
export const googleHost = (askAbout?: AskAboutGoogle, askBlocked?: string): GoogleHost => ({
  bridge: window.bridge,
  ConfirmDialog,
  DayField,
  TimeField,
  settingsUrl: settingsRoute('google'),
  mcpSettingsUrl: settingsRoute('mcp'),
  // Mail and Calendar links open here; a video call can't, since pages here get no camera or microphone.
  openExternal: url => isVideoCall(url) ? window.bridge.openExternal(url) : window.bridge.openInAppBrowser(url),
  askAbout,
  askBlocked,
});

export function GoogleSettings() {
  return <Settings host={googleHost()} />;
}

function GmailStar({ account }: { account: string }) {
  return <StarButton card={{ target: { kind: 'page', page: 'gmail' }, title: 'Gmail', meta: account }} />;
}

export function GmailScreen({ askAbout, askBlocked }: { askAbout?: AskAboutGoogle; askBlocked?: string }) {
  return <Gmail host={{ ...googleHost(askAbout, askBlocked), StarButton: GmailStar }} />;
}
