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
import type { ModuleGraph, ModuleNode, Plugin } from 'vite';

type HotModule = ModuleNode & { lastHMRInvalidationReceived?: boolean };

/**
 * React Refresh asks Vite to invalidate a .tsx module that also exports non-components. Vite 5 answers one such
 * request per module and update, but each answer re-arms every importer it walks. Two modules that import each
 * other therefore re-arm one another, and one save updates the window until it reloads. A module that was already
 * answered stays answered for the rest of that update.
 */
export function invalidateOnce(): Plugin {
  return {
    name: 'bytequay-invalidate-once',
    apply: 'serve',
    configureServer({ moduleGraph }) {
      const invalidateModule = moduleGraph.invalidateModule.bind(moduleGraph);
      // Vite also passes an argument its public type leaves out; the rest parameter carries it through.
      moduleGraph.invalidateModule = (...args: Parameters<ModuleGraph['invalidateModule']>) => {
        const [mod, , timestamp, isHmr] = args;
        const hot: HotModule = mod;
        const answered = isHmr === true && hot.lastHMRInvalidationReceived === true && hot.lastHMRTimestamp === timestamp;
        invalidateModule(...args);
        if (answered) hot.lastHMRInvalidationReceived = true;
      };
    },
  };
}
