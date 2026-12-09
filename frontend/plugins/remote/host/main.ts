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
import { spawnSync } from 'node:child_process';
import { rmSync } from 'node:fs';
import { createConnection, createServer, type Socket } from 'node:net';
import { createInterface } from 'node:readline/promises';
import { backendJson } from '../../../src/backendJson';
import { CompanionHost } from '../../../src/companion/CompanionHost';
import type { CompanionView } from '../../../src/companion/contracts';
import { HelperClient } from '../../../src/companion/HelperClient';
import packageInfo from '../package.json';

// A task host's phone part: the desktop's own CompanionHost in plain Node, with the host's link helper in place of the Mac's and the
// backend on 127.0.0.1. shifting-host starts it once the backend answers, with what it needs in the environment. `pair` instead asks
// the running phone part for a pairing code, through a socket in the data folder, and approves the phone that answers it.

function setting(name: string): string {
  const value = process.env[name]?.trim();
  if (!value) throw new Error(`${name} is not set.`);
  return value;
}

/** The pairing link a phone opens, as its camera reads it from the code: the server and the host to pair with. */
export function pairingLink(server: string, hostID: string): string {
  return `shifting://pair?server=${encodeURIComponent(server)}&host=${encodeURIComponent(hostID)}`;
}

type Message = { pair?: true; approve?: { invitationID: string; claimID: string } };

async function serve(): Promise<void> {
  const backend = `http://127.0.0.1:${process.env.SERVER_PORT ?? '9527'}/agent/companion`;
  const name = process.env.SHIFTING_HOST_NAME?.trim() || 'Cloud host';
  const server = { host: setting('SHIFTING_SERVER_HOST'), email: setting('SHIFTING_HOST_EMAIL'), name };
  const control = setting('SHIFTING_HOST_CONTROL');
  const helper = new HelperClient(setting('SHIFTING_HOST_LINK'), undefined, undefined, undefined,
    { SHIFTING_HOST_LINK_DIR: setting('SHIFTING_HOST_LINK_DIR'), SHIFTING_SERVER_URL: setting('SHIFTING_SERVER_URL') });
  const watchers = new Set<(view: CompanionView) => void>();
  let message: string | null = null;
  const companion = new CompanionHost({
    helper,
    backend: (suffix, body) => backendJson(`${backend}${suffix}`, body === undefined ? undefined
      : { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) }),
    changed: view => {
      if (view.message !== message && view.message !== null) console.log(view.message);
      message = view.message;
      for (const watcher of watchers) watcher(view);
    },
    mac: () => Promise.resolve({ model: null, version: packageInfo.version }),
    // A host has no screen to bring a task up on.
    openTask: () => undefined,
  });
  helper.onCloudChange = () => companion.cloudHint();
  helper.onLinkChange = () => companion.linkHint();

  /** Where joining the server stands, said once each time it changes, so the admin learns the request to approve. */
  let said = '';
  const sayServerState = async (): Promise<void> => {
    const status = (await helper.request('serverStatus')).server as { state?: string; requestCode?: string } | undefined;
    const line = status?.state === 'waiting' ? `Asked to join ${server.host} as ${server.email}. Approve request ${status.requestCode} on the admin's Mac, `
      + `or with: docker compose exec server shifting-server approve ${status.requestCode}`
      : status?.state === 'connected' ? `Connected to ${server.host}.` : `Joining ${server.host}: ${status?.state ?? 'not set'}.`;
    if (line !== said) console.log(line);
    said = line;
  };

  /** One `shifting-host pair` at a time: a new code, the phone whose code matched, and the owner's approval. */
  const answer = async (socket: Socket, request: Message): Promise<void> => {
    const write = (value: object) => socket.write(`${JSON.stringify(value)}\n`);
    if (request.pair) {
      const view = await companion.invite();
      const identity = (await helper.request('identity', { macName: name })).identity as { macID: string };
      if (view.invitation === null) throw new Error(view.message ?? 'No pairing code could be made.');
      write({ code: view.invitation.code, expiresAt: view.invitation.expiresAt, link: pairingLink(server.host, identity.macID) });
      // Each phone once: the view changes many times while its claim waits.
      let asked: string | null = null;
      const watcher = (next: CompanionView) => {
        if (next.pendingPhone === null || next.pendingPhone.claimID === asked) return;
        asked = next.pendingPhone.claimID;
        write({ phone: next.pendingPhone });
      };
      watchers.add(watcher);
      socket.once('close', () => watchers.delete(watcher));
    }
    else if (request.approve) {
      await companion.approve(request.approve.invitationID, request.approve.claimID);
      write({ approved: true });
    }
  };
  rmSync(control, { force: true });
  createServer(socket => {
    let held = '';
    socket.on('data', chunk => {
      held += chunk.toString('utf8');
      if (held.length > 4096) socket.destroy();
      for (let newline = held.indexOf('\n'); newline >= 0; newline = held.indexOf('\n')) {
        const line = held.slice(0, newline);
        held = held.slice(newline + 1);
        void answer(socket, JSON.parse(line) as Message).catch(failure => socket.end(`${JSON.stringify({ error: failure instanceof Error ? failure.message : String(failure) })}\n`));
      }
    });
    socket.on('error', () => undefined);
  }).listen(control);

  const view = await companion.read();
  if (!view.enabled) await companion.enable(name);
  else if (view.macName !== name) await companion.rename(name);
  const current = (await helper.request('serverStatus')).server as { host?: string; email?: string } | undefined;
  if (current?.host !== server.host || current.email !== server.email) await helper.request('configureServer', server);
  await companion.start();
  setInterval(() => void sayServerState().catch(() => undefined), 5_000);
  await sayServerState();
  for (const signal of ['SIGTERM', 'SIGINT'] as const) {
    process.on(signal, () => {
      companion.stop();
      process.exit(0);
    });
  }
}

