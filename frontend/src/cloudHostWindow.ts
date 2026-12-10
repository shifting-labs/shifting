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
import { app } from 'electron';
import { spawn, type ChildProcess } from 'node:child_process';
import { Forwarder, type ForwarderHelper, type RemoteHostWindow } from '@shifting/remote/main';

type Open = { forwarder: Forwarder; child: ChildProcess; env: Record<string, string> };

/**
 * A task host's own window on this Mac: this app again, in a process of its own with no backend, whose backend calls go to the
 * host through this Mac's helper and its Remote server. One window per host. Opening it again starts the app once more, which
 * hands over to the running window and brings it forward. Quitting the Mac app closes it, since its calls go through here.
 */
export class CloudHostWindows {
  private readonly open = new Map<string, Open>();

  constructor(private readonly helper: ForwarderHelper, private readonly launch: typeof spawn = spawn) {}

  async show(host: RemoteHostWindow): Promise<void> {
    const id = host.deviceID.toLowerCase();
    const running = this.open.get(id);
    if (running !== undefined) {
      this.start(running.env);
      return;
    }
    const forwarder = new Forwarder(this.helper, host.deviceID);
    const url = await forwarder.listen();
    const env = { SHIFTING_CLIENT_BACKEND: url, SHIFTING_DESKTOP_SESSION_TOKEN: forwarder.token, SHIFTING_CLIENT_NAME: host.name, SHIFTING_CLIENT_SERVER: host.server };
    const child = this.start(env);
    this.open.set(id, { forwarder, child, env });
    child.once('exit', () => {
      forwarder.close();
      if (this.open.get(id)?.child === child) this.open.delete(id);
    });
  }

  /** Answers wait in this Mac's helper: each window's forwarder takes its own. */
  hint(): void {
    for (const { forwarder } of this.open.values()) forwarder.hint();
  }

  close(): void {
    for (const { forwarder, child } of this.open.values()) {
      child.kill();
      forwarder.close();
    }
    this.open.clear();
  }

  private start(env: Record<string, string>): ChildProcess {
    // The installed app starts itself; a development build starts Electron on this app's folder.
    const args = app.isPackaged ? [] : [app.getAppPath()];
    return this.launch(process.execPath, args, { env: { ...process.env, ...env }, stdio: 'ignore' });
  }
}
