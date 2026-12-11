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
import { execFile } from 'node:child_process';

/** The user may take a while over macOS's box. */
const OWNER_WAIT_MS = 5 * 60_000;

/**
 * Whether the Mac's owner allowed it in macOS's own box, through Shifting Passwords: Touch ID, an Apple Watch, or the Mac's password.
 * False when they cancelled; an error when macOS couldn't ask.
 */
export function askOwner(helper: string, reason: string): Promise<boolean> {
  return new Promise((resolve, reject) => {
    execFile(helper, ['--authenticate', reason], { timeout: OWNER_WAIT_MS }, error => {
      if (error === null) resolve(true);
      else if ((error as { code?: unknown }).code === 3) resolve(false);
      else reject(new Error('macOS couldn\'t ask for Touch ID or your Mac password.'));
    });
  });
}
