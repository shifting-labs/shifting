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

/** How long a web page may stay out of view before it sleeps, in minutes; shared by main and the renderer. */
export const SLEEP_MINUTES = [30, 60, 240];
export const DEFAULT_SLEEP_MINUTES = 60;

/** null never sleeps. */
export function sleepLabel(minutes: number | null): string {
  if (minutes === null) return 'Never';
  return minutes < 60 ? `After ${minutes} minutes` : `After ${minutes / 60} hour${minutes === 60 ? '' : 's'}`;
}
