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
import { backendJson } from '../../../src/backendJson';
import { CompanionHost } from '../../../src/companion/CompanionHost';
import { HelperClient } from '../../../src/companion/HelperClient';
import packageInfo from '../package.json';

// A task host's phone part: the desktop's own CompanionHost in plain Node, with the host's link helper in place of the Mac's and the
// backend on 127.0.0.1. shifting-host starts it once the backend answers, with what it needs in the environment.

function setting(name: string): string {
  const value = process.env[name]?.trim();
  if (!value) throw new Error(`${name} is not set.`);
  return value;
}

const backend = `http://127.0.0.1:${process.env.SERVER_PORT ?? '9527'}/agent/companion`;
const name = process.env.SHIFTING_HOST_NAME?.trim() || 'Cloud host';
const server = { host: setting('SHIFTING_SERVER_HOST'), email: setting('SHIFTING_HOST_EMAIL'), name };
const helper = new HelperClient(setting('SHIFTING_HOST_LINK'), undefined, undefined, undefined,
  { SHIFTING_HOST_LINK_DIR: setting('SHIFTING_HOST_LINK_DIR'), SHIFTING_SERVER_URL: setting('SHIFTING_SERVER_URL') });
let message: string | null = null;
const companion = new CompanionHost({
  helper,
  backend: (suffix, body) => backendJson(`${backend}${suffix}`, body === undefined ? undefined
    : { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) }),
  changed: view => {
    if (view.message !== message && view.message !== null) console.log(view.message);
    message = view.message;
  },
  mac: () => Promise.resolve({ model: null, version: packageInfo.version }),
  // A host has no screen to bring a task up on.
  openTask: () => undefined,
});
helper.onCloudChange = () => companion.cloudHint();
helper.onLinkChange = () => companion.linkHint();

/** Where joining the server stands, said once each time it changes, so its owner sees the digits their device compares. */
let said = '';
async function sayServerState(): Promise<void> {
  const status = (await helper.request('serverStatus')).server as { state?: string; digits?: string } | undefined;
  const line = status?.state === 'waiting' ? `Asked to join ${server.host} as ${server.email}. ` + (status.digits === undefined
    ? 'Open Settings → Remote server on one of your devices.' : `Approve it there only if it shows ${status.digits.slice(0, 3)} ${status.digits.slice(3)}.`)
    : status?.state === 'connected' ? `Connected to ${server.host}.` : `Joining ${server.host}: ${status?.state ?? 'not set'}.`;
  if (line !== said) console.log(line);
  said = line;
}

async function main(): Promise<void> {
  const view = await companion.read();
  if (!view.enabled) await companion.enable(name);
  else if (view.macName !== name) await companion.rename(name);
  const current = (await helper.request('serverStatus')).server as { host?: string; email?: string } | undefined;
  if (current?.host !== server.host || current.email !== server.email) await helper.request('configureServer', server);
  await companion.start();
  setInterval(() => void sayServerState().catch(() => undefined), 5_000);
  await sayServerState();
}

for (const signal of ['SIGTERM', 'SIGINT'] as const) {
  process.on(signal, () => {
    companion.stop();
    process.exit(0);
  });
}
main().catch(failure => {
  console.error(`The host's phone part could not start: ${failure instanceof Error ? failure.message : String(failure)}`);
  process.exit(1);
});
