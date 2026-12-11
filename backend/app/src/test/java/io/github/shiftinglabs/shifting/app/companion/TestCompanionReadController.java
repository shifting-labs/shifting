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

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class TestCompanionReadController
{
    private final CompanionPairingService pairing = mock(CompanionPairingService.class);
    private final CompanionCatalogService catalog = mock(CompanionCatalogService.class);
    private final CompanionConversationReader conversations = mock(CompanionConversationReader.class);
    private final CompanionWorkReader work = mock(CompanionWorkReader.class);
    private final CompanionPullRequestReviewReader reviews = mock(CompanionPullRequestReviewReader.class);
    private final CompanionPullRequestRefresh refresh = mock(CompanionPullRequestRefresh.class);
    private final CompanionOpenTaskReader openTasks = mock(CompanionOpenTaskReader.class);
    private final CompanionPullRequestReader pullRequests = mock(CompanionPullRequestReader.class);
    private final CompanionGitHubReader gitHub = mock(CompanionGitHubReader.class);
    private final CompanionReadController controller = new CompanionReadController(pairing, catalog, conversations, work, reviews, refresh, mock(CompanionJiraReader.class),
            openTasks, mock(CompanionRepositoryReader.class), pullRequests, gitHub);

    @Test
    void everyReadRequiresAPairedPhone()
    {
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT)).when(pairing).requirePaired();
        assertThatThrownBy(controller::catalog).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(controller::conversations).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> controller.messages("conversation", 10)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> controller.workItems("workspace")).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> controller.taskResults("workspace")).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> controller.review(7, "workspace", "a".repeat(40), 1, 20)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> controller.openTasks(1, 20, Optional.empty())).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> controller.pullRequests("workspace", 1, 30)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> controller.pullRequest(7, "workspace")).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> controller.discussion(7, "workspace", "a".repeat(40), 1, 20)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> controller.files(7, "workspace", "a".repeat(40), 1, 30)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> controller.patch(7, "workspace", "a".repeat(40), "src/app.ts")).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> controller.searchPullRequests(List.of("owner/app"), "any", false, "", false, Optional.empty())).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> controller.searchIssues(List.of("owner/app"), "assigned", false, "", Optional.empty())).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> controller.issue(12, "owner/app")).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(catalog, conversations, work, reviews, refresh, openTasks, pullRequests, gitHub);

        doNothing().when(pairing).requirePaired();
        controller.catalog();
        verify(catalog).catalog();
    }
}
