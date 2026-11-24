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
import type { BrowserWindow } from 'electron';
import { beforeEach, expect, it, vi } from 'vitest';
import { PairingApprovalPrompt } from './PairingApprovalPrompt';
import type { CompanionView } from './contracts';

const native = vi.hoisted(() => ({ showMessageBox: vi.fn(), focus: vi.fn() }));
vi.mock('electron', () => ({ dialog: { showMessageBox: native.showMessageBox }, app: { focus: native.focus } }));
beforeEach(() => {
  vi.resetAllMocks();
  native.showMessageBox.mockResolvedValue({ response: 1 });
});

function deferred<T>() {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>(done => { resolve = done; });
  return { promise, resolve };
}

function fixture() {
  const time = { now: 1000 };
  const window = { isDestroyed: () => false, isMinimized: () => true, restore: vi.fn(), show: vi.fn(), focus: vi.fn() };
  const getWindow = vi.fn(async () => window as unknown as BrowserWindow);
  const approve = vi.fn(async () => undefined);
  const prompt = new PairingApprovalPrompt(getWindow, approve, () => time.now);
  const view = {
    enabled: true, availability: 'ready', macName: 'Studio Mac', invitation: null,
    pendingPhone: { invitationID: '00000000-0000-0000-0000-000000000001', claimID: '00000000-0000-0000-0000-000000000002',
      name: 'Alex’s iPhone', fingerprint: '1234 5678 9abc def0', expiresAt: 301000 },
    phones: [], localNetworkDenied: false, lastSyncedAt: null, contentBytes: null, message: null,
  } satisfies CompanionView;
  return { time, window, getWindow, approve, prompt, view };
}

it('raises ByteQuay and names both devices, without requiring Settings or a retained invitation code', async () => {
  const { prompt, view, window } = fixture();
  await prompt.update(view);
  expect(window.restore).toHaveBeenCalledOnce();
  expect(window.show).toHaveBeenCalledOnce();
  expect(window.focus).toHaveBeenCalledOnce();
  expect(native.focus).toHaveBeenCalledWith({ steal: true });
  expect(native.showMessageBox).toHaveBeenCalledWith(window, {
    type: 'question', title: 'ByteQuay', message: 'Approve Alex’s iPhone?',
    detail: 'Connect this iPhone to “Studio Mac” with ByteQuay. Only approve the iPhone you are pairing.',
    buttons: ['Approve iPhone', 'Not now'], defaultId: 1, cancelId: 1, noLink: true,
  });
  expect(window.focus.mock.invocationCallOrder[0]).toBeLessThan(native.showMessageBox.mock.invocationCallOrder[0]);
});

it('approves only the captured invitation and claim after an explicit choice, once despite repeated publications', async () => {
  const { prompt, view, approve } = fixture();
  const answer = deferred<{ response: number }>();
  native.showMessageBox.mockReturnValueOnce(answer.promise);
  const showing = prompt.update(view);
  await vi.waitFor(() => expect(native.showMessageBox).toHaveBeenCalledOnce());
  await prompt.update({ ...view });
  expect(native.showMessageBox).toHaveBeenCalledOnce();
  expect(approve).not.toHaveBeenCalled();
  answer.resolve({ response: 0 });
  await showing;
  expect(approve).toHaveBeenCalledOnce();
  expect(approve).toHaveBeenCalledWith(view.pendingPhone.invitationID, view.pendingPhone.claimID);
  await prompt.update(view);
  expect(native.showMessageBox).toHaveBeenCalledOnce();
});

it('Not now preserves the Settings request and does not prompt again on the next poll', async () => {
  const { prompt, view, approve } = fixture();
  const pending = { ...view.pendingPhone };
  await prompt.update(view);
  await prompt.update({ ...view, lastSyncedAt: 2000 });
  expect(view.pendingPhone).toEqual(pending);
  expect(native.showMessageBox).toHaveBeenCalledOnce();
  expect(approve).not.toHaveBeenCalled();
});

