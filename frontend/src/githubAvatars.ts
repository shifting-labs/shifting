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

/** GitHub's public avatar host, or github.com's `/{login}.png` redirect to it; never other github.com paths. */
export function isGitHubAvatar(url: URL): boolean {
  return url.protocol === 'https:' && !url.port && !url.username && !url.password
    && (url.hostname === 'avatars.githubusercontent.com'
      || (url.hostname === 'github.com' && /^\/[a-z\d-]+\.png$/i.test(url.pathname)));
}
