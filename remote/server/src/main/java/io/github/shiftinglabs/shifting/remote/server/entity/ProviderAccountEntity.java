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
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Getter;

import static java.util.Objects.requireNonNull;

/**
 * Someone's account at Google or GitHub that a device came in with, and their account here, so they're known by it whatever its email
 * is later. Who an admin says someone is on GitHub makes none: it may be wrong, and this opens the account.
 */
@Entity
@Table(name = "provider_account", indexes = @Index(name = "ix_provider_account_account", columnList = "account_id"))
@Getter
public class ProviderAccountEntity
{
    /** The provider and the number it keeps for the account for good, as in {@code github:1002}. */
    @Id
    private String id;

    @Column(name = "account_id", nullable = false)
    private String accountId;

    protected ProviderAccountEntity() {}

    public ProviderAccountEntity(String id, String accountId)
    {
        this.id = requireNonNull(id, "id is null");
        this.accountId = requireNonNull(accountId, "accountId is null");
    }
}
