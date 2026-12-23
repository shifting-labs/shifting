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
import type { Plugin } from 'vite';

/**
 * In development the app reads the @shifting packages from their source. `npm start` builds them before Vite opens, so a commit that
 * landed in between, or later, left new app code importing from an old build: one missing export blanks the window.
 */
export function workspaceSource(): Plugin {
  return {
    name: 'shifting-workspace-source',
    config: (_config, { mode }) => mode !== 'development' ? undefined : {
      resolve: {
        alias: [
          { find: '@shifting/jira/styles.css', replacement: join(__dirname, 'plugins/jira/src/renderer/jira.css') },
          { find: /^@shifting\/ui\//, replacement: join(__dirname, 'packages/ui/src/') },
          { find: /^@shifting\/([^/]+)\//, replacement: join(__dirname, 'plugins/$1/src/') },
        ],
      },
    },
  };
}
