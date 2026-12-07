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
import { Button } from '@shifting/ui/slate';
import { useCallback, useEffect, useState } from 'react';
import { SettingsCard, SettingsRow } from './primitives';

/** Settings → Browser → Default web browser: links from other apps open in Shifting. */
export function DefaultBrowserCard() {
  const [state, setState] = useState<{ isDefault: boolean; canSet: boolean } | null>(null);
  const [error, setError] = useState<string | null>(null);
  const check = useCallback(() => { void window.bridge.getDefaultBrowser().then(setState, () => {}); }, []);
  // macOS confirms the change in its own dialog; coming back to Shifting shows the answer.
  useEffect(() => {
    check();
    window.addEventListener('focus', check);
    return () => window.removeEventListener('focus', check);
  }, [check]);
  if (state === null) return null;
  return <>
    <SettingsCard>
      <SettingsRow title="Default web browser" subtitle={state.isDefault
        ? 'Links from other apps, such as Slack, Mail and the terminal, open here.'
        : state.canSet ? 'Open links from other apps, such as Slack, Mail and the terminal, in Shifting.' : 'Works in the installed Shifting app.'}>
        {state.isDefault
          ? <span className="setw-row-sub">Shifting is your default browser</span>
          : <Button variant="outline" type="button" className="setw-btn" disabled={!state.canSet}
            onClick={() => { setError(null); void window.bridge.makeDefaultBrowser().then(check, cause => setError(cause instanceof Error ? cause.message : 'Unable to change the default browser.')); }}>
            Make Shifting the default
          </Button>}
      </SettingsRow>
    </SettingsCard>
    {error !== null && <div className="setw-error" role="alert">{error}</div>}
  </>;
}
