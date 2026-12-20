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
package io.github.shiftinglabs.shifting.app.repository.github;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.domain.ClosingPullRequest;
import io.github.shiftinglabs.shifting.core.domain.IssueStanding;
import io.github.shiftinglabs.shifting.core.domain.IssueStatus;
import io.github.shiftinglabs.shifting.core.domain.LinkedIssue;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.MediaType;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class TestGitHubIssueStandingClient
        extends AbstractGitHubClientTest
{
    private static final PullRequestRef ISSUE = PullRequestRef.of("owner", "repo", 7);
    private static final String STATUSES = """
            "planningStatuses":{"nodes":[{"id":"S_todo","name":"Todo","category":{"key":"planned"}},{"id":"S_done","name":"Done","category":{"key":"completed"}},
              {"id":"S_dup","name":"Duplicate","category":{"key":"duplicate"}}]}""";

    private final GitHubIssueStandingClient client = new GitHubIssueStandingClient(graphQlClient);

    @Test
    void readsTheStatusItsChoicesAndWhatTheIssueIsTiedTo()
    {
        answer("""
                {"data":{"repository":{%s,"issue":{"state":"OPEN","stateReason":null,"status":{"id":"S_todo","name":"Todo","category":{"key":"planned"}},
                  "viewerCanSetStatus":true,"viewerCanClose":true,"viewerCanReopen":false,"milestone":{"title":"1.8"},
                  "parent":{"number":3,"title":"Parent","url":"https://github.com/owner/repo/issues/3","state":"OPEN","stateReason":null,"status":null,"repository":{"nameWithOwner":"owner/repo"}},
                  "subIssues":{"nodes":[{"number":9,"title":"Child","url":"https://github.com/owner/repo/issues/9","state":"CLOSED","stateReason":"NOT_PLANNED","status":null,
                    "repository":{"nameWithOwner":"owner/repo"}},null]},
                  "closedByPullRequestsReferences":{"nodes":[{"number":12,"title":"Fix","url":"https://github.com/owner/repo/pull/12","state":"OPEN","isDraft":true,
                    "repository":{"nameWithOwner":"owner/repo"}}]}}}}}""".formatted(STATUSES));

        IssueStatus todo = new IssueStatus("Todo", "planned");
        assertThat(client.fetch("pat", ISSUE)).isEqualTo(new IssueStanding(
                todo,
                ImmutableList.of(todo, IssueStatus.DONE, IssueStatus.DUPLICATE),
                Optional.of("1.8"),
                Optional.of(new LinkedIssue("owner/repo", 3, "Parent", "https://github.com/owner/repo/issues/3", IssueStatus.OPEN)),
                ImmutableList.of(new LinkedIssue("owner/repo", 9, "Child", "https://github.com/owner/repo/issues/9", IssueStatus.NOT_PLANNED)),
                ImmutableList.of(new ClosingPullRequest("owner/repo", 12, "Fix", "https://github.com/owner/repo/pull/12", "draft"))));
    }

    @ParameterizedTest
    @CsvSource({
            // Someone who may plan gets the repository's statuses; its author may only close it; a reader gets no choice.
            "true, true, 3",
            "false, true, 4",
            "false, false, 0"})
    void offersOnlyWhatThisUserMaySet(boolean canPlan, boolean canClose, int choices)
    {
        answer(issue("OPEN", "null", canPlan, canClose));

        IssueStanding standing = client.fetch("pat", ISSUE);

        assertThat(standing.status()).isEqualTo(IssueStatus.OPEN);
        assertThat(standing.choices()).hasSize(choices);
    }

    @Test
    void setsAPlanningStatusByItsId()
    {
        answer(ids(true, ""));
        expectMutation("setIssueStatus", "{\"issueId\":\"I_7\",\"statusId\":\"S_done\"}");
        answer(issue("CLOSED", "\"COMPLETED\"", true, true));

        assertThat(client.update("pat", ISSUE, "Done", Optional.empty()).status()).isEqualTo(IssueStatus.DONE);
    }

    @Test
    void closesForItsReasonWhereTheUserMayNotPlan()
    {
        answer(ids(false, ""));
        expectMutation("closeIssue", "{\"issueId\":\"I_7\",\"stateReason\":\"NOT_PLANNED\"}");
        answer(issue("CLOSED", "\"NOT_PLANNED\"", false, true));

        assertThat(client.update("pat", ISSUE, "Not planned", Optional.empty()).status()).isEqualTo(IssueStatus.NOT_PLANNED);
    }

    @Test
    void reopensWithOpen()
    {
        answer(ids(false, ""));
        expectMutation("reopenIssue", "{\"issueId\":\"I_7\"}");
        answer(issue("OPEN", "null", false, true));

        assertThat(client.update("pat", ISSUE, "Open", Optional.empty()).status()).isEqualTo(IssueStatus.OPEN);
    }

    @Test
    void aDuplicateNamesTheIssueItRepeats()
    {
        answer(ids(true, ",\"duplicate\":{\"id\":\"I_3\",\"viewerCanSetStatus\":true}"));
        expectMutation("setIssueStatus", "{\"issueId\":\"I_7\",\"duplicateIssueId\":\"I_3\",\"statusId\":\"S_dup\"}");
        answer(issue("CLOSED", "\"DUPLICATE\"", true, true));

        assertThat(client.update("pat", ISSUE, "Duplicate", Optional.of(3)).status()).isEqualTo(IssueStatus.DUPLICATE);
        assertThatThrownBy(() -> client.update("pat", ISSUE, "Duplicate", Optional.empty())).hasMessage("Choose the issue this one repeats");
    }

    @Test
    void passesOnWhyGitHubRefused()
    {
        answer(ids(true, ""));
        answer("{\"data\":{\"setIssueStatus\":null},\"errors\":[{\"message\":\"You cannot set this status\"}]}");

        assertThatThrownBy(() -> client.update("pat", ISSUE, "Todo", Optional.empty()))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("You cannot set this status");
    }

    private void answer(String json)
    {
        graphServer.expect(requestTo("https://api.github.test/graphql")).andRespond(withSuccess(json, MediaType.APPLICATION_JSON));
    }

    private void expectMutation(String mutation, String input)
    {
        graphServer.expect(requestTo("https://api.github.test/graphql")).andExpect(jsonPath("$.query").value(containsString(mutation)))
                .andExpect(content().json("{\"variables\":{\"input\":" + input + "}}"))
                .andRespond(withSuccess("{\"data\":{\"" + mutation + "\":{\"clientMutationId\":null}}}", MediaType.APPLICATION_JSON));
    }

    private static String ids(boolean canPlan, String duplicate)
    {
        return "{\"data\":{\"repository\":{" + STATUSES + ",\"issue\":{\"id\":\"I_7\",\"viewerCanSetStatus\":" + canPlan + "}" + duplicate + "}}}";
    }

    private static String issue(String state, String reason, boolean canPlan, boolean canClose)
    {
        return """
                {"data":{"repository":{%s,"issue":{"state":"%s","stateReason":%s,"status":null,"viewerCanSetStatus":%s,"viewerCanClose":%s,"viewerCanReopen":%s,
                  "milestone":null,"parent":null,"subIssues":{"nodes":[]},"closedByPullRequestsReferences":{"nodes":[]}}}}}"""
                .formatted(STATUSES, state, reason, canPlan, canClose, canClose);
    }
}
