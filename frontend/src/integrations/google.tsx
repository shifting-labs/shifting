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
import { GmailScreen as Gmail, GoogleCalendarScreen as Calendar, GoogleSettings as Settings, type GoogleHost } from '@shifting/google/renderer';
import { ConfirmDialog } from '../ConfirmDialog';
import { settingsRoute } from '../settings/routes';

const host = (): GoogleHost => ({
  bridge: window.bridge,
  ConfirmDialog,
  settingsUrl: settingsRoute('google'),
  openExternal: url => window.bridge.openExternal(url),
});

export function GoogleSettings() {
  return <Settings host={host()} />;
}

export function GmailScreen() {
  return <Gmail host={host()} />;
}

export function GoogleCalendarScreen() {
  return <Calendar host={host()} />;
}
