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
package io.github.shiftinglabs.shifting.remote.server.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;

import static java.util.Objects.requireNonNull;

/** A one-time invite code, by its SHA-256 only. */
@Entity
@Table(name = "invite")
@Getter
public class InviteEntity
{
    @Id
    private String hash;
    @Column(name = "expires_at", nullable = false)
    private long expiresAt;

    protected InviteEntity() {}

    public InviteEntity(String hash, long expiresAt)
    {
        this.hash = requireNonNull(hash, "hash is null");
        this.expiresAt = expiresAt;
    }
}
