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
import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.core.domain.CompanionSourceDeletion;
import io.github.shiftinglabs.shifting.core.domain.CompanionSourceRevision;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import static com.google.common.base.Preconditions.checkArgument;

public final class CompanionSourceContract
{
    private CompanionSourceContract() {}

    public record Marker(int version, @JsonProperty("macID") String macId, String accountScope, @JsonProperty("deletionID") UUID deletionId,
            CompanionSourceRevision source, String kind, @JsonProperty("sourceID") String sourceId, @JsonProperty("workspaceID") Optional<String> workspaceId,
            long deletedAt, long issuedAt, long expiresAt)
    {
        static Marker from(String macId, String scope, CompanionSourceDeletion value)
        {
            return new Marker(1, macId, scope, value.id(), value.source(), value.kind().name().toLowerCase(Locale.ROOT), value.sourceId(), value.workspaceId(),
                    value.deletedAt(), value.issuedAt(), value.expiresAt());
        }
    }

    public record Reference(@JsonProperty("deletionID") UUID deletionId, long revision) {}

    public record Checkpoint(int version, @JsonProperty("macID") String macId, String accountScope, CompanionSourceRevision source, List<Reference> recent) {}

    public record Sources(int version, @JsonProperty("macID") String macId, String accountScope, CompanionSourceRevision current,
            List<Marker> pending, Optional<Checkpoint> checkpoint) {}

    public record Published(@JsonProperty("deletionID") UUID deletionId, long revision, long issuedAt, long expiresAt) {}

    public record Acknowledgements(@JsonProperty("macID") String macId, String accountScope, List<Published> publications)
    {
        public Acknowledgements
        {
            checkArgument(macId != null && macId.matches("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}"), "Invalid Mac identity");
            macId = UUID.fromString(macId).toString();
            checkArgument(accountScope != null && accountScope.matches("[0-9a-f]{64}"), "Invalid account scope");
            publications = ImmutableList.copyOf(publications);
            checkArgument(publications.size() <= 32, "Too many deletion acknowledgements");
            checkArgument(publications.stream().map(Published::deletionId).distinct().count() == publications.size(), "Duplicate deletion acknowledgement");
        }
    }

    public record Acknowledged(int acknowledged) {}
}
