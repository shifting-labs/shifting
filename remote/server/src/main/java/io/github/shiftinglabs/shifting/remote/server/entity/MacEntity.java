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

import java.util.UUID;

import static java.util.Objects.requireNonNull;

/** A Mac on this server, by its pairing key: the admin's own, set up with the setup line, or one the admin approved. */
@Entity
@Table(name = "mac")
@Getter
public class MacEntity
{
    @Id
    private String id;

    @Column(name = "public_key", nullable = false)
    private byte[] publicKey;

    @Column(nullable = false)
    private String email;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private boolean admin;

    @Column(name = "joined_at", nullable = false)
    private long joinedAt;

    protected MacEntity() {}

    public MacEntity(UUID id, byte[] publicKey, String email, String name, boolean admin, long joinedAt)
    {
        this.id = id.toString();
        this.publicKey = requireNonNull(publicKey, "publicKey is null").clone();
        this.email = requireNonNull(email, "email is null");
        this.name = requireNonNull(name, "name is null");
        this.admin = admin;
        this.joinedAt = joinedAt;
    }
}
