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
package io.github.shiftinglabs.shifting.app.service.hosting;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubIssueStandingClient;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubPullRequestReadClient;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubPullRequestWriteClient;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubRepoClient;
import io.github.shiftinglabs.shifting.core.domain.HostedIssuePreview;
import io.github.shiftinglabs.shifting.core.domain.HostedIssueSource;
import io.github.shiftinglabs.shifting.core.domain.IssueStanding;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.RepositoryContributor;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssue;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssueDetail;
import io.github.shiftinglabs.shifting.core.domain.RepositoryLabel;
import io.github.shiftinglabs.shifting.core.hosting.ChildIssues;
import io.github.shiftinglabs.shifting.core.hosting.HostingRepositoryUser;
import io.github.shiftinglabs.shifting.core.hosting.HostingTarget;
import io.github.shiftinglabs.shifting.core.hosting.IssueActivity;
import io.github.shiftinglabs.shifting.core.hosting.IssueClient;
import io.github.shiftinglabs.shifting.core.hosting.IssueMetadata;
import io.github.shiftinglabs.shifting.core.hosting.IssueSyncPage;
import io.github.shiftinglabs.shifting.core.hosting.RepositoryMetadataReader;
import io.github.shiftinglabs.shifting.core.hosting.RepositoryOverview;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.service.credentials.CredentialService.GITHUB_SERVER;
import static java.util.Objects.requireNonNull;

