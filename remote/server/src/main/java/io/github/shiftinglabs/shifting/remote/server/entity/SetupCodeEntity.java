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

/**
 * The code of a setup line, by its SHA-256 only, and the admin's email it's for: it makes that admin's account, or starts it
 * again with a new first device. A new line replaces it, and a device joining with it uses it up.
 */
@Entity
@Table(name = "setup_code")
@Getter
public class SetupCodeEntity
{
    @Id
    private String hash;

    @Column(nullable = false)
    private String email;

    protected SetupCodeEntity() {}

    public SetupCodeEntity(String hash, String email)
    {
        this.hash = requireNonNull(hash, "hash is null");
        this.email = AccountEntity.normalized(email);
    }
}
