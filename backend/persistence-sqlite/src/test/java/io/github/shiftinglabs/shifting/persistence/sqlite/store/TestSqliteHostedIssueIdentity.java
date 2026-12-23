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
package io.github.shiftinglabs.shifting.persistence.sqlite.store;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.sun.management.ThreadMXBean;
import io.github.shiftinglabs.shifting.core.domain.IssueFilter;
import io.github.shiftinglabs.shifting.core.domain.OpenIssuePage;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssue;
import io.github.shiftinglabs.shifting.core.domain.RepositoryIssuePage;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.lang.management.ManagementFactory;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class TestSqliteHostedIssueIdentity
        extends AbstractTestTransactionalSqliteStore
{
    @Autowired
    private SqliteRepositoryIssueStore issues;

    @Test
    void sameRemoteIssueIdInDifferentHostingRepositoriesStaysIndependent()
    {
        RepositoryIssue first = issue("https://github.com/group/repo/issues/7", "GitHub");
        RepositoryIssue second = issue("https://gitlab.example.com/group/repo/-/issues/7", "GitLab");
        issues.saveSyncPage(101, ImmutableList.of(first));
        issues.saveSyncPage(102, ImmutableList.of(second));
        issues.completeSync(101, ImmutableSet.of(70L), Instant.EPOCH);
        issues.completeSync(102, ImmutableSet.of(70L), Instant.EPOCH);

        assertThat(issues.findByRemoteId(101, 70)).contains(first);
        assertThat(issues.findByRemoteId(102, 70)).contains(second);
        assertThat(issues.findByRemoteId(101, 7)).isEmpty();
        assertThat(issues.find(101, 7)).contains(first);
        assertThat(issues.find(102, 7)).contains(second);
        issues.completeSync(101, ImmutableSet.of(), Instant.EPOCH);
        assertThat(issues.find(101, 7)).isEmpty();
        assertThat(issues.findPage(102, RepoRef.of("group", "repo"), IssueFilter.NONE, 0, 50).issues()).containsExactly(second);
    }

    @Test
    void readsTheNumbersOfAPersonsStoredIssuesByRepository()
    {
        RepositoryIssue issue = issue("https://github.com/group/repo/issues/7", "GitHub");
        issues.saveSyncPage(101, ImmutableList.of(issue));
        issues.saveSyncPage(102, ImmutableList.of(issue));

        assertThat(issues.findNumbersOpenedBy("ALICE")).isEqualTo(ImmutableMap.of(101L, ImmutableSet.of(7), 102L, ImmutableSet.of(7)));
        assertThat(issues.findNumbersOpenedBy("bob")).isEmpty();
        issues.delete(101, 7);
        assertThat(issues.findNumbersOpenedBy("alice")).isEqualTo(ImmutableMap.of(102L, ImmutableSet.of(7)));
    }

    @Test
    void pagesTheOpenIssuesOfSeveralRepositoriesTogetherNewestFirst()
    {
        issues.saveSyncPage(101, ImmutableList.of(issue(1, 10), issue(2, 40)));
        issues.saveSyncPage(102, ImmutableList.of(issue(3, 30), issue(4, 20)));
        issues.saveSyncPage(103, ImmutableList.of(issue(5, 50)));

        OpenIssuePage first = issues.findPageAcross(ImmutableSet.of(101L, 102L), IssueFilter.NONE, 0, 3);
        assertThat(first.rows()).extracting(OpenIssuePage.Row::repositoryId, row -> row.issue().number())
                .containsExactly(tuple(101L, 2), tuple(102L, 3), tuple(102L, 4));
        assertThat(first.totalIssues()).isEqualTo(4);
        assertThat(first.hasMore()).isTrue();
        OpenIssuePage second = issues.findPageAcross(ImmutableSet.of(101L, 102L), IssueFilter.NONE, 1, 3);
        assertThat(second.rows()).extracting(row -> row.issue().number()).containsExactly(1);
        assertThat(second.hasMore()).isFalse();
        assertThat(issues.findPageAcross(ImmutableSet.of(), IssueFilter.NONE, 0, 3).rows()).isEmpty();
    }

    @Test
    void filtersEveryStoredIssueBeforePaging()
    {
        issues.saveSyncPage(101, ImmutableList.of(issue(1, 10), issue(2, 40), issue(12, 45)));
        issues.saveSyncPage(102, ImmutableList.of(issue(13, 30), issue(4, 20)));

        IssueFilter numbered = IssueFilter.of("#1", Optional.empty(), Optional.empty());
        OpenIssuePage first = issues.findPageAcross(ImmutableSet.of(101L, 102L), numbered, 0, 2);
        assertThat(first.rows()).extracting(row -> row.issue().number()).containsExactly(12, 13);
        assertThat(first.totalIssues()).isEqualTo(3);
        assertThat(first.hasMore()).isTrue();
        assertThat(issues.findPageAcross(ImmutableSet.of(101L, 102L), numbered, 1, 2).rows()).extracting(row -> row.issue().number()).containsExactly(1);
        assertThat(issues.findPage(101, RepoRef.of("group", "repo"), numbered, 0, 50).issues()).extracting(RepositoryIssue::number).containsExactly(12, 1);
        assertThat(issues.findPage(101, RepoRef.of("group", "repo"), IssueFilter.of("", Optional.of("bug"), Optional.empty()), 0, 50).totalIssues()).isZero();
    }

    @Test
    void readsEveryIssueWithoutRoomForAFullPage()
    {
        issues.saveSyncPage(101, ImmutableList.of(issue(1, 10), issue(2, 40)));
        RepositoryIssuePage every = issues.findPage(101, RepoRef.of("group", "repo"), IssueFilter.NONE, 0, Integer.MAX_VALUE);
        assertThat(every.issues()).extracting(RepositoryIssue::number).containsExactly(2, 1);
        assertThat(every.totalIssues()).isEqualTo(2);
        assertThat(every.hasMore()).isFalse();

        ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        long before = threads.getCurrentThreadAllocatedBytes();
        issues.findPage(101, RepoRef.of("group", "repo"), IssueFilter.NONE, 0, Integer.MAX_VALUE);
        assertThat(threads.getCurrentThreadAllocatedBytes() - before).isLessThan(1_000_000);
    }

    private static RepositoryIssue issue(int number, long updatedSecond)
    {
        return new RepositoryIssue(number * 10L, number, "Issue " + number, "body", "alice", "", "https://github.com/group/repo/issues/" + number,
                ImmutableList.of(), ImmutableList.of(), 0, Instant.EPOCH, Instant.EPOCH.plusSeconds(updatedSecond), Optional.empty());
    }

    private static RepositoryIssue issue(String url, String title)
    {
        return new RepositoryIssue(70, 7, title, "body", "alice", "", url, ImmutableList.of(), ImmutableList.of(), 0, Instant.EPOCH, Instant.EPOCH, Optional.empty());
    }
}
