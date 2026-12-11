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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubFinder.CheckCounts;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubFinder.FoundIssue;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubFinder.FoundPullRequest;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubFinder.IssueComment;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubFinder.IssueDetail;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubFinder.IssueInvolvement;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubFinder.IssueLink;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubFinder.PullRequestInvolvement;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubFinder.PullRequestPage;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

final class TestGitHubFinder
        extends AbstractGitHubClientTest
{
    private static final String ENDPOINT = "https://api.github.test/graphql";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final GitHubFinder finder = new GitHubFinder(graphQlClient);

    @Test
    void searchesPullRequestsAskingForTheViewersReviewWithWhoAsked()
    {
        graphServer.expect(requestTo(ENDPOINT)).andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer pat")).andExpect(request -> {
            JsonNode body = JSON.readTree(((MockClientHttpRequest) request).getBodyAsString());
            assertThat(body.path("variables").path("terms").asText())
                    .isEqualTo("is:pr is:open review-requested:@me repo:owner/app repo:owner/site fix upload sort:updated-desc");
            assertThat(body.path("variables").path("after").asText()).isEqualTo("Y3Vyc29y");
            assertThat(body.path("query").asText()).contains("timelineItems");
        }).andRespond(withSuccess("""
                {"data":{"viewer":{"login":"alex"},"search":{"pageInfo":{"hasNextPage":true,"endCursor":"bmV4dA"},"nodes":[
                  {"repository":{"nameWithOwner":"owner/app"},"number":7,"title":"Fix the upload","isDraft":false,"state":"OPEN",
                   "updatedAt":"2026-12-01T10:00:00Z","closedAt":null,"mergedAt":null,"headRefOid":"abc","reviewDecision":"REVIEW_REQUIRED",
                   "author":{"login":"sam"},"totalCommentsCount":3,"labels":{"nodes":[{"name":"bug"}]},
                   "rollup":{"nodes":[{"commit":{"statusCheckRollup":{"state":"FAILURE","contexts":{
                     "checkRunCountsByState":[{"state":"SUCCESS","count":4},{"state":"FAILURE","count":1},{"state":"IN_PROGRESS","count":2}],
                     "statusContextCountsByState":[{"state":"SKIPPED","count":1}]}}}}]},
                   "reviewRequests":{"nodes":[{"requestedReviewer":{"__typename":"Team","slug":"core"}}]},
                   "requests":{"nodes":[{"actor":{"login":"kim"},"requestedReviewer":{"login":"ALEX"}},{"actor":{"login":"lee"},"requestedReviewer":{"login":"alex"}}]}},
                  {}, null]}}}
                """, MediaType.APPLICATION_JSON));

        PullRequestPage page = finder.pullRequests("pat", List.of("owner/app", "owner/site"), PullRequestInvolvement.REVIEW_REQUESTED, false, " fix upload ", true,
                Optional.of("Y3Vyc29y"));

        assertThat(page).isEqualTo(new PullRequestPage("alex", List.of(new FoundPullRequest("owner/app", 7, "Fix the upload", "sam", "open", false,
                Instant.parse("2026-12-01T10:00:00Z"), Optional.empty(), "abc", List.of("core"), true, Optional.of("lee"), Optional.of("failing"),
                Optional.of(new CheckCounts(5, 1, 2)), Optional.of(3), List.of("bug"), Optional.of("REVIEW_REQUIRED"))), Optional.of("bmV4dA")));
    }

    @Test
    void searchesIssuesAndReadsAnIssuesPage()
    {
        graphServer.expect(requestTo(ENDPOINT)).andExpect(request -> assertThat(JSON.readTree(((MockClientHttpRequest) request).getBodyAsString())
                .path("variables").path("terms").asText()).isEqualTo("is:issue is:closed mentions:@me repo:owner/app sort:updated-desc"))
                .andRespond(withSuccess("""
                        {"data":{"search":{"pageInfo":{"hasNextPage":false,"endCursor":"x"},"nodes":[
                          {"number":12,"title":"Uploads fail","state":"CLOSED","updatedAt":"2026-12-02T10:00:00Z","author":null,
                           "repository":{"nameWithOwner":"owner/app"},"labels":{"nodes":[]},"comments":{"totalCount":2},"linked":{"totalCount":1}}]}}}
                        """, MediaType.APPLICATION_JSON));
        graphServer.expect(requestTo(ENDPOINT)).andExpect(request -> {
            JsonNode variables = JSON.readTree(((MockClientHttpRequest) request).getBodyAsString()).path("variables");
            assertThat(variables.path("owner").asText() + "/" + variables.path("name").asText() + "#" + variables.path("number").asInt()).isEqualTo("owner/app#12");
        }).andRespond(withSuccess("""
                {"data":{"repository":{"issue":{"number":12,"title":"Uploads fail","state":"CLOSED","updatedAt":"2026-12-02T10:00:00Z","author":null,
                  "repository":{"nameWithOwner":"owner/app"},"labels":{"nodes":[]},"comments":{"totalCount":2},"linked":{"totalCount":1},
                  "body":"Large files fail.","url":"https://github.com/owner/app/issues/12",
                  "thread":{"nodes":[{"author":{"login":"sam"},"createdAt":"2026-12-02T11:00:00Z","body":"Same here."}]},
                  "assignees":{"nodes":[{"login":"alex"}]},"milestone":{"title":"1.0"},
                  "closedByPullRequestsReferences":{"nodes":[{"number":7,"title":"Fix the upload","state":"MERGED"}]}}}}}
                """, MediaType.APPLICATION_JSON));
        graphServer.expect(requestTo(ENDPOINT)).andRespond(withSuccess("{\"data\":{\"repository\":null}}", MediaType.APPLICATION_JSON));

        FoundIssue issue = new FoundIssue("owner/app", 12, "Uploads fail", "ghost", true, Instant.parse("2026-12-02T10:00:00Z"), List.of(), Optional.of(2), Optional.of(1));
        assertThat(finder.issues("pat", List.of("owner/app"), IssueInvolvement.MENTIONED, true, "", Optional.empty()).issues()).containsExactly(issue);

        assertThat(finder.issue("pat", "owner/app", 12)).contains(new IssueDetail(issue, "Large files fail.", Optional.of("https://github.com/owner/app/issues/12"),
                List.of(new IssueComment("sam", Optional.of(Instant.parse("2026-12-02T11:00:00Z")), "Same here.")), List.of("alex"), Optional.of("1.0"),
                List.of(new IssueLink(7, "Fix the upload", true))));

        assertThat(finder.issue("pat", "owner/gone", 1)).isEmpty();
    }

    @Test
    void aPartialSearchIsRefused()
    {
        graphServer.expect(requestTo(ENDPOINT)).andRespond(withSuccess("""
                {"data":{"search":{"pageInfo":{"hasNextPage":false},"nodes":[]}},"errors":[{"message":"Could not resolve to a Repository"}]}
                """, MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> finder.issues("pat", List.of("owner/gone"), IssueInvolvement.ASSIGNED, false, "", Optional.empty()))
                .isInstanceOf(ResponseStatusException.class);
    }
}
