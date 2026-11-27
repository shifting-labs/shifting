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
package io.github.shiftinglabs.shifting.app.assistant;

import io.github.shiftinglabs.shifting.core.domain.AssistantReceipt.Operation;

/** Additional authority for a persisted external message. Missing mobile origin must never become desktop authority. */
public interface AssistantActionGuard
{
    void before(String messageKey, String actionKey, Operation operation, String target);

    void after(String messageKey, String actionKey, boolean completed);

    void refused(String messageKey, String actionKey);

    void finished(String messageKey);

    void retry(String messageKey);

    void pullRequest(String messageKey, Operation operation, String workspaceId, long accountId, int number, String head);

    /** Only a failed authority check before an external operation may use this resolution. */
    final class Refused
            extends IllegalStateException
    {
        public Refused(String message)
        {
            super(message);
        }
    }
}
