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
import { useEffect, useState } from 'react';
import type { InAppBrowserState } from '../types';

/** The in-app browser's pages and spaces, kept current while the caller shows; a failed first read goes to `onFail`. */
export function useBrowserState(onFail: (cause: unknown) => void): InAppBrowserState | null {
  const [state, setState] = useState<InAppBrowserState | null>(null);
  useEffect(() => {
    let current = true;
    void window.bridge.getInAppBrowserState().then(next => { if (current) setState(next); }, onFail);
    const off = window.bridge.onInAppBrowserState(next => setState(next));
    return () => { current = false; off(); };
  }, []); // eslint-disable-line react-hooks/exhaustive-deps -- read once; the caller's handler may be a new function each render
  return state;
}
