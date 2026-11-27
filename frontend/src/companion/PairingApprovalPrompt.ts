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
import { app, dialog, type BrowserWindow } from 'electron';
import type { CompanionView } from './contracts';

type PairingRequest = NonNullable<CompanionView['pendingPhone']> & { macName: string };

export class PairingApprovalPrompt {
  private view: CompanionView | null = null;
  private readonly shown = new Map<string, number>();
  private showing = false;
  private stopped = false;

  constructor(
    private readonly window: () => Promise<BrowserWindow | null>,
    private readonly approve: (invitationID: string, claimID: string) => Promise<unknown>,
    private readonly now: () => number = Date.now,
  ) {}

  async update(view: CompanionView): Promise<void> {
    this.view = view;
    for (const [key, expiresAt] of this.shown) if (expiresAt <= this.now()) this.shown.delete(key);
    if (this.showing || this.stopped) return;
    this.showing = true;
    try {
      for (;;) {
        const request = this.pending();
        if (request === null) return;
        const key = `${request.invitationID}/${request.claimID}`;
        if (this.shown.has(key)) return;
        this.shown.set(key, request.expiresAt);
        const window = await this.window();
        if (window === null || window.isDestroyed() || !this.matches(request)) continue;
        if (window.isMinimized()) window.restore();
        window.show();
        app.focus({ steal: true });
        window.focus();
        const result = await dialog.showMessageBox(window, {
          type: 'question', title: 'Shifting', message: `Approve ${request.name}?`,
          detail: `Connect this iPhone to “${request.macName}” with Shifting. Only approve the iPhone you are pairing.`,
          buttons: ['Approve iPhone', 'Not now'], defaultId: 1, cancelId: 1, noLink: true,
        });
        if (result.response === 0 && this.matches(request)) await this.approve(request.invitationID, request.claimID);
      }
    } finally { this.showing = false; }
  }

  stop(): void { this.stopped = true; this.view = null; }

  private matches(request: PairingRequest): boolean {
    const current = this.pending();
    return current !== null && current.invitationID === request.invitationID && current.claimID === request.claimID
      && current.fingerprint === request.fingerprint && current.name === request.name && current.macName === request.macName
      && current.expiresAt === request.expiresAt;
  }

  private pending(): PairingRequest | null {
    const view = this.view;
    if (this.stopped || !view?.enabled || view.macName === null || view.pendingPhone === null || view.pendingPhone.expiresAt <= this.now()) return null;
    return { ...view.pendingPhone, macName: view.macName };
  }
}
