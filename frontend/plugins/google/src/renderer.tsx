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
import GCalScreenView from './renderer/GCalScreen';
import GmailScreenView from './renderer/GmailScreen';
import GoogleSettingsView from './renderer/GoogleSettings';
import { GoogleHostProvider, type GoogleHost } from './renderer/host';
import './renderer/google.css';

export type { GoogleHost, GoogleSubject } from './renderer/host';
export { GoogleHostProvider } from './renderer/host';
export { useEventLayer, type EventItem } from './renderer/EventLayer';
export { default as GoogleMark } from './renderer/GoogleMark';
export { googleWorking, useGoogle } from './renderer/useGoogle';

export function GmailScreen({ host }: { host: GoogleHost }) {
  return <GoogleHostProvider host={host}><GmailScreenView /></GoogleHostProvider>;
}

export function GoogleCalendarScreen({ host }: { host: GoogleHost }) {
  return <GoogleHostProvider host={host}><GCalScreenView /></GoogleHostProvider>;
}

export function GoogleSettings({ host }: { host: GoogleHost }) {
  return <GoogleHostProvider host={host}><GoogleSettingsView /></GoogleHostProvider>;
}
