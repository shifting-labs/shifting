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
package io.github.shiftinglabs.shifting.app.workspace;

import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * Whether a related workspace can be read from this one now. Kept apart from {@link WorkspaceRelationships} because the
 * repository service it asks already depends on the relationships through provisioning.
 */
@Service
public class RelatedWorkspaceAvailability
{
    private final WorkspaceRelationships relationships;
    private final WorkspaceRepositoryService repositories;

    public RelatedWorkspaceAvailability(WorkspaceRelationships relationships, WorkspaceRepositoryService repositories)
    {
        this.relationships = requireNonNull(relationships, "relationships is null");
        this.repositories = requireNonNull(repositories, "repositories is null");
    }

    /** Why the related workspace cannot be read: it is not related or readable, not synchronized, or its managed checkout is gone. */
    public Optional<String> unavailableReason(String workspaceId, String relatedId)
    {
        try {
            relationships.requireRelated(workspaceId, relatedId);
            var local = repositories.requireLocalRepository(relatedId);
            return Files.exists(local.repository().resolve(".git")) ? Optional.empty() : Optional.of("Managed checkout missing at " + local.repository());
        }
        catch (IllegalArgumentException | WorkspaceException failure) {
            return Optional.ofNullable(failure.getMessage());
        }
    }
}
