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
package com.bytequay.app.companion;

import java.util.List;
import java.util.Optional;

/** Selected, read-only PR sections. No investigation, source file contents, or tool logs cross this boundary. */
public final class CompanionPullRequestDetailContract
{
    private CompanionPullRequestDetailContract() {}

    public record Discussion(int version, long generatedAt, String workspaceID, long hostingAccountID, long hostingRepositoryID, int number, String expectedHead,
            Optional<Long> validatedAt, boolean stale, int page, int pageSize, List<Event> events, boolean hasNext, boolean truncated) {}

    public record Event(long id, String event, Optional<String> actor, Optional<Long> at, String body, Optional<Thread> thread, boolean truncated) {}

    public record Thread(String path, Optional<Integer> line, Optional<String> side, boolean resolved, boolean outdated, List<Comment> comments, boolean truncated) {}

    public record Comment(Optional<Long> id, String actor, Optional<Long> at, String body, boolean truncated) {}

    public record Files(int version, long generatedAt, String workspaceID, long hostingAccountID, long hostingRepositoryID, int number, String expectedHead,
            Optional<Long> validatedAt, boolean stale, int page, int pageSize, List<File> files, boolean hasNext, boolean truncated) {}

    public record File(String path, String status, int additions, int deletions, boolean patchAvailable) {}

    public record Patch(int version, long generatedAt, String workspaceID, long hostingAccountID, long hostingRepositoryID, int number, String expectedHead,
            Optional<Long> validatedAt, boolean stale, String path, Optional<String> patch, Optional<String> unavailableReason, boolean truncated) {}

    public record Review(int version, long generatedAt, String workspaceID, long hostingAccountID, long hostingRepositoryID, int number, String expectedHead,
            Optional<Long> validatedAt, boolean stale, int page, int pageSize, Optional<ReviewSummary> review, List<Finding> findings, boolean hasNext, boolean truncated) {}

    public record ReviewSummary(String id, String state, String taskID, long updatedAt, Optional<String> observedHead, boolean active, Optional<String> runState) {}

    public record Finding(String id, String title, String body, Optional<String> severity, String state, String validatedHead, boolean outdated,
            Optional<String> path, Optional<String> side, Optional<Integer> startLine, Optional<Integer> endLine, boolean truncated) {}
}
