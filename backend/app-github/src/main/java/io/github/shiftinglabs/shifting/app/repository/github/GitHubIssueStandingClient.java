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

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.GraphQlError;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.GraphQlResponse;
import io.github.shiftinglabs.shifting.core.domain.ClosingPullRequest;
import io.github.shiftinglabs.shifting.core.domain.IssueStanding;
import io.github.shiftinglabs.shifting.core.domain.IssueStatus;
import io.github.shiftinglabs.shifting.core.domain.LinkedIssue;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.graphql;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.graphqlData;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.presentNodes;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.translating;
import static java.util.Objects.requireNonNull;

/**
 * An issue's status, parent, sub-issues and closing pull requests, in one read. A repository without GitHub's planning statuses, and a
 * user who may close an issue but not plan it, get what every issue has: open, or closed for one of three reasons.
 */
@Component
public class GitHubIssueStandingClient
{
    private static final List<IssueStatus> OPEN_OR_CLOSED = ImmutableList.of(IssueStatus.OPEN, IssueStatus.DONE, IssueStatus.NOT_PLANNED, IssueStatus.DUPLICATE);

    private static final String READ = """
            query($owner:String!,$name:String!,$number:Int!) {
              repository(owner:$owner,name:$name) {
                planningStatuses(first:50) { nodes { id name category { key } } }
                issue(number:$number) {
                  ...Linked
                  viewerCanSetStatus viewerCanClose viewerCanReopen
                  milestone { title }
                  parent { ...Linked }
                  subIssues(first:50) { nodes { ...Linked } }
                  closedByPullRequestsReferences(first:20,includeClosedPrs:true) { nodes { number title url state isDraft repository { nameWithOwner } } }
                }
              }
            }
            fragment Linked on Issue { number title url state stateReason status { name category { key } } repository { nameWithOwner } }
            """;

    private static final String IDS = """
            query($owner:String!,$name:String!,$number:Int!,$duplicate:Int!,$hasDuplicate:Boolean!) {
              repository(owner:$owner,name:$name) {
                planningStatuses(first:50) { nodes { id name category { key } } }
                issue(number:$number) { id viewerCanSetStatus }
                duplicate:issue(number:$duplicate) @include(if:$hasDuplicate) { id viewerCanSetStatus }
              }
            }
            """;

    private final RestClient reads;
    private final RestClient writes;

    public GitHubIssueStandingClient(@Qualifier("gitHubGraphQLRestClient") RestClient graphQlRestClient)
    {
        this.reads = requireNonNull(graphQlRestClient, "graphQlRestClient is null");
        this.writes = graphQlRestClient.mutate().requestInterceptor(GitHubApiSupport.authorizeWrites()).build();
    }

    public IssueStanding fetch(String pat, PullRequestRef issue)
    {
        Repository<Issue> repository = query(pat, READ, ImmutableMap.of("owner", issue.owner(), "name", issue.repo(), "number", issue.number()), ReadData.class).repository();
        Issue found = repository.issue();
        boolean closed = "CLOSED".equals(found.state());
        List<IssueStatus> choices = ImmutableList.of();
        if (found.viewerCanSetStatus() && !presentNodes(repository.planningStatuses().nodes()).isEmpty()) {
            choices = presentNodes(repository.planningStatuses().nodes()).stream().map(PlanningStatus::toDomain).collect(toImmutableList());
        }
        else if (closed ? found.viewerCanReopen() : found.viewerCanClose()) {
            choices = OPEN_OR_CLOSED;
        }
        return new IssueStanding(
                status(found.state(), found.stateReason(), found.status()),
                choices,
                found.milestone().map(Milestone::title),
                found.parent().map(Linked::toDomain),
                presentNodes(found.subIssues().nodes()).stream().map(Linked::toDomain).collect(toImmutableList()),
                presentNodes(found.closedByPullRequestsReferences().nodes()).stream().map(PullRequest::toDomain).collect(toImmutableList()));
    }

