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
package io.github.shiftinglabs.shifting.persistence.sqlite.store;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.core.domain.CompanionRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class TestSqliteCompanionRequestStore
        extends AbstractTestTransactionalSqliteStore
{
    @Autowired
    private SqliteCompanionRequestStore store;

    @Test
    void persistsAdmissionAndConditionallySettlesWithoutLosingAnotherReservation()
    {
        CompanionRequest request = request("request", 1000);
        store.insert(request);
        assertThat(store.find("request")).contains(request);
        CompanionRequest done = request.outcome(CompanionRequest.State.COMPLETED, "Task accepted",
                Optional.of(new CompanionRequest.Result("task", "task", Optional.empty())), 2000);
        assertThat(store.replace(done, 1)).isTrue();
        assertThat(store.replace(request.outcome(CompanionRequest.State.UNCERTAIN, "unknown", Optional.empty(), 3000), 1)).isFalse();
        assertThat(store.find("request")).contains(done);
        assertThat(store.awaitingPublication(ImmutableList.of("grant"), 10_000, 10)).containsExactly(done);
        // Once acknowledged, a settled receipt never goes to iCloud again.
        assertThat(store.replace(done.published(50_000, 3000), done.revision())).isTrue();
        assertThat(store.awaitingPublication(ImmutableList.of("grant"), 10_000, 10)).isEmpty();
    }

    @Test
    void preservesCompletedResultAcrossReceiptPublication()
    {
        CompanionRequest.Result result = new CompanionRequest.Result("review", "42", Optional.of("workspace"));
        CompanionRequest started = request("review", 1000).outcome(CompanionRequest.State.COMPLETED, "Review accepted", Optional.of(result), 2000);
        store.insert(started);
        assertThat(store.find("review")).contains(started);
        assertThat(store.replace(started.published(50_000, 3000), started.revision())).isTrue();
        assertThat(store.find("review").orElseThrow().result()).contains(result);
        assertThat(store.countActive()).isZero();
    }

    @Test
    void deletesOnlySettledExpiredReceiptsAndProtectsUncertainActions()
    {
        CompanionRequest pending = request("pending", 1000);
        CompanionRequest uncertain = request("uncertain", 1000).outcome(CompanionRequest.State.UNCERTAIN, "unknown", Optional.empty(), 2000);
        CompanionRequest completed = request("completed", 1000).outcome(CompanionRequest.State.COMPLETED, "done", Optional.empty(), 2000);
        CompanionRequest action = request("action", 1000).outcome(CompanionRequest.State.COMPLETED, "sent", Optional.empty(), 2000)
                .actions(ImmutableMap.of("action", "executing"), 2001);
        ImmutableList.of(pending, uncertain, completed, action).forEach(store::insert);
        assertThat(store.countActive()).isEqualTo(1);
        store.deleteSettledBefore(3000, 10_000);
        assertThat(store.find("completed")).isEmpty();
        assertThat(store.find("pending")).isPresent();
        assertThat(store.find("uncertain")).isPresent();
        assertThat(store.find("action")).isPresent();
        store.deleteChangedBefore(2001);
        assertThat(store.find("uncertain")).isEmpty();
        assertThat(store.find("action")).isPresent();
        assertThat(store.find("pending")).isEmpty();
    }

    private static CompanionRequest request(String id, long now)
    {
        return new CompanionRequest(id, "grant", "phone", "mac", "a".repeat(64), "b".repeat(64), "e30=", now + 100, now, now, 1,
                CompanionRequest.State.ACCEPTED, "accepted", Optional.empty(), ImmutableMap.of(), 0, 0, 0);
    }
}
