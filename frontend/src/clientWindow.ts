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

import { createContext } from 'react';

/** The Cloud host a client opens onto, for the card at the top of its column, and whether it's on the server now. */
export const ClientHostContext = createContext<{ name: string; server: string; online: boolean } | null>(null);

/**
 * This window shows a Cloud host's work, through the Mac app that opened it: what needs this Mac itself (iPhone access, the lid,
 * updates, its disk), and the editor and terminal, which run where the code is, aren't in it.
 */
export function isClientWindow(): boolean {
  return typeof window !== 'undefined' && window.bridge?.client === true;
}

/** The window the Mac app opens onto its host, which leaves updates and the Remote server to the Mac app: not a Mac working on its host. */
export function isMacHostWindow(): boolean {
  return typeof window !== 'undefined' && window.bridge?.clientHost != null;
}

/** Where this window's settings and logins are kept, as its screens name it: this Mac, or the Cloud host it shows. */
export function keptOn(): string {
  return isClientWindow() ? window.bridge.clientHost?.name ?? 'the Cloud host' : 'this Mac';
}
