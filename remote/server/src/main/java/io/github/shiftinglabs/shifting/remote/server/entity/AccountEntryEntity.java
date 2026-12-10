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

import io.github.shiftinglabs.shifting.remote.protocol.SignedPayload;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;

import java.util.UUID;

import static java.util.Objects.requireNonNull;

/** A device's entry in its account's list, as the device that approved it signed it; the server keeps it and can't make one. */
@Entity
@Table(name = "account_entry", indexes = @Index(name = "ix_account_entry_account", columnList = "account_id"))
@Getter
public class AccountEntryEntity
{
    @Id
    @Column(name = "device_id")
    private String deviceId;

    @Column(name = "account_id", nullable = false)
    private String accountId;

    @Column(nullable = false)
    private byte[] payload;

    @Column(nullable = false)
    private byte[] signature;

    protected AccountEntryEntity() {}

    public AccountEntryEntity(UUID deviceId, String accountId, SignedPayload entry)
    {
        this.deviceId = deviceId.toString();
        this.accountId = requireNonNull(accountId, "accountId is null");
        this.payload = entry.payload().clone();
        this.signature = entry.signature().clone();
    }

    public SignedPayload signed()
    {
        return new SignedPayload(payload, signature);
    }
}
