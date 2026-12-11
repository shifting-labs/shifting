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
import io.github.shiftinglabs.shifting.app.repository.github.GitHubNotificationClient;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubNotificationRef;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubPullRequestReadClient;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubPullRequestSummaryClient;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.hosting.ActivityNotice;
import io.github.shiftinglabs.shifting.core.hosting.ActivityNotice.Reason;
import io.github.shiftinglabs.shifting.core.hosting.DiscoveryPage;
import io.github.shiftinglabs.shifting.core.hosting.DiscoveryQuery;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccess;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestCardSummary;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestDiscovery;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/** GitHub search, the notifications inbox and GraphQL card summaries. */
@Component
public class GitHubPullRequestDiscovery
        implements PullRequestDiscovery
{
    private final GitHubPullRequestReadClient reads;
    private final GitHubNotificationClient notifications;
    private final GitHubPullRequestSummaryClient summaries;

    public GitHubPullRequestDiscovery(GitHubPullRequestReadClient reads, GitHubNotificationClient notifications, GitHubPullRequestSummaryClient summaries)
    {
        this.reads = requireNonNull(reads, "reads is null");
        this.notifications = requireNonNull(notifications, "notifications is null");
        this.summaries = requireNonNull(summaries, "summaries is null");
    }

    @Override
    public DiscoveryPage find(HostingAccess access, DiscoveryQuery query, Optional<String> after, int pageSize)
    {
        return reads.searchPullRequests(access.token(), search(query), after, pageSize);
    }

    static String search(DiscoveryQuery query)
    {
        String state = switch (query.state()) {
            case OPEN -> " is:open";
            case CLOSED -> " is:closed";
            case ANY -> "";
        };
        String kind = switch (query.kind()) {
            case AUTHORED -> " author:@me";
            // As GitHub documents, this also finds requests to the viewer's teams; user-review-requested finds only direct ones.
            case REVIEW_REQUESTED -> " review-requested:@me";
            case REVIEWED -> " reviewed-by:@me";
            case INVOLVED -> " involves:@me";
            case REPOSITORY -> " repo:" + query.repository().orElseThrow();
        };
        return "is:pr" + state + kind + query.updatedSince().map(since -> " updated:>=" + since.truncatedTo(ChronoUnit.SECONDS)).orElse("");
    }

    @Override
    public void poll(HostingAccess access, String login, Consumer<ActivityNotice> notices)
    {
        notifications.poll(access.token(), login, notification -> notices.accept(notice(access, notification)));
    }

    private ActivityNotice notice(HostingAccess access, GitHubNotificationRef notification)
    {
        Reason reason = notification.reviewRequested() ? Reason.REVIEW_REQUESTED
                : notification.repositoryWatch() ? Reason.FOLLOWED_REPOSITORY
                : switch (notification.reason()) {
                    case "ci_activity" -> Reason.CI;
                    case "mention", "team_mention" -> Reason.MENTIONED;
                    default -> Reason.OTHER;
                };
        return new ActivityNotice(notification.ref(), notification.pullRequest(), reason, notification.updatedAt(),
                () -> notifications.activity(access.token(), notification));
    }

    @Override
    public Set<PullRequestRef> reviewRequests(String login)
    {
        return notifications.reviewRequests(login);
    }

    @Override
    public Set<PullRequestRef> mentions(String login)
    {
        return notifications.mentions(login);
    }

    @Override
    public Set<PullRequestRef> commented(String login)
    {
        return notifications.commented(login);
    }

    @Override
    public List<PullRequestCardSummary> summaries(HostingAccess access, List<PullRequestRef> refs, Set<PullRequestRef> mergeability, String login)
    {
        List<PullRequestRef> merging = refs.stream().filter(mergeability::contains).collect(toImmutableList());
        List<PullRequestRef> others = refs.stream().filter(ref -> !mergeability.contains(ref)).collect(toImmutableList());
        return ImmutableList.<PullRequestCardSummary>builder()
                .addAll(merging.isEmpty() ? ImmutableList.of() : summaries.fetchSummaries(access.token(), merging, login))
                .addAll(others.isEmpty() ? ImmutableList.of() : summaries.fetchCardSummaries(access.token(), others, login))
                .build();
    }

    @Override
    public int summaryBatchSize()
    {
        return GitHubPullRequestSummaryClient.BATCH_SIZE;
    }

    @Override
    public boolean hasAuthorReplyAfter(HostingAccess access, PullRequestRef ref, String viewer, String author, Instant since, String activityVersion)
    {
        return summaries.hasAuthorReplyAfter(access.token(), ref, viewer, author, since, activityVersion);
    }
}
