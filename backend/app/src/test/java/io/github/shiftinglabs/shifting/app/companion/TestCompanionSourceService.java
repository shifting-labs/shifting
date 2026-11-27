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
package io.github.shiftinglabs.shifting.app.companion;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.domain.CompanionSourceRevision;
import io.github.shiftinglabs.shifting.core.store.CompanionSourceStore;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.ACCOUNT;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.MAC;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TestCompanionSourceService
{
    @Test
    void exposesAConcurrentAdvanceWithoutRelabelingTheOlderCheckpoint()
            throws Exception
    {
        var fixture = new CompanionRequestsFixture();
        var store = mock(CompanionSourceStore.class);
        var epoch = UUID.randomUUID();
        var previous = new CompanionSourceRevision(epoch, 3);
        var current = new CompanionSourceRevision(epoch, 4);
        when(store.awaitingPublication(ACCOUNT, NOW, 32)).thenReturn(ImmutableList.of());
        when(store.checkpoint(ACCOUNT)).thenReturn(Optional.of(new CompanionSourceStore.Checkpoint(previous, ImmutableList.of())));
        when(store.current()).thenReturn(current);
        when(fixture.pairing.publishing(any())).thenAnswer(call -> call.<Function<CompanionHttpContract.State, Object>>getArgument(0).apply(fixture.pairing.state()));
        var response = new CompanionSourceService(fixture.pairing, store, fixture.clock).current();
        assertThat(response.current()).isEqualTo(current);
        assertThat(response.checkpoint().orElseThrow().source()).isEqualTo(previous);
        assertThat(response.macId()).isEqualTo(MAC);
    }

    @Test
    void acknowledgesOnlyTheCurrentMacAndAccount()
            throws Exception
    {
        var fixture = new CompanionRequestsFixture();
        var store = mock(CompanionSourceStore.class);
        when(fixture.pairing.publishing(any())).thenAnswer(call -> call.<Function<CompanionHttpContract.State, Object>>getArgument(0).apply(fixture.pairing.state()));
        var service = new CompanionSourceService(fixture.pairing, store, fixture.clock);
        var wrong = new CompanionSourceContract.Acknowledgements(UUID.randomUUID().toString(), ACCOUNT, ImmutableList.of());
        assertThatThrownBy(() -> service.acknowledge(wrong)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(store);
    }
}
