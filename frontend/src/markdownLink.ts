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
/** A Markdown link whose title can't break out of its brackets. */
export function markdownLink(title: string, url: string): string {
  return `[${(title || url).replace(/[[\]\\]/g, match => `\\${match}`)}](${url.replace(/[()]/g, match => encodeURIComponent(match))})`;
}
