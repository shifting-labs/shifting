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
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestPullRequestTimelineService
{
    @Test
    void namesOnlyThePushedAndReplacedCommits()
    {
        PrDetailStore store = mock(PrDetailStore.class);
        when(store.recordLocalTimelineEvent(eq(5L), eq(42), any())).thenAnswer(invocation -> invocation.getArgument(2));
        PullRequestTimelineService service = new PullRequestTimelineService(store);

        service.record(5L, 42, "ci-autofix:run:attempt:sha", "author", Instant.parse("2026-08-18T00:00:00Z"), "a".repeat(40), "b".repeat(40));

        ArgumentCaptor<PrTimelineEvent> event = ArgumentCaptor.forClass(PrTimelineEvent.class);
        verify(store).recordLocalTimelineEvent(eq(5L), eq(42), event.capture());
        assertThat(event.getValue().body()).isEqualTo("CI Autofix pushed bbbbbbb over aaaaaaa");
        assertThat(event.getValue().localEventKey()).contains("ci-autofix:run:attempt:sha");
    }
}
