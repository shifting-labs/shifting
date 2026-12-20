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

import java.util.List;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * Where an issue stands on its hosting server, and what it is tied to there.
 *
 * @param choices every status this user can give it, in the server's order; empty when they cannot change it
 */
public record IssueStanding(
        IssueStatus status,
        List<IssueStatus> choices,
        Optional<String> milestone,
        Optional<LinkedIssue> parent,
        List<LinkedIssue> children,
        List<ClosingPullRequest> pullRequests)
{
    public IssueStanding
    {
        requireNonNull(status, "status is null");
        choices = ImmutableList.copyOf(choices);
        requireNonNull(milestone, "milestone is null");
        requireNonNull(parent, "parent is null");
        children = ImmutableList.copyOf(children);
        pullRequests = ImmutableList.copyOf(pullRequests);
    }
}
