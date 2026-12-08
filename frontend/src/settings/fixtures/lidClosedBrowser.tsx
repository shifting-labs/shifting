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
import { flushSync } from 'react-dom';
import { useState } from 'react';
import { createFixtureRoot } from '../../fixtures/reactFixture';
import { assert, until } from '../../fixtures/harness';
import type { Bridge, LidClosedMode, LidClosedStatus } from '../../types';
import { LidClosedCard } from '../LidClosedCard';
import '../../index.css';
import '../../css/settings-window.css';

function Page() {
  const [error, setError] = useState<string | null>(null);
  return <div className="setw-page">{error !== null && <div role="alert">{error}</div>}<LidClosedCard onError={setError} /></div>;
}

export async function run(): Promise<{ name: string }[]> {
  let status: LidClosedStatus = { mode: 'SLEEP', permitted: false, holding: false, stoppedBy: 'NONE', batteryPercent: null, runningTasks: 0 };
  let declines = true;
  const asked: string[] = [];
  const saved: LidClosedMode[] = [];
  const bridge: Partial<Bridge> = {
    getLidClosed: async () => status,
    saveLidClosed: async mode => { saved.push(mode); status = { ...status, mode, holding: mode !== 'SLEEP' }; return status; },
    allowLidClosed: async mode => {
      asked.push(`allow ${mode}`);
      if (declines) throw new Error("Error invoking remote method 'lid-closed:allow': Error: macOS didn't change the sleep setting, so this Mac still sleeps when you close the lid.");
      status = { ...status, mode, permitted: true, holding: true };
      return status;
    },
    removeLidClosedPermission: async () => { asked.push('remove'); status = { ...status, mode: 'SLEEP', permitted: false, holding: false }; return status; },
  };
  window.bridge = bridge as Bridge;
  const { root, dispose } = createFixtureRoot();
  const button = (text: string) => Array.from(document.querySelectorAll('button')).find(candidate => candidate.textContent === text);
  const current = () => document.querySelector('[role="radio"][aria-checked="true"]')?.textContent;
  const dialog = () => document.querySelector('dialog[open]');
  flushSync(() => root.render(<Page />));
  try {
    await until(() => current() === 'Sleep', 'The setting loads on Sleep');
    assert(button('Remove…') === undefined, 'No permission row before the permission exists');

    button('Stay awake')?.click();
    await until(() => dialog()?.textContent?.includes('Keep this Mac awake with the lid closed?') === true, 'The first pick asks before the password');
    assert(asked.length === 0, 'Nothing asks macOS before Continue');
    button('Cancel')?.click();
    await until(() => dialog() === null, 'Cancel closes the dialog');
    assert(current() === 'Sleep' && asked.length === 0, 'Cancel keeps Sleep');

    button('Stay awake')?.click();
    await until(() => dialog() !== null, 'The dialog opens again');
    button('Continue')?.click();
    await until(() => document.querySelector('[role="alert"]')?.textContent === "macOS didn't change the sleep setting, so this Mac still sleeps when you close the lid.",
      'A declined password shows the reason without the IPC prefix');
    assert(current() === 'Sleep' && Number(asked.length) === 1, 'A declined password keeps Sleep');

    declines = false;
    button('Finish tasks')?.click();
    await until(() => dialog() !== null, 'Each pick without the permission asks again');
    button('Continue')?.click();
    await until(() => current() === 'Finish tasks' && button('Remove…') !== undefined, 'Allowing saves the pick and shows the permission');
    assert(document.querySelector('[role="alert"]') === null, 'Success clears the error');
    assert(document.body.textContent?.includes('No task running · sleeps when you close the lid') === true, 'Finish tasks with no task says so');

    button('Stay awake')?.click();
    await until(() => current() === 'Stay awake', 'With the permission, a pick saves at once');
    assert(saved.join() === 'STAY_AWAKE' && Number(asked.length) === 2, 'No second password once allowed');

    button('Remove…')?.click();
    await until(() => dialog()?.textContent?.includes('Remove sleep permission?') === true, 'Remove asks first');
    button('Remove permission')?.click();
    await until(() => current() === 'Sleep' && button('Remove…') === undefined, 'Removing goes back to Sleep');
    assert(asked.at(-1) === 'remove', 'Remove asks the helper');
    assert(document.documentElement.scrollWidth <= window.innerWidth, 'The card has no sideways overflow');
    return [{ name: 'First pick asks once' }, { name: 'Declined password keeps Sleep' }, { name: 'Allowed picks save at once' }, { name: 'Remove goes back to Sleep' }];
  }
  finally { dispose(); }
}
