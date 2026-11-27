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
package io.github.shiftinglabs.shifting.app.pr;

import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.abbreviate;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkSha;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

@Service
public class PullRequestTimelineService
{
    private final PrDetailStore store;

    public PullRequestTimelineService(PrDetailStore store)
    {
        this.store = requireNonNull(store, "store is null");
    }

    /**
     * Records one idempotent local event after a push has been reconciled.
     * SHAs must come from the durable push journal, never from agent prose, so
     * they are rechecked here. The pushed commits already appear in the provider's
     * timeline and the changed files in the Files tab, so the event names only
     * the push.
     */
    public void record(long hostingRepositoryId, int number, String eventKey, String actor, Instant timestamp, String expectedRemoteSha, String pushedSha)
    {
        checkArgument(hostingRepositoryId > 0 && number > 0, "Pull request identity must be positive");
        checkText(eventKey, "eventKey", 200);
        checkText(actor, "actor", 100);
        requireNonNull(timestamp, "timestamp is null");
        checkSha(expectedRemoteSha, "expectedRemoteSha");
        checkSha(pushedSha, "pushedSha");
        String body = "CI Autofix pushed " + abbreviate(pushedSha) + " over " + abbreviate(expectedRemoteSha);
        store.recordLocalTimelineEvent(hostingRepositoryId, number, new PrTimelineEvent(null, "ci_autofix", actor, timestamp, body, Optional.of(eventKey)));
    }
}