it('serializes replacement requests and never applies an old dialog choice to the new claim', async () => {
  const { prompt, view, approve } = fixture();
  const first = deferred<{ response: number }>();
  native.showMessageBox.mockReturnValueOnce(first.promise);
  const showing = prompt.update(view);
  await vi.waitFor(() => expect(native.showMessageBox).toHaveBeenCalledOnce());
  const replacement = { ...view, pendingPhone: { ...view.pendingPhone, claimID: '00000000-0000-0000-0000-000000000003', name: 'New iPhone' } };
  await prompt.update(replacement);
  expect(native.showMessageBox).toHaveBeenCalledOnce();
  first.resolve({ response: 0 });
  await showing;
  expect(approve).not.toHaveBeenCalled();
  expect(native.showMessageBox).toHaveBeenCalledTimes(2);
  expect(native.showMessageBox).toHaveBeenLastCalledWith(expect.anything(), expect.objectContaining({ message: 'Approve New iPhone?' }));
});

it.each(['disabled', 'removed', 'expired', 'Mac renamed', 'phone key changed', 'invitation changed', 'stopped'])('refuses a dialog response after the request is %s', async change => {
  const { prompt, view, approve, time } = fixture();
  const answer = deferred<{ response: number }>();
  native.showMessageBox.mockReturnValueOnce(answer.promise);
  const showing = prompt.update(view);
  await vi.waitFor(() => expect(native.showMessageBox).toHaveBeenCalledOnce());
  if (change === 'disabled') await prompt.update({ ...view, enabled: false });
  if (change === 'removed') await prompt.update({ ...view, pendingPhone: null });
  if (change === 'expired') time.now = view.pendingPhone.expiresAt;
  if (change === 'Mac renamed') await prompt.update({ ...view, macName: 'Other Mac' });
  if (change === 'phone key changed') await prompt.update({ ...view, pendingPhone: { ...view.pendingPhone, fingerprint: 'aaaa bbbb cccc dddd' } });
  if (change === 'invitation changed') await prompt.update({ ...view, pendingPhone: { ...view.pendingPhone, invitationID: '00000000-0000-0000-0000-000000000004' } });
  if (change === 'stopped') prompt.stop();
  answer.resolve({ response: 0 });
  await showing;
  expect(approve).not.toHaveBeenCalled();
});

it('does not open a stale dialog if the request disappears while the main window is being restored', async () => {
  const { prompt, view, window, getWindow, approve } = fixture();
  const restoring = deferred<BrowserWindow>();
  getWindow.mockReturnValueOnce(restoring.promise);
  const showing = prompt.update(view);
  await prompt.update({ ...view, pendingPhone: null });
  restoring.resolve(window as unknown as BrowserWindow);
  await showing;
  expect(native.showMessageBox).not.toHaveBeenCalled();
  expect(approve).not.toHaveBeenCalled();
});

it('keeps a failed native dialog from spamming polls or granting access', async () => {
  const { prompt, view, approve } = fixture();
  native.showMessageBox.mockRejectedValueOnce(new Error('Dialog unavailable'));
  await expect(prompt.update(view)).rejects.toThrow('Dialog unavailable');
  await prompt.update(view);
  expect(native.showMessageBox).toHaveBeenCalledOnce();
  expect(approve).not.toHaveBeenCalled();
});

it('ignores already expired, disabled, and missing requests', async () => {
  const { prompt, view, time, approve } = fixture();
  await prompt.update({ ...view, enabled: false });
  await prompt.update({ ...view, pendingPhone: null });
  await prompt.update({ ...view, macName: null });
  time.now = view.pendingPhone.expiresAt;
  await prompt.update(view);
  expect(native.showMessageBox).not.toHaveBeenCalled();
  expect(approve).not.toHaveBeenCalled();
});
