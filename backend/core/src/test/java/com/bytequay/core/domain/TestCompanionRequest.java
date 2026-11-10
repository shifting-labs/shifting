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
package com.bytequay.core.domain;

import com.google.common.collect.ImmutableMap;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestCompanionRequest
{
    @Test
    void confirmedPullRequestOutcomeRequiresItsResourceAndCompletedReceipt()
    {
        CompanionRequest.Result result = new CompanionRequest.Result("pullRequest", "42", Optional.of("workspace"), Optional.of("mergeQueued"));
        CompanionRequest accepted = new CompanionRequest("request", "grant", "phone", "mac", "a".repeat(64), "b".repeat(64), "e30=", 2000, 1000, 1000, 1,
                CompanionRequest.State.ACCEPTED, "accepted", Optional.empty(), ImmutableMap.of(), 0, 0, 0);
        assertThat(accepted.outcome(CompanionRequest.State.COMPLETED, "queued", Optional.of(result), 1500).result()).contains(result);
        assertThatThrownBy(() -> accepted.outcome(CompanionRequest.State.UNCERTAIN, "unknown", Optional.of(result), 1500)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CompanionRequest.Result("task", "42", Optional.of("workspace"), Optional.of("merged"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CompanionRequest.Result("pullRequest", "42", Optional.empty(), Optional.of("merged"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CompanionRequest.Result("pullRequest", "42", Optional.of("workspace"), Optional.of("success"))).isInstanceOf(IllegalArgumentException.class);
        assertThat(new CompanionRequest.Result("task", "task", Optional.empty()).outcome()).isEmpty();
    }
}
