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
package io.github.shiftinglabs.shifting.app.web.agent;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.agenda.AgendaService;
import io.github.shiftinglabs.shifting.core.domain.FetchedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.HandledAction;
import io.github.shiftinglabs.shifting.core.domain.PrRawDetail;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.PrTimelinePayload;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail.CiStatus;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PrViewStateStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/** A pull request the user reviewed and its author pushed to again, with the real stores and the real clock. */
class TestReReviewPick
        extends AbstractTestAgentHttpApi
{
    private static final int NUMBER = 4141;
    private static final String REF = "pr:" + REPOSITORY + "#" + NUMBER;

    @Autowired
    private AgendaService agenda;

    @Autowired
    private PrDetailStore details;

    @Autowired
    private PrViewStateStore viewStates;

    /** The details are read again minutes after a check changes; until then the pick must stay where the user saw it. */
    @Test
    void staysWhileItsDetailsWaitToBeReadAgain()
    {
        when(credentials.cachedLogin()).thenReturn(Optional.of("contributor"));
        Instant now = Instant.now();
        Instant reviewed = now.minusSeconds(3600);
        Instant pushed = now.minusSeconds(1800);
        saveListed(REPOSITORY, ImmutableList.of(new FetchedPullRequest((long) NUMBER, REPOSITORY, NUMBER, "Retry failed deletes", "riley",
                "https://github.com/" + REPOSITORY + "/pull/" + NUMBER, now.minusSeconds(7200), pushed, PullRequest.Origin.OTHER, ImmutableList.of(), ImmutableMap.of(),
                false, "open", null, null, ImmutableList.of(), true, "clean", "retry-deletes")));
        long id = pullRequests.findIdByRepoAndNumber(REPOSITORY, NUMBER).orElseThrow();
        viewStates.markReviewed(id, HandledAction.COMMENTED, "a".repeat(40), reviewed);
        checks(id, pushed, CiStatus.PENDING);
        details.saveDiscussion(id, detail(pushed), pushed);
        assertThat(queue()).contains(REF);

        // Its checks finish. Nothing about the review changed, and its details are not read again yet.
        checks(id, pushed, CiStatus.FAILING);
        assertThat(queue()).contains(REF);

        details.saveDiscussion(id, detail(pushed), pushed);
        assertThat(queue()).contains(REF);
    }

    private List<String> queue()
    {
        return agenda.today(Optional.empty()).waiting().stream().map(waiting -> waiting.item().ref()).toList();
    }

    private void checks(long id, Instant pushed, CiStatus status)
    {
        pullRequests.updateEnrichment(id, pushed, Optional.of(status), 12, 3, 0, true, "clean", pushed, "retry-deletes", ImmutableList.of(), PullRequest.Origin.OTHER,
                Optional.empty(), Optional.empty(), ImmutableMap.of("summary", "checks " + status));
    }

    private static StoredPrDetail detail(Instant pushed)
    {
        PrRawDetail raw = new PrRawDetail("Retry failed deletes", "https://github.com/" + REPOSITORY + "/pull/" + NUMBER, "open", "riley", "", pushed.minusSeconds(5400), pushed,
                null, "", ImmutableList.of(), ImmutableMap.of(), ImmutableList.of(), null, false, true, "clean", 12, 3, 1, 0, ImmutableList.of(), "b".repeat(40),
                "retry-deletes", "main");
        PrTimelineEvent commit = new PrTimelineEvent(1L, "committed", "riley", pushed, null,
                PrTimelinePayload.builder().commitSha("b".repeat(40)).commitMessage("Cap the retries").build(), Optional.empty());
        return new StoredPrDetail(raw, ImmutableList.of(), ImmutableList.of(commit), ImmutableList.of(), ImmutableList.of(), false);
    }
}
