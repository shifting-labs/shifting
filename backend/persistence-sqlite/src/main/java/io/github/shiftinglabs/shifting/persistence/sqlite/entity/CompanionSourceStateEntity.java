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
package io.github.shiftinglabs.shifting.persistence.sqlite.entity;

import io.github.shiftinglabs.shifting.core.domain.CompanionSourceRevision;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.util.UUID;

@Entity
@Table(name = "companion_source_state")
public class CompanionSourceStateEntity
{
    @Id
    private String id;
    @Column(nullable = false)
    private String epoch;
    @Column(nullable = false)
    private long revision;

    protected CompanionSourceStateEntity() {}

    public CompanionSourceRevision toDomain()
    {
        return new CompanionSourceRevision(UUID.fromString(epoch), revision);
    }
}
