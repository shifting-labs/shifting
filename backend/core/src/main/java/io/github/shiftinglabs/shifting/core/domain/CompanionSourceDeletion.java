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

import java.util.Optional;
import java.util.UUID;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/** A compact source identity; source content and foreign keys never enter the deletion journal. */
public record CompanionSourceDeletion(UUID id, CompanionSourceRevision source, Kind kind, String sourceId, Optional<String> workspaceId,
        long deletedAt, long issuedAt, long expiresAt)
{
    public static final long RETENTION_MILLIS = 30L * 86_400_000;

    public enum Kind
    {
        TASK, WORKSPACE, CONVERSATION
    }

    public CompanionSourceDeletion
    {
        requireNonNull(id, "id is null");
        requireNonNull(source, "source is null");
        requireNonNull(kind, "kind is null");
        checkText(sourceId, "sourceId", 256);
        checkOptionalText(workspaceId, "workspaceId", 256);
        checkArgument(source.revision() > 0 && deletedAt >= 0, "Invalid deletion lifecycle");
        checkArgument(issuedAt == 0 && expiresAt == 0 || issuedAt >= deletedAt && expiresAt - issuedAt == RETENTION_MILLIS, "Invalid deletion lease");
        checkArgument(kind != Kind.WORKSPACE || workspaceId.filter(sourceId::equals).isPresent(), "Workspace identity differs");
        checkArgument(kind != Kind.CONVERSATION || workspaceId.isEmpty(), "Conversation has no owning workspace");
    }
}
