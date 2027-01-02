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
package io.github.shiftinglabs.shifting.agent.core;

import io.github.shiftinglabs.shifting.agent.spi.CodeQuery;

/** Application-owned access to the same worktree language services used by the editor. */
public interface CodeQueryService
{
    /**
     * @param mayOpenEditor whether the editor may be started for it. That builds the checkout's code with the user's own rights, outside every sandbox,
     *         so for code under review only the user opens it
     */
    String query(TaskWorktree worktree, CodeQuery query, boolean mayOpenEditor);
}
