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
import { defineConfig, type Plugin } from 'vite';
import react from '@vitejs/plugin-react';
import { resolve } from 'node:path';
import { encodingDetector, textmateImports } from './ideBuild';
import { invalidateOnce } from './viteHmr';
import { workspaceSource } from './workspaceSource';

/**
 * The app's pages run their own scripts and no others, so what a message, a pull request or a page brings along can't run in them.
 * Only once built: the dev server puts scripts of its own into the page.
 */
const ownScriptsOnly: Plugin = {
  name: 'shifting-own-scripts-only',
  apply: 'build',
  transformIndexHtml: () => [{
    tag: 'meta', injectTo: 'head-prepend',
    attrs: { 'http-equiv': 'Content-Security-Policy', content: "script-src 'self'; object-src 'none'; base-uri 'none'" },
  }],
};

// https://vitejs.dev/config
export default defineConfig(async () => ({
  cacheDir: 'node_modules/.vite/main',
  // Tailwind's plugin ships only as an ES module, which this CommonJS config cannot import statically.
  plugins: [react(), (await import('@tailwindcss/vite')).default(), encodingDetector(), textmateImports(), invalidateOnce(), workspaceSource(), ownScriptsOnly],
  // Forge keeps symlinks, which serves the @shifting workspace packages as npm deps under an optimizer hash that a rebuild
  // does not change, so Chromium's immutable cache kept an old copy and blanked the window. Real paths make them watched source.
  resolve: { preserveSymlinks: false },
  // What only those packages import still needs pre-bundling; finding it later would reload the page.
  optimizeDeps: { include: ['react/jsx-runtime', 'radix-ui', 'cn', 'class-variance-authority'] },
  build: { rollupOptions: { input: { main: resolve(__dirname, 'index.html'), notices: resolve(__dirname, 'notices.html') } } },
  server: {
    host: '127.0.0.1',
  },
}));
