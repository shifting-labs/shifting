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

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.google.common.collect.ImmutableList;

import java.util.List;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.identifier;

/** A work item's displayed revision and independently changing source context. No execution history is transported. */
public final class CompanionWorkItemContract
{
    private CompanionWorkItemContract() {}

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
    @JsonSubTypes({@JsonSubTypes.Type(value = Local.class, name = "local"), @JsonSubTypes.Type(value = Issue.class, name = "issue"),
            @JsonSubTypes.Type(value = Jira.class, name = "jira")})
    public sealed interface Source permits Local, Issue, Jira {}

    public record Local() implements Source {}

    public record Issue(@JsonProperty("issueID") long issueId, int number, @JsonProperty(value = "updatedAt", required = true) long updatedAt)
            implements Source
    {
        public Issue
        {
            checkArgument(issueId > 0 && number > 0 && updatedAt >= 0 && updatedAt <= 253_402_300_799_999L, "Invalid issue source");
        }
    }

    public record Jira(@JsonProperty("connectionID") String connectionId, @JsonProperty("cloudID") String cloudId,
            @JsonProperty("issueID") String issueId, @JsonProperty(value = "updatedAt", required = true) long updatedAt)
            implements Source
    {
        public Jira
        {
            identifier(connectionId);
            identifier(cloudId);
            identifier(issueId);
            checkArgument(updatedAt >= 0 && updatedAt <= 253_402_300_799_999L, "Invalid Jira source time");
        }
    }

    public record Detail(int version, long generatedAt, @JsonProperty("workspaceID") String workspaceId, @JsonProperty("workItemID") String workItemId,
            String title, String kind, String state, String priority, long revision, long updatedAt, String acceptanceCriteria, String completionRule,
            boolean isEpic, Optional<Source> source, String sourceLabel, String sourceTitle, String sourceBody, boolean sourceTruncated,
            Optional<String> author, List<String> labels, String startAvailability,
            List<TaskLink> taskLinks, List<PullRequestLink> pullRequestLinks, List<ContextLink> contextLinks,
            @JsonProperty("epicID") Optional<String> epicId, List<String> blockedBy, boolean truncated, List<Link> links, Optional<Closing> closing)
    {
        public Detail
        {
            links = ImmutableList.copyOf(links);
            taskLinks = ImmutableList.copyOf(taskLinks);
            pullRequestLinks = ImmutableList.copyOf(pullRequestLinks);
            contextLinks = ImmutableList.copyOf(contextLinks);
            blockedBy = ImmutableList.copyOf(blockedBy);
            labels = ImmutableList.copyOf(labels);
        }
    }

    public record TaskLink(@JsonProperty("taskID") String taskId, String title, String state) {}

    public record PullRequestLink(@JsonProperty("hostingAccountID") long hostingAccountId, @JsonProperty("hostingRepositoryID") long hostingRepositoryId,
            int number, String title) {}

    public record ContextLink(@JsonProperty("workItemID") String workItemId, String title) {}

    /**
     * A pull request or task the work links, from any repository, as the desktop's Linked work shows it.
     *
     * @param kind PULL_REQUEST or TASK
     * @param key what unlinking names: a pull request's owner/repo#number or a task's ID
     * @param state WORKING, MERGED, IDLE, ENDED or UNKNOWN
     * @param status the state in words, such as Merged or Checks running
     */
    public record Link(String kind, String key, String title, String state, String status) {}

    /**
     * When the work's issue or ticket closes.
     *
     * @param mode ASK or AUTO
     * @param status the Jira status to move a ticket to; none moves it to the first done status
     * @param source what the rule closes: a ticket's key or an issue's number
     * @param stage WAITING, READY, CLOSED or FAILED
     * @param detail what it waits on, what was done, or why closing failed
     * @param dismissed the person chose Not now
     */
    public record Closing(String mode, Optional<String> status, boolean comment, String source, String stage, String detail, boolean dismissed) {}
}
