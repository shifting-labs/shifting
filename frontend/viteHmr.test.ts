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
import { mkdtemp, realpath, rm, writeFile } from 'node:fs/promises';
import type { AddressInfo } from 'node:net';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createServer, type Plugin } from 'vite';
import { expect, it } from 'vitest';
import { invalidateOnce } from './viteHmr';

const STORM = 40;

/** Counts the updates one reload causes when every updated module asks to be invalidated, as React Refresh does. */
async function updatesAfterReload(plugins: Plugin[]): Promise<number> {
  // Vite serves only files under its root, and resolves the temporary directory's symlink first.
  const root = await realpath(await mkdtemp(join(tmpdir(), 'bytequay-hmr-')));
  await writeFile(join(root, 'a.ts'), "import './b.ts';\nif (import.meta.hot) import.meta.hot.accept();\n");
  await writeFile(join(root, 'b.ts'), "import './a.ts';\nif (import.meta.hot) import.meta.hot.accept();\n");
  const server = await createServer({
    configFile: false, root, logLevel: 'silent', plugins, optimizeDeps: { noDiscovery: true }, server: { host: '127.0.0.1', port: 0, watch: null },
  });
  try {
    await server.listen();
    await server.transformRequest('/a.ts');
    await server.transformRequest('/b.ts');
    const { port } = server.httpServer?.address() as AddressInfo;
    const socket = new WebSocket(`ws://127.0.0.1:${port}/?token=${server.config.webSocketToken}`, 'vite-hmr');
    let updates = 0;
    await new Promise<void>((resolve, reject) => {
      let quiet: ReturnType<typeof setTimeout> | undefined;
      socket.onerror = () => reject(new Error('The HMR socket failed'));
      socket.onmessage = (event) => {
        const message = JSON.parse(String(event.data)) as { type: string; updates?: { path: string }[] };
        if (message.type === 'connected') {
          const changed = server.moduleGraph.urlToModuleMap.get('/a.ts');
          if (changed === undefined) return reject(new Error('a.ts was not loaded'));
          void server.reloadModule(changed);
        }
        if (message.type !== 'update') return;
        updates++;
        clearTimeout(quiet);
        if (updates >= STORM) return resolve();
        quiet = setTimeout(resolve, 500);
        for (const update of message.updates ?? []) {
          socket.send(JSON.stringify({ type: 'custom', event: 'vite:invalidate', data: { path: update.path, message: 'incompatible export' } }));
        }
      };
    });
    socket.close();
    return updates;
  } finally {
    await server.close();
    await rm(root, { recursive: true, force: true });
  }
}

it('stops an invalidation storm between two modules that import each other', async () => {
  // Vite's own behavior, kept as the reason for the plugin: when this stops storming, the plugin can go.
  expect(await updatesAfterReload([])).toBe(STORM);
  // The reload, then one answer for each of the two modules.
  expect(await updatesAfterReload([invalidateOnce()])).toBe(3);
});
