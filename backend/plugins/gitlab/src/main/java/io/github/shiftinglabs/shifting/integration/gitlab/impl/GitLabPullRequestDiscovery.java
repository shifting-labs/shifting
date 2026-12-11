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
package io.github.shiftinglabs.shifting.integration.gitlab.impl;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.base.Throwables;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.core.domain.FetchedPullRequest;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail.CiStatus;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.hosting.ActivityNotice;
import io.github.shiftinglabs.shifting.core.hosting.ActivityNotice.Reason;
import io.github.shiftinglabs.shifting.core.hosting.DiscoveryPage;
import io.github.shiftinglabs.shifting.core.hosting.DiscoveryQuery;
import io.github.shiftinglabs.shifting.core.hosting.DiscoveryQuery.State;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccess;
import io.github.shiftinglabs.shifting.core.hosting.HostingFailure;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestCardSummary;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestDiscovery;

import java.net.http.HttpClient;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.integration.gitlab.impl.GitLabHttpClient.encode;
import static io.github.shiftinglabs.shifting.integration.gitlab.impl.GitLabHttpClient.mapped;
import static java.lang.Math.toIntExact;

/** Merge requests across a GitLab account, its to-do list of merge requests and issues, and each request's details for cards. */
public final class GitLabPullRequestDiscovery
        implements PullRequestDiscovery
{
    private final GitLabHttpClient http;
    /** To-dos on other targets, such as Epics, belong to no project and have no notice. */
    private static final Set<String> NOTICE_TARGETS = ImmutableSet.of("MergeRequest", "Issue");

    // Pending to-dos stay listed until done, so each is delivered again only when it changes.
    private final Map<String, Map<Long, Instant>> delivered = new ConcurrentHashMap<>();
    private static final int DELIVERY_TRIES = 3;
    private final Map<String, Integer> failedDeliveries = new ConcurrentHashMap<>();
    private final Map<String, Set<PullRequestRef>> reviewRequests = new ConcurrentHashMap<>();
    private final Map<String, Set<PullRequestRef>> mentions = new ConcurrentHashMap<>();

    public GitLabPullRequestDiscovery(HttpClient http, ObjectMapper mapper)
    {
        this.http = new GitLabHttpClient(http, mapper);
    }

    @Override
    public DiscoveryPage find(HostingAccess access, DiscoveryQuery query, Optional<String> after, int pageSize)
    {
        // GitLab pages by number, so a page's cursor is its number.
        int page = after.map(Integer::parseInt).orElse(1);
        checkArgument(page > 0, "page must be positive");
        checkArgument(pageSize > 0 && pageSize <= 100, "pageSize must be between 1 and 100");
        Optional<String> filter = switch (query.kind()) {
            // GitLab has no "involves" filter; the account's own requests are the part of it GitLab lists, and mentions arrive through the
            // to-do list instead.
            case AUTHORED, INVOLVED -> Optional.of("scope=created_by_me");
            case REVIEW_REQUESTED -> Optional.of("scope=all&reviewer_username=" + encode(viewer(access).username()));
            case REPOSITORY -> Optional.of("scope=all");
            // GitLab has no "reviewed by" filter.
            case REVIEWED -> Optional.empty();
        };
        if (filter.isEmpty()) {
            return new DiscoveryPage(ImmutableList.of(), Optional.empty());
        }
        String resource = query.repository().map(path -> "projects/" + encode(path) + "/merge_requests").orElse("merge_requests");
        // GitLab's closed state excludes merged requests, which a closed query also wants.
        String state = query.state() == State.OPEN ? "opened" : "all";
        String path = resource + "?" + filter.orElseThrow() + "&state=" + state
                + query.updatedSince().map(since -> "&updated_after=" + since.truncatedTo(ChronoUnit.SECONDS)).orElse("")
                + "&order_by=updated_at&sort=desc&per_page=" + pageSize + "&page=" + page;
        GitLabHttpClient.Response<GitLabMergeRequestResponse[]> response = http.get(access, path, Optional.empty(), GitLabMergeRequestResponse[].class);
        List<FetchedPullRequest> items = mapped("merge request", () -> Arrays.stream(response.body().orElseThrow())
                .filter(request -> query.state() != State.CLOSED || !"open".equals(request.requestState()))
                .map(request -> GitLabPullRequestReader.summary(request.referencedProject(), access.server().webBaseUrl(), request))
                .collect(toImmutableList()));
        return new DiscoveryPage(items, response.hasNext() ? Optional.of(Integer.toString(page + 1)) : Optional.empty());
    }

    @Override
    public void poll(HostingAccess access, String login, Consumer<ActivityNotice> notices)
    {
        List<Todo> todos = http.pages(access, "todos?state=pending", Todo[].class).stream()
                .filter(todo -> NOTICE_TARGETS.contains(todo.targetType()))
                .collect(toImmutableList());
        String account = access.server().webBaseUrl() + " " + login.toLowerCase(Locale.ROOT);
        Map<Long, Instant> seen = delivered.computeIfAbsent(account, ignored -> new ConcurrentHashMap<>());
        Set<PullRequestRef> requested = new HashSet<>();
        Set<PullRequestRef> mentioned = new HashSet<>();
        Optional<RuntimeException> failure = Optional.empty();
        for (Todo todo : todos) {
            PullRequestRef ref = mapped("to-do", todo::ref);
            Instant updatedAt = mapped("to-do", todo::updatedAt);
            Reason reason = switch (Optional.ofNullable(todo.actionName()).orElse("")) {
                case "review_requested" -> Reason.REVIEW_REQUESTED;
                case "mentioned", "directly_addressed" -> Reason.MENTIONED;
                case "build_failed" -> Reason.CI;
                default -> Reason.OTHER;
            };
            boolean mergeRequest = todo.targetType().equals("MergeRequest");
            if (mergeRequest && reason == Reason.REVIEW_REQUESTED) {
                requested.add(ref);
            }
            if (mergeRequest && reason == Reason.MENTIONED) {
                mentioned.add(ref);
            }
            if (updatedAt.equals(seen.get(todo.id()))) {
                continue;
            }
            // Delivered only once ingested, so a failed to-do is offered again; after a few failures it waits until it changes,
            // and one bad to-do never holds back the others.
            String attempt = account + " " + todo.id() + " " + updatedAt;
            try {
                notices.accept(new ActivityNotice(ref, mergeRequest, reason, updatedAt, Optional::empty));
                seen.put(todo.id(), updatedAt);
                failedDeliveries.remove(attempt);
            }
            catch (RuntimeException ingestion) {
                if (Throwables.getCausalChain(ingestion).stream()
                        .anyMatch(cause -> cause instanceof HostingFailure hosting && hosting.kind() == HostingFailure.Kind.RATE_LIMITED)) {
                    throw ingestion;
                }
                if (failedDeliveries.merge(attempt, 1, Integer::sum) >= DELIVERY_TRIES) {
                    failedDeliveries.remove(attempt);
                    seen.put(todo.id(), updatedAt);
                }
                else if (failure.isEmpty()) {
                    failure = Optional.of(ingestion);
                }
            }
        }
        seen.keySet().retainAll(todos.stream().map(Todo::id).collect(ImmutableSet.toImmutableSet()));
        reviewRequests.put(login.toLowerCase(Locale.ROOT), ImmutableSet.copyOf(requested));
        mentions.put(login.toLowerCase(Locale.ROOT), ImmutableSet.copyOf(mentioned));
        failure.ifPresent(first -> {
            throw first;
        });
    }

    @Override
    public Set<PullRequestRef> reviewRequests(String login)
    {
        return reviewRequests.getOrDefault(login.toLowerCase(Locale.ROOT), ImmutableSet.of());
    }

    @Override
    public Set<PullRequestRef> mentions(String login)
    {
        return mentions.getOrDefault(login.toLowerCase(Locale.ROOT), ImmutableSet.of());
    }

    @Override
    public Set<PullRequestRef> commented(String login)
    {
        // GitLab files no to-do for a reply to the viewer's comment.
        return ImmutableSet.of();
    }

    @Override
    public List<PullRequestCardSummary> summaries(HostingAccess access, List<PullRequestRef> refs, Set<PullRequestRef> mergeability, String login)
    {
        return refs.stream().map(ref -> {
            GitLabMergeRequestResponse request = http.get(access, "projects/" + encode(ref.repoFullName()) + "/merge_requests/" + ref.number(), Optional.empty(),
                    GitLabMergeRequestResponse.class).body().orElseThrow();
            return mapped("merge request", () -> card(access, ref.repoFullName(), request, login));
        }).collect(toImmutableList());
    }

    private static PullRequestCardSummary card(HostingAccess access, String projectPath, GitLabMergeRequestResponse request, String login)
    {
        FetchedPullRequest pullRequest = GitLabPullRequestReader.summary(projectPath, access.server().webBaseUrl(), request).withViewerOrigin(login);
        CiStatus ci = Optional.ofNullable(request.headPipeline()).map(pipeline -> switch (Optional.ofNullable(pipeline.status()).orElse("")) {
            case "success" -> CiStatus.PASSING;
            case "failed" -> CiStatus.FAILING;
            case "created", "waiting_for_resource", "preparing", "pending", "running", "scheduled" -> CiStatus.PENDING;
            default -> CiStatus.NONE;
        }).orElse(CiStatus.NONE);
        // Line counts and review decisions need further requests; the card shows what the request itself reports.
        return new PullRequestCardSummary(pullRequest, ci, 0, 0, Optional.ofNullable(request.userNotesCount()).orElse(0), Optional.ofNullable(request.sha()).orElse(""),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), request.updatedAt(), pullRequest.updatedAt(), Optional.empty());
    }

    @Override
    public int summaryBatchSize()
    {
        return 5;
    }

    /** GitLab notes would need a request per thread to find the author's reply, so cards rely on new commits and new requests instead. */
    @Override
    public boolean hasAuthorReplyAfter(HostingAccess access, PullRequestRef ref, String viewer, String author, Instant since, String activityVersion)
    {
        return false;
    }

    private GitLabUser viewer(HostingAccess access)
    {
        return http.get(access, "user", Optional.empty(), GitLabUser.class).body().orElseThrow();
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Todo(long id, @JsonProperty("action_name") String actionName, @JsonProperty("target_type") String targetType, Target target, Project project,
            @JsonProperty("updated_at") String updated, @JsonProperty("created_at") String created)
    {
        PullRequestRef ref()
        {
            String path = project.pathWithNamespace();
            int slash = path.lastIndexOf('/');
            checkArgument(slash > 0 && slash < path.length() - 1, "invalid project path");
            RepoRef repository = RepoRef.of(path.substring(0, slash), path.substring(slash + 1));
            return PullRequestRef.of(repository.owner(), repository.repo(), toIntExact(target.iid()));
        }

        Instant updatedAt()
        {
            return Instant.parse(Optional.ofNullable(updated).orElse(created));
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Target(Long iid) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Project(@JsonProperty("path_with_namespace") String pathWithNamespace) {}
}
