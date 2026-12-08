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
import { randomBytes } from 'node:crypto';

/**
 * Shared secret for the backend's agent, CI Autofix, and cherry-pick endpoints.
 * dev.sh exports it before starting both processes; a packaged app is the only
 * launcher of its own backend, so it mints one per launch. Main-process only —
 * the renderer never receives it, which is what keeps a page in the embedded
 * GitHub view from reaching those endpoints. Needs nothing from Electron, so
 * the backend's clients load without it.
 */
const token = process.env.SHIFTING_DESKTOP_SESSION_TOKEN || randomBytes(32).toString('hex');

/** Value for the backend's `X-Shifting-Session` header. */
export function sessionToken(): string {
  return token;
}
