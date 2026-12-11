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

import io.github.shiftinglabs.shifting.remote.protocol.ServerFrame.Account;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;

import java.util.UUID;

import static java.util.Objects.requireNonNull;

/** A Mac, a task host or a client on this server, by its pairing key, in one person's account. */
@Entity
@Table(name = "mac", indexes = @Index(name = "ix_mac_account", columnList = "account_id"))
@Getter
public class MacEntity
{
    @Id
    private String id;

    @Column(name = "public_key", nullable = false)
    private byte[] publicKey;

    @Column(nullable = false)
    private String name;

    /** A Mac, a task host or a client. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Account.Device.Kind kind;

    @Column(name = "account_id", nullable = false)
    private String accountId;

    @Column(name = "joined_at", nullable = false)
    private long joinedAt;

    protected MacEntity() {}

    public MacEntity(UUID id, byte[] publicKey, String name, Account.Device.Kind kind, String accountId, long joinedAt)
    {
        this.id = id.toString();
        this.publicKey = requireNonNull(publicKey, "publicKey is null").clone();
        this.name = requireNonNull(name, "name is null");
        this.kind = requireNonNull(kind, "kind is null");
        this.accountId = requireNonNull(accountId, "accountId is null");
        this.joinedAt = joinedAt;
    }
}
