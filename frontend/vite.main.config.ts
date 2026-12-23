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
import { join } from 'node:path';
import { defineConfig } from 'vite';
import { passkeyKeychainGroup } from './forge.signing';
import { workspaceSource } from './workspaceSource';

// A client-only build, Linux's, opens no terminal, so it has the stand-in in node-pty's place: node-pty ships prebuilds for macOS
// and Windows only.
const clientOnly = process.env.SHIFTING_CLIENT_ONLY === '1';

// https://vitejs.dev/config
export default defineConfig({
  plugins: [workspaceSource()],
  define: {
    __SHIFTING_JIRA_AUTH_URL__: JSON.stringify(process.env.SHIFTING_JIRA_AUTH_URL?.trim() ?? ''),
    __SHIFTING_SIGNED_RELEASE__: process.env.SHIFTING_SIGN_RELEASE === '1',
    __SHIFTING_PASSKEY_KEYCHAIN_GROUP__: JSON.stringify(passkeyKeychainGroup()),
  },
  ...clientOnly ? { resolve: { alias: { 'node-pty': join(__dirname, 'src', 'noTerminal.ts') } } } : {},
  // A native module loads from node_modules at runtime; bundling it would lose its prebuilds.
  build: { rollupOptions: { external: clientOnly ? [] : ['node-pty'] } },
});
