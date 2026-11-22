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
package com.bytequay.persistence.sqlite.store;

import com.bytequay.core.ci.CiAutofixRun;
import com.bytequay.core.discussion.ReviewFixReply;
import com.bytequay.core.domain.IssueTask;
import com.bytequay.core.domain.JiraIssueTask;
import com.bytequay.core.merge.AutoMerge;
import com.bytequay.core.store.TaskListDetailsStore;
import com.bytequay.persistence.sqlite.entity.AutoMergeEntity;
import com.bytequay.persistence.sqlite.entity.CiAutofixAttemptEntity;
import com.bytequay.persistence.sqlite.entity.CiAutofixRunEntity;
import com.bytequay.persistence.sqlite.entity.IssueTaskEntity;
import com.bytequay.persistence.sqlite.entity.JiraIssueTaskEntity;
import com.bytequay.persistence.sqlite.entity.ReviewFixReplyEntity;
import com.bytequay.persistence.sqlite.repository.AgentTurnJpaRepository;
import com.bytequay.persistence.sqlite.repository.AutoMergeJpaRepository;
import com.bytequay.persistence.sqlite.repository.CiAutofixAttemptJpaRepository;
import com.bytequay.persistence.sqlite.repository.CiAutofixRunJpaRepository;
import com.bytequay.persistence.sqlite.repository.IssueTaskJpaRepository;
import com.bytequay.persistence.sqlite.repository.JiraIssueTaskJpaRepository;
import com.bytequay.persistence.sqlite.repository.ReviewFixReplyJpaRepository;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;
import static java.util.function.Function.identity;
import static java.util.stream.Collectors.groupingBy;

@Repository
public class SqliteTaskListDetailsStore
        implements TaskListDetailsStore
{
    private final IssueTaskJpaRepository issues;
    private final JiraIssueTaskJpaRepository jira;
    private final AgentTurnJpaRepository turns;
    private final AutoMergeJpaRepository merges;
    private final ReviewFixReplyJpaRepository fixes;
    private final CiAutofixRunJpaRepository runs;
    private final CiAutofixAttemptJpaRepository attempts;

    public SqliteTaskListDetailsStore(IssueTaskJpaRepository issues, JiraIssueTaskJpaRepository jira, AgentTurnJpaRepository turns, AutoMergeJpaRepository merges,
            ReviewFixReplyJpaRepository fixes, CiAutofixRunJpaRepository runs, CiAutofixAttemptJpaRepository attempts)
    {
        this.issues = requireNonNull(issues, "issues is null");
        this.jira = requireNonNull(jira, "jira is null");
        this.turns = requireNonNull(turns, "turns is null");
        this.merges = requireNonNull(merges, "merges is null");
        this.fixes = requireNonNull(fixes, "fixes is null");
        this.runs = requireNonNull(runs, "runs is null");
        this.attempts = requireNonNull(attempts, "attempts is null");
    }

    @Override
    @Transactional(readOnly = true)
    public Details read(Set<String> taskIds)
    {
        Map<String, IssueTask> hosted = issues.findAllById(taskIds).stream().map(IssueTaskEntity::toDomain).collect(toImmutableMap(IssueTask::taskId, identity()));
        Map<String, JiraIssueTask> tickets = jira.findAllById(taskIds).stream().map(JiraIssueTaskEntity::toDomain).collect(toImmutableMap(JiraIssueTask::taskId, identity()));
        Set<String> withSource = Stream.concat(hosted.keySet().stream(), tickets.keySet().stream()).collect(toImmutableSet());
        Map<String, String> initial = withSource.isEmpty() ? ImmutableMap.of() : turns.findInitialRequestedIds(withSource).stream()
                .collect(toImmutableMap(AgentTurnJpaRepository.TurnIds::getTaskId, AgentTurnJpaRepository.TurnIds::getTurnId));
        Map<String, AutoMerge> autoMerges = merges.findAllById(taskIds).stream().map(AutoMergeEntity::toDomain).collect(toImmutableMap(AutoMerge::taskId, identity()));
        var reviewFixes = fixes.findByTaskIdIn(taskIds).stream().map(ReviewFixReplyEntity::toDomain)
                .collect(groupingBy(ReviewFixReply::taskId, toImmutableList()));
        return new Details(latestCi(taskIds), ImmutableMap.copyOf(reviewFixes), autoMerges, hosted, tickets, initial);
    }

    private Map<String, CiAutofixRun> latestCi(Set<String> taskIds)
    {
        List<CiAutofixRunEntity> latest = runs.findLatestForParents(taskIds);
        if (latest.isEmpty()) {
            return ImmutableMap.of();
        }
        Set<String> ids = latest.stream().map(CiAutofixRunEntity::getId).collect(toImmutableSet());
        var byRun = attempts.findByRunIdInOrderByAttemptNumberAsc(ids).stream().map(CiAutofixAttemptEntity::toDomain)
                .collect(groupingBy(attempt -> attempt.runId().toString(), toImmutableList()));
        return latest.stream().map(run -> run.toDomain(byRun.getOrDefault(run.getId(), ImmutableList.of())))
                .collect(toImmutableMap(run -> run.scope().parentTaskId().orElseThrow(), identity()));
    }
}
