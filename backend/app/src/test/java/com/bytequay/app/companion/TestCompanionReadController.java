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
package com.bytequay.app.companion;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TestCompanionReadController
{
    private final CompanionPairingService pairing = mock(CompanionPairingService.class);
    private final CompanionCatalogService catalog = mock(CompanionCatalogService.class);
    private final CompanionConversationReader conversations = mock(CompanionConversationReader.class);
    private final CompanionWorkReader work = mock(CompanionWorkReader.class);
    private final CompanionPullRequestReader pullRequests = mock(CompanionPullRequestReader.class);
    private final CompanionReadController controller = new CompanionReadController(pairing, catalog, conversations, work, pullRequests, mock(CompanionPullRequestRefresh.class));

    @Test
    void everyReadRequiresEnabledAccessAndAnActivePhoneGrant()
    {
        when(pairing.state()).thenReturn(CompanionHttpContract.State.empty());
        assertThatThrownBy(controller::catalog).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(controller::conversations).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> controller.pullRequests("workspace", 1, 10)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> controller.messages("conversation", 10)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> controller.workItems("workspace")).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> controller.taskResults("workspace")).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> controller.pullRequest("workspace", 7)).isInstanceOf(ResponseStatusException.class);
        when(pairing.state()).thenReturn(enabled(ImmutableList.of()));
        assertThatThrownBy(controller::catalog).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(catalog, conversations, work, pullRequests, mock(CompanionPullRequestRefresh.class));

        String id = "11111111-1111-4111-8111-111111111111";
        CompanionHttpContract.Grant grant = new CompanionHttpContract.Grant(1, id, id, id, "a".repeat(64), "Mac", "YQ==", id, "iPhone", "YQ==", 1, 1000, 1, "active");
        when(pairing.state()).thenReturn(enabled(ImmutableList.of(grant.revoke(2, 2))));
        assertThatThrownBy(controller::catalog).isInstanceOf(ResponseStatusException.class);
        when(pairing.state()).thenReturn(enabled(ImmutableList.of(grant)));
        controller.catalog();
        verify(catalog).catalog();
    }
    private static CompanionHttpContract.State enabled(List<CompanionHttpContract.Grant> grants)
    {
        return new CompanionHttpContract.State(1, true, Optional.of("11111111-1111-4111-8111-111111111111"), Optional.of("a".repeat(64)),
                Optional.of("Mac"), Optional.of("YQ=="), 1, Optional.empty(), Optional.empty(), grants);
    }
}
