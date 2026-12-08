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

/** Which addresses are sign-in steps or hold secrets: History keeps neither, and Ask reads no sign-in page and sends no secret. */
// ponytail: the usual names only. A sign-in page or secret under another name, or a secret in the path itself, still
// goes into History (private to this user, dropped after 30 days) and to Ask. Extend these when one shows up.
export const SIGN_IN_HOST = /(?:^|\.)(?:accounts|auth|login|signin|sso)\./i;
export const SIGN_IN_PATH = /\/(?:log[-_]?in|log[-_]?out|sign[-_]?in|sign[-_]?out|sso|saml2?|authorize|two-factor|2fa|mfa)(?:[/.]|$)/i;
export const SECRET_PARAMETER = /[?&#](?:[^?&#=]*(?:token|secret|password|signature)[^?&#=]*|code|otp|sig|jwt|samlrequest|samlresponse)=/i;

/** Whether the address names a sign-in step, which Ask never reads. */
export function signInAddress(address: string): boolean {
  try {
    const { hostname, pathname } = new URL(address);
    return SIGN_IN_HOST.test(hostname) || SIGN_IN_PATH.test(pathname);
  }
  catch { return false; }
}

/** The address without the one-time codes and tokens History leaves out, so Ask never sends one. */
export function withoutSecrets(address: string): string {
  const url = new URL(address);
  for (const name of [...new Set(url.searchParams.keys())]) {
    if (SECRET_PARAMETER.test(`?${name}=`)) url.searchParams.delete(name);
  }
  if (SECRET_PARAMETER.test(url.hash)) url.hash = '';
  return url.href;
}
