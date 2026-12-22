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
package io.github.shiftinglabs.shifting.core.domain;

import com.google.common.collect.ImmutableList;
import lombok.AccessLevel;
import lombok.Builder;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;
import static java.util.Objects.requireNonNullElse;

/**
 * One accepted outcome, independent of its source, execution attempts and Epic membership.
 *
 * @param blockedBy the work of the same Epic it waits on
 * @param epicId the canonical identity of the issue or ticket marked as the Epic the work belongs to
 * @param epicRank its place in its Epic's order, lowest first; equal places keep creation order
 * @param closeRule what happens to its issue or ticket once the work is done
 */
@Builder(builderClassName = "Draft", builderMethodName = "", toBuilder = true, access = AccessLevel.PRIVATE)
public record WorkItem(
        String id,
        String workspaceId,
        String title,
        Kind kind,
        String acceptanceCriteria,
        CompletionRule completionRule,
        State state,
        long revision,
        List<WorkItemLink> links,
        List<WorkItemEvent> history,
        Instant createdAt,
        Instant updatedAt,
        Priority priority,
        List<String> blockedBy,
        Optional<String> epicId,
        long epicRank,
        List<WorkItemContextLink> contextLinks,
        Optional<CloseRule> closeRule)
{
    public WorkItem
    {
        checkText(id, "id");
        checkText(workspaceId, "workspaceId");
        checkText(title, "title", 500);
        requireNonNull(kind, "kind is null");
        requireNonNull(acceptanceCriteria, "acceptanceCriteria is null");
        checkArgument(acceptanceCriteria.length() <= 65536, "acceptance criteria are too long");
        requireNonNull(completionRule, "completionRule is null");
        requireNonNull(state, "state is null");
        checkArgument(revision >= 0, "revision is negative");
        links = ImmutableList.copyOf(links);
        history = ImmutableList.copyOf(history);
        checkArgument(links.stream().map(WorkItemLink::identity).distinct().count() == links.size(), "duplicate work item link");
        requireNonNull(createdAt, "createdAt is null");
        requireNonNull(updatedAt, "updatedAt is null");
        // Work saved before priorities existed reads as Normal.
        priority = requireNonNullElse(priority, Priority.NORMAL);
        blockedBy = ImmutableList.copyOf(blockedBy);
        checkArgument(!blockedBy.contains(id), "work cannot wait on itself");
        checkArgument(blockedBy.stream().distinct().count() == blockedBy.size(), "duplicate blocker");
        // Work saved before Epics held work belongs to none.
        epicId = requireNonNullElse(epicId, Optional.empty());
        checkOptionalText(epicId, "epicId");
        contextLinks = ImmutableList.copyOf(contextLinks);
        checkArgument(contextLinks.stream().map(WorkItemContextLink::targetId).distinct().count() == contextLinks.size(), "duplicate contextual work item link");
        checkArgument(contextLinks.stream().noneMatch(link -> link.targetId().equals(id)), "work cannot link to itself");
        // Work saved before close rules has none.
        closeRule = requireNonNullElse(closeRule, Optional.empty());
    }

    /** The next revision, changed at {@code at}. */
    public WorkItem revised(Instant at)
    {
        return toBuilder().revision(revision + 1).updatedAt(at).build();
    }

    /** The next revision, changed at {@code at}, with {@code event} recording the change. */
    public WorkItem revised(Instant at, WorkItemEvent event)
    {
        return toBuilder().revision(revision + 1).updatedAt(at).history(ImmutableList.<WorkItemEvent>builder().addAll(history).add(event).build()).build();
    }

    public WorkItem withScope(String newTitle, String newAcceptanceCriteria, CompletionRule newCompletionRule)
    {
        return toBuilder().title(newTitle).acceptanceCriteria(newAcceptanceCriteria).completionRule(newCompletionRule).build();
    }

    public WorkItem withState(State newState)
    {
        return toBuilder().state(newState).build();
    }

    public WorkItem withPriority(Priority newPriority)
    {
        return toBuilder().priority(newPriority).build();
    }

    public WorkItem withLinks(List<WorkItemLink> newLinks)
    {
        return toBuilder().links(newLinks).build();
    }

    public WorkItem withBlockedBy(List<String> newBlockedBy)
    {
        return toBuilder().blockedBy(newBlockedBy).build();
    }

    public WorkItem withEpic(Optional<String> newEpicId, long newEpicRank)
    {
        return toBuilder().epicId(newEpicId).epicRank(newEpicRank).build();
    }

    public WorkItem withContextLinks(List<WorkItemContextLink> newContextLinks)
    {
        return toBuilder().contextLinks(newContextLinks).build();
    }

    public WorkItem withCloseRule(Optional<CloseRule> newCloseRule)
    {
        return toBuilder().closeRule(newCloseRule).build();
    }

    public enum Kind { LEARN, INVESTIGATE, DEVELOP }

    public enum State
    {
        PLANNED, WORKING, DONE, DROPPED;

        /** Whether there is still work to do. */
        public boolean open()
        {
            return this == PLANNED || this == WORKING;
        }
    }

    public enum CompletionRule { MERGED_DELIVERY, ACCEPTED_RESULT }

    public enum Priority { HIGH, NORMAL, LOW }
}