@Component
public final class GitHubIssueClient
        implements IssueClient, RepositoryMetadataReader
{
    private static final Logger log = LoggerFactory.getLogger(GitHubIssueClient.class);

    private final GitHubRepoClient reads;
    private final GitHubPullRequestReadClient timeline;
    private final GitHubPullRequestWriteClient writes;
    private final GitHubIssueStandingClient standings;

    public GitHubIssueClient(GitHubRepoClient reads, GitHubPullRequestReadClient timeline, GitHubPullRequestWriteClient writes, GitHubIssueStandingClient standings)
    {
        this.reads = requireNonNull(reads, "reads is null");
        this.timeline = requireNonNull(timeline, "timeline is null");
        this.writes = requireNonNull(writes, "writes is null");
        this.standings = requireNonNull(standings, "standings is null");
    }

    @Override
    public IssueSyncPage list(HostingTarget target, Optional<Instant> since, int page)
    {
        RepoRef ref = repository(target);
        if (since.isPresent()) {
            var fetched = reads.fetchChangedIssuesPage(target.access().token(), ref, since.orElseThrow(), page);
            return new IssueSyncPage(fetched.openIssues(), fetched.closedNumbers(), fetched.hasNext());
        }
        var fetched = reads.fetchOpenIssuesPage(target.access().token(), ref, page);
        return new IssueSyncPage(fetched.issues(), ImmutableList.of(), fetched.hasNext());
    }

    @Override
    public Optional<RepositoryIssue> find(HostingTarget target, int number)
    {
        return reads.fetchIssue(target.access().token(), repository(target), number);
    }

    @Override
    public HostedIssuePreview preview(HostingTarget target, int number)
    {
        return reads.fetchIssuePreview(target.access().token(), repository(target), number);
    }

    @Override
    public RepositoryIssueDetail detail(HostingTarget target, int number)
    {
        RepoRef ref = repository(target);
        PullRequestRef issue = PullRequestRef.of(ref.owner(), ref.repo(), number);
        List<PrTimelineEvent> events = Stream.concat(timeline.fetchPrTimeline(target.access().token(), issue).stream().filter(event -> !"commented".equals(event.event())),
                        timeline.fetchPrIssueComments(target.access().token(), issue).stream())
                .sorted(Comparator.comparing(PrTimelineEvent::timestamp, Comparator.nullsLast(Comparator.naturalOrder())))
                .collect(toImmutableList());
        return new RepositoryIssueDetail(target.repository().id(), number, events, reads.fetchIssueType(target.access().token(), ref, number),
                reads.fetchIssueTypes(target.access().token(), ref), Optional.empty(), standing(target, issue));
    }

    /** GitHub still previews issue statuses, so a change there costs the page its status and links, never the conversation. */
    private Optional<IssueStanding> standing(HostingTarget target, PullRequestRef issue)
    {
        try {
            return Optional.of(standings.fetch(target.access().token(), issue));
        }
        catch (RuntimeException failure) {
            log.warn("Issue standing read failed: {}", failure.toString());
            return Optional.empty();
        }
    }

    @Override
    public HostedIssueSource source(HostingTarget target, int number, boolean requireOpen)
    {
        RepoRef ref = repository(target);
        return requireOpen ? reads.fetchOpenIssueSource(target.access().token(), ref, number) : reads.fetchIssueSource(target.access().token(), ref, number);
    }

    @Override
    public HostedIssueSource create(HostingTarget target, String title, String body)
    {
        return reads.publishWorkItem(target.access().token(), repository(target), title, body);
    }

    @Override
    public PrTimelineEvent comment(HostingTarget target, int number, String body)
    {
        return writes.createIssueComment(target.access().token(), issue(target, number), body);
    }

    @Override
    public void close(HostingTarget target, int number)
    {
        writes.closeIssue(target.access().token(), issue(target, number));
    }

    @Override
    public IssueStanding updateStatus(HostingTarget target, int number, String status, Optional<Integer> duplicateOf)
    {
        return standings.update(target.access().token(), issue(target, number), status, duplicateOf);
    }

    @Override
    public String updateType(HostingTarget target, int number, String type)
    {
        return writes.updateIssueType(target.access().token(), issue(target, number), type);
    }

    @Override
    public IssueMetadata updateMetadata(HostingTarget target, int number, List<String> assignees, List<String> labels)
    {
        return writes.updateIssueMetadata(target.access().token(), issue(target, number), Optional.of(assignees), Optional.of(labels));
    }

    @Override
    public RepositoryOverview overview(HostingTarget target)
    {
        return reads.fetchOverview(target.access().token(), repository(target));
    }

    @Override
    public Optional<List<RepositoryContributor>> contributors(HostingTarget target)
    {
        return Optional.of(reads.fetchContributors(target.access().token(), repository(target)));
    }

    @Override
    public List<HostingRepositoryUser> repositoryUsers(HostingTarget target)
    {
        return timeline.fetchAssignableRepositoryUsers(target.access().token(), repository(target)).stream()
                .map(user -> new HostingRepositoryUser(user.id(), user.login(), user.avatarUrl(), user.bot())).collect(toImmutableList());
    }

    @Override
    public List<String> repositoryTeams(HostingTarget target)
    {
        return timeline.fetchOrganizationTeams(target.access().token(), repository(target).owner());
    }

    @Override
    public List<RepositoryLabel> repositoryLabels(HostingTarget target)
    {
        return reads.fetchLabels(target.access().token(), repository(target));
    }

    @Override
    public IssueActivity activity(HostingTarget target, int number)
    {
        return reads.fetchIssueActivity(target.access().token(), repository(target), number);
    }

    /** GitHub's sub-issues, every page of them. */
    @Override
    public ChildIssues children(HostingTarget target, int number)
    {
        return new ChildIssues(reads.fetchSubIssues(target.access().token(), repository(target), number), false);
    }

    private static PullRequestRef issue(HostingTarget target, int number)
    {
        RepoRef ref = repository(target);
        return PullRequestRef.of(ref.owner(), ref.repo(), number);
    }

    private static RepoRef repository(HostingTarget target)
    {
        checkArgument(target.access().server().equals(GITHUB_SERVER), "GitHub issue operations require GitHub.com");
        String[] parts = target.repository().fullPath().split("/", -1);
        checkArgument(parts.length == 2, "invalid GitHub repository path");
        return RepoRef.of(parts[0], parts[1]);
    }
}
