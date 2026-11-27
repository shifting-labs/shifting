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
import io.github.shiftinglabs.shifting.agent.core.store.AgentTaskStore;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.AssistantContext;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.AssistantMessage;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.PullRequestTarget;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.Request;
import io.github.shiftinglabs.shifting.core.domain.AgendaTarget;
import io.github.shiftinglabs.shifting.core.domain.AssistantItem;
import io.github.shiftinglabs.shifting.core.domain.AssistantReceipt;
import io.github.shiftinglabs.shifting.core.hosting.HostingPullRequest;
import io.github.shiftinglabs.shifting.core.hosting.WorkspaceHostingBinding;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.MESSAGE_PREFIX;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.ACCOUNT;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.ID;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.INVITE;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.MAC;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.NOW;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestsFixture.PHONE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestCompanionNavigationReader
{
    private final WorkspaceStore workspaces = mock(WorkspaceStore.class);
    private final PullRequestStore pulls = mock(PullRequestStore.class);

    @Test
    void bindsOpenToItsOriginalPhoneMacAccountAndStableRepositoryIdentity()
            throws Exception
    {
        CompanionRequestsFixture test = fixture();
        CompanionNavigationReader reader = reader(test);
        AssistantItem receipt = pullReceipt();
        var navigation = reader.navigation(receipt).orElseThrow();
        assertThat(navigation.requestId()).isEqualTo(ID);
        assertThat(navigation.grantId()).isEqualTo(INVITE);
        assertThat(navigation.phoneId()).isEqualTo(PHONE);
        assertThat(navigation.macId()).isEqualTo(MAC);
        assertThat(navigation.accountScope()).isEqualTo(ACCOUNT);
        assertThat(navigation.target().hostingAccountId()).contains(7L);
        assertThat(navigation.target().hostingRepositoryId()).contains(9L);
        assertThat(navigation.target().number()).contains(4);
        assertThat(CompanionRequestsFixture.MAPPER.writeValueAsString(navigation)).doesNotContain("payload", "signature", "companion:", "https:", "session");
        when(workspaces.findHostingBinding("workspace")).thenReturn(Optional.of(new WorkspaceHostingBinding("workspace", 8, 9, Optional.empty())));
        assertThat(reader.navigation(receipt)).isEmpty();
        when(workspaces.findHostingBinding("workspace")).thenReturn(Optional.of(new WorkspaceHostingBinding("workspace", 7, 10, Optional.empty())));
        assertThat(reader.navigation(receipt)).isEmpty();
    }

    @Test
    void missingOrRevokedOriginCannotBecomeNavigationForAnotherDevice()
            throws Exception
    {
        CompanionRequestsFixture test = fixture();
        CompanionNavigationReader reader = reader(test);
        AssistantItem otherConversation = AssistantItem.receipt(PHONE, test.clock.instant(), "Opened pull request", pullReceipt().receipt().orElseThrow(), MESSAGE_PREFIX + ID);
        assertThat(reader.navigation(otherConversation)).isEmpty();
        assertThat(reader.navigation(AssistantItem.receipt(ID, test.clock.instant(), "Opened pull request", pullReceipt().receipt().orElseThrow()))).isEmpty();
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Revoked")).when(test.pairing).authorized(anyString(), any());
        assertThat(reader.navigation(pullReceipt())).isEmpty();
        test.rows.clear();
        assertThat(reader.navigation(pullReceipt())).isEmpty();
    }

    @Test
    void projectsOnlySupportedTypedPagesAndNeverAnArbitraryPath()
            throws Exception
    {
        CompanionRequestsFixture test = fixture();
        CompanionNavigationReader reader = reader(test);
        assertThat(reader.navigation(page(test, "recent")).orElseThrow().target().page()).contains("recent");
        assertThat(reader.navigation(page(test, "workspaces/workspace/tasks")).orElseThrow().target().section()).contains("tasks");
        assertThat(reader.navigation(page(test, "https://example.com"))).isEmpty();
        assertThat(reader.navigation(page(test, "/private/worktree"))).isEmpty();
        assertThat(reader.navigation(page(test, "settings/models"))).isEmpty();
    }

    private CompanionNavigationReader reader(CompanionRequestsFixture test)
    {
        when(workspaces.isWatched("workspace")).thenReturn(true);
        when(workspaces.findHostingBinding("workspace")).thenReturn(Optional.of(new WorkspaceHostingBinding("workspace", 7, 9, Optional.empty())));
        when(pulls.findHostingIdentity(5)).thenReturn(Optional.of(new HostingPullRequest(5, 9, 4)));
        return new CompanionNavigationReader(test.ledger, test.pairing, workspaces, pulls, mock(AgentTaskStore.class));
    }

    private static CompanionRequestsFixture fixture()
            throws Exception
    {
        CompanionRequestsFixture test = new CompanionRequestsFixture();
        Request request = new Request(1, ID, PHONE, MAC, ACCOUNT, NOW, NOW + 1000,
                new AssistantMessage(ID, "open the pull request", new AssistantContext(ImmutableList.of("pr:example/project#4"), Optional.empty(),
                        ImmutableList.of(new PullRequestTarget("workspace", "7", 4, "a".repeat(40))))));
        test.service.accept(CompanionRequestsFixture.signed(request));
        return test;
    }

    private static AssistantItem pullReceipt()
    {
        return AssistantItem.receipt(ID, Instant.ofEpochMilli(NOW), "Opened pull request",
                AssistantReceipt.done(AssistantReceipt.Operation.OPEN, Optional.of(AgendaTarget.pull(5, "example/project", 4, Optional.of("workspace")))), MESSAGE_PREFIX + ID);
    }

    private static AssistantItem page(CompanionRequestsFixture test, String path)
    {
        return AssistantItem.receipt(ID, test.clock.instant(), "Opened page", new AssistantReceipt(AssistantReceipt.Operation.OPEN, AssistantReceipt.Outcome.DONE,
                Optional.empty(), Optional.empty(), Optional.of(path), Optional.empty(), Optional.empty(), Optional.empty()), MESSAGE_PREFIX + ID);
    }
}