/** `shifting-host pair`: shows a code for a phone, as a QR code its camera opens and as six digits, and asks before approving. */
async function pair(): Promise<void> {
  const socket = createConnection(setting('SHIFTING_HOST_CONTROL'));
  const prompt = createInterface({ input: process.stdin, output: process.stdout });
  socket.write(`${JSON.stringify({ pair: true })}\n`);
  let held = '';
  let ends = 0;
  const finish = (line: string, status: number) => {
    console.log(line);
    prompt.close();
    socket.destroy();
    process.exit(status);
  };
  setInterval(() => { if (ends > 0 && Date.now() > ends) finish('The code ended. Run shifting-host pair again for a new one.', 1); }, 1_000).unref();
  socket.on('error', () => finish("The host's phone part isn't running.", 1));
  socket.on('data', chunk => {
    held += chunk.toString('utf8');
    for (let newline = held.indexOf('\n'); newline >= 0; newline = held.indexOf('\n')) {
      const reply = JSON.parse(held.slice(0, newline)) as { error?: string; code?: string; expiresAt?: number; link?: string; approved?: true;
        phone?: { invitationID: string; claimID: string; name: string; fingerprint: string } };
      held = held.slice(newline + 1);
      if (reply.error) finish(reply.error, 1);
      if (reply.code && reply.link && reply.expiresAt) {
        ends = reply.expiresAt;
        const qr = spawnSync('qrencode', ['-t', 'ANSIUTF8', reply.link], { encoding: 'utf8' });
        if (qr.status === 0) console.log(qr.stdout);
        console.log(`Scan this with the iPhone's camera, or open ${reply.link} on it.`);
        console.log(`Then type ${reply.code.slice(0, 3)} ${reply.code.slice(3)} on the phone. The code ends in five minutes.`);
      }
      if (reply.phone) {
        const phone = reply.phone;
        void prompt.question(`Approve "${phone.name}" (${phone.fingerprint})? [y/N] `).then(yes => {
          if (/^y(es)?$/i.test(yes.trim())) socket.write(`${JSON.stringify({ approve: { invitationID: phone.invitationID, claimID: phone.claimID } })}\n`);
          else finish('Not approved. The code ends on its own.', 1);
        });
      }
      if (reply.approved) finish('Approved. The phone finishes pairing on its own.', 0);
    }
  });
}

const run = process.argv[2] === 'pair' ? pair : serve;
run().catch(failure => {
  console.error(failure instanceof Error ? failure.message : String(failure));
  process.exit(1);
});
