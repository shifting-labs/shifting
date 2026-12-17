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
import { renderToStaticMarkup } from 'react-dom/server';
import { expect, it, vi } from 'vitest';
import { UpdateAction } from './UpdateButton';
import type { AppUpdateState } from './contracts';

const markup = (state: AppUpdateState) => renderToStaticMarkup(<UpdateAction state={state} onClick={vi.fn()} />);

it('omits the update row entirely when current', () => {
  expect(markup({ status: 'idle' })).toBe('');
});
it('names the new version and its size, and explains that only the restart waits for work', () => {
  const row = markup({ status: 'available', version: '0.6.0', total: 580_000_000 });
  expect(row).toContain('aria-label="Update to v0.6.0"'); expect(row).toContain('580 MB');
  expect(row).toContain('data-tip="Update to v0.6.0\n580 MB. Download now. Shifting waits for tasks and terminals before restarting."');
  expect(row).not.toContain('aria-disabled');
});
it.each(['confirming', 'downloading', 'restarting'] as const)('ignores repeat clicks while %s but stays reachable', status => {
  const row = markup({ status, version: '0.6.0' });
  expect(row).toContain('aria-disabled="true"'); expect(row).toContain('aria-busy="true"'); expect(row).not.toContain('disabled=""');
});
it('fills the ring from the top as the download arrives, then closes it and shows dots while it is checked', () => {
  const downloading = markup({ status: 'downloading', version: '0.6.0', progress: 0.427, received: 250_000_000, total: 586_000_000 });
  expect(downloading).toContain('aria-label="Downloading 42%, 250 of 586 MB"'); expect(downloading).toContain('is-down');
  expect(downloading).toContain(`stroke-dashoffset:${Number((2 * Math.PI * 9 * 0.58).toFixed(2))}`);
  expect(markup({ status: 'downloading', version: '0.6.0', progress: 0 })).toContain(`stroke-dashoffset:${Number((2 * Math.PI * 9 - 0.3).toFixed(2))}`);
  const verifying = markup({ status: 'downloading', version: '0.6.0', progress: 1 });
  expect(verifying).toContain('aria-label="Verifying the download"'); expect(verifying).toContain('is-verify');
  expect(verifying).toContain('stroke-dashoffset:0');
});
it('turns amber and says so when no data has arrived for a while', () => {
  const row = markup({ status: 'downloading', version: '0.6.0', progress: 0.42, stalled: true });
  expect(row).toContain('is-stalled'); expect(row).toContain('aria-label="Download stalled at 42%"');
});
it('announces each phase once, never each percent', () => {
  const said = (state: AppUpdateState) => /role="status">([^<]*)</.exec(markup(state))?.[1];
  expect(said({ status: 'downloading', version: '0.6.0', progress: 0.1 })).toBe(said({ status: 'downloading', version: '0.6.0', progress: 0.9 }));
  expect(said({ status: 'downloading', version: '0.6.0', progress: 1 })).toBe('Download complete. Checking it.');
});
it('offers a restart when a checked update is waiting', () => {
  const row = markup({ status: 'downloaded', version: '0.6.0' });
  expect(row).toContain('aria-label="Restart to install v0.6.0"'); expect(row).toContain('is-ready'); expect(row).not.toContain('aria-disabled');
  expect(row).toContain('role="status">Update ready. Shifting will restart when tasks finish and terminal sessions close.');
});
it('makes update failures readable and retryable, with the reason in the tip', () => {
  const row = markup({ status: 'error', version: '0.6.0', message: 'The download stopped. Shifting is still running.' });
  expect(row).toContain('role="alert"'); expect(row).toContain('Retry v0.6.0'); expect(row).toContain('is-failed');
  expect(row).toContain('data-tip="Update failed. Click to retry.\nThe download stopped. Shifting is still running."');
  expect(row).not.toContain('aria-disabled');
});
