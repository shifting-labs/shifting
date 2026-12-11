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
import { useEffect, useId, useRef, useState } from 'react';
import { attachTerminal, type TerminalStatus } from '../terminalSession';
import { useModalDialog } from '../useModalDialog';
import { isAntigravityLane } from '../settings/model';
import type { Bridge } from '../types';
import './css/provider-signin.css';

export type SignInBridge = Pick<Bridge, 'openProviderSignIn' | 'openProviderInstall' | 'cancelProviderSignIn' | 'writeReviewTerminal' | 'resizeReviewTerminal' | 'onReviewTerminalEvent' | 'openInAppBrowser'>;

/**
 * Runs a provider's own sign-in command in a terminal, so the lane signs into Shifting's provider
 * home rather than the user's. The command itself comes from readiness, through the main process:
 * this dialog names only the lane.
 *
 * The shell is one-shot, so its exit is the sign-in's own result. The sign-in still finishes in a
 * browser, and the CLI may ask its own questions first, which is why this is a terminal and not a
 * progress bar.
 *
 * With `install`, the same terminal runs Google's Antigravity CLI installer instead.
 */
export default function ProviderSignInDialog({ laneId, providerName, install = false, bridge, onClose }: {
  laneId: string;
  providerName: string;
  install?: boolean;
  bridge: SignInBridge;
  onClose: (finished: boolean) => void;
}) {
  const dialogRef = useModalDialog();
  const screen = useRef<HTMLDivElement>(null);
  const [status, setStatus] = useState<TerminalStatus>({ kind: 'opening' });
  const id = useId();
  const finished = status.kind === 'exited' && status.exitCode === 0;

  useEffect(() => {
    const element = screen.current;
    if (element === null) return;
    const open = install ? bridge.openProviderInstall : bridge.openProviderSignIn;
    const detach = attachTerminal(element, bridge, (cols, rows) => open(laneId, cols, rows), {
      scrollback: 2000, onStatus: setStatus,
    });
    return () => {
      detach();
      void bridge.cancelProviderSignIn(laneId).catch(error => console.warn('Unable to stop provider sign-in', error));
    };
  }, [bridge, laneId, install]);

  return (
    <dialog
      ref={dialogRef}
      className="sh-signin-dialog"
      aria-labelledby={`${id}-title`}
      aria-modal="true"
      onCancel={event => {
        event.preventDefault();
        onClose(finished);
      }}
      onKeyDown={event => event.stopPropagation()}
    >
      <h2 id={`${id}-title`} className="sh-signin-dialog__title">{install ? `Install ${providerName}` : `Sign in to ${providerName}`}</h2>
      <p className="sh-signin-dialog__lede" role="status">
        {status.kind === 'opening' && (install ? 'Starting Google’s installer…' : 'Starting the sign-in…')}
        {status.kind === 'open' && install && 'Google’s installer puts agy in ~/.local/bin.'}
        {status.kind === 'open' && !install && (isAntigravityLane(laneId)
          ? `Follow the terminal instructions, then choose the intended Google account in your browser. This signs in only to ${providerName}’s separate Shifting profile.`
          : `Choose the intended email in your browser. This signs in only to ${providerName}’s separate Shifting profile.`)}
        {finished && (install ? `${providerName} is installed. Close this dialog to check it.` : `${providerName} sign-in finished. Close this dialog to check the signed-in account.`)}
        {status.kind === 'exited' && status.exitCode !== 0 && (install ? `The installer ended with status ${status.exitCode}.`
          : `The sign-in ended with status ${status.exitCode}. Check the account status before trying again.`)}
        {status.kind === 'failed' && (status.error instanceof Error ? status.error.message : String(status.error))}
      </p>
      <div className="sh-signin-dialog__screen" ref={screen} />
      <div className="sh-signin-dialog__actions">
        <button type="button" className="sh-signin-dialog__button" onClick={() => onClose(finished)}>
          {status.kind === 'exited' || status.kind === 'failed' ? 'Done' : 'Cancel'}
        </button>
      </div>
    </dialog>
  );
}