    /** Gives the issue one of its {@link IssueStanding#choices}; a duplicate names the issue it repeats, in the same repository. */
    public IssueStanding update(String pat, PullRequestRef issue, String status, Optional<Integer> duplicateOf)
    {
        checkArgument(duplicateOf.isPresent() == status.equals(IssueStatus.DUPLICATE.name()), "Choose the issue this one repeats");
        Repository<Identified> repository = query(pat, IDS, ImmutableMap.of("owner", issue.owner(), "name", issue.repo(), "number", issue.number(),
                "duplicate", duplicateOf.orElse(issue.number()), "hasDuplicate", duplicateOf.isPresent()), IdsData.class).repository();
        Optional<PlanningStatus> planned = presentNodes(repository.planningStatuses().nodes()).stream().filter(candidate -> candidate.name().equals(status)).findFirst();
        ImmutableMap.Builder<String, Object> input = ImmutableMap.<String, Object>builder().put("issueId", repository.issue().id());
        repository.duplicate().ifPresent(duplicate -> input.put("duplicateIssueId", duplicate.id()));
        if (repository.issue().viewerCanSetStatus() && planned.isPresent()) {
            write(pat, "SetIssueStatusInput", "setIssueStatus", input.put("statusId", planned.orElseThrow().id()).buildOrThrow());
        }
        else if (status.equals(IssueStatus.OPEN.name())) {
            write(pat, "ReopenIssueInput", "reopenIssue", input.buildOrThrow());
        }
        else {
            IssueStatus closing = OPEN_OR_CLOSED.stream().filter(candidate -> candidate.closes() && candidate.name().equals(status)).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("GitHub does not offer this status here"));
            write(pat, "CloseIssueInput", "closeIssue", input.put("stateReason", closing.category().toUpperCase(Locale.ROOT)).buildOrThrow());
        }
        return fetch(pat, issue);
    }

    private void write(String pat, String inputType, String mutation, Map<String, Object> input)
    {
        String document = "mutation($input:" + inputType + "!){" + mutation + "(input:$input){clientMutationId}}";
        GraphQlResponse<ObjectNode> response = translating(() -> graphqlData(graphql(writes, pat, document, ImmutableMap.of("input", input)), ObjectNode.class));
        if (!response.errors().isEmpty() || response.data().isEmpty()) {
            throw failure(response.errors(), "GitHub did not confirm the issue's new status");
        }
    }

    private <T> T query(String pat, String query, Map<String, Object> variables, Class<T> type)
    {
        GraphQlResponse<T> response = translating(() -> graphqlData(graphql(reads, pat, query, variables), type));
        if (!response.errors().isEmpty()) {
            throw failure(response.errors(), "GitHub could not read the issue's status");
        }
        return response.data().orElseThrow(() -> failure(ImmutableList.of(), "GitHub could not read the issue's status"));
    }

    private static ResponseStatusException failure(List<GraphQlError> errors, String fallback)
    {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, errors.stream().flatMap(error -> error.message().stream()).findFirst().orElse(fallback));
    }

    private static IssueStatus status(String state, Optional<String> reason, Optional<PlanningStatus> planned)
    {
        if (planned.isPresent()) {
            return planned.orElseThrow().toDomain();
        }
        if (!"CLOSED".equals(state)) {
            return IssueStatus.OPEN;
        }
        return switch (reason.orElse("")) {
            case "NOT_PLANNED" -> IssueStatus.NOT_PLANNED;
            case "DUPLICATE" -> IssueStatus.DUPLICATE;
            default -> IssueStatus.DONE;
        };
    }

    private record ReadData(Repository<Issue> repository) {}

    private record IdsData(Repository<Identified> repository) {}

    private record Repository<T>(Nodes<PlanningStatus> planningStatuses, T issue, Optional<Identified> duplicate) {}

    private record Nodes<T>(List<T> nodes) {}

    private record Category(String key) {}

    private record PlanningStatus(String id, String name, Category category)
    {
        IssueStatus toDomain()
        {
            return new IssueStatus(name, category.key());
        }
    }

    private record Identified(String id, boolean viewerCanSetStatus) {}

    private record Milestone(String title) {}

    private record RepositoryName(String nameWithOwner) {}

    private record Issue(
            String state,
            Optional<String> stateReason,
            Optional<PlanningStatus> status,
            boolean viewerCanSetStatus,
            boolean viewerCanClose,
            boolean viewerCanReopen,
            Optional<Milestone> milestone,
            Optional<Linked> parent,
            Nodes<Linked> subIssues,
            Nodes<PullRequest> closedByPullRequestsReferences) {}

    private record Linked(int number, String title, String url, String state, Optional<String> stateReason, Optional<PlanningStatus> status, RepositoryName repository)
    {
        LinkedIssue toDomain()
        {
            return new LinkedIssue(repository.nameWithOwner(), number, title, url, GitHubIssueStandingClient.status(state, stateReason, status));
        }
    }

    private record PullRequest(int number, String title, String url, String state, boolean isDraft, RepositoryName repository)
    {
        ClosingPullRequest toDomain()
        {
            String shown = "OPEN".equals(state) && isDraft ? "draft" : state.toLowerCase(Locale.ROOT);
            return new ClosingPullRequest(repository.nameWithOwner(), number, title, url, shown);
        }
    }
}
