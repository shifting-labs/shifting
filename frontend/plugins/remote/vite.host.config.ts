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
import { resolve } from 'node:path';
import { defineConfig } from 'vite';

// A task host's phone part, host/main.ts, bundled into one file for plain Node: the host image runs it beside the backend.
export default defineConfig({
  build: {
    ssr: resolve(__dirname, 'host/main.ts'),
    outDir: resolve(__dirname, 'dist-host'),
    emptyOutDir: true,
    target: 'node22',
    rollupOptions: { output: { entryFileNames: 'shifting-host.mjs', format: 'es' } },
  },
  ssr: { noExternal: true },
});
